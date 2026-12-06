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
    float gAreaScale = (cosLAreaTimesDist * invDist) * (invDist * invDist);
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
    lightIndex = selectSectionLightIndex(pc.lightLocalAliasAddr, firstLight, lightCount,
            rndf(proposalSeed));
}

float mixProposalPdf(float globalPdf, float power, int3 lightSection, LightGridCell cell,
                     int3 cellCoord, float localProbability) {
    float localPdf = 0.0;
    if ((localProbability > 0.0) & (power > 0.0)) {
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
    if ((cell.packedSpan & LIGHT_CELL_POOLED_BIT) != 0u) {
        uint cellValue = cell.packedSpan & LIGHT_CELL_VALUE_MASK;
        if ((cell.packedSpan & LIGHT_CELL_SINGLE_BIT) != 0u) {
            lightIndex = cellValue;
            return;
        }
        uint64_t cellPoolAddr = worldPush.lightCellPoolAddr;
        if (cellPoolAddr != 0) {
            lightIndex = ConstPtr<uint>(cellPoolAddr)[(cellValue << CELL_LIGHT_POOL_SHIFT)
                    + (pcg(proposalSeed) & CELL_LIGHT_POOL_MASK)];
            return;
        }
    }
    uint lightCount;
    uint firstLight = selectGridSpanSection(pc.lightGridSpanAddr, cell.packedSpan,
            rndf(proposalSeed), lightCount);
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

// Initial RIS over M power-weighted candidates -> one resampled sample, no shadow ray yet. The chosen
// sample's W = wSum / (M * p-hat); M counts every candidate, including zero-weight ones.
public Reservoir risInitialWithBudget(float3 hitPos, float3 n, float3 v, float3 rd, float3 diffAlb,
                                      float3 F0, float rough, bool twoSided, float sss,
                                      uint candidateCount, inout uint seed, inout uint proposalSeed) {
    Reservoir r = resEmpty();
    if (candidateCount == 0u) return r;
    float gridCellSize = worldPush.lightGridOrigin.w;
    float3 lightRebasePos = worldPush.lightRebase.xyz;
    float invPowerSum = worldPush.lightRebase.w;
    bool hasAlias = pc.lightAliasAddr != 0;
    float uniformGlobalPdf = hasAlias ? 0.0 : (1.0 / float(max(worldPush.lightCount, 1u)));
    uint64_t globalPoolAddr = worldPush.lightGlobalPoolAddr;
    LightGridCell gridCell;
    int3 gridCellCoord;
    float3 gridLookup = hitPos;
    if (pc.lightGridCellAddr != 0) {
        // Stochastically blend across hard section boundaries. Every cell proposal retains full global
        // support, so conditioning on this independently jittered lookup remains unbiased.
        gridLookup += (float3(rndf(proposalSeed), rndf(proposalSeed), rndf(proposalSeed)) - 0.5)
                * gridCellSize;
    }
    bool hasGridCell = findLightGridCell(gridLookup, gridCell, gridCellCoord);
    r.M = float(candidateCount);
    // Partition the candidate loop cleanly: [0, localCandidateCount) sample the local grid cell and
    // [localCandidateCount, candidateCount) sample the global support (all global when !hasGridCell).
    uint globalCandidateCount = hasGridCell
            ? max(1u, (candidateCount + 2u) >> 2u) : candidateCount;
    uint localCandidateCount = candidateCount - globalCandidateCount;
    float localProbability = float(localCandidateCount) / float(candidateCount);
    bool hasGlobalPool = globalPoolAddr != 0;
    uint cellFastMode = 0u; // 0 = fallback/alias, 1 = direct single-light, 2 = pooled uint4
    uint cellRef = gridCell.packedSpan & LIGHT_CELL_VALUE_MASK;
    if (hasGridCell && (gridCell.packedSpan & LIGHT_CELL_POOLED_BIT) != 0u) {
        if ((gridCell.packedSpan & LIGHT_CELL_SINGLE_BIT) != 0u) {
            cellFastMode = 1u;
        } else if (worldPush.lightCellPoolAddr != 0) {
            cellFastMode = 2u;
            cellRef <<= (CELL_LIGHT_POOL_SHIFT - 2u);
        }
    }
    uint4 localBatch = uint4(0u);

    for (uint c = 0u; c < candidateCount; c++) {
        bool useLocal = c < localCandidateCount;
        bool useGlobalPool = (!useLocal) & hasGlobalPool;

        float s = rndf(seed) * 2.0 - 1.0;
        float t = rndf(seed) * 2.0 - 1.0;
        float3 sp;
        float3 contribution = float3(0.0, 0.0, 0.0);
        float phat = 0.0;
        float sourcePdf = 0.0;

        if (useGlobalPool) {
            uint poolIdx = pcg(proposalSeed) & GLOBAL_LIGHT_POOL_MASK;
            ConstPtr<uint4> pool4 = ConstPtr<uint4>(globalPoolAddr);
            uint base4 = poolIdx << 2u;
            uint4 pw0 = pool4[base4];
            uint4 pw1 = pool4[base4 + 1u];
            float3 center = asfloat(pw0.xyz);
            float3 emitNrm = asfloat(pw1.xyz);
            uint4 pw3 = pool4[base4 + 3u];
            float3 axisU, axisV;
            unpackLightAxes(pw3.x, pw3.y, pw3.z, axisU, axisV);
            sp = center + s * axisU + t * axisV;
            float3 toL = sp - hitPos;
            float dist2 = dot(toL, toL);
            float cosDot = dot(emitNrm, -toL);
            float ndlRaw = dot(n, toL);
            float ndlSign = twoSided ? abs(ndlRaw) : ndlRaw;
            if ((dist2 < 1.0e-6) | (cosDot <= 0.0) | ((ndlSign <= 0.0) & (sss <= 0.0))) {
                continue;
            }
            uint4 pw2 = pool4[base4 + 2u];
            contribution = evalAcceptedSample(toL, dist2, cosDot * asfloat(pw0.w), asfloat(pw2.xyz),
                    n, v, rd, diffAlb, F0, rough, twoSided, sss, phat);
            if (phat <= 0.0) {
                continue;
            }
            sourcePdf = localProbability > 0.0
                    ? mixProposalPdf(asfloat(pw1.w), asfloat(pw2.w), unpackSectionCoord(pw3.w),
                            gridCell, gridCellCoord, localProbability)
                    : asfloat(pw1.w);
        } else {
            uint li;
            uint activeCellMode = useLocal ? cellFastMode : 0u;
            if (activeCellMode != 0u) {
                if (activeCellMode == 1u) {
                    li = cellRef;
                } else {
                    if ((c & 3u) == 0u) {
                        uint quadIdx = pcg(proposalSeed) & CELL_LIGHT_POOL_QUAD_MASK;
                        localBatch = ConstPtr<uint4>(worldPush.lightCellPoolAddr)[cellRef + quadIdx];
                    }
                    li = localBatch.x;
                    localBatch = uint4(localBatch.yzw, 0u);
                }
            } else {
                selectLightGridLight(gridCell, useLocal, proposalSeed, li);
            }
            ConstPtr<uint4> lights4 = ConstPtr<uint4>(pc.lightBufAddr);
            uint base4 = li << 1u;
            uint4 lw0 = lights4[base4];
            uint4 lw1 = lights4[base4 + 1u];
            float3 halfU, halfV;
            unpackLightAxes(lw1.x, lw1.y, lw1.z, halfU, halfV);
            float3 crossUV = lightSignedCrossUV(halfU, halfV, lw1.w);
            sp = asfloat(lw0.xyz) + lightRebasePos + s * halfU + t * halfV;
            float3 toL = sp - hitPos;
            float dist2 = dot(toL, toL);
            float cosDot = dot(crossUV, -toL);
            float ndlRaw = dot(n, toL);
            float ndlSign = twoSided ? abs(ndlRaw) : ndlRaw;
            if ((dist2 < 1.0e-6) | (cosDot <= 0.0) | ((ndlSign <= 0.0) & (sss <= 0.0))) {
                continue;
            }
            float3 le = lightRadianceBits(lw0.w);
            contribution = evalAcceptedSample(toL, dist2, 4.0 * cosDot, le,
                    n, v, rd, diffAlb, F0, rough, twoSided, sss, phat);
            if (phat <= 0.0) {
                continue;
            }
            float area = 4.0 * length(crossUV);
            float power = lightPower(le, area);
            float globalPdf = hasAlias ? power * invPowerSum : uniformGlobalPdf;
            sourcePdf = mixProposalPdf(globalPdf, power, unpackSectionCoord(lw1.w),
                    gridCell, gridCellCoord, localProbability);
        }

        float w = phat / max(sourcePdf, 1.0e-20);
        r.wSum += w;
        if (rndf(seed) * r.wSum < w) { // weighted reservoir update
            r.pos = sp;
            r.contribution = contribution;
            r.phat = phat;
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
