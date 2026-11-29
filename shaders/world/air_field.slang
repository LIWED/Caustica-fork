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
    int3 cell = int3(floorP) - int3(origin);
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
    float enter = 0.0, exit = distance;
    bool3 parallel = abs(rd) * max(distance, 1.0) < float3(0.0001);
    float3 invRd = 1.0 / rd;
    bool insideBox = true;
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
    // Rays outside the field box share the post-loop unmasked tail to avoid duplicate medium inlining.
    if (!insideBox || exit <= enter) {
        enter = 0.0;
        exit = 0.0;
    }

    float bp0 = breakpoints.x, bp1 = breakpoints.y, bp2 = breakpoints.z, bp3 = breakpoints.w;
    float bpOut0 = 0.0, bpOut1 = 0.0, bpOut2 = 0.0, bpOut3 = 0.0;
    uint nextBp = 0u;
    float nextBpDist = breakpointCount > 0u ? bp0 : 1.0e30;
    while (nextBp < breakpointCount && enter >= nextBpDist) {
        float d = min(airMaskedSpan(ro, rd, 0.0, nextBpDist, 1.0, medium), 32.0);
        airFieldStoreBp(d, nextBp, breakpointCount, bp1, bp2, bp3, bpOut0, bpOut1, bpOut2, bpOut3, nextBpDist);
    }

    float total = enter > 0.0 ? airMaskedSpan(ro, rd, 0.0, enter, 1.0, medium) : 0.0;
    float t = enter, spanStart = enter;
    float spanExposure = -1.0;
    int3 brickDims = dims >> 3;
    int brickStrideY = brickDims.x * brickDims.z;
    int3 stepDir = select(rd >= float3(0.0), int3(1), int3(-1));
    int3 offset1 = select(rd > float3(0.0), int3(1), int3(0));
    int3 offset8 = select(rd > float3(0.0), int3(8), int3(0));
    float3 invRdSafe = select(parallel, float3(0.0), invRd);
    float3 tDelta1 = abs(invRdSafe);
    int3 cell = enter < exit ? airFieldCellAt(ro, rd, parallel, origin, dims, enter, exit) : int3(0);
    int3 cachedBrick = int3(-1);
    uint cachedHeader = 0u;
    float3 tMax = float3(0.0);
    // A ray crosses at most sizeX+sizeY+sizeZ=176 one-block cells in the production field.
    for (uint iteration = 0u; iteration < 256u && t < exit; ++iteration) {
        int3 brick = cell >> 3;
        bool enteredNewBrick = any(brick != cachedBrick);
        if (enteredNewBrick) {
            cachedBrick = brick;
            cachedHeader = reader.load(uint(brick.x + brick.z * brickDims.x + brick.y * brickStrideY));
        }
        uint header = cachedHeader;
        bool uniformBrick = (header & 0x80000000u) == 0u;
        float exposure;
        uint corners = 0u;
        bool mixed = false;
        float next;
        if (uniformBrick) {
            exposure = float(header) * (1.0 / 15.0);
            float3 bnd8 = origin + float3((cell & ~7) + offset8);
            float3 c8 = (bnd8 - ro) * invRdSafe;
            float3 valid8 = select(parallel || (c8 <= float3(t + 0.00001)), float3(exit), c8);
            next = min(exit, min(valid8.x, min(valid8.y, valid8.z)));
        } else {
            if (enteredNewBrick) {
                float3 bnd1 = origin + float3(cell + offset1);
                float3 rawTMax = (bnd1 - ro) * invRdSafe;
                tMax = select(parallel || (rawTMax <= float3(t + 0.00001)), float3(1.0e30), rawTMax);
            }
            int3 local = cell & 7;
            uint index = uint(local.x + (local.z << 3) + (local.y << 6));
            corners = reader.load((header & 0x7fffffffu) + index);
            uint first = corners & 15u;
            mixed = corners != first * 0x11111111u;
            exposure = float(first) * (1.0 / 15.0);
            next = min(exit, min(tMax.x, min(tMax.y, tMax.z)));
        }
        if (mixed || exposure != spanExposure) {
            if (spanExposure > 0.0) total += airMaskedSpan(ro, rd, spanStart, t, spanExposure, medium);
            spanStart = t;
            spanExposure = mixed ? -1.0 : exposure;
        }
        // Scalar threshold avoids per-step dynamic float4 indexing; emit only when a breakpoint falls in (t, next].
        if (next >= nextBpDist) {
            while (nextBp < breakpointCount && next >= nextBpDist) {
                float bp = nextBpDist;
                float bpDelta = mixed
                        ? airMixedSpan(ro, rd, t, bp, origin + float3(cell), corners, medium)
                        : (spanExposure > 0.0 ? airMaskedSpan(ro, rd, spanStart, bp, spanExposure, medium) : 0.0);
                airFieldStoreBp(min(total + bpDelta, 32.0), nextBp, breakpointCount, bp1, bp2, bp3,
                        bpOut0, bpOut1, bpOut2, bpOut3, nextBpDist);
            }
        }
        if (mixed) total += airMixedSpan(ro, rd, t, next, origin + float3(cell), corners, medium);
        t = next;
        if (uniformBrick) {
            if (t < exit) {
                cell = airFieldCellAt(ro, rd, parallel, origin, dims, t, exit);
            }
        } else {
            bool3 stepMask = (!parallel) && (tMax <= float3(next + 0.00001));
            cell += select(stepMask, stepDir, int3(0));
            tMax += select(stepMask, tDelta1, float3(0.0));
            if (t < exit && any((cell >> 3) != cachedBrick)) {
                cell = airFieldCellAt(ro, rd, parallel, origin, dims, t, exit);
            }
        }
    }
    if (spanExposure > 0.0) total += airMaskedSpan(ro, rd, spanStart, t, spanExposure, medium);
    while (nextBp < breakpointCount) {
        float d = min(total + airMaskedSpan(ro, rd, t, nextBpDist, 1.0, medium), 32.0);
        airFieldStoreBp(d, nextBp, breakpointCount, bp1, bp2, bp3, bpOut0, bpOut1, bpOut2, bpOut3, nextBpDist);
    }
    breakpointDepths = float4(bpOut0, bpOut1, bpOut2, bpOut3);
    if (breakpointCount > 0u) {
        float lastBp = breakpointCount == 1u ? bp0 : (breakpointCount == 2u ? bp1 : (breakpointCount == 3u ? bp2 : bp3));
        float lastOut = breakpointCount == 1u ? bpOut0 : (breakpointCount == 2u ? bpOut1 : (breakpointCount == 3u ? bpOut2 : bpOut3));
        if (distance == lastBp) return lastOut;
    }
    // The conservative fallback also covers a numerical traversal guard, never silently erasing fog.
    total += airMaskedSpan(ro, rd, t, distance, 1.0, medium);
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
