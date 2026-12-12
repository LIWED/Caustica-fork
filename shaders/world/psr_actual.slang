// Pass B owns replacement guides. The terminal payload is the same
// payload the lighting loop will shade; no independent reflection hit is used.
import world_common;
import world_core;
import math;
import rr_guide_math;

// Thin SSS is local backlighting at the accepted hit, not another optical
// interface. It does not invalidate the virtual surface or its motion.
public static const uint PSR_APPLIED_THIN_SSS = 10u;
public static const uint PSR_APPLIED_SKY = 11u;
public static const uint PSR_APPLIED_CHAIN = 12u;
public static const uint PSR_MAX_MIRRORS = 8u;
public static const uint PSR_APPLIED_EMISSIVE = 13u;
public static const uint PSR_APPLIED_GLASS_TRANSMISSION = 14u;
public static const uint PSR_APPLIED_GLASS_REFLECTION = 15u;

// WorldPush.fogFeatures.w was reserved. Integer bits are exact in float32.
public uint psrMirrorLimit() {
    return clamp(uint(worldPush.fogFeatures.w) & 15u, 1u, PSR_MAX_MIRRORS);
}

public bool psrEmissiveEnabled() {
    return (uint(worldPush.fogFeatures.w) & 16u) != 0u;
}

public bool psrGlassEnabled() {
    return (uint(worldPush.fogFeatures.w) & 32u) != 0u;
}

public bool actualPsrApplied(uint reason) {
    return reason == PSR_APPLIED || reason == PSR_APPLIED_THIN_SSS || reason == PSR_APPLIED_SKY
            || reason == PSR_APPLIED_CHAIN || reason == PSR_APPLIED_EMISSIVE
            || reason == PSR_APPLIED_GLASS_TRANSMISSION || reason == PSR_APPLIED_GLASS_REFLECTION;
}

// Choose a stable, strongly dominant lobe, never the randomly sampled BSDF lobe.
// 0 = ambiguous/fallback, 1 = transmission, 2 = reflection.
public uint psrGlassMode(float fresnel) {
    if (!isfinite(fresnel) || fresnel < 0.0 || fresnel > 1.0) return 0u;
    if (fresnel <= 0.25) return 1u;
    if (fresnel >= 0.75) return 2u;
    return 0u;
}

// Air -> parallel slab -> air. In a normal/tangent basis the lateral
// displacement is A*tan(i) + d*tan(t); Snell gives tan(t) =
// tan(i)/sqrt(ior^2 + (ior^2-1)*tan(i)^2).
// Solve the monotone scalar equation from each frame's camera and endpoint.
// The apparent endpoint lies closer by d*(1-tan(t)/tan(i)).
public bool psrGlassSlabShift(float3 camera, float3 entry, float3 endpoint,
        float3 axis, float thickness, float ior, out float shift) {
    shift = 0.0;
    if (!all(isfinite(camera)) || !all(isfinite(entry)) || !all(isfinite(endpoint))
            || !all(isfinite(axis)) || abs(dot(axis,axis)-1.0) > 0.002
            || !isfinite(thickness) || thickness <= 0.0001 || thickness > 4.0
            || !isfinite(ior) || ior < 1.0 || ior > 3.0) return false;
    if (dot(entry-camera,axis) <= 0.0001 || dot(endpoint-entry,axis) <= thickness) return false;
    float3 delta = endpoint-camera;
    float axial = dot(delta,axis);
    float air = axial-thickness;
    float lateral = length(delta-axis*axial);
    if (air <= 0.0001 || !isfinite(lateral)) return false;
    float low = lateral/axial, high = lateral/air;
    if (high > 16.0 || !isfinite(high)) return false;
    float ior2 = ior*ior;
    [loop] for (uint i=0u;i<18u;i++) {
        float s = (low+high)*0.5;
        float ratio = rsqrt(ior2+(ior2-1.0)*s*s);
        if (s*(air+thickness*ratio) < lateral) low=s; else high=s;
    }
    float s = (low+high)*0.5;
    shift = thickness*(1.0-rsqrt(ior2+(ior2-1.0)*s*s));
    return isfinite(shift) && shift >= 0.0 && shift < thickness;
}

public uint psrActualEndpointReason(bool opaque, bool delta, float emission, float sss, float3 normal) {
    if (!isfinite(sss) || sss < 0.0 || !isfinite(emission) || emission < 0.0) return PSR_INVALID_GEOMETRY;
    // An opaque non-delta emitter has a real surface with a well-defined motion.
    // HDR emission stays in radiance, never in demodulation albedo.
    uint reason = psrEndpointReason(opaque, delta, psrEmissiveEnabled() ? 0.0 : emission, 0.0, normal);
    if (reason == PSR_APPLIED && emission > 0.0) return PSR_APPLIED_EMISSIVE;
    if (reason == PSR_APPLIED && sss > 0.0) return PSR_APPLIED_THIN_SSS;
    return reason;
}

public struct PsrActualMirror {
    public float3 position;
    public float3 normal;
    public float3 motion;
    public float3 weight;
};

public uint psrActualPrimaryReason(bool firstPerson, bool cameraInAir, uint maxBounces) {
    if (payload.hitT < 0.0 || payloadMaterial() != MATERIAL_OPAQUE)
        return PSR_PRIMARY_UNSUPPORTED;
    float metal = clamp(payloadMetalness(), 0.0, 1.0);
    if (metal < 1.0) return PSR_PRIMARY_NONMETAL;
    bool delta = isDeltaAlpha(clamp(payloadRoughness(), 0.0, 1.0));
    if (!delta) return PSR_PRIMARY_NOT_DELTA;
    if (maxBounces == 0u || !psrMirrorEligible(true, delta, metal, payloadEmission(),
            payloadSss(), cameraInAir, firstPerson)) return PSR_PRIMARY_UNSUPPORTED;
    if (!all(isfinite(float3(payload.normal))) || dot(float3(payload.normal), float3(payload.normal)) <= 0.25)
        return PSR_INVALID_GEOMETRY;
    return PSR_APPLIED;
}

public PsrActualMirror captureActualMirror(float3 hitPosition, float3 incoming) {
    PsrActualMirror mirror;
    mirror.position = hitPosition - worldPush.camOffset;
    mirror.normal = normalize(float3(payload.normal));
    mirror.motion = float3(payload.motionPrev);
    mirror.weight = fresnelSchlick(clamp(dot(mirror.normal, -incoming), 0.0, 1.0), payload.f0);
    return mirror;
}

// Affine transform from the last real segment into virtual camera space.
// For planes encountered A then B, the virtual endpoint is A(B(endpoint)).
// Current and previous planes share orientation in P1; translations differ.
public struct PsrMirrorChain {
    public float3x3 linear;
    public float3 offset;
    public float3 previousOffset;
    public float3 weight;
    public uint count;
};

public PsrMirrorChain emptyPsrChain() {
    PsrMirrorChain chain;
    chain.linear = float3x3(1,0,0, 0,1,0, 0,0,1);
    chain.offset = float3(0);
    chain.previousOffset = float3(0);
    chain.weight = float3(1);
    chain.count = 0u;
    return chain;
}

public void appendPsrMirror(inout PsrMirrorChain chain, PsrActualMirror mirror) {
    float3 n = mirror.normal;
    if (chain.count >= psrMirrorLimit() || !all(isfinite(n)) || dot(n,n) <= 0.25
            || !all(isfinite(mirror.position)) || !all(isfinite(mirror.motion))
            || !all(isfinite(mirror.weight))) {
        chain.count = PSR_MAX_MIRRORS + 1u;
        return;
    }
    // Apply the old transform to the new plane's translation before updating its linear part.
    float3 axis = mul(chain.linear, n);
    chain.offset += axis * (2.0 * dot(mirror.position, n));
    chain.previousOffset += axis * (2.0 * dot(mirror.position - mirror.motion, n));
    float3x3 reflection = float3x3(
        float3(1,0,0) - 2.0*n.x*n,
        float3(0,1,0) - 2.0*n.y*n,
        float3(0,0,1) - 2.0*n.z*n);
    chain.linear = mul(chain.linear, reflection);
    chain.weight *= mirror.weight;
    chain.count++;
}

public PsrVirtualGeometry unfoldPsrChain(PsrMirrorChain chain, float3 hit,
        float3 hitMotion, float3 hitNormal) {
    PsrVirtualGeometry geometry;
    geometry.position = mul(chain.linear, hit) + chain.offset;
    geometry.previousPosition = mul(chain.linear, hit - hitMotion) + chain.previousOffset;
    geometry.normal = normalize(mul(chain.linear, normalize(hitNormal)));
    return geometry;
}

#ifdef CAUSTICA_FG_MIRROR
public static float2 fgReflectionMotion = float2(0.0);
#endif

// A miss has no surface position. Unfold the actual outgoing sky direction
// into the virtual camera hemisphere. Homogeneous w=0 excludes translations.
// P0 assumes a static mirror orientation, just like the finite endpoint path.
public uint writeActualPsrSky(int2 pix, float2 size, PsrMirrorChain chain, float3 rayDirection) {
    if (!all(isfinite(rayDirection)) || dot(rayDirection, rayDirection) <= 0.25
            || !all(isfinite(chain.weight))) return PSR_INVALID_GEOMETRY;
    float3 direction = mul(chain.linear, normalize(rayDirection));
    if (!all(isfinite(direction)) || dot(direction,direction) <= 0.25) return PSR_INVALID_GEOMETRY;
    float4 virtualDirection = float4(direction, 0.0);
    float4 cur = mul(worldPush.curViewProj, virtualDirection);
    float4 prev = mul(worldPush.prevViewProj, virtualDirection);
    if (!all(isfinite(cur)) || !all(isfinite(prev)) || cur.w <= 0.0 || prev.w <= 0.0)
        return PSR_INVALID_GEOMETRY;
    float2 mv = (prev.xy / prev.w - cur.xy / cur.w) * 0.5 * size;
    if (!all(isfinite(mv)) || any(abs(mv) > 65504.0)) return PSR_INVALID_GEOMETRY;

    // Match the renderer's direct-sky convention: no normal, roughness 1,
    // reversed-Z far depth, constant (not HDR radiance) demodulation guides.
    // As for finite PSR terminals, fold in the mirror Fresnel throughput.
    gDepth[pix] = 0.0;
    gNormal[pix] = float4(0.0, 0.0, 0.0, 1.0);
    gMotion[pix] = mv;
    gAlbedo[pix] = float4(chain.weight * SKY_DIFF_ALBEDO, 1.0);
    gSpecAlbedo[pix] = float4(chain.weight * SKY_SPEC_ALBEDO, 1.0);
    gSpecMotion[pix] = mv;
#ifdef CAUSTICA_FG_MIRROR
    // A sky gap between leaves must not inherit the translating mirror plane.
    fgReflectionMotion = mv;
#endif
    return PSR_APPLIED_SKY;
}

public uint writeActualPsrGuides(int2 pix, float2 size, PsrMirrorChain chain,
        float3 rayOrigin, float3 rayDirection) {
    if (chain.count == 0u || chain.count > psrMirrorLimit() || !all(isfinite(chain.weight)))
        return PSR_INVALID_GEOMETRY;
    if (payload.hitT < 0.0) return writeActualPsrSky(pix, size, chain, rayDirection);
    uint reason = psrActualEndpointReason(payloadMaterial() == MATERIAL_OPAQUE,
            isDeltaAlpha(payloadRoughness()), payloadEmission(), payloadSss(), float3(payload.normal));
    if (!actualPsrApplied(reason)) return reason;
    float3 hit = (rayOrigin - worldPush.camOffset) + rayDirection * payload.hitT;
    PsrVirtualGeometry geometry = unfoldPsrChain(chain, hit, float3(payload.motionPrev), float3(payload.normal));
    if (!all(isfinite(geometry.normal))
            || !psrProjectionValid(worldPush.curViewProj, worldPush.prevViewProj, geometry, worldPush.camDelta, size))
        return PSR_INVALID_GEOMETRY;
    float4 cur = mul(worldPush.curViewProj, float4(geometry.position, 1.0));
    float2 mv = reflectionGuideMotion(worldPush.curViewProj, worldPush.prevViewProj,
            float4(geometry.position, 1.0), float4(geometry.previousPosition + worldPush.camDelta, 1.0), size);
    float rough = clamp(payloadRoughness(), 0.0, 1.0);
    // Thin SSS uses this same diffuse color in the lighting loop. Do not multiply
    // albedo by SSS strength: directional backlighting is already in the radiance.
    float3 diffuse = chain.weight * float3(payload.albedo) * (1.0 - clamp(payloadMetalness(), 0.0, 1.0));
    float3 specular = chain.weight * rrSpecularAlbedo(payload.f0, rough,
            dot(normalize(float3(payload.normal)), -rayDirection));
    // Commit all six attributes together, and only after all validation succeeds.
    gDepth[pix] = cur.z / cur.w;
    gNormal[pix] = float4(geometry.normal, rough);
    gMotion[pix] = mv;
    gAlbedo[pix] = float4(diffuse, 1.0);
    gSpecAlbedo[pix] = float4(specular, 1.0);
    gSpecMotion[pix] = mv; // endpoint approximation for its own non-delta lobe
#ifdef CAUSTICA_FG_MIRROR
    fgReflectionMotion = mv;
#endif
    return chain.count > 1u && reason == PSR_APPLIED ? PSR_APPLIED_CHAIN : reason;
}

public float3 actualPsrDebugColor(int2 pix, uint reason) {
    if (pc.debugView == 8u) return actualPsrApplied(reason) ? float3(1.0) : float3(0.0);
    // Bright lime distinguishes an accepted thin-SSS terminal from ordinary green.
    if (pc.debugView == 9u) {
        if (reason == PSR_APPLIED_THIN_SSS) return float3(0.55, 1.0, 0.0);
        if (reason == PSR_APPLIED_SKY) return float3(0.35, 0.65, 1.0);
        if (reason == PSR_APPLIED_CHAIN) return float3(0.65, 0.25, 1.0);
        if (reason == PSR_APPLIED_EMISSIVE) return float3(1.0, 0.65, 0.15);
        if (reason == PSR_APPLIED_GLASS_TRANSMISSION) return float3(0.15, 0.85, 0.75);
        if (reason == PSR_APPLIED_GLASS_REFLECTION) return float3(0.9, 0.55, 0.9);
        if (reason >= 16u && reason <= 22u) return glassRejectColor(reason);
        return psrReasonColor(reason);
    }
    if (!actualPsrApplied(reason)) return outImage[pix].xyz;
    if (pc.debugView == 1u) return gNormal[pix].xyz * 0.5 + 0.5;
    if (pc.debugView == 2u) return gAlbedo[pix].xyz;
    if (pc.debugView == 3u) return float3(gDepth[pix]);
    if (pc.debugView == 4u) return float3(gNormal[pix].w);
    if (pc.debugView == 6u) return gSpecAlbedo[pix].xyz;
    if (pc.debugView == 7u) return float3(clamp(0.5 + gSpecMotion[pix] * 0.05, 0.0, 1.0), 0.5);
    return float3(clamp(0.5 + gMotion[pix] * 0.05, 0.0, 1.0), 0.5);
}

// Diagnostic codes deliberately remain distinct from the success codes (0-15).
public static const uint PSR_GLASS_ENTRY = 16u;
public static const uint PSR_GLASS_BUDGET = 17u;
public static const uint PSR_GLASS_MIXED = 18u;
public static const uint PSR_GLASS_EXIT = 19u;
public static const uint PSR_GLASS_NORMAL = 20u;
public static const uint PSR_GLASS_ABSORPTION = 21u;
public static const uint PSR_GLASS_PROJECTION = 22u;

public float3 glassRejectColor(uint reason) {
    switch(reason) {
        case PSR_GLASS_ENTRY: return float3(0.48,0.20,0.08); // brown
        case PSR_GLASS_BUDGET: return float3(0.28,0.28,0.85); // indigo
        case PSR_GLASS_MIXED: return float3(1.0,0.40,0.65); // rose
        case PSR_GLASS_EXIT: return float3(0.80,0.72,0.50); // beige
        case PSR_GLASS_NORMAL: return float3(1.0,0.08,0.08); // red
        case PSR_GLASS_ABSORPTION: return float3(0.65,0.30,0.0); // amber-brown
        case PSR_GLASS_PROJECTION: return float3(0.65,0.65,1.0); // periwinkle
        default: return psrReasonColor(reason);
    }
}
