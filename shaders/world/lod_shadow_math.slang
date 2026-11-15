module lod_shadow_math;

public interface ILodShadowReader {
    uint word(uint index);
    bool nearCovered(float3 hit, float3 outward);
};

static const float INSET = 0.02;
static const float STEP_EPSILON = 0.008;
static const float NO_EXIT = 1e20;
static const float MAX_DISTANCE = 256.0;
static const uint MAX_STEPS = 96u;

float2 slab(float ro, float rd, float lo, float hi) {
    if (abs(rd) < 1e-7) return (ro >= lo && ro < hi) ? float2(-NO_EXIT, NO_EXIT) : float2(NO_EXIT, -NO_EXIT);
    float a = (lo - ro) / rd, b = (hi - ro) / rd;
    return float2(min(a, b), max(a, b));
}

float exitAxis(float ro, float rd, float corner, float width) {
    if (abs(rd) < 1e-7) return NO_EXIT;
    return (corner + (rd > 0.0 ? width : 0.0) - ro) / rd;
}

float boxExit(float3 ro, float3 rd, float2 corner, float width) {
    return min(exitAxis(ro.x, rd.x, corner.x, width), exitAxis(ro.z, rd.z, corner.y, width));
}

float hitSpan<T:ILodShadowReader>(T reader, uint span, float3 origin, float3 ro, float3 rd,
        float2 corner, float voxelWidth, float minT, float maxT) {
    if (span == 0u) return -1.0;
    float top = float(span >> 4u);
    float depth = float((span & 15u) + 1u);
    float2 x = slab(ro.x, rd.x, corner.x + INSET, corner.x + voxelWidth - INSET);
    float2 y = slab(ro.y, rd.y, top - depth + INSET, top - INSET);
    float2 z = slab(ro.z, rd.z, corner.y + INSET, corner.y + voxelWidth - INSET);
    float hit = max(x.x, max(y.x, z.x));
    if (hit < INSET || hit < minT - STEP_EPSILON || hit >= maxT || hit >= min(x.y, min(y.y, z.y))) return -1.0;
    float3 outward = (x.x >= y.x && x.x >= z.x) ? float3(-sign(rd.x), 0, 0)
            : (y.x >= z.x) ? float3(0, -sign(rd.y), 0) : float3(0, 0, -sign(rd.z));
    return reader.nearCovered(origin + rd * hit, outward) ? -1.0 : hit;
}

// Walk world-aligned groups of eight source columns. Their maximum height allows an entire group
// to be skipped when the ascending shadow ray is already above it.
public float traceLodShadowColumns<T:ILodShadowReader>(T reader, float3 gridOrigin, float3 origin, float3 rd, float limit) {
    if (!(rd.y > 1e-5) || !all(isfinite(origin)) || !all(isfinite(rd))) return -1.0;
    float3 ro = origin - gridOrigin;
    uint width = reader.word(0u), depth = reader.word(1u);
    float2 x = slab(ro.x, rd.x, 0.0, float(width) * 64.0);
    float2 z = slab(ro.z, rd.z, 0.0, float(depth) * 64.0);
    float t = max(INSET, max(x.x, z.x));
    float end = min(min(limit, MAX_DISTANCE), min(x.y, z.y));
    end = min(end, (float(reader.word(2u)) - ro.y) / rd.y);
    for (uint step = 0; step < MAX_STEPS && t < end; step++) {
        float3 p = ro + rd * min(t + STEP_EPSILON, (t + end) * 0.5);
        int2 section = int2(floor(p.xz / 64.0));
        if (any(section < 0) || section.x >= int(width) || section.y >= int(depth)) break;
        float sectionExit = boxExit(ro, rd, float2(section) * 64.0, 64.0);
        uint page = reader.word(4u + uint(section.x) * depth + uint(section.y));
        if (page == 0u) {
            t = max(t + STEP_EPSILON, sectionExit);
            continue;
        }

        float2 tile = float2(reader.word(page), reader.word(page + 1u));
        float voxelWidth = float(1u << reader.word(page + 2u));
        uint tileWidth = reader.word(page + 3u);
        float2 local = (p.xz - tile) / voxelWidth;
        uint2 cell = uint2(clamp(floor(local), 0.0, float(tileWidth - 1u)));
        uint2 group = cell / 8u;
        uint groupWidth = tileWidth / 8u;
        uint groupData = reader.word(page + 4u + group.x * groupWidth + group.y);
        uint top = groupData & 0xfffu;
        if (top == 0u || ro.y + rd.y * t >= float(top) - INSET) {
            float groupExit = boxExit(ro, rd, tile + float2(group) * (8.0 * voxelWidth), 8.0 * voxelWidth);
            t = max(t + STEP_EPSILON, min(groupExit, sectionExit));
            continue;
        }

        float2 corner = tile + float2(cell) * voxelWidth;
        float next = max(t + STEP_EPSILON, min(boxExit(ro, rd, corner, voxelWidth), sectionExit));
        uint block = page + 4u + (groupData >> 16u);
        uint mode = (groupData >> 12u) & 3u;
        uint index = (cell.x & 7u) * 8u + (cell.y & 7u);
        uint spans;
        if (mode == 1u) spans = reader.word(block);
        else if (mode == 2u) {
            uint indices = reader.word(block + (index >> 3u));
            uint paletteIndex = (indices >> ((index & 7u) * 4u)) & 15u;
            spans = reader.word(block + 8u + paletteIndex);
        } else spans = reader.word(block + index);
        float hit = hitSpan(reader, spans & 0xffffu, origin, ro, rd, corner, voxelWidth, t, min(next, end));
        if (hit >= 0.0) return hit;
        hit = hitSpan(reader, spans >> 16u, origin, ro, rd, corner, voxelWidth, t, min(next, end));
        if (hit >= 0.0) return hit;
        t = next;
    }
    return -1.0;
}
