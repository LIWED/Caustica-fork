// Sparse-brick air exposure traversal. No scene trace, camera-global gate or temporal randomness.
module air_field;
import air_density;

public interface IAirFieldReader {
    uint load(uint index);
};

float airMaskedSpan(float3 ro, float3 rd, float start, float end, float exposure, AirFogMedium medium) {
    if (end <= start || exposure <= 0.0) return 0.0;
    medium.haze.x *= exposure;
    medium.layer.x *= exposure;
    medium.patchLayer.x *= exposure;
    return airMediumOpticalDepth(ro + rd * start, rd, end - start, medium);
}

float airCornerExposure(float3 p, uint corners) {
    p=saturate(p);
    float a=lerp(float(corners&15u),float((corners>>4u)&15u),p.x);
    float b=lerp(float((corners>>8u)&15u),float((corners>>12u)&15u),p.x);
    float c=lerp(float((corners>>16u)&15u),float((corners>>20u)&15u),p.x);
    float d=lerp(float((corners>>24u)&15u),float((corners>>28u)&15u),p.x);
    return lerp(lerp(a,b,p.z),lerp(c,d,p.z),p.y)/15.0;
}

// Point form of the same packed exposure field for bounded-cost scattering.
// Exterior points use the open-air convention of the exact traversal.
public float airExposureAt<T : IAirFieldReader>(T reader, float3 origin, int3 dims, float3 p) {
    float3 pos = p - origin;
    if (any(pos < 0.0) || any(pos >= float3(dims))) return 1.0;
    int3 cell = int3(pos);
    int3 macro = cell >> 3;
    int3 md = dims >> 3;
    uint header = reader.load(uint(macro.x + md.x * (macro.z + md.z * macro.y)));
    if ((header & 0x80000000u) == 0u) return float(header) / 15.0;
    int3 brick = cell >> 2;
    int3 bd = dims >> 2;
    header = reader.load(uint(md.x * md.y * md.z + brick.x + bd.x * (brick.z + bd.z * brick.y)));
    if ((header & 0x80000000u) == 0u) return float(header) / 15.0;
    int3 local = cell & 3;
    uint index = uint(local.x + 4 * local.z + 16 * local.y);
    return airCornerExposure(frac(pos), reader.load((header & 0x7fffffffu) + index));
}

float airMixedSpan(float3 ro, float3 rd, float start, float end, float3 cellOrigin, uint corners, AirFogMedium medium) {
    float halfLength = (end - start) * 0.5, mid = (start + end) * 0.5;
    float4 c0 = float4(float(corners & 15u), float((corners >> 4u) & 15u),
                       float((corners >> 8u) & 15u), float((corners >> 12u) & 15u)) * (1.0 / 15.0);
    float4 c1 = float4(float((corners >> 16u) & 15u), float((corners >> 20u) & 15u),
                       float((corners >> 24u) & 15u), float((corners >> 28u) & 15u)) * (1.0 / 15.0);
    float sum = 0.0;
    // Three fixed Gauss points only within a mixed one-block cell. Smooth, world-anchored exposure
    // is integrated with density; uniform bricks retain the analytic path and need no point samples.
    [unroll] for (uint i = 0u; i < 3u; ++i) {
        float node = i == 0u ? -0.7745966692 : i == 1u ? 0.0 : 0.7745966692;
        float weight = i == 1u ? 0.8888888889 : 0.5555555556;
        float3 p = ro + rd * (mid + halfLength * node);
        float3 f = saturate(p - cellOrigin);
        float4 yBlend = lerp(c0, c1, f.y);
        float2 zBlend = lerp(yBlend.xy, yBlend.zw, f.z);
        sum += weight * lerp(zBlend.x, zBlend.y, f.x) * airMediumDensity(p, medium);
    }
    return halfLength * sum;
}

int3 airFieldCellAt(float3 ro, float3 rd, bool3 parallel, float3 origin, int3 dims, float t, float exit) {
    float probe = min(t + 0.0001, (t + exit) * 0.5);
    float3 p = select(parallel, ro, ro + rd * probe);
    float3 floorP = floor(p);
    int3 cell = int3(floorP - origin);
    cell -= select(p == floorP && (rd < float3(0.0)), int3(1), int3(0));
    return clamp(cell, int3(0), dims - 1);
}

void airFieldStoreBp(float value, inout uint nextBp, uint breakpointCount,
        float bp1, float bp2, float bp3,
        inout float bpOut0, inout float bpOut1, inout float bpOut2, inout float bpOut3,
        out float nextBpDist) {
    if (nextBp == 0u) bpOut0 = value;
    else if (nextBp == 1u) bpOut1 = value;
    else if (nextBp == 2u) bpOut2 = value;
    else bpOut3 = value;
    nextBp++;
    nextBpDist = nextBp >= breakpointCount ? 1.0e30 : (nextBp == 1u ? bp1 : (nextBp == 2u ? bp2 : bp3));
}

float airFieldOpticalDepthCore<T : IAirFieldReader>(T reader, float3 origin, int3 dims,
        float3 ro, float3 rd, float distance, AirFogMedium medium,
        uint breakpointCount, float4 breakpoints, out float4 breakpointDepths) {
    if (!(distance > 0.0)) {
        breakpointDepths = float4(0.0);
        return 0.0;
    }
    float enter = 0.0, exit = distance;
    bool3 parallel = abs(rd) * max(distance, 1.0) < float3(0.0001);
    float3 invRd = 1.0 / rd;
    bool insideBox = dims.x > 0 && dims.y > 0 && dims.z > 0;
    if (insideBox) {
        for (uint axis = 0u; axis < 3u; ++axis) {
            if (parallel[axis]) {
                float p = ro[axis], hi = origin[axis] + float(dims[axis]);
                if (abs(p - origin[axis]) < 0.0001) p = origin[axis];
                if (abs(p - hi) < 0.0001) p = hi;
                if (p < origin[axis] || p >= hi) {
                    insideBox = false;
                    break;
                }
            } else {
                float a = (origin[axis] - ro[axis]) * invRd[axis];
                float b = (origin[axis] + float(dims[axis]) - ro[axis]) * invRd[axis];
                enter = max(enter, min(a, b));
                exit = min(exit, max(a, b));
            }
        }
        if (exit <= enter) insideBox = false;
    }
    if (!insideBox) {
        enter = 0.0;
        exit = 0.0;
    }

    float bp0 = breakpoints.x, bp1 = breakpoints.y, bp2 = breakpoints.z, bp3 = breakpoints.w;
    float bpOut0 = 0.0, bpOut1 = 0.0, bpOut2 = 0.0, bpOut3 = 0.0;
    uint nextBp = 0u;
    float nextBpDist = breakpointCount > 0u ? bp0 : 1.0e30;
    float total = 0.0;
    float t = 0.0, spanStart = 0.0;
    float spanExposure = -1.0;

    int3 macroDims = dims >> 3;
    int macroCount = macroDims.x * macroDims.y * macroDims.z;
    int macroStrideY = macroDims.x * macroDims.z;
    int3 brickDims = dims >> 2;
    int brickStrideY = brickDims.x * brickDims.z;
    int3 stepDir = select(rd >= float3(0.0), int3(1), int3(-1));
    int3 stepNonNeg = select(rd > float3(0.0), int3(1), int3(0));
    float3 invRdSafe = select(parallel, float3(0.0), invRd);
    float3 tDelta1 = abs(invRdSafe);

    int3 cell = int3(0);
    bool hasCell = false;
    bool cellValid = false;
    int3 cachedMacro = int3(-1);
    uint cachedMacroHeader = 0u;
    int3 cachedBrick = int3(-1);
    uint cachedHeader = 0u;
    float3 tMax = float3(0.0);

    // One unified loop over [0..distance] (pre-box, 8^3 macro -> 4^3 micro -> 1^3 cells, and tail)
    // keeps exactly one airMaskedSpan and one airMixedSpan call site in raygen SPIR-V.
    for (uint iteration = 0u; iteration < 256u && (t < distance || nextBp < breakpointCount); ++iteration) {
        float exposure = 1.0;
        uint corners = 0u;
        bool mixed = false;
        bool inMixedBrick = false;
        float next = t;
        bool inBoxStep = insideBox && t >= enter && t < exit && iteration < 255u;
        if (!inBoxStep) {
            exposure = 1.0;
            next = (insideBox && t < enter && iteration < 255u) ? enter : distance;
        } else if (hasCell) {
            // Subsequent 1^3 steps stay inside the same mixed 4^3 brick, so macro/brick headers and tMax remain valid.
            inMixedBrick = true;
        } else {
            if (!cellValid) {
                cell = airFieldCellAt(ro, rd, parallel, origin, dims, t, exit);
                cellValid = true;
            }
            int3 macro = cell >> 3;
            if (any(macro != cachedMacro)) {
                cachedMacro = macro;
                cachedMacroHeader = reader.load(uint(macro.x + macro.z * macroDims.x + macro.y * macroStrideY));
            }
            bool macroUniform = (cachedMacroHeader & 0x80000000u) == 0u;
            uint uniformCode = cachedMacroHeader;
            int stepSize = 8;
            if (macroUniform) {
                cachedBrick = int3(-1);
            } else {
                int3 brick = cell >> 2;
                if (any(brick != cachedBrick)) {
                    cachedBrick = brick;
                    cachedHeader = reader.load(uint(macroCount + brick.x + brick.z * brickDims.x + brick.y * brickStrideY));
                }
                if ((cachedHeader & 0x80000000u) == 0u) {
                    uniformCode = cachedHeader;
                    stepSize = 4;
                } else {
                    inMixedBrick = true;
                    hasCell = true;
                    float3 bnd1 = origin + float3(cell + stepNonNeg);
                    float3 rawTMax = (bnd1 - ro) * invRdSafe;
                    tMax = select(parallel || (rawTMax <= float3(t + 0.00001)), float3(1.0e30), rawTMax);
                }
            }
            if (!inMixedBrick) {
                exposure = float(uniformCode) * (1.0 / 15.0);
                int3 bndCell = (cell & ~(stepSize - 1)) + stepNonNeg * stepSize;
                float3 c = (origin + float3(bndCell) - ro) * invRdSafe;
                float3 valid = select(parallel || (c <= float3(t + 0.00001)), float3(exit), c);
                next = min(exit, min(valid.x, min(valid.y, valid.z)));
                if (macroUniform) {
                    // Coalesce consecutive identical 8^3 uniform macro bricks before leaving to
                    // integrate or flush, avoiding airFieldCellAt and outer-loop overhead across open air.
                    int3 runMacro = macro;
                    while (next < exit && iteration < 254u && (nextBp >= breakpointCount || next < nextBpDist)) {
                        bool3 stepMask = valid <= float3(next + 0.00001);
                        if (!any(stepMask)) break;
                        int3 nextMacro = runMacro + select(stepMask, stepDir, int3(0));
                        if (any(nextMacro < int3(0)) || any(nextMacro >= macroDims)) break;
                        uint nextMacroHeader = reader.load(uint(nextMacro.x + nextMacro.z * macroDims.x + nextMacro.y * macroStrideY));
                        if (nextMacroHeader != uniformCode) break;
                        runMacro = nextMacro;
                        cachedMacro = runMacro;
                        int3 nextBnd = (runMacro << 3) + stepNonNeg * 8;
                        float3 nextC = (origin + float3(nextBnd) - ro) * invRdSafe;
                        valid = select(parallel || (nextC <= float3(next + 0.00001)), float3(exit), nextC);
                        next = min(exit, min(valid.x, min(valid.y, valid.z)));
                        ++iteration;
                    }
                }
                cellValid = false;
            }
        }
        if (inMixedBrick) {
            int3 local = cell & 3;
            uint index = uint(local.x + (local.z << 2) + (local.y << 4));
            corners = reader.load((cachedHeader & 0x7fffffffu) + index);
            uint first = corners & 15u;
            mixed = corners != first * 0x11111111u;
            exposure = float(first) * (1.0 / 15.0);
            next = min(exit, min(tMax.x, min(tMax.y, tMax.z)));
        }

        bool transitioning = mixed || exposure != spanExposure;
        bool flushOld = transitioning && spanExposure > 0.0 && t > spanStart;
        if (!mixed && transitioning && !flushOld) {
            spanStart = t;
            spanExposure = exposure;
            transitioning = false;
        }
        bool atBp = nextBp < breakpointCount && next >= nextBpDist;
        if (flushOld || (!mixed && (atBp || next >= distance))) {
            while (true) {
                float evalEnd = -1.0;
                bool storeBp = false;
                if (flushOld) {
                    evalEnd = t;
                    flushOld = false;
                } else if (!mixed) {
                    if (transitioning) {
                        spanStart = t;
                        spanExposure = exposure;
                        transitioning = false;
                    }
                    if (nextBp < breakpointCount && next >= nextBpDist) {
                        evalEnd = nextBpDist;
                        storeBp = true;
                    } else if (next >= distance) {
                        evalEnd = distance;
                    }
                } else {
                    break;
                }
                if (evalEnd < 0.0) break;
                float contrib = (spanExposure > 0.0 && evalEnd > spanStart)
                        ? airMaskedSpan(ro, rd, spanStart, evalEnd, spanExposure, medium) : 0.0;
                if (storeBp) {
                    airFieldStoreBp(min(total + contrib, 32.0), nextBp, breakpointCount, bp1, bp2, bp3,
                            bpOut0, bpOut1, bpOut2, bpOut3, nextBpDist);
                } else {
                    total += contrib;
                    spanStart = evalEnd;
                    if (evalEnd >= distance) break;
                }
            }
        }
        if (mixed) {
            spanStart = t;
            spanExposure = -1.0;
            while (true) {
                bool hitBp = nextBp < breakpointCount && next >= nextBpDist;
                float segEnd = hitBp ? nextBpDist : next;
                float segDelta = airMixedSpan(ro, rd, t, segEnd, origin + float3(cell), corners, medium);
                if (!hitBp) {
                    total += segDelta;
                    break;
                }
                airFieldStoreBp(min(total + segDelta, 32.0), nextBp, breakpointCount, bp1, bp2, bp3,
                        bpOut0, bpOut1, bpOut2, bpOut3, nextBpDist);
            }
        }

        t = next;
        if (inMixedBrick) {
            bool3 stepMask = tMax <= float3(next + 0.00001);
            cell += select(stepMask, stepDir, int3(0));
            tMax += select(stepMask, tDelta1, float3(0.0));
            if (t < exit && any((cell >> 2) != cachedBrick)) {
                hasCell = false;
                cellValid = all(cell >= int3(0)) && all(cell < dims);
            }
        }
    }

    breakpointDepths = float4(bpOut0, bpOut1, bpOut2, bpOut3);
    if (breakpointCount > 0u) {
        float lastBp = breakpointCount == 1u ? bp0 : (breakpointCount == 2u ? bp1 : (breakpointCount == 3u ? bp2 : bp3));
        float lastOut = breakpointCount == 1u ? bpOut0 : (breakpointCount == 2u ? bpOut1 : (breakpointCount == 3u ? bpOut2 : bpOut3));
        if (distance == lastBp) return lastOut;
    }
    return min(total, 32.0);
}

public float airFieldOpticalDepth<T : IAirFieldReader>(T reader, float3 origin, int3 dims,
        float3 ro, float3 rd, float distance, AirFogMedium medium) {
    float4 unused;
    return airFieldOpticalDepthCore(reader, origin, dims, ro, rd, distance, medium,
            0u, float4(0.0), unused);
}

public float airFieldOpticalDepthBreakpoints<T : IAirFieldReader>(T reader, float3 origin, int3 dims,
        float3 ro, float3 rd, float distance, AirFogMedium medium,
        float4 breakpoints, out float4 breakpointDepths, uint breakpointCount = 4u) {
    return airFieldOpticalDepthCore(reader, origin, dims, ro, rd, distance, medium,
            breakpointCount, breakpoints, breakpointDepths);
}
