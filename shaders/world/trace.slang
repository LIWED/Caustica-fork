// Ray dispatch: SBT/cull constants, payload construction, ordinary/reordered radiance, guide probes,
// and shadow visibility. Depends on core.

// receiver billboards only. The first-person camera owner uses 0x01 (secondary only).

import world_common;
import world_core;
import rain_streak;

public static const uint CULL_SECONDARY = 0x01u;
public static const uint CULL_PRIMARY = 0x02u;
public static const uint CULL_FIRST_PERSON = 0x04u;
public static const uint TERRAIN_BUCKETS = 4u;
public static const uint SBT_RADIANCE = 0u;
public static const uint SBT_SHADOW = TERRAIN_BUCKETS;
public static const uint SBT_STRIDE_BUCKET = 1u;
public static const uint MISS_RADIANCE = 0u;
public static const uint MISS_GUIDE = 1u;

public RayDesc makeRay(float3 origin, float tmin, float3 dir, float tmax) {
    RayDesc r;
    r.Origin = origin;
    r.TMin = tmin;
    r.Direction = dir;
    r.TMax = tmax;
    return r;
}

public float3 offsetSurfaceOrigin(float3 position, float3 surfaceNormal,
                           float3 outgoingDirection, float bias) {
    float3 sideNormal = dot(surfaceNormal, outgoingDirection) >= 0.0
            ? surfaceNormal : -surfaceNormal;
    return position + sideNormal * bias;
}

// A radiance payload carrying only the two words the invoked hit/miss shader READS: `flags`
// (show-celestial gate, consumed by world.rmiss) and the packed ray cone (consumed by world.rchit for
// texture LOD). Every other member is an OUTPUT that world.rchit/world.rmiss write, so it carries no
// information into a trace and is initialized to a neutral value here.
public Payload makeRadiancePayload(uint flags, uint rayCone) {
    Payload p;
    p.albedo = half3(0.0h, 0.0h, 0.0h);
    p.normal = half3(0.0h, 0.0h, 0.0h);
    p.hitT = -1.0; // miss sentinel: world.rmiss writes only albedo, so a miss leaves this negative
    p.motionPrev = half3(0.0h, 0.0h, 0.0h);
    p.f0 = half3(0.0h, 0.0h, 0.0h);
    p.flags = flags;
    p.roughMetal = 0u;
    p.emissionSss = 0u;
    p.iorTransmission = 0u;
    p.rayCone = rayCone;
    return p;
}

// Ordinary radiance trace for latency-sensitive, coherent work such as Pass A. It invokes hit/miss
// shaders directly and therefore requires no invocation-reorder capability.
public void traceRadiance(uint cullMask, float3 ro, float tmin, float3 rd, float tmax,
                    bool showCelestial, float rayConeWidth, float rayConeSpread) {
#ifdef CAUSTICA_VOLUME_CLOUDS
    uint flags = showCelestial ? PAYLOAD_SHOW_CELESTIAL : 0u;
    if ((cullMask & CULL_PRIMARY) != 0u) flags |= PAYLOAD_CAMERA_CLOUD;
    payload = makeRadiancePayload(flags, packHalf2(float2(rayConeWidth, rayConeSpread)));
#else
    payload = makeRadiancePayload(showCelestial ? PAYLOAD_SHOW_CELESTIAL : 0u,
            packHalf2(float2(rayConeWidth, rayConeSpread)));
#endif
    TraceRay(topLevelAS, RAY_FLAG_NONE, cullMask,
            SBT_RADIANCE, SBT_STRIDE_BUCKET, MISS_RADIANCE,
            makeRay(ro, tmin, rd, tmax), payload);
}

// The background has already established the visibility limit. This local payload leaves its
// material/depth/normal/motion intact, and the miss shader preserves the accumulated rain result.
public float4 traceRainLayer(float3 ro, float3 rd, float backgroundDistance) {
    float limit = min(backgroundDistance, 128.0);
    if (limit <= 0.0) return float4(0.0, 0.0, 0.0, 1.0);
    Payload rainPayload = makeRadiancePayload(PAYLOAD_RAIN_QUERY, 0u);
    rainPayload.hitT = 0.0;
    TraceRay(topLevelAS, RAY_FLAG_CULL_OPAQUE | RAY_FLAG_SKIP_CLOSEST_HIT_SHADER,
            CULL_PRIMARY, SBT_RADIANCE, SBT_STRIDE_BUCKET, MISS_RADIANCE,
            makeRay(ro, 0.0, rd, limit), rainPayload);
    return rainLayerResolve(float4(asfloat(rainPayload.roughMetal),
            asfloat(rainPayload.emissionSss), asfloat(rainPayload.iorTransmission), rainPayload.hitT));
}

// Auxiliary RR probes deliberately use ordinary TraceRay. They are one-off, incoherent rays whose
// result is consumed immediately, so paying a reorder barrier and carrying guide state across it only
// adds latency. The dedicated miss record also avoids the atmosphere march: guides need hit-vs-miss,
// not sky radiance.
public void traceGuide(uint cullMask, float3 ro, float tmin, float3 rd, float tmax,
                float rayConeWidth, float rayConeSpread) {
    payload = makeRadiancePayload(0u, packHalf2(float2(rayConeWidth, rayConeSpread)));
    TraceRay(topLevelAS, RAY_FLAG_NONE, cullMask, SBT_RADIANCE, SBT_STRIDE_BUCKET,
            MISS_GUIDE, makeRay(ro, tmin, rd, tmax), payload);
}

// Camera-only geometry gets vanilla's foreground priority, then the SAME physical closest-hit path.
// Outside its conservative screen rectangle ordinary world rays pay no second TLAS traversal.
public bool firstPersonPixel() {
    float2 size = float2(DispatchRaysDimensions().xy);
    float2 uv = (float2(DispatchRaysIndex().xy) + 0.5) / size;
    float2 margin = (2.0 + abs(worldPush.jitter)) / size;
    float4 bounds = worldPush.firstPersonBounds;
    return bounds.x <= bounds.z && all(uv >= bounds.xy - margin) && all(uv <= bounds.zw + margin);
}

public bool traceFirstPerson(float3 ro, float tmin, float3 rd, float tmax,
                            float rayConeWidth, float rayConeSpread) {
    if (!firstPersonPixel()) return false;
    traceGuide(CULL_FIRST_PERSON, ro, tmin, rd, tmax, rayConeWidth, rayConeSpread);
    return payload.hitT >= 0.0;
}

public void traceCameraGuide(float3 ro, float tmin, float3 rd, float tmax,
                            float rayConeWidth, float rayConeSpread) {
    if (!traceFirstPerson(ro, tmin, rd, tmax, rayConeWidth, rayConeSpread))
        traceGuide(CULL_PRIMARY, ro, tmin, rd, tmax, rayConeWidth, rayConeSpread);
}

public void traceCameraRadiance(float3 ro, float tmin, float3 rd, float tmax,
                               bool showCelestial, float rayConeWidth, float rayConeSpread) {
    if (!traceFirstPerson(ro, tmin, rd, tmax, rayConeWidth, rayConeSpread))
        traceRadiance(CULL_PRIMARY, ro, tmin, rd, tmax, showCelestial, rayConeWidth, rayConeSpread);
}

public Payload makeShadowPayload() {
    Payload shadowPayload;
    shadowPayload.albedo = half3(1.0h, 1.0h, 1.0h);
    shadowPayload.hitT = -1.0; // water-crossing sentinel, filled by the water any-hit
    shadowPayload.normal = half3(0.0h, 0.0h, 0.0h);
    shadowPayload.motionPrev = half3(0.0h, 0.0h, 0.0h);
    shadowPayload.f0 = half3(0.0h, 0.0h, 0.0h);
    // world_guide.rmiss clears this sentinel. An accepted opaque hit skips closest-hit and therefore
    // leaves it set, while ignored translucent/water hits continue until either a later opaque hit or miss.
    shadowPayload.flags = 1u;
    shadowPayload.roughMetal = 0u;
    shadowPayload.emissionSss = 0u;
    shadowPayload.iorTransmission = 0u;
    shadowPayload.rayCone = 0u;
    return shadowPayload;
}

public VisibilityResult visibility(float3 origin, float3 dir, float tmax) {
    // Vulkan requires an identical payload structure for every stage reachable by this trace. The shadow
    // path uses only albedo as accumulated transmittance and hitT as the nearest-water crossing.
    Payload shadowPayload = makeShadowPayload();
    // Shadow SBT records run any-hit only for cutout/translucent/water. Cutout alpha-tests; translucent
    // and water tint shadowPayload.albedo and pass through. Solid blocks terminate traversal. There is no
    // closest shader worth executing. The lightweight guide miss clears the flags sentinel so this path
    // needs only ordinary TraceRay and no invocation-reorder capability.
    TraceRay(topLevelAS,
            RAY_FLAG_ACCEPT_FIRST_HIT_AND_END_SEARCH | RAY_FLAG_SKIP_CLOSEST_HIT_SHADER,
            CULL_SECONDARY, SBT_SHADOW, SBT_STRIDE_BUCKET, MISS_GUIDE,
            makeRay(origin, RAY_TMIN, dir, tmax), shadowPayload);
    VisibilityResult result;
    result.transmittance = shadowPayload.flags == 0u
            ? shadowPayload.albedo : float3(0.0, 0.0, 0.0);
    result.waterHitT = shadowPayload.hitT;
    return result;
}

// `valid` is false when the point projects behind the previous camera, where the perspective divide
// would otherwise manufacture an arbitrarily large NDC. Mirror images reach that case easily: a virtual
// image sits as far behind the reflector as the source is in front, so a reflection seen at a grazing
