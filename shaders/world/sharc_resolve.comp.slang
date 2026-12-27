// Per-frame SHaRC resolve pass: folds current-frame atomic irradiance accumulations into the
// temporally smoothed world-space cache with capped EMA history, clears accumBuf in-place, and
// evicts untouched stale voxels so the 512K hash table stays lean and responsive to dynamic lights.
import world_common;
import sharc;

struct SharcResolvePush {
    uint64_t configAddr;
    uint     capacity;
    uint     reserved;
};

[[vk::push_constant]] SharcResolvePush pc;

[shader("compute")]
[numthreads(256, 1, 1)]
void main(uint3 tid : SV_DispatchThreadID) {
    uint idx = tid.x;
    if (idx >= pc.capacity || pc.configAddr == 0) return;

    SharcConfig cfg = ConstPtr<SharcConfig>(pc.configAddr)[0];
    if (cfg.hashKeysAddr == 0 || cfg.accumAddr == 0 || cfg.resolvedAddr == 0) return;

    DevicePtr<uint>  keys = DevicePtr<uint>(cfg.hashKeysAddr);
    DevicePtr<uint4> accum = DevicePtr<uint4>(cfg.accumAddr);
    DevicePtr<uint4> resolved = DevicePtr<uint4>(cfg.resolvedAddr);
    bool hasVis = cfg.visAccumAddr != 0 && cfg.visResolvedAddr != 0;
    bool hasInd = cfg.indAccumAddr != 0 && cfg.indResolvedAddr != 0;

    uint key = keys[idx];
    // Slots are only ever accumulated into after keys[slot] is atomically claimed with a non-zero
    // tag (h1 | 1u), and evicted only when all accumulators are already zero. Skipping empty slots
    // before touching accum/visAccum/indAccum avoids ~85% of VRAM reads in the 512K table.
    if (key == 0u) return;

    uint4 acc = accum[idx];
    if (acc.w > 0u || acc.x > 0u || acc.y > 0u || acc.z > 0u) {
        accum[idx] = uint4(0u, 0u, 0u, 0u);
    }
    uint4 visAcc = uint4(0u, 0u, 0u, 0u);
    if (hasVis) {
        DevicePtr<uint4> vAccum = DevicePtr<uint4>(cfg.visAccumAddr);
        visAcc = vAccum[idx];
        if (visAcc.x != 0u || visAcc.y != 0u || visAcc.z != 0u || visAcc.w != 0u) {
            vAccum[idx] = uint4(0u, 0u, 0u, 0u);
        }
    }
    uint4 indAcc = uint4(0u, 0u, 0u, 0u);
    if (hasInd) {
        DevicePtr<uint4> iAccum = DevicePtr<uint4>(cfg.indAccumAddr);
        indAcc = iAccum[idx];
        if (indAcc.w > 0u || indAcc.x > 0u || indAcc.y > 0u || indAcc.z > 0u) {
            iAccum[idx] = uint4(0u, 0u, 0u, 0u);
        }
    }

    uint4 res = resolved[idx];
    uint oldCount = res.w & 0xffffu;
    uint lastFrame = res.w >> 16u;
    uint curFrame = uint(cfg.worldOrigin.w) & 0xffffu;
    uint age = (curFrame - lastFrame) & 0xffffu;
    bool touched = (acc.w > 0u) || (visAcc.y > 0u) || (visAcc.w > 0u);

    if (acc.w > 0u) {
        float3 frameMean = float3(acc.xyz) / (float(acc.w) * SHARC_RADIANCE_SCALE);
        float3 oldRad = oldCount > 0u ? asfloat(res.xyz) : float3(0.0, 0.0, 0.0);
        if (!all(isfinite(oldRad))) oldRad = float3(0.0, 0.0, 0.0);

        uint maxAccum = max(cfg.params.y, 1u);
        // Gentle per-frame age decay lets low-traffic voxels accumulate ~250-500 smooth samples
        // (eliminating adjacent-voxel color blotches) while still forgetting stale light within ~2-3s.
        float ageDecay = age > 0u ? pow(0.985, float(min(age, 64u))) : 1.0;
        float prevW = float(min(oldCount, maxAccum)) * ageDecay;
        float maxFrameW = max(float(maxAccum) * 0.125, 1.0);
        float curW = prevW >= maxFrameW ? min(float(acc.w), maxFrameW) : float(acc.w);
        float totalW = prevW + curW;
        float3 smoothed = (oldRad * prevW + frameMean * curW) / max(totalW, 1.0);
        uint storedCount = min(uint(min(totalW, 65535.0)), maxAccum);
        resolved[idx] = uint4(asuint(smoothed), storedCount | (curFrame << 16u));

        if (hasInd && indAcc.w > 0u) {
            DevicePtr<uint4> iResolved = DevicePtr<uint4>(cfg.indResolvedAddr);
            uint4 iRes = iResolved[idx];
            uint iOldCount = iRes.w & 0xffffu;
            float3 indFrameMean = float3(indAcc.xyz) / (float(indAcc.w) * SHARC_RADIANCE_SCALE);
            float3 oldInd = iOldCount > 0u ? asfloat(iRes.xyz) : float3(0.0, 0.0, 0.0);
            if (!all(isfinite(oldInd))) oldInd = float3(0.0, 0.0, 0.0);
            float iPrevW = float(min(iOldCount, maxAccum)) * ageDecay;
            float indCurW = iPrevW >= maxFrameW ? min(float(indAcc.w), maxFrameW) : float(indAcc.w);
            float iTotalW = iPrevW + indCurW;
            float3 smoothedInd = (oldInd * iPrevW + indFrameMean * indCurW) / max(iTotalW, 1.0);
            uint iStoredCount = min(uint(min(iTotalW, 65535.0)), maxAccum);
            iResolved[idx] = uint4(asuint(smoothedInd), iStoredCount | (curFrame << 16u));
        }
    } else if (!touched) {
        if (age > cfg.params.w) {
            resolved[idx] = uint4(0u, 0u, 0u, 0u);
            if (hasVis) {
                DevicePtr<uint>(cfg.visResolvedAddr)[idx] = 0u;
            }
            if (hasInd) {
                DevicePtr<uint4>(cfg.indResolvedAddr)[idx] = uint4(0u, 0u, 0u, 0u);
            }
            keys[idx] = 0u;
            return;
        }
    } else {
        // Vis-only touch refreshes lastFrame without changing irradiance or sample count.
        resolved[idx] = uint4(res.xyz, oldCount | (curFrame << 16u));
    }

    if (hasVis && (visAcc.y > 0u || visAcc.w > 0u)) {
        DevicePtr<uint> vResolved = DevicePtr<uint>(cfg.visResolvedAddr);
        uint packed = vResolved[idx];
        float sunVis = float(packed & 0xffu) * (1.0 / 255.0);
        uint sunConf = (packed >> 8u) & 0xffu;
        float risVis = float((packed >> 16u) & 0xffu) * (1.0 / 255.0);
        uint risConf = (packed >> 24u) & 0xffu;

        if (visAcc.y > 0u) {
            float frameVis = clamp(float(visAcc.x) / float(visAcc.y), 0.0, 1.0);
            float prevW = float(min(sunConf, 128u));
            float curW = min(float(visAcc.y), 16.0);
            float ema = (sunVis * prevW + frameVis * curW) / max(prevW + curW, 1.0);
            // Fast attack on any unoccluded probe ray (snaps p -> 1.0 in 1 frame when a block breaks/door opens).
            sunVis = visAcc.x > 0u ? max(ema, frameVis) : ema;
            sunConf = min(sunConf + min(visAcc.y, 16u), 128u);
        }
        if (visAcc.w > 0u) {
            float frameVis = clamp(float(visAcc.z) / float(visAcc.w), 0.0, 1.0);
            float prevW = float(min(risConf, 128u));
            float curW = min(float(visAcc.w), 16.0);
            float ema = (risVis * prevW + frameVis * curW) / max(prevW + curW, 1.0);
            // Fast attack on any unoccluded RIS ray (snaps p -> 1.0 in 1 frame when a torch is placed).
            risVis = visAcc.z > 0u ? max(ema, frameVis) : ema;
            risConf = min(risConf + min(visAcc.w, 16u), 128u);
        }

        uint s8 = min(uint(round(sunVis * 255.0)), 255u);
        uint r8 = min(uint(round(risVis * 255.0)), 255u);
        vResolved[idx] = s8 | (sunConf << 8u) | (r8 << 16u) | (risConf << 24u);
    }
}
