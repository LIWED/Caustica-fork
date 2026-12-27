// World-space Spatial Hash Radiance Cache (SHaRC) for diffuse multi-bounce GI.
// Stores albedo-free diffuse incident irradiance (E / PI) keyed by rebase-invariant absolute world
// voxel coordinates + 6-way cardinal normal bin + camera-distance LOD (0.5 -> 8.0 blocks).
// Zero descriptor bindings: all buffers are accessed via 64-bit physical storage buffer addresses.
module sharc;

import world_common;

public static const uint  SHARC_INVALID_SLOT          = 0xffffffffu;
public static const uint  SHARC_PROBE_STEPS           = 8u;
public static const float SHARC_RADIANCE_SCALE        = 32768.0;
public static const float SHARC_MAX_SAMPLE_LUM        = 20.0;
public static const float SHARC_MAX_CHANNEL           = 32.0;
public static const uint  SHARC_FLAG_CHECKERBOARD_GI  = 1u << 16u;
public static const uint  SHARC_MIN_INDIRECT_SAMPLES  = 24u;

// Load the 96-byte SHaRC configuration header once per surface vertex so subsequent slot,
// irradiance, visibility-probability, and visibility-record operations avoid repeating BDA loads.
public SharcConfig sharcLoadConfig(uint64_t configAddr) {
    SharcConfig cfg = {};
    if (configAddr != 0) {
        cfg = ConstPtr<SharcConfig>(configAddr)[0];
    }
    return cfg;
}

// Returns true when SHaRC hash lookup/update is active (params.x == capacityMask != 0).
public bool sharcEnabled(uint64_t configAddr) {
    if (configAddr == 0) return false;
    return ConstPtr<SharcConfig>(configAddr)[0].params.x != 0u;
}

// Returns true when Stage 3 checkerboard bounce-0 SHaRC pure-indirect diffuse GI reuse is active.
public bool sharcCheckerboardEnabled(uint64_t configAddr) {
    if (configAddr == 0) return false;
    SharcConfig cfg = ConstPtr<SharcConfig>(configAddr)[0];
    return cfg.params.x != 0u && cfg.indResolvedAddr != 0
            && (uint(cfg.worldOrigin.w) & SHARC_FLAG_CHECKERBOARD_GI) != 0u;
}

// Optional 64-uint (256 B) per-bounce telemetry buffer address (0 = off).
public uint64_t sharcDiagStatsAddr(uint64_t configAddr) {
    if (configAddr == 0) return 0;
    return ConstPtr<SharcConfig>(configAddr)[0].diagStatsAddr;
}

public void sharcDiagAdd(uint64_t statsAddr, uint idx, uint delta) {
    if (statsAddr == 0 || delta == 0u) return;
    uint* counters = (uint*)statsAddr;
    InterlockedAdd(counters[idx], delta);
}

uint sharcMix32(uint h) {
    h ^= h >> 16u;
    h *= 0x7feb352du;
    h ^= h >> 15u;
    h *= 0x846ca68bu;
    h ^= h >> 16u;
    return h;
}

public uint sharcNormalBin(float3 n) {
    float3 a = abs(n);
    if (a.x >= a.y && a.x >= a.z) return n.x >= 0.0 ? 0u : 1u;
    if (a.y >= a.z)               return n.y >= 0.0 ? 2u : 3u;
    return n.z >= 0.0 ? 4u : 5u;
}

public uint sharcComputeLod(float camDist) {
    // lod 0 = 0.5 blocks (< 16m), lod 1 = 1.0 (16..32m), lod 2 = 2.0 (32..64m),
    // lod 3 = 4.0 (64..128m), lod 4 = 8.0 (>= 128m).
    return min(uint(floor(log2(max(camDist * 0.0625, 1.0)))), 4u);
}

public int3 sharcVoxelCoord(float3 hitPos, float3 n, int3 worldOrigin, uint lod) {
    float vSize = 0.5 * exp2(float(lod));
    // Shift slightly along the face normal so opposing faces of 1-block or zero-thickness walls
    // land in disjoint exterior air voxels with zero cross-wall light leakage.
    float3 shifted = hitPos + n * (0.01 * vSize);
    if (lod == 0u) {
        return int3(floor(shifted * 2.0)) + (worldOrigin << 1);
    }
    int shift = int(lod - 1u);
    int remMask = (1 << shift) - 1;
    int3 rem = worldOrigin & int3(remMask, remMask, remMask);
    int3 quot = worldOrigin >> shift;
    return int3(floor((shifted + float3(rem)) / vSize)) + quot;
}

void sharcHashKey(int3 vCoord, uint nBin, uint lod, uint capacityMask,
                  out uint outBucket, out uint outTag) {
    uint x = asuint(vCoord.x);
    uint y = asuint(vCoord.y);
    uint z = asuint(vCoord.z);
    uint m = nBin | (lod << 3u);
    uint h0 = sharcMix32(x * 0x9e3779b1u ^ y * 0x85ebca77u ^ z * 0xc2b2ae3du ^ m * 0x27d4eb2fu);
    uint h1 = sharcMix32(x * 0x165667b1u ^ y * 0xd3a2646cu ^ z * 0xfd7046c5u ^ m * 0xb55a4f09u ^ 0x6c62272eu);
    outBucket = h0 & capacityMask;
    outTag = h1 | 1u; // non-zero tag (0 = empty slot)
}

public uint sharcQuerySlotDirect(ConstPtr<uint> keys, int3 vCoord, uint nBin, uint lod, uint mask) {
    uint bucket, tag;
    sharcHashKey(vCoord, nBin, lod, mask, bucket, tag);
    for (uint p = 0u; p < SHARC_PROBE_STEPS; ++p) {
        uint slot = (bucket + p) & mask;
        uint k = keys[slot];
        if (k == tag) return slot;
        if (k == 0u) return SHARC_INVALID_SLOT;
    }
    return SHARC_INVALID_SLOT;
}

// Read-only slot lookup using a pre-loaded SharcConfig (zero atomics, zero extra config BDA load).
public uint sharcQuerySlotCfg(SharcConfig cfg, float3 hitPos, float3 n, float3 camOffset) {
    uint mask = cfg.params.x;
    if (mask == 0u || cfg.hashKeysAddr == 0) return SHARC_INVALID_SLOT;

    uint lod = sharcComputeLod(length(hitPos - camOffset));
    uint nBin = sharcNormalBin(n);
    int3 vCoord = sharcVoxelCoord(hitPos, n, cfg.worldOrigin.xyz, lod);
    return sharcQuerySlotDirect(ConstPtr<uint>(cfg.hashKeysAddr), vCoord, nBin, lod, mask);
}

// Read-only slot lookup (zero atomics). Returns SHARC_INVALID_SLOT when not present.
public uint sharcQuerySlot(uint64_t configAddr, float3 hitPos, float3 n, float3 camOffset) {
    if (configAddr == 0) return SHARC_INVALID_SLOT;
    return sharcQuerySlotCfg(ConstPtr<SharcConfig>(configAddr)[0], hitPos, n, camOffset);
}

// Read warm irradiance using a pre-loaded SharcConfig (no re-hash, zero atomics).
public bool sharcReadIrradCfg(SharcConfig cfg, uint slot,
                              out float3 outIrradiance, out uint outSampleCount) {
    outIrradiance = float3(0.0, 0.0, 0.0);
    outSampleCount = 0u;
    if (slot == SHARC_INVALID_SLOT || cfg.params.x == 0u || cfg.resolvedAddr == 0) return false;

    uint4 res = ConstPtr<uint4>(cfg.resolvedAddr)[slot];
    uint count = res.w & 0xffffu;
    if (count >= cfg.params.z) {
        float3 rad = asfloat(res.xyz);
        if (all(isfinite(rad))) {
            outIrradiance = max(rad, float3(0.0, 0.0, 0.0));
            outSampleCount = count;
            return true;
        }
    }
    return false;
}

// Read warm irradiance directly from a previously located SHaRC slot (no re-hash, zero atomics).
public bool sharcReadIrrad(uint64_t configAddr, uint slot,
                           out float3 outIrradiance, out uint outSampleCount) {
    outIrradiance = float3(0.0, 0.0, 0.0);
    outSampleCount = 0u;
    if (configAddr == 0 || slot == SHARC_INVALID_SLOT) return false;
    return sharcReadIrradCfg(ConstPtr<SharcConfig>(configAddr)[0], slot, outIrradiance, outSampleCount);
}

// Read warm pure-indirect diffuse irradiance (bounce >= 1 only, zero bounce-0 direct light)
// from a previously located SHaRC slot. Used by Pass B1 Stage 3 checkerboard GI so bounce-0
// direct shadows stay crisp while alternating diffuse pixels reuse cached multi-bounce GI.
public bool sharcReadIndirectIrrad(uint64_t configAddr, uint slot,
                                   out float3 outIrradiance, out uint outSampleCount) {
    outIrradiance = float3(0.0, 0.0, 0.0);
    outSampleCount = 0u;
    if (configAddr == 0 || slot == SHARC_INVALID_SLOT) return false;

    SharcConfig cfg = ConstPtr<SharcConfig>(configAddr)[0];
    if (cfg.params.x == 0u || cfg.indResolvedAddr == 0) return false;

    uint4 res = ConstPtr<uint4>(cfg.indResolvedAddr)[slot];
    uint count = res.w & 0xffffu;
    if (count >= max(cfg.params.z, SHARC_MIN_INDIRECT_SAMPLES)) {
        float3 rad = asfloat(res.xyz);
        if (all(isfinite(rad))) {
            outIrradiance = max(rad, float3(0.0, 0.0, 0.0));
            outSampleCount = count;
            return true;
        }
    }
    return false;
}

// 4-tap tangent-plane bilinear pure-indirect SHaRC lookup (C0 continuous across voxel boundaries).
// Uses full float3 indResolvedBuf (single uint4 fetch per tap) so dim indoor/nighttime irradiance
// has 24-bit precision with zero quantization chroma shift, while empty/inside-wall cells get weight 0.
public bool sharcReadIndirectIrradBilinear(uint64_t configAddr, uint centerSlot,
                                           float3 hitPos, float3 n, float3 camOffset,
                                           out float3 outIrradiance) {
    outIrradiance = float3(0.0, 0.0, 0.0);
    if (configAddr == 0 || centerSlot == SHARC_INVALID_SLOT) return false;

    SharcConfig cfg = ConstPtr<SharcConfig>(configAddr)[0];
    uint mask = cfg.params.x;
    if (mask == 0u || cfg.hashKeysAddr == 0 || cfg.indResolvedAddr == 0) {
        return false;
    }
    uint minCount = max(cfg.params.z, SHARC_MIN_INDIRECT_SAMPLES);
    ConstPtr<uint4> indResolved = ConstPtr<uint4>(cfg.indResolvedAddr);

    // Require the center voxel itself to be warm so cold/disoccluded surfaces fall back to full trace.
    uint4 cRes = indResolved[centerSlot];
    if ((cRes.w & 0xffffu) < minCount) return false;
    float3 cRad = asfloat(cRes.xyz);
    if (!all(isfinite(cRad))) return false;
    cRad = max(cRad, float3(0.0, 0.0, 0.0));

    uint lod = sharcComputeLod(length(hitPos - camOffset));
    uint nBin = sharcNormalBin(n);
    float vSize = 0.5 * exp2(float(lod));
    float3 shifted = hitPos + n * (0.01 * vSize);
    float3 relPos;
    int3 originOffset;
    if (lod == 0u) {
        relPos = shifted * 2.0;
        originOffset = cfg.worldOrigin.xyz << 1;
    } else {
        int shift = int(lod - 1u);
        int remMask = (1 << shift) - 1;
        int3 rem = cfg.worldOrigin.xyz & int3(remMask, remMask, remMask);
        relPos = (shifted + float3(rem)) / vSize;
        originOffset = cfg.worldOrigin.xyz >> shift;
    }
    float3 baseF = floor(relPos);
    int3 vCoord = int3(baseF) + originOffset;
    float3 f = relPos - baseF;

    // Two tangent axes perpendicular to the cardinal normal bin.
    int3 axisU, axisV;
    float fU, fV;
    if (nBin < 2u) {
        axisU = int3(0, 1, 0); fU = f.y;
        axisV = int3(0, 0, 1); fV = f.z;
    } else if (nBin < 4u) {
        axisU = int3(1, 0, 0); fU = f.x;
        axisV = int3(0, 0, 1); fV = f.z;
    } else {
        axisU = int3(1, 0, 0); fU = f.x;
        axisV = int3(0, 1, 0); fV = f.y;
    }

    int stepU = fU < 0.5 ? -1 : 1;
    int stepV = fV < 0.5 ? -1 : 1;
    float wU = abs(fU - 0.5);
    float wV = abs(fV - 0.5);

    float w00 = (1.0 - wU) * (1.0 - wV);
    float3 sumRad = cRad * w00;
    float sumW = w00;

    ConstPtr<uint> keys = ConstPtr<uint>(cfg.hashKeysAddr);
    int3 off10 = axisU * stepU;
    int3 off01 = axisV * stepV;
    float w10 = wU * (1.0 - wV);
    float w01 = (1.0 - wU) * wV;
    float w11 = wU * wV;

    uint s10 = sharcQuerySlotDirect(keys, vCoord + off10, nBin, lod, mask);
    if (s10 != SHARC_INVALID_SLOT) {
        uint4 res10 = indResolved[s10];
        if ((res10.w & 0xffffu) >= minCount) {
            float3 r = asfloat(res10.xyz);
            if (all(isfinite(r))) { sumRad += max(r, float3(0.0, 0.0, 0.0)) * w10; sumW += w10; }
        }
    }
    uint s01 = sharcQuerySlotDirect(keys, vCoord + off01, nBin, lod, mask);
    if (s01 != SHARC_INVALID_SLOT) {
        uint4 res01 = indResolved[s01];
        if ((res01.w & 0xffffu) >= minCount) {
            float3 r = asfloat(res01.xyz);
            if (all(isfinite(r))) { sumRad += max(r, float3(0.0, 0.0, 0.0)) * w01; sumW += w01; }
        }
    }
    uint s11 = sharcQuerySlotDirect(keys, vCoord + off10 + off01, nBin, lod, mask);
    if (s11 != SHARC_INVALID_SLOT) {
        uint4 res11 = indResolved[s11];
        if ((res11.w & 0xffffu) >= minCount) {
            float3 r = asfloat(res11.xyz);
            if (all(isfinite(r))) { sumRad += max(r, float3(0.0, 0.0, 0.0)) * w11; sumW += w11; }
        }
    }

    outIrradiance = sumRad / max(sumW, 1.0e-6);
    return true;
}

// Read-only cache lookup (zero atomics). Returns true when a warm entry (>= minQuerySamples) exists.
public bool sharcQuery(uint64_t configAddr, float3 hitPos, float3 n, float3 camOffset,
                       out float3 outIrradiance, out uint outSampleCount) {
    uint slot = sharcQuerySlot(configAddr, hitPos, n, camOffset);
    return sharcReadIrrad(configAddr, slot, outIrradiance, outSampleCount);
}

// Unbiased visibility-guided shadow Russian Roulette probabilities using a pre-loaded SharcConfig.
public void sharcShadowProbabilitiesCfg(SharcConfig cfg, uint slot, float minProb,
                                        out float outSunProb, out float outRisProb,
                                        out uint outSunConf, out uint outRisConf) {
    outSunProb = 1.0;
    outRisProb = 1.0;
    outSunConf = 0u;
    outRisConf = 0u;
    if (slot == SHARC_INVALID_SLOT || cfg.params.x == 0u || cfg.visResolvedAddr == 0) return;

    uint packed = ConstPtr<uint>(cfg.visResolvedAddr)[slot];
    float sunVis = float(packed & 0xffu) * (1.0 / 255.0);
    outSunConf = (packed >> 8u) & 0xffu;
    float risVis = float((packed >> 16u) & 0xffu) * (1.0 / 255.0);
    outRisConf = (packed >> 24u) & 0xffu;

    // Restrict visibility-RR strictly to near-fully-occluded voxels (< 1.5% visibility).
    // Preserves full indoor dark-room shadow culling while keeping partially-lit outdoor walls,
    // penumbrae, and streets at prob = 1.0 (preserving Veach MIS and preventing 1/p fireflies).
    if (outSunConf >= 32u && sunVis < 0.015) {
        outSunProb = clamp(sunVis * 66.66667, minProb, 1.0);
    }
    if (outRisConf >= 32u && risVis < 0.015) {
        outRisProb = clamp(risVis * 66.66667, minProb, 1.0);
    }
}

// Unbiased visibility-guided shadow Russian Roulette probabilities for a located SHaRC voxel.
public void sharcShadowProbabilities(uint64_t configAddr, uint slot, float minProb,
                                     out float outSunProb, out float outRisProb,
                                     out uint outSunConf, out uint outRisConf) {
    outSunProb = 1.0;
    outRisProb = 1.0;
    outSunConf = 0u;
    outRisConf = 0u;
    if (configAddr == 0 || slot == SHARC_INVALID_SLOT) return;
    sharcShadowProbabilitiesCfg(ConstPtr<SharcConfig>(configAddr)[0], slot, minProb,
            outSunProb, outRisProb, outSunConf, outRisConf);
}

public void sharcRecordSunVisAddr(uint64_t visAccumAddr, uint slot, bool unoccluded) {
    if (visAccumAddr == 0 || slot == SHARC_INVALID_SLOT) return;
    uint* vis = (uint*)visAccumAddr;
    uint base = slot * 4u;
    if (unoccluded) InterlockedAdd(vis[base + 0u], 1u);
    InterlockedAdd(vis[base + 1u], 1u);
}

public void sharcRecordRisVisAddr(uint64_t visAccumAddr, uint slot, bool unoccluded) {
    if (visAccumAddr == 0 || slot == SHARC_INVALID_SLOT) return;
    uint* vis = (uint*)visAccumAddr;
    uint base = slot * 4u;
    if (unoccluded) InterlockedAdd(vis[base + 2u], 1u);
    InterlockedAdd(vis[base + 3u], 1u);
}

public void sharcRecordSunVis(uint64_t configAddr, uint slot, bool unoccluded) {
    if (configAddr == 0 || slot == SHARC_INVALID_SLOT) return;
    sharcRecordSunVisAddr(ConstPtr<SharcConfig>(configAddr)[0].visAccumAddr, slot, unoccluded);
}

public void sharcRecordRisVis(uint64_t configAddr, uint slot, bool unoccluded) {
    if (configAddr == 0 || slot == SHARC_INVALID_SLOT) return;
    sharcRecordRisVisAddr(ConstPtr<SharcConfig>(configAddr)[0].visAccumAddr, slot, unoccluded);
}

// Find or claim a hash slot using a pre-loaded SharcConfig.
public uint sharcInsertSlotCfg(SharcConfig cfg, float3 hitPos, float3 n, float3 camOffset) {
    uint mask = cfg.params.x;
    if (mask == 0u || cfg.hashKeysAddr == 0 || cfg.accumAddr == 0) return SHARC_INVALID_SLOT;

    uint lod = sharcComputeLod(length(hitPos - camOffset));
    uint nBin = sharcNormalBin(n);
    int3 vCoord = sharcVoxelCoord(hitPos, n, cfg.worldOrigin.xyz, lod);
    uint bucket, tag;
    sharcHashKey(vCoord, nBin, lod, mask, bucket, tag);

    uint* keys = (uint*)cfg.hashKeysAddr;
    for (uint p = 0u; p < SHARC_PROBE_STEPS; ++p) {
        uint slot = (bucket + p) & mask;
        uint k = keys[slot];
        if (k == tag) return slot;
        if (k == 0u) {
            uint prev = 0u;
            InterlockedCompareExchange(keys[slot], 0u, tag, prev);
            if (prev == 0u || prev == tag) return slot;
        }
    }
    return SHARC_INVALID_SLOT;
}

// Find or claim a hash slot for a diffuse surface vertex to deposit irradiance into at the next bounce.
public uint sharcInsertSlot(uint64_t configAddr, float3 hitPos, float3 n, float3 camOffset) {
    if (configAddr == 0) return SHARC_INVALID_SLOT;
    return sharcInsertSlotCfg(ConstPtr<SharcConfig>(configAddr)[0], hitPos, n, camOffset);
}

void sharcAtomicAccum(uint64_t bufAddr, uint slot, float3 irradiance, inout uint seed) {
    if (bufAddr == 0 || !all(isfinite(irradiance))) return;

    float3 clamped = max(irradiance, float3(0.0, 0.0, 0.0));
    float lum = dot(clamped, float3(0.2126, 0.7152, 0.0722));
    if (lum > SHARC_MAX_SAMPLE_LUM) {
        clamped *= SHARC_MAX_SAMPLE_LUM / lum;
    }
    clamped = min(clamped, float3(SHARC_MAX_CHANNEL, SHARC_MAX_CHANNEL, SHARC_MAX_CHANNEL));
    float u = float(sharcMix32(seed) & 0x00ffffffu) * (1.0 / 16777216.0);
    seed += 0x9e3779b9u;
    uint3 q = uint3(floor(clamped * SHARC_RADIANCE_SCALE + u));

    uint* acc = (uint*)bufAddr;
    uint base = slot * 4u;
    if (q.x > 0u) InterlockedAdd(acc[base + 0u], q.x);
    if (q.y > 0u) InterlockedAdd(acc[base + 1u], q.y);
    if (q.z > 0u) InterlockedAdd(acc[base + 2u], q.z);
    InterlockedAdd(acc[base + 3u], 1u);
}

// Atomically deposit one albedo-free diffuse irradiance sample split into bounce-0 direct and
// bounce >= 1 indirect components. accumAddr stores total (direct + indirect) for multi-bounce
// propagation, while indAccumAddr stores pure indirect for Stage 3 checkerboard bounce-0 reuse.
// Uses unbiased stochastic rounding at 32768x fixed-point scale so sub-0.0005 dim indoor channels
// never truncate to zero or shift chroma, while per-channel clamping prevents uint32 overflow.
// Kept inlined (10 KB hot per-bounce deposit) to avoid ABI call/spill and L1 I-cache jumps in Pass B2.
public void sharcDepositSplit(uint64_t configAddr, uint slot,
                              float3 directIrrad, float3 indirectIrrad, inout uint seed) {
    if (configAddr == 0 || slot == SHARC_INVALID_SLOT) return;
    SharcConfig cfg = ConstPtr<SharcConfig>(configAddr)[0];
    sharcAtomicAccum(cfg.accumAddr, slot, directIrrad + indirectIrrad, seed);
    if (cfg.indAccumAddr != 0) {
        sharcAtomicAccum(cfg.indAccumAddr, slot, indirectIrrad, seed);
    }
}

public void sharcDeposit(uint64_t configAddr, uint slot, float3 irradiance, inout uint seed) {
    sharcDepositSplit(configAddr, slot, irradiance, float3(0.0, 0.0, 0.0), seed);
}
