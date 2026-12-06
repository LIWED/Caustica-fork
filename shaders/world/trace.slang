// Ray dispatch: SBT/cull constants, payload construction, ordinary/reordered radiance, guide probes,
// and shadow visibility. Depends on core.

// receiver billboards only. The first-person camera owner uses 0x01 (secondary only).

import world_common;
import world_core;
import lighting_probe_math;
import native_surface;
import native_surface_math;
import lod_surface_payload;
import rain_streak;

public static const uint CULL_SECONDARY = 0x01u;
public static const uint CULL_PRIMARY = 0x02u;
public static const uint CULL_FIRST_PERSON = 0x04u;
public static const uint CULL_LOD = 0x08u;
public static const uint CULL_LOD_PREDECESSOR = 0x10u;
public static const uint CULL_RAIN = 0x20u;
public uint worldTraceMask(uint mask, bool includeDistant = true) {
    if (!includeDistant) return mask;
    if ((mask & CULL_SECONDARY) != 0u) return mask | CULL_LOD | CULL_LOD_PREDECESSOR;
    return (mask & CULL_PRIMARY) != 0u ? mask | CULL_LOD : mask;
}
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

public float3 mappedGlassFace(Payload hit) {
    return (hit.flags & PAYLOAD_MAPPED_GLASS) != 0u
            ? unpackMappedGlassFace(hit.rayCone) : float3(0);
}

// Select one normal before evaluating the Fresnel mixture. Both lobes then
// agree with the face used for the medium transition.
public float3 guardMappedGlass(float3 incident, float3 normal, float3 face, float ratio,
                               inout float3 transmitted) {
    bool wrongReflection = dot(reflect(incident, normal), face) <= 0.0;
    bool wrongTransmission = dot(transmitted, transmitted) > 0.0 && dot(transmitted, face) >= 0.0;
    if (wrongReflection || wrongTransmission) {
        transmitted = refract(incident, face, ratio);
        if (dot(transmitted, face) >= 0.0) transmitted = float3(0);
        return face;
    }
    return normal;
}

public float3 dielectricOrigin(float3 hit, float3 biasNormal, float3 mappedFace, float3 direction, float bias) {
    float3 origin = offsetSurfaceOrigin(hit, biasNormal, direction, bias);
    if (dot(mappedFace,mappedFace)>0.5 && dot(origin-hit,mappedFace)*dot(direction,mappedFace)<=0.0)
        return offsetSurfaceOrigin(hit,mappedFace,direction,bias);
    return origin;
}

public float3 mappedGlassQueueDirection(float3 direction, float3 face, float side) {
    if (dot(face,face)>0.5) {
        float3 decoded = octDecode(unpackUnorm16x2(packUnorm16x2(octEncode(normalize(direction)))));
        if (side*dot(decoded,face)<=0.0) return normalize(direction+face*side*0.0002);
    }
    return direction;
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

// Ordinary radiance trace for paths that shade without invocation reordering.
public void traceRadiance(uint cullMask, float3 ro, float tmin, float3 rd, float tmax,
                    bool showCelestial, float rayConeWidth, float rayConeSpread,
                    bool includeDistant = true, bool cameraCloud = false) {
#ifdef CAUSTICA_VOLUME_CLOUDS
    uint flags = showCelestial ? PAYLOAD_SHOW_CELESTIAL : 0u;
    if (cameraCloud || (cullMask & CULL_PRIMARY) != 0u) flags |= PAYLOAD_CAMERA_CLOUD;
    payload = makeRadiancePayload(flags, packHalf2(float2(rayConeWidth, rayConeSpread)));
#else
    payload = makeRadiancePayload(showCelestial ? PAYLOAD_SHOW_CELESTIAL : 0u,
            packHalf2(float2(rayConeWidth, rayConeSpread)));
#endif
    TraceRay(topLevelAS, RAY_FLAG_NONE, worldTraceMask(cullMask, includeDistant),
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
            CULL_RAIN, SBT_RADIANCE, SBT_STRIDE_BUCKET, MISS_GUIDE,
            makeRay(ro, 0.0, rd, limit), rainPayload);
    return rainLayerResolve(float4(asfloat(rainPayload.roughMetal),
            asfloat(rainPayload.emissionSss), asfloat(rainPayload.iorTransmission), rainPayload.hitT));
}

// Auxiliary RR probes deliberately use ordinary TraceRay. They are one-off, incoherent rays whose
// result is consumed immediately, so paying a reorder barrier and carrying guide state across it only
// adds latency. The dedicated miss record also avoids the atmosphere march: guides need hit-vs-miss,
// not sky radiance.
public void traceGuide(uint cullMask, float3 ro, float tmin, float3 rd, float tmax,
                float rayConeWidth, float rayConeSpread, bool includeDistant = true) {
    payload = makeRadiancePayload(0u, packHalf2(float2(rayConeWidth, rayConeSpread)));
    TraceRay(topLevelAS, RAY_FLAG_NONE, worldTraceMask(cullMask, includeDistant), SBT_RADIANCE, SBT_STRIDE_BUCKET,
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

public bool traceCameraNativeOnly(float3 ro,float tmin,float3 rd,float tmax,float width,float spread){
    if(traceFirstPerson(ro,tmin,rd,tmax,width,spread))return true;
    NativeSurfaceHit hit;if(!nativeSurfaceCandidate(ro,rd,tmin,tmax,false,hit))return false;
    // A verified raster surface supplies the far hit. Near geometry can still own a closer hit.
    traceGuide(CULL_PRIMARY,ro,tmin,rd,min(tmax,hit.distance+max(.05,hit.distance*1e-5)),width,spread,false);
    applyNativeSurfaceHit(hit,rd);return true;
}
public bool traceNativeContinuationOnly(uint mask,float3 ro,float tmin,float3 rd,float tmax,float width,float spread,
                                       bool requireOpaque = false){
    NativeSurfaceHit hit;if(!nativeSurfaceCandidate(ro,rd,tmin,tmax,true,hit))return false;
    if (requireOpaque && hit.material == 12u) return false;
    traceGuide(mask | CULL_LOD_PREDECESSOR,ro,tmin,rd,min(tmax,hit.distance+max(.05,hit.distance*1e-5)),width,spread);
    applyNativeSurfaceHit(hit,rd);return true;
}
public bool traceNativeWaterExitOnly(uint mask,float3 ro,float tmin,float3 rd,float tmax,float width,float spread){
    NativeSurfaceHit hit;if(!nativeWaterBoundaryCandidate(ro,rd,tmin,tmax,hit)||dot(hit.outward,rd)<=0.0)return false;
    traceGuide(mask,ro,tmin,rd,min(tmax,hit.distance+max(.05,hit.distance*1e-5)),width,spread);
    applyNativeSurfaceHit(hit,rd);return true;
}
public void traceCameraContinuationGuide(uint mask,float3 ro,float tmin,float3 rd,float tmax,float width,float spread){
    if (!traceNativeContinuationOnly(mask, ro, tmin, rd, tmax, width, spread))
        traceGuide(mask | CULL_LOD_PREDECESSOR, ro, tmin, rd, tmax, width, spread);
    traceNativeColumnReflection(ro, rd, tmin, tmax);
}

public void traceCameraGuide(float3 ro, float tmin, float3 rd, float tmax,
                            float rayConeWidth, float rayConeSpread) {
    if (!traceCameraNativeOnly(ro, tmin, rd, tmax, rayConeWidth, rayConeSpread))
        traceGuide(CULL_PRIMARY, ro, tmin, rd, tmax, rayConeWidth, rayConeSpread);
}

public void traceCameraRadiance(float3 ro, float tmin, float3 rd, float tmax,
                               bool showCelestial, float rayConeWidth, float rayConeSpread) {
    if (!traceCameraNativeOnly(ro, tmin, rd, tmax, rayConeWidth, rayConeSpread))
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

public VisibilityResult visibility(float3 origin, float3 dir, float tmax,
                                   bool waterReceiver = false, bool recordBlocker = false) {
    // Vulkan requires an identical payload structure for every stage reachable by this trace. The shadow
    // path uses only albedo as accumulated transmittance and hitT as the nearest-water crossing.
    Payload shadowPayload = makeShadowPayload();
    if (recordBlocker) shadowPayload.roughMetal = SHADOW_PROBE_UNTESTED;
    // Shadow SBT records run any-hit only for cutout/translucent/water. Cutout alpha-tests; translucent
    // and water tint shadowPayload.albedo and pass through. Solid blocks terminate traversal. There is no
    // closest shader worth executing. The lightweight guide miss clears the flags sentinel so this path
    // needs only ordinary TraceRay and no invocation-reorder capability.
    TraceRay(topLevelAS,
            RAY_FLAG_ACCEPT_FIRST_HIT_AND_END_SEARCH | RAY_FLAG_SKIP_CLOSEST_HIT_SHADER,
            worldTraceMask(CULL_SECONDARY), SBT_SHADOW, SBT_STRIDE_BUCKET, MISS_GUIDE,
            makeRay(origin, RAY_TMIN, dir, tmax), shadowPayload);
    VisibilityResult result;
    result.transmittance = shadowPayload.flags == 0u
            ? shadowPayload.albedo : float3(0.0, 0.0, 0.0);
    result.waterHitT = shadowPayload.hitT;
    result.blockerId = SHADOW_PROBE_UNTESTED;
    result.blockerDistance = -1.0;
    if (recordBlocker) {
        if (shadowPayload.flags == 0u) {
            result.blockerId = 0u;
        } else if (shadowPayload.roughMetal == SHADOW_PROBE_UNTESTED) {
            result.blockerId = SHADOW_PROBE_UNTAGGED_BLOCKER;
        } else {
            result.blockerId = shadowPayload.roughMetal;
            result.blockerDistance = asfloat(shadowPayload.emissionSss);
        }
    }
    if(waterReceiver&&result.waterHitT<0.0&&max(result.transmittance.x,max(result.transmittance.y,result.transmittance.z))>0.0) {
        NativeSurfaceHit boundary;
        if(nativeWaterBoundaryCandidate(origin,dir,RAY_TMIN,tmax,boundary)&&dot(boundary.outward,dir)>0.0) {
            result.waterHitT=boundary.distance;
            result.transmittance*=lerp(float3(1),lodSurfaceAlbedo(boundary.albedo.rgb,12u),WATER_INTERFACE_SHADOW_TINT);
        }
    }
    return result;
}

// `valid` is false when the point projects behind the previous camera, where the perspective divide
// would otherwise manufacture an arbitrarily large NDC. Mirror images reach that case easily: a virtual
// image sits as far behind the reflector as the source is in front, so a reflection seen at a grazing
