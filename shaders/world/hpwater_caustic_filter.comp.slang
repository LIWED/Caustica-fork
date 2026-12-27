// HPWater 16x16 LDS luminance-edge-preserving 3x3 A-trous denoise pass (adapted from
// HPWaterCausticCompute.compute AtrousDenoiseFirst_Single, upgraded to full RGB + shadow-penumbra
// neutral fill so bright caustic filaments stay razor-sharp without single-texel photon gaps).
import world_common;
import hpwater_types;

struct HpWaterFilterPush {
    uint64_t configAddr;
    float    luminanceWeight;
    uint     reserved;
};

[[vk::push_constant]] HpWaterFilterPush pc;

groupshared float4 sColorDepth[18][18];

float hpComputeEdgeWeight(float centerLum, float sampleLum, float weight) {
    float lumDiff = abs(log2(1.0 + max(centerLum, 0.0)) - log2(1.0 + max(sampleLum, 0.0)));
    // Keep low-energy stretched troughs silky smooth (eliminates photon-splat moire dots) while
    // strictly isolating bright focused caustic filaments from dark neighboring troughs.
    float strictness = smoothstep(0.35, 1.10, min(centerLum, sampleLum));
    return exp2(-lumDiff * weight * strictness);
}

float4 loadPhotonTexel(HpWaterConfig cfg, int2 pos, int xMin, int xMax, bool physicalRgb) {
    if (pos.x < xMin || pos.x > xMax || pos.y < 0 || pos.y >= int(HPWATER_ATLAS_HEIGHT)) {
        return float4(1.0, 1.0, 1.0, 0.0);
    }
    uint idx = uint(pos.y) * HPWATER_ATLAS_WIDTH + uint(pos.x);
    uint aux = ConstPtr<uint>(cfg.causticAuxAddr)[idx];
    float depth = hpWaterUnpackAuxDepth(aux);
    float g = float(ConstPtr<uint>(cfg.causticAccumGAddr)[idx]) * HPWATER_INV_CAUSTIC_SCALE;
    float3 rgb = physicalRgb
            ? float3(
                float(ConstPtr<uint>(cfg.causticAccumRAddr)[idx]) * HPWATER_INV_CAUSTIC_SCALE,
                g,
                float(ConstPtr<uint>(cfg.causticAccumBAddr)[idx]) * HPWATER_INV_CAUSTIC_SCALE)
            : float3(g, g, g);
    return float4(rgb, depth);
}

[shader("compute")]
[numthreads(16, 16, 1)]
void main(uint3 tid : SV_DispatchThreadID, uint3 gtid : SV_GroupThreadID, uint3 gid : SV_GroupID) {
    if (pc.configAddr == 0) return;
    HpWaterConfig cfg = hpWaterLoadConfig(pc.configAddr);
    if (cfg.causticMipAddr == 0 || cfg.causticAccumGAddr == 0 || cfg.causticAuxAddr == 0) return;

    bool physicalRgb = (cfg.meta.x & HPWATER_FLAG_PHYSICAL_RGB) != 0u;
    // Isolate Cascade 0 [0..511] and Cascade 1 [512..1023] so filter taps never bleed across cascades.
    int cascadeIdx = (gid.x * 16u >= HPWATER_CASCADE_RES) ? 1 : 0;
    int xMin = cascadeIdx * int(HPWATER_CASCADE_RES);
    int xMax = xMin + int(HPWATER_CASCADE_RES) - 1;

    int2 groupBase = int2(gid.xy * 16u) - int2(1, 1);
    int2 local = int2(gtid.xy);
    int2 lds = local + int2(1, 1);

    sColorDepth[lds.y][lds.x] = loadPhotonTexel(cfg, groupBase + lds, xMin, xMax, physicalRgb);

    if (local.x == 0) {
        sColorDepth[lds.y][0] = loadPhotonTexel(cfg, groupBase + int2(0, lds.y), xMin, xMax, physicalRgb);
    }
    if (local.x == 15) {
        sColorDepth[lds.y][17] = loadPhotonTexel(cfg, groupBase + int2(17, lds.y), xMin, xMax, physicalRgb);
    }
    if (local.y == 0) {
        sColorDepth[0][lds.x] = loadPhotonTexel(cfg, groupBase + int2(lds.x, 0), xMin, xMax, physicalRgb);
    }
    if (local.y == 15) {
        sColorDepth[17][lds.x] = loadPhotonTexel(cfg, groupBase + int2(lds.x, 17), xMin, xMax, physicalRgb);
    }
    if (local.x == 0 && local.y == 0) {
        sColorDepth[0][0] = loadPhotonTexel(cfg, groupBase, xMin, xMax, physicalRgb);
    }
    if (local.x == 15 && local.y == 0) {
        sColorDepth[0][17] = loadPhotonTexel(cfg, groupBase + int2(17, 0), xMin, xMax, physicalRgb);
    }
    if (local.x == 0 && local.y == 15) {
        sColorDepth[17][0] = loadPhotonTexel(cfg, groupBase + int2(0, 17), xMin, xMax, physicalRgb);
    }
    if (local.x == 15 && local.y == 15) {
        sColorDepth[17][17] = loadPhotonTexel(cfg, groupBase + int2(17, 17), xMin, xMax, physicalRgb);
    }

    GroupMemoryBarrierWithGroupSync();

    if (tid.x >= HPWATER_ATLAS_WIDTH || tid.y >= HPWATER_ATLAS_HEIGHT) return;

    float4 center = sColorDepth[lds.y][lds.x];
    float centerLum = dot(center.rgb, float3(0.2126, 0.7152, 0.0722));
    // Isolated splats are undersampled, not ridges. Require a pair of
    // supporting neighbors along an axis or diagonal before sharpening.
    float support = 0.0;
    [unroll] for (int i = 0; i < 4; ++i) {
        int2 axis = i == 0 ? int2(1,0) : i == 1 ? int2(0,1) : i == 2 ? int2(1,1) : int2(1,-1);
        float a = sColorDepth[lds.y+axis.y][lds.x+axis.x].g;
        float b = sColorDepth[lds.y-axis.y][lds.x-axis.x].g;
        support = max(support, min(a,b));
    }
    float ridgeSharp = smoothstep(1.0, 1.7, min(support, centerLum));
    float centerW = lerp(0.25, 0.48, ridgeSharp);
    float outerW = (1.0 - centerW) * (1.0 / 12.0);

    float3 sumRgb = float3(0.0, 0.0, 0.0);
    float wSum = 0.0;
    float maxDepth = center.w;

    [unroll]
    for (int dy = -1; dy <= 1; ++dy) {
        [unroll]
        for (int dx = -1; dx <= 1; ++dx) {
            float4 s = sColorDepth[lds.y + dy][lds.x + dx];
            maxDepth = max(maxDepth, s.w);
            // Ignore dry/unlit out-of-water neighbors so shadowed overhang borders don't darken lit water.
            bool hasEnergy = max(s.x, max(s.y, s.z)) > 1e-4 || s.w > 0.0;
            if (!hasEnergy) continue;
            float sLum = dot(s.rgb, float3(0.2126, 0.7152, 0.0722));
            float edgeW = hpComputeEdgeWeight(centerLum, sLum, pc.luminanceWeight);
            float kw = (dx == 0 && dy == 0) ? centerW : ((dx == 0 || dy == 0) ? (2.0 * outerW) : outerW);
            float w = kw * lerp(1.0, edgeW, 0.65 * ridgeSharp);
            sumRgb += s.rgb * w;
            wSum += w;
        }
    }

    // Any texel with no sunlit water in its 3x3 neighborhood gets neutral 1.0 so soft-sun-disk
    // shadow penumbras never acquire an artificial dark fringe.
    float3 filtered = (wSum > 1e-5 && maxDepth > 0.0) ? (sumRgb / wSum) : float3(1.0, 1.0, 1.0);
    uint outIdx = HPWATER_MIP0_OFFSET + tid.y * HPWATER_ATLAS_WIDTH + tid.x;
    DevicePtr<uint2>(cfg.causticMipAddr)[outIdx] = hpWaterPackHalf4(float4(filtered, maxDepth));
}
