import distant_terrain_math;
import air_density;
import air_field;

struct DistantParams {
    float4x4 dhViewProjection;
    float4x4 dhInverseViewProjection;
    float4x4 currentViewProjection;
    float4x4 inverseViewProjection;
    float4x4 previousViewProjection;
    float4 cameraDelta;
    float4 sizes; // display width/height, render width/height
    float4 sampling; // render-pixel jitter xy, source radiance scale, reprojection tolerance in display pixels
    float4 fogHaze;
    float4 fogLayer;
    float4 fogWave0;
    float4 fogWave1;
    float4 fogWave2;
    float4 fogColor;
    float4 fogOptions; // patch amplitude, ambient light scale, enabled, native unlit surface active
    float4 fogCameraOrigin;
    float4 fogExposureOrigin;
    int4 fogExposureDims;
    uint64_t fogExposureAddress;
};

[[vk::binding(0, 0)]] RWTexture2D<float4> resultColor;
[[vk::binding(1, 0)]] RWTexture2D<float4> rtColor;
[[vk::binding(2, 0)]] RWTexture2D<float> rtDepth;
[[vk::binding(3, 0)]] RWTexture2D<float2> rtMotion;
[[vk::binding(4, 0)]] [format("rgba32f")] RWTexture2D<float4> rtProtection;
[[vk::binding(5, 0)]] Texture2D<float4> distantColor;
[[vk::binding(6, 0)]] Texture2D<float> distantDepth;
[[vk::binding(7, 0)]] ConstantBuffer<DistantParams> parameters;
[[vk::binding(8, 0)]] Texture2D<float4> distantSurfaceMetadata;
struct DispatchMode { uint guides; };
[[vk::push_constant]] DispatchMode mode;

struct DistantExposureReader : IAirFieldReader {
    uint64_t address;
    uint load(uint index) { return Ptr<uint, Access.Read, AddressSpace.Device, Std430DataLayout>(address)[index]; }
};

float3 applyDistantFog(float3 radiance, float3 point) {
    if (parameters.fogOptions.z <= 0.0 || parameters.fogHaze.w <= 0.0) return radiance;
    float2 projectedUv; float unused;
    float3 nearPoint;
    if (!distantProject(parameters.currentViewProjection, point, projectedUv, unused)
            || !distantUnproject(parameters.inverseViewProjection, projectedUv, 1.0, nearPoint)) return radiance;
    float3 delta = point - nearPoint;
    float distance = length(delta);
    if (!(distance > 0.0)) return radiance;
    float3 ro = parameters.fogCameraOrigin.xyz + nearPoint;
    float3 rd = delta / distance;
    distance = min(distance, parameters.fogHaze.w);
    AirFogMedium medium;
    medium.haze = parameters.fogHaze;
    medium.layer = parameters.fogLayer;
    medium.patchLayer = float4(parameters.fogLayer.w, parameters.fogLayer.y * 4.0, parameters.fogLayer.z, 0.0);
    medium.wave0 = parameters.fogWave0; medium.wave1 = parameters.fogWave1; medium.wave2 = parameters.fogWave2;
    medium.patchAmount = parameters.fogOptions.x;
    medium.twoPointPuffs = false;
    float opticalDepth;
    if (parameters.fogExposureAddress == 0u) {
        opticalDepth = airMediumOpticalDepth(ro, rd, distance, medium);
    } else {
        DistantExposureReader reader; reader.address = parameters.fogExposureAddress;
        opticalDepth = airFieldOpticalDepth(reader, parameters.fogExposureOrigin.xyz, parameters.fogExposureDims.xyz,
                ro, rd, distance, medium);
    }
    float transmittance = exp(-opticalDepth);
    return radiance * transmittance + max(parameters.fogColor.rgb, 0.0)
            * ((1.0 - transmittance) * parameters.fogOptions.y);
}

bool resolveDistant(float2 targetUv, int2 guidePixel, out float4 color,
                     out float3 point, out float projectedDepth) {
    color = float4(0.0); point = float3(0.0); projectedDepth = 0.0;
    // Project a point on the current camera ray into DH's camera. DH uses its own
    // near/far planes; neither its raw depth nor an assumed projection ratio is shared.
    float3 probe;
    if (!distantUnproject(parameters.inverseViewProjection, targetUv, 0.0001, probe)) return false;
    float2 sourceUv; float unused;
    if (!distantProject(parameters.dhViewProjection, probe, sourceUv, unused)
            || any(sourceUv < 0.0) || any(sourceUv >= 1.0)) return false;
    uint w, h; distantDepth.GetDimensions(w, h);
    int2 sourcePixel = min(int2(sourceUv * float2(w, h)), int2(w, h) - 1);
    float depth = distantDepth.Load(int3(sourcePixel, 0));
    color = distantColor.Load(int3(sourcePixel, 0));
    if (!(depth > 0.0) || !isfinite(depth) || depth > 1.0 || !all(isfinite(color))) return false;
    // The native unlit surface belongs to the common lighting and RR path. Its ownership covers
    // the source texel, not only the nearest low-resolution guide sample. Resampling that guide
    // can select a sky/disocclusion texel at silhouettes and near/LOD seams; putting raw native
    // lit RGB over the resolved result there bypasses RR and creates unfiltered bright speckles.
    // Unknown generations/materials still use the original legacy path below.
    if (parameters.fogOptions.w > 0.5) {
        float4 metadata = distantSurfaceMetadata.Load(int3(sourcePixel, 0));
        if (all(isfinite(metadata)) && metadata.z > 0.5) {
            uint face = uint(round(metadata.x * 255.0));
            uint material = uint(round(metadata.y * 255.0));
            if (face < 6u && material < 16u && material != 14u) return false;
        }
    }
    float2 actualSourceUv = (float2(sourcePixel) + 0.5) / float2(w, h);
    if (!distantUnproject(parameters.dhInverseViewProjection, actualSourceUv, depth, point)) return false;
    float2 projectedUv;
    if (!distantProject(parameters.currentViewProjection, point, projectedUv, projectedDepth)
            || projectedDepth > 1.0
            || any(abs(projectedUv - targetUv) * parameters.sizes.xy > parameters.sampling.w)) return false;
    float currentDepth = rtDepth[guidePixel];
    float2 guideUv = (float2(guidePixel) + 0.5 + parameters.sampling.xy) / parameters.sizes.zw;
    float3 nearPoint;
    bool validNear = distantUnproject(parameters.inverseViewProjection, guideUv, currentDepth, nearPoint);
    return distantVisibleWithInterface(currentDepth, validNear ? length(nearPoint) : -1.0,
            depth, point, color.a, rtProtection[guidePixel]);
}

[shader("compute")]
[numthreads(8, 8, 1)]
void main(uint3 tid : SV_DispatchThreadID) {
    int2 pixel = int2(tid.xy);
    bool guides = mode.guides != 0u;
    int2 extent = int2(guides ? parameters.sizes.zw : parameters.sizes.xy);
    if (any(pixel >= extent)) return;
    float2 targetUv = (float2(pixel) + 0.5 + (guides ? parameters.sampling.xy : float2(0.0))) / float2(extent);
    int2 guidePixel = guides ? pixel : clamp(int2(floor(targetUv * parameters.sizes.zw - parameters.sampling.xy)),
            int2(0), int2(parameters.sizes.zw) - 1);
    float4 color; float3 point; float depth;
    bool visible = resolveDistant(targetUv, guidePixel, color, point, depth);
    if (guides) {
        if (visible) {
            // Geometry outside Minecraft's native far plane remains visible, but
            // FG/DOF's normalized guide represents it at the far plane in this hybrid.
            rtDepth[pixel] = saturate(depth);
            rtMotion[pixel] = distantMotion(parameters.currentViewProjection, parameters.previousViewProjection,
                    point, parameters.cameraDelta.xyz, parameters.sizes.zw);
        }
    } else {
        float4 current = rtColor[pixel];
        if (visible) {
            // DH is already lightmap-shaded normalized color. Treating that legacy
            // output as sRGB is an explicit hybrid approximation; this gives it
            // scene-linear units before shared exposure, DOF and SDR/HDR mapping.
            // It is an approximate hybrid lighting match, not a PBR relight.
            float3 radiance = distantSrgbToLinear(color.rgb) * parameters.sampling.z;
            radiance = applyDistantFog(radiance, point);
            // DH has already composited its transparent terrain over its own sky/
            // opaque color (SRC_ALPHA RGB, alpha ONE). Do not apply alpha a second
            // time. The positive-alpha/depth test above selects resolved DH pixels.
            current.rgb = radiance;
        }
        resultColor[pixel] = current;
    }
}
