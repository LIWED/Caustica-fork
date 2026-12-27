// Bindings, per-frame push state, the ray payload, and the constants every pass shares.
// Import first: everything below depends on pc, worldPush and payload.

import world_common;
__exported import world_push;
import native_lighting_math;

[[vk::push_constant]] public WorldPushConstants pc;

[[vk::binding(0, 0)]] public RaytracingAccelerationStructure topLevelAS;
// HDR trace target: linear radiance, may exceed 1. Tonemap happens later at the display.comp seam.
[[vk::binding(1, 0)]] [format("rgba16f")] public RWTexture2D<float4> outImage;
// Guide buffers — first-hit (primary-visibility) attributes consumed by the denoiser/DLSS-RR. Written
// every frame regardless of accumulation. gNormal.w carries LINEAR roughness (= GGX alpha, which is what
// DLSS-RR documents for this input); gDepth carries HW reversed-Z depth.
[[vk::binding(3, 0)]] [format("rgba16f")] public RWTexture2D<float4> gNormal;     // xyz world normal, w linear roughness
[[vk::binding(4, 0)]] [format("rgba16f")] public RWTexture2D<float4> gAlbedo;     // rgb diffuse albedo
[[vk::binding(5, 0)]] [format("r32f")]    public RWTexture2D<float>  gDepth;      // HW reversed-Z depth
[[vk::binding(6, 0)]] [format("rg16f")]   public RWTexture2D<float2> gMotion;     // screen-space motion (render px)
[[vk::binding(7, 0)]] [format("rgba16f")] public RWTexture2D<float4> gSpecAlbedo; // exact-mirror reflected diffuse × reflectance; material reflectance otherwise
[[vk::binding(8, 0)]] [format("rg16f")]   public RWTexture2D<float2> gSpecMotion; // reflection MVs for RR
[[vk::binding(9, 0)]] [format("rgba32f")] public RWTexture2D<float4> gPrimaryProtection; // xyz=LOD water plane normal,w=plane offset; zero xyz/w=0 none,w=1 protected near/hand
// Binding 10 remains the sky atlas. Do not shift the existing shader ABI.
[[vk::binding(11, 0)]] [format("r8")] public RWTexture2D<float> gDisocclusionMask;
[[vk::binding(13, 0)]] [format("r32f")]  public RWTexture2D<float>  gFirstInterfaceDepth;
[[vk::binding(14, 0)]] [format("rg16f")] public RWTexture2D<float2> gFirstInterfaceMotion;
#ifdef CAUSTICA_FG_MIRROR
[[vk::binding(15, 0)]] [format("rg16f")] public RWTexture2D<float2> gFgMotion;
#endif

public static const uint BOAT_WATER_MASK_FLAG = 1u << 2u;
public static const uint FIRST_INTERFACE_GUIDES_FLAG = 1u << 3u;
public static const uint CULL_WATER_MASK = 0x80u;

// The radiance payload remains module-level so tracePath and its guide helpers can share it across
// HitObject trace/invoke calls, mirroring the GLSL rayPayloadEXT global.
public static Payload payload = {};

public struct VisibilityResult {
    public float3 transmittance;
    public float waterHitT;
    public uint blockerId;
    public float blockerDistance;
};



public uint payloadMaterial() { return payload.flags & PAYLOAD_MATERIAL_MASK; }
// Set by world.rchit on any dielectric hit (see PAYLOAD_DIELECTRIC_ENTERING) — whether the ray was
// travelling into the volume (vs. out of it) at this hit's face.
public bool payloadDielectricEntering() { return (payload.flags & PAYLOAD_DIELECTRIC_ENTERING) != 0u; }
public bool payloadEmitterInList() { return (payload.flags & PAYLOAD_EMITTER_IN_LIST) != 0u; }
public float payloadParallaxShadow() {
    return float((payload.flags >> PAYLOAD_PARALLAX_SHADOW_SHIFT) & 255u) / 255.0;
}
// LINEAR roughness, i.e. GGX alpha directly — NOT perceptual roughness. This is the one convention used
// end to end: LabPBR defines roughness = (1 - perceptualSmoothness)^2 and RtLabPbr.decode stores exactly
// that, RtMaterials.Profile carries the same units, and DLSS-RR wants linear roughness in its guide. So
// nothing squares it: ggxD/ggxG1/sampleGGXVNDF/rrSpecularAlbedo all take this value as alpha as-is, and
// any threshold compared against it is an alpha threshold.
public float payloadRoughness() { return unpackHalf2(payload.roughMetal).x; }
public float payloadMetalness() { return unpackHalf2(payload.roughMetal).y; }
public float payloadEmission() { return unpackHalf2(payload.emissionSss).x; }
public float payloadSssEncoded() { return nativeAuthoredSss((payload.flags&PAYLOAD_NATIVE_SURFACE)!=0u,unpackHalf2(payload.emissionSss).y); }
public float payloadSss() { return decodeSssStrength(payloadSssEncoded()); }
public bool payloadSssThin() { return decodeSssThin(payloadSssEncoded()); }
public uint payloadSssTintMode() { return decodeSssTintMode(payloadSssEncoded()); }
public uint payloadNativeLight() { return (payload.flags&PAYLOAD_NATIVE_SURFACE)!=0u?uint(round(unpackHalf2(payload.emissionSss).y)):0u; }
public float payloadIor() { return unpackHalf2(payload.iorTransmission).x; }
public float payloadTransmission() { return unpackHalf2(payload.iorTransmission).y; }

public static const float PI = 3.14159265359;
public static const float INV_PI = 0.31830988618;

// The analytic sky (gradient + sun/moon discs + stars) is computed in world.rmiss. On a miss, raygen
// reads payload.albedo and accumulates that sky radiance. The directional NEE light is pushed separately
// as worldPush.lightDir / worldPush.lightRadiance / worldPush.sunDir.
public static const float SURF_BIAS = 0.005;  // offset secondary-ray origins along the normal (anti-acne)
public static const float RAY_TMIN = 0.001;   // tiny tmin: the normal offset already clears the surface

// Water is a smooth dielectric. IOR 1.333; absorption is per-block Beer-Lambert extinction.
public static const float WATER_IOR = 1.333;
public static const float3 SKY_SPEC_ALBEDO = float3(0.5, 0.5, 0.5); // RR guide default for sky pixels.
public static const float3 SKY_DIFF_ALBEDO = float3(0.5, 0.5, 0.5);

// Transmitted-ray origin offset when crossing a face from the TRANSLUCENT terrain layer (glass, ice).
// Must be SMALLER than the mesher-side TRANSLUCENT_INSET (RtTerrainMesher, 2e-4 blocks): those quads are
// recessed into their block by that inset, so a face touching a slab/stair leaves a tiny gap before the
// neighbour's surface. A large bias (SURF_BIAS) would restart the ray past that neighbour and see
// through it; this lands the ray inside the gap so the neighbour is still hit, while still clearing the
// surface it left to avoid self-intersection. Water is meshed by RtFluidMesher with no inset, so it uses
// the ordinary bias.
public static const float INSET_TRANSMIT_BIAS = 1.0e-4;

// Ray-cone texture LOD: raygen tracks a one-pixel footprint along the path, and closest-hit converts it
// to texture mip levels from the local UV/world-space scale. Diffuse/glossy bounces widen the cone so
// indirect texture fetches don't keep sampling mip 0 through broad lobes.
public static const float RAY_CONE_MIN_SPREAD = 1.0e-5;
public static const float RAY_CONE_MIN_WIDTH = 1.0e-5;
public static const float RAY_CONE_DIFFUSE_SPREAD = 0.25;
public static const float RAY_CONE_GLOSSY_SPREAD_SCALE = 0.35;

// Stored roughness IS alpha (see payloadRoughness), so these compare against it directly.
public static const float MIRROR_ALPHA_MAX = 4.0e-4; // LabPBR perceptual smoothness >= 0.98
// Above this the specular lobe is too broad for a single mirrored reprojection to describe, so the
// reflection MV is left at zero and RR falls back to the ordinary MV.
public static const float SPEC_MOTION_ALPHA_MAX = 0.25; // perceptual smoothness <= 0.5

public bool isDeltaAlpha(float roughness) {
    return clamp(roughness, 0.0, 1.0) <= MIRROR_ALPHA_MAX;
}

// Continuations one sample may carry: the camera segment, plus the reflection branch a primary
// dielectric splits off. Raising this needs a real queue, which is what the continuation buffer is for.
public static const uint MAX_PATH_SEGMENTS = 2u;
