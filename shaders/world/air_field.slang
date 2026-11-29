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

float airMixedSpan(float3 ro,float3 rd,float start,float end,float3 cellOrigin,uint corners,AirFogMedium medium) {
    float halfLength=(end-start)*0.5, mid=(start+end)*0.5;
    float sum=0.0;
    // Three fixed Gauss points only within a mixed one-block cell. Smooth, world-anchored exposure
    // is integrated with density; uniform bricks retain the analytic path and need no point samples.
    for(uint i=0u;i<3u;++i) {
        float node=i==0u?-0.7745966692:i==1u?0.0:0.7745966692;
        float weight=i==1u?0.8888888889:0.5555555556;
        float3 p=ro+rd*(mid+halfLength*node);
        sum+=weight*airCornerExposure(p-cellOrigin,corners)*airMediumDensity(p,medium);
    }
    return halfLength*sum;
}

float airFieldOpticalDepthCore<T : IAirFieldReader>(T reader, float3 origin, int3 dims,
        float3 ro, float3 rd, float distance, AirFogMedium medium,
        uint breakpointCount, float4 breakpoints, out float4 breakpointDepths) {
    breakpointDepths = float4(0.0);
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

    uint nextBp = 0u;
    while (nextBp < breakpointCount && breakpoints[nextBp] <= enter) {
        breakpointDepths[nextBp] = min(airMaskedSpan(ro, rd, 0.0, breakpoints[nextBp], 1.0, medium), 32.0);
        nextBp++;
    }

    float total = airMaskedSpan(ro, rd, 0.0, enter, 1.0, medium);
    float t = enter, spanStart = enter;
    float spanExposure = -1.0;
    int3 brickDims = dims >> 3;
    int brickStrideY = brickDims.x * brickDims.z;
    int3 cachedBrick = int3(-1);
    uint cachedHeader = 0u;
    // A ray crosses at most sizeX+sizeY+sizeZ=176 one-block cells in the production field.
    for (uint iteration = 0u; iteration < 256u && t < exit; ++iteration) {
        float probe = min(t + 0.0001, (t + exit) * 0.5);
        float3 p=ro+rd*probe;
        for(uint axis=0u;axis<3u;++axis) if(parallel[axis]) p[axis]=ro[axis];
        float3 floorP=floor(p);
        int3 cell=int3(floorP)-int3(origin);
        for(uint axis=0u;axis<3u;++axis) if(p[axis]==floorP[axis]&&rd[axis]<0.0) cell[axis]--;
        cell=clamp(cell,int3(0),dims-1);
        int3 brick = cell >> 3;
        if (any(brick != cachedBrick)) {
            cachedBrick = brick;
            cachedHeader = reader.load(uint(brick.x + brick.z * brickDims.x + brick.y * brickStrideY));
        }
        uint header = cachedHeader;
        float exposure;
        uint corners=0u;
        bool mixed=false;
        int size;
        if ((header & 0x80000000u) == 0u) {
            exposure = float(header)/15.0;
            size = 8;
        } else {
            int3 local = cell & 7;
            uint index = uint(local.x + local.z * 8 + local.y * 64);
            corners = reader.load((header & 0x7fffffffu) + index);
            uint first=corners&15u;
            mixed=corners!=first*0x11111111u;
            exposure=float(first)/15.0;
            size = 1;
        }
        if (mixed || exposure != spanExposure) {
            if (spanExposure >= 0.0) total += airMaskedSpan(ro, rd, spanStart, t, spanExposure, medium);
            spanStart = t;
            spanExposure = mixed?-1.0:exposure;
        }
        float next = exit;
        int3 lo = size == 8 ? (cell >> 3) << 3 : cell;
        [unroll] for (uint axis = 0u; axis < 3u; ++axis) if (!parallel[axis]) {
            float boundary = origin[axis] + float(lo[axis] + (rd[axis] > 0.0 ? size : 0));
            float crossing = (boundary - ro[axis]) * invRd[axis];
            if (crossing > t + 0.00001) next = min(next, crossing);
        }
        // Emit monotonic breakpoints along the ray without splitting the main span accumulators.
        while (nextBp < breakpointCount && breakpoints[nextBp] <= next) {
            float bp = breakpoints[nextBp];
            float bpDelta = mixed
                    ? airMixedSpan(ro, rd, t, bp, origin + float3(cell), corners, medium)
                    : airMaskedSpan(ro, rd, spanStart, bp, spanExposure, medium);
            breakpointDepths[nextBp] = min(total + bpDelta, 32.0);
            nextBp++;
        }
        if(mixed) total+=airMixedSpan(ro,rd,t,next,origin+float3(cell),corners,medium);
        t = next;
    }
    if (spanExposure >= 0.0) total += airMaskedSpan(ro, rd, spanStart, t, spanExposure, medium);
    while (nextBp < breakpointCount) {
        float bp = breakpoints[nextBp];
        breakpointDepths[nextBp] = min(total + airMaskedSpan(ro, rd, t, bp, 1.0, medium), 32.0);
        nextBp++;
    }
    if (breakpointCount > 0u && distance == breakpoints[breakpointCount - 1u]) {
        return breakpointDepths[breakpointCount - 1u];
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
