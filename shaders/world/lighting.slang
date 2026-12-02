// Direct lighting: the emitter light grid, RIS reservoirs, and reservoir shading.
// INDIRECT PASS ONLY — the primary pass shades nothing. Depends on trace, math, and light_common.

// contribution weight, M the effective sample count. wSum/phat are streaming scratch (not persisted).

import world_common;
import world_core;
import math;
import light_common;
import trace;

public struct Reservoir {
    public float3 pos;  // light sample point (rebased world space)
    public float3 contribution; // unoccluded RGB of the selected candidate
    public float M;
    public float W;
    public float wSum;
    public float phat;
};

public Reservoir resEmpty() {
    Reservoir r;
    r.pos = float3(0.0, 0.0, 0.0);
    r.contribution = float3(0.0, 0.0, 0.0);
    r.M = 0.0;
    r.W = 0.0;
    r.wSum = 0.0;
    r.phat = 0.0;
    return r;
}

// Shared BRDF/SSS evaluation after geometric culling (dist2 >= 1e-6, cosDot > 0, valid hemisphere).
// cosLAreaTimesDist = dot(unitNormal, -toL) * area = 4 * dot(signedCrossUV, -toL), so cross-product
// normalization cancels analytically when evaluating local unnormalized Light quads.
float3 evalAcceptedSample(float3 toL, float dist2, float cosLAreaTimesDist, float3 le,
                          float3 n, float3 v, float3 rd, float3 diffAlb, float3 F0,
                          float rough, bool twoSided, float sss, out float phat) {
    phat = 0.0;
    float invDist = rsqrt(dist2);
    float3 wi = toL * invDist;
    float ndl = dot(n, wi);
    if (twoSided) {
        ndl = abs(ndl);
    }
    float3 contrib = float3(0.0, 0.0, 0.0);
    float gAreaScale = (cosLAreaTimesDist * invDist) / dist2;
    if (ndl > 0.0) {
        float G_area = ndl * gAreaScale;
        float3 brdf = diffAlb * INV_PI;
        // twoSided callers are particle billboards, which pass rough=1/F0=0 and want diffuse-only
        // shading: fresnelSchlick still returns up to full white at grazing angles even with F0=0 (that
        // IS the Fresnel effect), so skipping the term here — not just zeroing F0 — is what keeps
        // billboards from picking up a rim highlight they were never meant to have.
        if (!twoSided) {
            float3 h = normalize(wi + v);
            float ndh = max(0.0, dot(n, h));
            float ndv = max(1.0e-4, dot(n, v));
            float vdh = max(0.0, dot(v, h));
            float D = ggxD(ndh, rough);
            float Gs = ggxG1(ndv, rough) * ggxG1(ndl, rough);
            float3 Fs = fresnelSchlick(vdh, F0);
            brdf += (D * Gs) * Fs / (4.0 * ndv * ndl);
        }
        contrib = brdf * le * G_area;
    } else if (sss > 0.0) {
        float backNdl = -ndl;
        float G_area = backNdl * gAreaScale;
        float cosT = dot(wi, rd);
        contrib = diffAlb * sss * SSS_STRENGTH * hg(cosT, SSS_G) * le * G_area;
    }
    phat = luminance(contrib);
    return contrib;
}

// Unshadowed contribution of a fixed light sample point at surface (hitPos,n,v); out p-hat = its
// luminance (the resampling target). Evaluated from the UNBIASED hitPos — SURF_BIAS is applied only to
// the shadow-ray origin in shadeReservoir, on whichever side the survivor sample lands. Three receiver
// modes share one target function because they are mutually exclusive per candidate:
//   - front hemisphere (ndl>0): the same Lambert(+GGX) BRDF split the sun NEE uses;
//   - twoSided (particles): billboards have no back face, ndl=abs(ndl) folds both sides into the front;
//   - back hemisphere with sss>0 (LabPBR leaves/grass): HG transmission phase — cosT = dot(wi,rd) peaks
//     when the ray points from the light through the slab toward the camera (same as the sun SSS term).
public float3 evalSampleContrib(float3 sp, float3 lnrm, float3 le, float area, float3 hitPos, float3 n,
                         float3 v, float3 rd, float3 diffAlb, float3 F0, float rough,
                         bool twoSided, float sss, out float phat) {
    phat = 0.0;
    float3 toL = sp - hitPos;
    float dist2 = dot(toL, toL);
    if (dist2 < 1.0e-6) {
        return float3(0.0, 0.0, 0.0);
    }
    float cosDot = dot(lnrm, -toL);
    if (cosDot <= 0.0) {
        return float3(0.0, 0.0, 0.0); // receiver behind the emitter face
    }
    return evalAcceptedSample(toL, dist2, cosDot * area, le, n, v, rd, diffAlb, F0, rough,
            twoSided, sss, phat);
}

// Select one light from the emitted-power distribution in O(1).
public void selectGlobalLight(inout uint proposalSeed, out uint lightIndex) {
    lightIndex = selectGlobalLightIndex(pc.lightAliasAddr, worldPush.lightCount, rndf(proposalSeed));
}

public bool findLightGridCell(float3 p, out LightGridCell cell, out int3 cellCoord) {
    cell.packedSpan = 0u;
    cell.invWeightSum = 0.0;
    cellCoord = int3(0, 0, 0);
    if (pc.lightGridCellAddr == 0 || pc.lightGridSpanAddr == 0) return false;
    float4 gridOrigin = worldPush.lightGridOrigin;
    int3 gridDims = worldPush.lightGridDims.xyz;
    float invCellSize = 1.0 / gridOrigin.w;
    int3 coord = int3(floor((p - gridOrigin.xyz) * invCellSize));
    if (any(coord < int3(0)) || any(coord >= gridDims)) return false;
    uint linear = (uint(coord.z) * uint(gridDims.y) + uint(coord.y))
            * uint(gridDims.x) + uint(coord.x);
    uint2 rawCell = ConstPtr<uint2>(pc.lightGridCellAddr)[linear];
    cell.packedSpan = rawCell.x;
    cell.invWeightSum = asfloat(rawCell.y);
    cellCoord = coord;
    return (rawCell.x >> 24u) > 0u;
}

public void selectSectionLight(uint firstLight, uint lightCount, inout uint proposalSeed,
                        out uint lightIndex) {
    if (lightCount <= 1u) {
        lightIndex = firstLight;
        return;
    }
    float aliasSample = rndf(proposalSeed) * float(lightCount);
    uint column = min(uint(aliasSample), lightCount - 1u);
    uint2 alias = ConstPtr<uint2>(pc.lightLocalAliasAddr)[firstLight + column];
    bool self = aliasSample - float(column) < asfloat(alias.y);
    uint localIndex = self ? column : alias.x;
    lightIndex = firstLight + localIndex;
}

float mixProposalPdf(float globalPdf, float power, int3 lightSection, LightGridCell cell,
                     int3 cellCoord, float localProbability) {
    float localPdf = 0.0;
    if (localProbability > 0.0 && power > 0.0) {
        int3 delta = lightSection - cellCoord;
        if (all(abs(delta) <= int3(2, 2, 2))) {
            float3 deltaF = float3(delta);
            localPdf = power * cell.invWeightSum / max(1.0, dot(deltaF, deltaF));
        }
    }
    return localProbability * localPdf + (1.0 - localProbability) * globalPdf;
}

public float proposalPdfFromPower(float power, int3 lightSection, LightGridCell cell, int3 cellCoord,
                                  float localProbability) {
    float globalPdf = pc.lightAliasAddr != 0
            ? power * worldPush.lightRebase.w : 1.0 / float(worldPush.lightCount);
    return mixProposalPdf(globalPdf, power, lightSection, cell, cellCoord, localProbability);
}

public float proposalPdf(Light light, float3 le, LightGridCell cell, int3 cellCoord,
                  float localProbability) {
    float power = lightPower(le, lightArea(light));
    return proposalPdfFromPower(power, lightSectionCoord(light), cell, cellCoord, localProbability);
}

public void selectLightGridSpanLight(LightGridCell cell, inout uint proposalSeed,
                              out uint lightIndex) {
    uint spanOffset = cell.packedSpan & 0x00ffffffu;
    uint spanCount = cell.packedSpan >> 24u;
    ConstPtr<uint4> spans = ConstPtr<uint4>(pc.lightGridSpanAddr);
    float aliasSample = rndf(proposalSeed) * float(spanCount);
    uint column = min(uint(aliasSample), spanCount - 1u);
    uint4 span = spans[spanOffset + column];
    bool self = aliasSample - float(column) < asfloat(span.w);
    uint firstLight = self ? span.x : span.y;
    uint lightCount = self ? (span.z & 0xffffu) : (span.z >> 16u);
    selectSectionLight(firstLight, lightCount, proposalSeed, lightIndex);
}

// Sample the exact mixture q = alpha*qCell + (1-alpha)*qGlobal. qCell first selects a nearby section
// by emitted power and section distance, then its section-local power alias. Every light in
// the neighborhood is represented without a fixed cap; qGlobal gives distant lights full support.
// Alias spans make weighted local selection O(1). The mixture PDF is reconstructed after the single
// Light load: section power cancels with the section-local light PDF.
public void selectLightGridLight(LightGridCell cell, bool useLocal, inout uint proposalSeed,
                          out uint lightIndex) {
    if (useLocal) {
        selectLightGridSpanLight(cell, proposalSeed, lightIndex);
    } else {
        selectGlobalLight(proposalSeed, lightIndex);
    }
}

// Primary/interface hits keep full M candidates; secondary bounces step down while retaining both
// local neighborhood and global support so every bounce stays unbiased.
public uint risCandidateBudget(uint baseCandidates, int hitDepth) {
    if (hitDepth <= 0) return baseCandidates;
    if (hitDepth == 1) return min(baseCandidates, 4u);
    return min(baseCandidates, 2u);
}

// ---- RIS cost profile. Temporary probes pinned the candidate walk out of the shader to bound what
// memory-side RIS work could ever be worth. Against an
// 18.0ms frame at M=8, removing every dependent load (span -> alias -> record) and all lane divergence
// saved 5.9ms — a third of the frame. Split by vertex that was ~4.3ms at secondary vertices against
// ~1.1ms at the primary hit, and forcing coherent selection recovered at most 1.3ms of it. So the cost
// was chasing depth, not divergence, and it lived at secondary vertices. A presampled candidate pool
// would attack the same 5.9ms structurally, but see the note on
// proposalSeed in tracePath for why it should share the pool rather than the seed.

void updateReservoir(float3 sp, float3 contribution, float phat, float sourcePdf,
                     inout Reservoir r, inout uint seed) {
    float w = phat / max(sourcePdf, 1.0e-20);
    r.wSum += w;
    if (rndf(seed) * r.wSum < w) {
        r.pos = sp;
        r.contribution = contribution;
        r.phat = phat;
    }
}

void evalPresampledCandidate(uint4 pw0, uint4 pw1, uint4 pw3, uint poolIdx,
                             uint64_t globalPoolAddr,
                             float3 hitPos, float3 n, float3 v, float3 rd,
                             float3 diffAlb, float3 F0, float rough, bool twoSided, float sss,
                             LightGridCell gridCell, int3 gridCellCoord, float localProbability,
                             float s, float t, inout Reservoir r, inout uint seed) {
    float3 sp = asfloat(pw0.xyz) + s * unpackHalfAxisU(pw3.x, pw3.y)
                                 + t * unpackHalfAxisV(pw3.y, pw3.z);
    float3 toL = sp - hitPos;
    float dist2 = dot(toL, toL);
    float cosDot = dot(asfloat(pw1.xyz), -toL);
    float ndlRaw = dot(n, toL);
    float ndlSign = twoSided ? abs(ndlRaw) : ndlRaw;
    if (dist2 < 1.0e-6 || cosDot <= 0.0 || (ndlSign <= 0.0 && sss <= 0.0)) {
        return;
    }
    uint4 pw2 = ConstPtr<uint4>(globalPoolAddr)[(poolIdx << 2u) + 2u];
    float phat = 0.0;
    float3 contribution = evalAcceptedSample(toL, dist2, cosDot * asfloat(pw0.w), asfloat(pw2.xyz),
            n, v, rd, diffAlb, F0, rough, twoSided, sss, phat);
    if (phat <= 0.0) {
        return;
    }
    float sourcePdf = mixProposalPdf(asfloat(pw1.w), asfloat(pw2.w), unpackSectionCoord(pw3.w),
            gridCell, gridCellCoord, localProbability);
    updateReservoir(sp, contribution, phat, sourcePdf, r, seed);
}

void evalLocalLightCandidate(uint4 lw0, uint4 lw1,
                             float3 lightRebasePos, float invPowerSum, float uniformGlobalPdf, bool hasAlias,
                             float3 hitPos, float3 n, float3 v, float3 rd,
                             float3 diffAlb, float3 F0, float rough, bool twoSided, float sss,
                             LightGridCell gridCell, int3 gridCellCoord, float localProbability,
                             float s, float t, inout Reservoir r, inout uint seed) {
    float3 halfU = unpackHalfAxisU(lw1.x, lw1.y);
    float3 halfV = unpackHalfAxisV(lw1.y, lw1.z);
    float3 sp = asfloat(lw0.xyz) + lightRebasePos + s * halfU + t * halfV;
    float3 toL = sp - hitPos;
    float dist2 = dot(toL, toL);
    float3 crossUV = lightSignedCrossUV(halfU, halfV, lw1.w);
    float cosDot = dot(crossUV, -toL);
    float ndlRaw = dot(n, toL);
    float ndlSign = twoSided ? abs(ndlRaw) : ndlRaw;
    if (dist2 < 1.0e-6 || cosDot <= 0.0 || (ndlSign <= 0.0 && sss <= 0.0)) {
        return;
    }
    float3 le = lightRadianceBits(lw0.w);
    float phat = 0.0;
    float3 contribution = evalAcceptedSample(toL, dist2, 4.0 * cosDot, le,
            n, v, rd, diffAlb, F0, rough, twoSided, sss, phat);
    if (phat <= 0.0) {
        return;
    }
    float area = 4.0 * length(crossUV);
    float power = lightPower(le, area);
    float globalPdf = hasAlias ? power * invPowerSum : uniformGlobalPdf;
    float sourcePdf = mixProposalPdf(globalPdf, power, unpackSectionCoord(lw1.w),
            gridCell, gridCellCoord, localProbability);
    updateReservoir(sp, contribution, phat, sourcePdf, r, seed);
}

// Initial RIS over M power-weighted candidates -> one resampled sample, no shadow ray yet. The chosen
// sample's W = wSum / (M * p-hat); M counts every candidate, including zero-weight ones.
public Reservoir risInitialWithBudget(float3 hitPos, float3 n, float3 v, float3 rd, float3 diffAlb,
                                      float3 F0, float rough, bool twoSided, float sss,
                                      uint candidateCount, inout uint seed, inout uint proposalSeed) {
    Reservoir r = resEmpty();
    if (candidateCount == 0u) return r;
    float4 gridOrigin = worldPush.lightGridOrigin;
    float gridCellSize = gridOrigin.w;
    float3 lightRebasePos = worldPush.lightRebase.xyz;
    float invPowerSum = worldPush.lightRebase.w;
    bool hasAlias = pc.lightAliasAddr != 0;
    float uniformGlobalPdf = hasAlias ? 0.0 : (1.0 / float(max(worldPush.lightCount, 1u)));
    uint64_t globalPoolAddr = worldPush.lightGlobalPoolAddr;
    bool hasGlobalPool = globalPoolAddr != 0;

    // Issue the LightGridCell load before loading the first global candidate so both L2 fetches overlap.
    // Every non-empty RIS call evaluates at least one global candidate regardless of grid cell occupancy.
    uint2 rawCell = uint2(0u, 0u);
    int3 gridCellCoord = int3(0, 0, 0);
    if (pc.lightGridCellAddr != 0 && pc.lightGridSpanAddr != 0) {
        float3 gridLookup = hitPos + (float3(rndf(proposalSeed), rndf(proposalSeed), rndf(proposalSeed)) - 0.5)
                * gridCellSize;
        int3 gridDims = worldPush.lightGridDims.xyz;
        float invCellSize = 1.0 / gridCellSize;
        int3 coord = int3(floor((gridLookup - gridOrigin.xyz) * invCellSize));
        if (all(coord >= int3(0)) && all(coord < gridDims)) {
            uint linear = (uint(coord.z) * uint(gridDims.y) + uint(coord.y))
                    * uint(gridDims.x) + uint(coord.x);
            rawCell = ConstPtr<uint2>(pc.lightGridCellAddr)[linear];
            gridCellCoord = coord;
        }
    }

    uint g0Idx = 0u;
    uint4 g0w0 = uint4(0u), g0w1 = uint4(0u), g0w3 = uint4(0u);
    float g0s = 0.0, g0t = 0.0;
    if (hasGlobalPool) {
        g0s = rndf(seed) * 2.0 - 1.0;
        g0t = rndf(seed) * 2.0 - 1.0;
        g0Idx = pcg(proposalSeed) & GLOBAL_LIGHT_POOL_MASK;
        ConstPtr<uint4> pool4 = ConstPtr<uint4>(globalPoolAddr);
        uint base4 = g0Idx << 2u;
        g0w0 = pool4[base4];
        g0w1 = pool4[base4 + 1u];
        g0w3 = pool4[base4 + 3u];
    }

    LightGridCell gridCell;
    gridCell.packedSpan = rawCell.x;
    gridCell.invWeightSum = asfloat(rawCell.y);
    bool hasGridCell = (rawCell.x >> 24u) > 0u;
    r.M = float(candidateCount);
    uint globalCandidateCount = hasGridCell
            ? max(1u, (candidateCount + 2u) >> 2u) : candidateCount;
    uint localCandidateCount = candidateCount - globalCandidateCount;
    float localProbability = float(localCandidateCount) / float(candidateCount);

    // Overlap pairs of local candidates across Span -> LocalAlias -> Light so two independent L2 fetches
    // execute concurrently while keeping only a single evaluation body and zero local stack arrays.
    ConstPtr<uint4> spans = ConstPtr<uint4>(pc.lightGridSpanAddr);
    ConstPtr<uint2> localAliases = ConstPtr<uint2>(pc.lightLocalAliasAddr);
    ConstPtr<uint4> lights4 = ConstPtr<uint4>(pc.lightBufAddr);
    uint spanOffset = gridCell.packedSpan & 0x00ffffffu;
    uint spanCount = gridCell.packedSpan >> 24u;
    for (uint c = 0u; c < localCandidateCount; ) {
        bool hasPair = (c + 1u) < localCandidateCount;
        float spanU0 = rndf(proposalSeed) * float(spanCount);
        float spanU1 = hasPair ? rndf(proposalSeed) * float(spanCount) : 0.0;
        uint spanCol0 = min(uint(spanU0), spanCount - 1u);
        uint spanCol1 = hasPair ? min(uint(spanU1), spanCount - 1u) : 0u;
        uint4 sp0 = spans[spanOffset + spanCol0];
        uint4 sp1 = hasPair ? spans[spanOffset + spanCol1] : uint4(0u);

        bool selfSpan0 = spanU0 - float(spanCol0) < asfloat(sp0.w);
        uint first0 = selfSpan0 ? sp0.x : sp0.y;
        uint count0 = selfSpan0 ? (sp0.z & 0xffffu) : (sp0.z >> 16u);
        bool selfSpan1 = hasPair && (spanU1 - float(spanCol1) < asfloat(sp1.w));
        uint first1 = selfSpan1 ? sp1.x : sp1.y;
        uint count1 = selfSpan1 ? (sp1.z & 0xffffu) : (sp1.z >> 16u);

        float secU0 = count0 > 1u ? rndf(proposalSeed) * float(count0) : 0.0;
        float secU1 = (hasPair && count1 > 1u) ? rndf(proposalSeed) * float(count1) : 0.0;
        uint secCol0 = count0 > 1u ? min(uint(secU0), count0 - 1u) : 0u;
        uint secCol1 = (hasPair && count1 > 1u) ? min(uint(secU1), count1 - 1u) : 0u;
        uint2 al0 = count0 > 1u ? localAliases[first0 + secCol0] : uint2(0u, 0u);
        uint2 al1 = (hasPair && count1 > 1u) ? localAliases[first1 + secCol1] : uint2(0u, 0u);

        uint li0 = first0 + (count0 <= 1u ? 0u : ((secU0 - float(secCol0) < asfloat(al0.y)) ? secCol0 : al0.x));
        uint li1 = first1 + (count1 <= 1u ? 0u : ((secU1 - float(secCol1) < asfloat(al1.y)) ? secCol1 : al1.x));

        float s0 = rndf(seed) * 2.0 - 1.0;
        float t0 = rndf(seed) * 2.0 - 1.0;
        float s1 = hasPair ? (rndf(seed) * 2.0 - 1.0) : 0.0;
        float t1 = hasPair ? (rndf(seed) * 2.0 - 1.0) : 0.0;
        uint base0 = li0 << 1u;
        uint base1 = li1 << 1u;
        uint4 lw0_a = lights4[base0];
        uint4 lw1_a = lights4[base0 + 1u];
        uint4 lw0_b = hasPair ? lights4[base1] : uint4(0u);
        uint4 lw1_b = hasPair ? lights4[base1 + 1u] : uint4(0u);

        uint batchCount = hasPair ? 2u : 1u;
        for (uint k = 0u; k < batchCount; k++) {
            uint4 lw0 = k == 0u ? lw0_a : lw0_b;
            uint4 lw1 = k == 0u ? lw1_a : lw1_b;
            float s = k == 0u ? s0 : s1;
            float t = k == 0u ? t0 : t1;
            evalLocalLightCandidate(lw0, lw1, lightRebasePos, invPowerSum, uniformGlobalPdf, hasAlias,
                    hitPos, n, v, rd, diffAlb, F0, rough, twoSided, sss,
                    gridCell, gridCellCoord, localProbability, s, t, r, seed);
        }
        c += batchCount;
    }

    for (uint g = 0u; g < globalCandidateCount; g++) {
        if (hasGlobalPool) {
            uint poolIdx = g0Idx;
            uint4 pw0 = g0w0, pw1 = g0w1, pw3 = g0w3;
            float s = g0s, t = g0t;
            if (g > 0u) {
                s = rndf(seed) * 2.0 - 1.0;
                t = rndf(seed) * 2.0 - 1.0;
                poolIdx = pcg(proposalSeed) & GLOBAL_LIGHT_POOL_MASK;
                ConstPtr<uint4> pool4 = ConstPtr<uint4>(globalPoolAddr);
                uint base4 = poolIdx << 2u;
                pw0 = pool4[base4];
                pw1 = pool4[base4 + 1u];
                pw3 = pool4[base4 + 3u];
            }
            evalPresampledCandidate(pw0, pw1, pw3, poolIdx, globalPoolAddr,
                    hitPos, n, v, rd, diffAlb, F0, rough, twoSided, sss,
                    gridCell, gridCellCoord, localProbability, s, t, r, seed);
        } else {
            float s = rndf(seed) * 2.0 - 1.0;
            float t = rndf(seed) * 2.0 - 1.0;
            uint li;
            selectGlobalLight(proposalSeed, li);
            uint base4 = li << 1u;
            uint4 lw0 = lights4[base4];
            uint4 lw1 = lights4[base4 + 1u];
            evalLocalLightCandidate(lw0, lw1, lightRebasePos, invPowerSum, uniformGlobalPdf, hasAlias,
                    hitPos, n, v, rd, diffAlb, F0, rough, twoSided, sss,
                    gridCell, gridCellCoord, localProbability, s, t, r, seed);
        }
    }
    r.W = r.phat > 0.0 ? (r.wSum / (r.M * r.phat)) : 0.0;
    return r;
}

public Reservoir risInitial(float3 hitPos, float3 n, float3 v, float3 rd, float3 diffAlb, float3 F0,
                     float rough, bool twoSided, float sss, inout uint seed, inout uint proposalSeed) {
    return risInitialWithBudget(hitPos, n, v, rd, diffAlb, F0, rough, twoSided, sss,
            worldPush.risCandidates, seed, proposalSeed);
}

// Shade the selected candidate using its stored contribution and current visibility.
// The one ray serves whichever term fired for
// the survivor (front BRDF, twoSided billboard, or SSS backscatter) — the origin is biased toward the
// sample's side of the surface.
public float3 shadeReservoir(Reservoir s, float3 hitPos, float3 n) {
    // Collapse contribution * W before TraceRay so s.W does not stay live across visibility().
    float3 unshadowed = s.contribution * s.W;
    if (s.W <= 0.0 || s.phat <= 0.0 || max(unshadowed.r, max(unshadowed.g, unshadowed.b)) <= 0.0) {
        return float3(0.0, 0.0, 0.0);
    }
    // Pick the shadow-ray origin on the sample's side of the surface FIRST, then measure the ray from
    // that origin — measuring dist from hitPos while tracing from the biased origin shifts the ray tip
    // up to SURF_BIAS*ndl toward the emitter plane, beating the 0.001*dist stop-short margin for lights
    // closer than ~SURF_BIAS/0.001 blocks -> shadow ray hits the emitter's own face -> per-texel black.
    float side = dot(n, s.pos - hitPos) >= 0.0 ? 1.0 : -1.0;
    float3 origin = hitPos + side * n * SURF_BIAS;
    float3 toL = s.pos - origin;
    float dist = length(toL);
    // Stop just short of the sample point so the ray doesn't self-occlude on the emitter's own face.
    VisibilityResult shadow = visibility(origin, toL / dist, dist * 0.999);
    return unshadowed * shadow.transmittance;
}
