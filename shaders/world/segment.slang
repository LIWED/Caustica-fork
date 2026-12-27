// PathSegment — a resumable continuation — plus its packed 48-byte buffer form. This is the record
// the primary pass writes and the indirect pass reads. Depends on medium.


// Everything needed to resume tracing from a point in the scene. The path tracer takes one of these and
// may hand back another, which is how a dielectric's two Fresnel continuations are traced without
// instantiating the path tracer twice: the second branch is DATA, not a second inlined copy. `throughput`
// already carries the branch weight, so segments are simply summed.
//
// This is deliberately shaped like a record that could live in a buffer rather than a register: the
// planned split into a primary/guide pass and an indirect pass hands continuations between dispatches,
// and this is the payload it would write.

import world_common;
import world_core;
import medium;
import radiance_pack;

public struct PathSegment {
    public float3 ro;
    public float3 rd;
    public float3 throughput;
    public MediumStack medium;
    public float rayConeWidth;
    public float rayConeSpread;
    public uint seed;
    public int bounce;          // interfaces already consumed, so RR start and the bounce cap stay global
    public bool showCelestial;
    public bool firstPerson;
};

public PathSegment makePathSegment(float3 ro, float3 rd, float3 throughput, MediumStack medium,
                            float rayConeWidth, float rayConeSpread, uint seed,
                            int bounce, bool showCelestial, bool firstPerson = false) {
    PathSegment s;
    s.ro = ro;
    s.rd = rd;
    s.throughput = throughput;
    s.medium = medium;
    s.rayConeWidth = rayConeWidth;
    s.rayConeSpread = rayConeSpread;
    s.seed = seed;
    s.bounce = bounce;
    s.showCelestial = showCelestial;
    s.firstPerson = firstPerson;
    return s;
}
// field is a uint, so Std430DataLayout gives this an exact 48-byte stride.
public struct PackedPathSegment {
    public float3 ro;
    public uint rd;
    public uint throughput;
    public uint currentExtinction;
    public uint outerExtinction;
    public uint mediumIors;
    public uint rayCone;
    public uint seed;
    public uint pathFlags;
    public uint nextRecord;
};

public static const uint PATH_NO_NEXT = 0xffffffffu;
public static const uint PATH_AIR_VOLUME_CONSUMED = 1u << 11u;
public static const uint PATH_FIRST_PERSON = 1u << 12u;
public static const uint PATH_PRIMARY_HIT = 1u << 13u;
// Set by Pass B1 (world_direct.comp) after shading bounce 0 of a primary opaque hit:
// PATH_BOUNCE1_HANDOFF means queue[pixelIndex] carries the bounce-1 continuation and
// primaryHitBuffer[pixelIndex] carries PackedBounce1Handoff (0 extra VRAM).
// PATH_DONE means bounce 0 terminated and Pass B2 can return immediately.
public static const uint PATH_BOUNCE1_HANDOFF = 1u << 14u;
public static const uint PATH_DONE = 1u << 15u;
// Set by Pass A on split dielectric pixels (glass / water) when CAUSTICA_FG_MIRROR is active:
// primaryHitBuffer[pixelIndex].meta carries packed planar virtual reflection (depth, mv.x, mv.y, flags)
// while surf1.z stays 0u so Pass B can select the visually dominant layer for DLSS-FG.
public static const uint PATH_FG_DIELECTRIC = 1u << 16u;
// Independent of FG: only actual camera air-to-water splits, never glass or TIR.
public static const uint PATH_SURFACE_WATER = 1u << 17u;

// Wavefront Pass B2 stream-compaction layout appended at the 64-byte-aligned tail of primaryHitBuffer
// (worldPush.primaryHitAddr): 0 extra WorldPush bytes, 0 extra descriptor bindings.
// Bit 30 of worldPush.lightGridDims.w gates compaction so legacy 2D Pass B2 stays bit-identical
// when spp > 1, debugView != 0, pathStatsActive, or traceRaysIndirect is unavailable.
public static const uint COMPACT_INDIRECT_FLAG = 1u << 30u;
public static const uint COMPACT_CMD_BOUNCE  = 0u;
public static const uint COMPACT_CMD_SKY     = 1u;
public static const uint COMPACT_CMD_COMPLEX = 2u;
// Bytes 48..63 of COMPACT_HEADER_BYTES store the indirect dispatch header + dirty frame stamp
// for water_glint.comp: {groupsX, groupsY, groupsZ (0 or 1), lastDirtyStamp}.
public static const uint COMPACT_CMD_WATER_GLINT_OFFSET = 48u;

public uint64_t compactHeaderAddr(uint64_t primaryHitAddr, uint pixelRecords) {
    uint64_t raw = uint64_t(pixelRecords) * 48ull;
    return primaryHitAddr + ((raw + 63ull) & ~63ull);
}

public uint64_t waterGlintCtrlAddr(uint64_t primaryHitAddr, uint pixelRecords) {
    return compactHeaderAddr(primaryHitAddr, pixelRecords) + uint64_t(COMPACT_CMD_WATER_GLINT_OFFSET);
}

public uint64_t compactListAddr(uint64_t primaryHitAddr, uint pixelRecords, uint bucket) {
    uint64_t listStride = ((uint64_t(pixelRecords) * 4ull) + 63ull) & ~63ull;
    return compactHeaderAddr(primaryHitAddr, pixelRecords) + 64ull + uint64_t(bucket) * listStride;
}

public uint packCompactPixel(uint2 pix) {
    return (pix.y << 16u) | (pix.x & 0xffffu);
}

public uint2 unpackCompactPixel(uint packed) {
    return uint2(packed & 0xffffu, packed >> 16u);
}

public struct Bounce1Handoff {
    public float prevBsdfPdf;
    public uint  prevSharcSlot;
    public uint  prevSharcDirectBits;
    public uint  proposalSeed;
    public int3  risCellCoord;
    public float risInvWeightSum;
    public float risLocalProb;
    public float risM;
};

public PackedPrimaryHit packBounce1Handoff(Bounce1Handoff h) {
    PackedPrimaryHit outRec;
    outRec.meta = uint4(asuint(h.prevBsdfPdf), h.prevSharcSlot, h.prevSharcDirectBits, h.proposalSeed);
    outRec.surf0 = uint4(asuint(h.risCellCoord.x), asuint(h.risCellCoord.y),
            asuint(h.risCellCoord.z), asuint(h.risInvWeightSum));
    outRec.surf1 = uint4(packHalf2(float2(h.risLocalProb, h.risM)), 0u, 0u, 0u);
    return outRec;
}

public Bounce1Handoff unpackBounce1Handoff(PackedPrimaryHit rec) {
    Bounce1Handoff h;
    h.prevBsdfPdf = asfloat(rec.meta.x);
    h.prevSharcSlot = rec.meta.y;
    h.prevSharcDirectBits = rec.meta.z;
    h.proposalSeed = rec.meta.w;
    h.risCellCoord = int3(asint(rec.surf0.x), asint(rec.surf0.y), asint(rec.surf0.z));
    h.risInvWeightSum = asfloat(rec.surf0.w);
    float2 lp = unpackHalf2(rec.surf1.x);
    h.risLocalProb = lp.x;
    h.risM = lp.y;
    return h;
}

public PackedPrimaryHit packPrimaryHit(Payload p) {
    PackedPrimaryHit outHit;
    outHit.meta = uint4(asuint(p.hitT), p.flags, p.roughMetal, p.emissionSss);
    outHit.surf0 = uint4(
            packHalf2(float2(p.albedo.xy)),
            packHalf2(float2(float(p.albedo.z), float(p.normal.x))),
            packHalf2(float2(p.normal.yz)),
            packHalf2(float2(p.f0.xy)));
    uint geoNormalBits = ((p.flags & PAYLOAD_MATERIAL_MASK) == MATERIAL_OPAQUE
            && (p.iorTransmission & 7u) == 7u) ? p.iorTransmission : 0u;
    outHit.surf1 = uint4(
            packHalf2(float2(float(p.f0.z), float(p.motionPrev.x))),
            packHalf2(float2(p.motionPrev.yz)),
            0u, geoNormalBits);
    return outHit;
}

public Payload unpackPrimaryHit(PackedPrimaryHit h) {
    float2 u0 = unpackHalf2(h.surf0.x);
    float2 u1 = unpackHalf2(h.surf0.y);
    float2 u2 = unpackHalf2(h.surf0.z);
    float2 u3 = unpackHalf2(h.surf0.w);
    float2 u4 = unpackHalf2(h.surf1.x);
    float2 u5 = unpackHalf2(h.surf1.y);
    Payload p;
    p.albedo = half3(half(u0.x), half(u0.y), half(u1.x));
    p.normal = half3(half(u1.y), half(u2.x), half(u2.y));
    p.hitT = asfloat(h.meta.x);
    p.motionPrev = half3(half(u4.y), half(u5.x), half(u5.y));
    p.f0 = half3(half(u3.x), half(u3.y), half(u4.x));
    p.flags = h.meta.y;
    p.roughMetal = h.meta.z;
    p.emissionSss = h.meta.w;
    p.iorTransmission = ((h.meta.y & PAYLOAD_MATERIAL_MASK) == MATERIAL_OPAQUE
            && (h.surf1.w & 7u) == 7u) ? h.surf1.w : 0u;
    p.rayCone = 0u;
    return p;
}

public PackedPathSegment packPathSegment(PathSegment seg, uint nextRecord) {
    PackedPathSegment p;
    p.ro = seg.ro;
    p.rd = packUnorm16x2(octEncode(seg.rd));
    p.throughput = packRgb9e5(seg.throughput);
    p.currentExtinction = packRgb9e5(seg.medium.current.extinction);
    p.outerExtinction = packRgb9e5(seg.medium.outer.extinction);
    p.mediumIors = packHalf2(float2(seg.medium.current.ior, seg.medium.outer.ior));
    p.rayCone = packHalf2(float2(seg.rayConeWidth, seg.rayConeSpread));
    p.seed = seg.seed;
    p.pathFlags = (uint(seg.bounce) & 15u)
            | (seg.showCelestial ? 1u << 8u : 0u)
            | (seg.medium.current.water ? 1u << 9u : 0u)
            | (seg.medium.outer.water ? 1u << 10u : 0u)
            | (seg.firstPerson ? PATH_FIRST_PERSON : 0u);
    p.nextRecord = nextRecord;
    return p;
}

public PathSegment unpackPathSegment(PackedPathSegment p) {
    float2 iors = unpackHalf2(p.mediumIors);
    Medium current;
    current.ior = iors.x;
    current.extinction = unpackRgb9e5(p.currentExtinction);
    current.water = (p.pathFlags & (1u << 9u)) != 0u;
    Medium outer;
    outer.ior = iors.y;
    outer.extinction = unpackRgb9e5(p.outerExtinction);
    outer.water = (p.pathFlags & (1u << 10u)) != 0u;
    MediumStack medium;
    medium.current = current;
    medium.outer = outer;
    float2 cone = unpackHalf2(p.rayCone);
    return makePathSegment(p.ro, octDecode(unpackUnorm16x2(p.rd)),
            unpackRgb9e5(p.throughput), medium, cone.x, cone.y, p.seed,
            int(p.pathFlags & 15u), (p.pathFlags & (1u << 8u)) != 0u,
            (p.pathFlags & PATH_FIRST_PERSON) != 0u);
}

// Walk only the visually-primary dielectric chain. The terminal non-dielectric/miss trace is repeated
// by the indirect pass, so the returned record describes the state immediately BEFORE that trace.
// This keeps closest-hit payload data out of the queue and, critically, writes the record before any
