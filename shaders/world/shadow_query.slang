// Inline VK_KHR_ray_query shadow/visibility traversal matching world_shadow.rahit semantics.
// Used by Pass B1 (world_direct.comp) so bounce-0 direct lighting runs as a pure compute shader
// with zero RT pipeline continuation splits, zero RT scheduler overhead, and hardware-terminated
// opaque shadow queries (including VK_EXT_opacity_micromap micro-triangles).
module shadow_query;

import world_common;
import world_core;
import anyhit_common;
import math;
import sss;
import sharc;
#ifndef CAUSTICA_NEAR_ONLY
import lod;
import lod_math;
#endif

[[vk::binding(2, 0)]] Sampler2D blockAlbedoAtlas;
[[vk::binding(0, 1)]] Sampler2D entityAlbedoTex[];

static const uint SHADOW_CULL_SECONDARY = 0x01u;
static const uint SHADOW_CULL_LOD = 0x08u;
static const uint SHADOW_CULL_LOD_PREDECESSOR = 0x10u;
public static const uint SHADOW_CULL_HAND = 0x40u;

// Hardware-only opaque mask query against floating-boat WATER_MASK cavities (CULL_WATER_MASK = 0x80).
// Zero cost when no boats exist (BOAT_WATER_MASK_FLAG == 0); suppresses water inside the hollow hull
// so the boat floor stays dry and un-tinted by underwater shadows/caustics.
public bool waterSuppressedByBoatMaskInline(float3 pos) {
    if ((worldPush.flags & BOAT_WATER_MASK_FLAG) == 0u) return false;
    RayDesc mRay;
    mRay.Origin = float3(pos.x, pos.y - 0.22, pos.z);
    mRay.Direction = float3(0.0, 1.0, 0.0);
    mRay.TMin = 0.0;
    mRay.TMax = 0.80;
    RayQuery<RAY_FLAG_ACCEPT_FIRST_HIT_AND_END_SEARCH | RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES> mrq;
    mrq.TraceRayInline(topLevelAS,
            RAY_FLAG_ACCEPT_FIRST_HIT_AND_END_SEARCH | RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES,
            CULL_WATER_MASK, mRay);
    mrq.Proceed();
    return mrq.CommittedStatus() == COMMITTED_TRIANGLE_HIT;
}

// Nearest opaque, alpha-cutout, or translucent solid/entity blocker along [tMin, tMax] for 3D water
// wave displacement alignment. Replaces RAY_FLAG_CULL_NON_OPAQUE so non-opaque entities (boats, oars,
// players, mobs) and cutout/glass terrain blocks are never skipped by wave troughs or crests.
public bool waterDisplacementBlockerInline(float3 origin, float3 dir, float tMin, float tMax,
                                           uint cullMask, out float outHitT,
                                           out bool outIsEntity, out float outNormalY) {
    outHitT = tMax;
    outIsEntity = false;
    outNormalY = 1.0;
    if (tMax <= tMin) return false;
    RayDesc qRay;
    qRay.Origin = origin;
    qRay.Direction = dir;
    qRay.TMin = tMin;
    qRay.TMax = tMax;
    RayQuery<RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES> rq;
    rq.TraceRayInline(topLevelAS, RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES, cullMask, qRay);
    while (rq.Proceed()) {
        if (rq.CandidateType() != CANDIDATE_NON_OPAQUE_TRIANGLE) continue;
        uint instId = rq.CandidateInstanceID();
#ifndef CAUSTICA_NEAR_ONLY
        if (isLodInstance(instId)) continue;
#endif
        uint instanceKind = instId & (ENTITY_BIT | PARTICLE_BIT);
        if (instanceKind != 0u) {
            if (instanceKind == PARTICLE_BIT) continue;
            EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[instId & IDX_MASK];
            uint epid = rq.CandidatePrimitiveIndex() + g.triBase[rq.CandidateGeometryIndex()];
            Prim epr = ConstPtr<Prim>(g.primAddr)[epid];
            if ((epr.flags & (ENTITY_LIGHTNING_FLAG | WEATHER_RAIN_FLAG)) != 0u) continue;
            float2 attribs = rq.CandidateTriangleBarycentrics();
            float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
            float2 uv = entityTriangleUv(g, epid, bary);
            int texSlot = int(epr.tint.w + 0.5);
            if (entityAlbedoTex[NonUniformResourceIndex(texSlot)].SampleLevel(uv, 0.0).a >= ALPHA_CUTOFF) {
                rq.CommitNonOpaqueTriangleHit();
            }
            continue;
        }
        uint geomIdx = rq.CandidateGeometryIndex();
        if (geomIdx == BUCKET_WATER) continue;
        if (geomIdx == BUCKET_TRANSLUCENT) {
            rq.CommitNonOpaqueTriangleHit();
            continue;
        }
        Section sec = ConstPtr<Section>(pc.tableAddr)[instId];
        uint tri = rq.CandidatePrimitiveIndex() + sec.triBase[geomIdx];
        float2 attribs = rq.CandidateTriangleBarycentrics();
        float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
        ConstPtr<float2> uvs = ConstPtr<float2>(sec.uvAddr);
        float2 uv = bary.x * uvs[3u * tri + 0u] + bary.y * uvs[3u * tri + 1u] + bary.z * uvs[3u * tri + 2u];
        if (blockAlbedoAtlas.SampleLevel(uv, 0.0).a >= ALPHA_CUTOFF) {
            rq.CommitNonOpaqueTriangleHit();
        }
    }
    if (rq.CommittedStatus() != COMMITTED_TRIANGLE_HIT) {
        return false;
    }
    outHitT = rq.CommittedRayT();
    uint cInst = rq.CommittedInstanceID();
    if ((cInst & ENTITY_BIT) != 0u) {
        outIsEntity = true;
        EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[cInst & IDX_MASK];
        Prim epr = ConstPtr<Prim>(g.primAddr)[rq.CommittedPrimitiveIndex() + g.triBase[rq.CommittedGeometryIndex()]];
        float3x3 o2w = (float3x3)rq.CommittedObjectToWorld3x4();
        outNormalY = normalize(mul(o2w, epr.normal.xyz)).y;
    } else if ((cInst & PARTICLE_BIT) == 0u) {
        Section sec = ConstPtr<Section>(pc.tableAddr)[cInst];
        TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[rq.CommittedPrimitiveIndex() + sec.triBase[rq.CommittedGeometryIndex()]];
        outNormalY = normalize(pr.normal.xyz).y;
    }
    return true;
}

// Kept inlined (never [noinline]): called 2x per pixel in Pass B1 and 2x per bounce in Pass B2.
// Outlining it caused 9x Branch Resolving stalls, +18% L2 spill traffic, and 128-reg ABI overhead
// in compute shaders plus L1 I-cache code-page thrashing in raygen bounce loops.
public VisibilityResult visibilityInline(float3 origin, float3 dir, float tmax, uint2 pixel,
                                         bool includeDistant = true, uint customMask = 0u) {
    RayDesc ray;
    ray.Origin = origin;
    ray.TMin = RAY_TMIN;
    ray.Direction = dir;
    ray.TMax = tmax;
#ifdef CAUSTICA_NEAR_ONLY
    uint mask = customMask != 0u ? customMask : SHADOW_CULL_SECONDARY;
#else
    uint mask = customMask != 0u
            ? customMask
            : (includeDistant
                ? (SHADOW_CULL_SECONDARY | SHADOW_CULL_LOD | SHADOW_CULL_LOD_PREDECESSOR)
                : SHADOW_CULL_SECONDARY);
#endif

    RayQuery<RAY_FLAG_ACCEPT_FIRST_HIT_AND_END_SEARCH | RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES> rq;
    rq.TraceRayInline(topLevelAS,
            RAY_FLAG_ACCEPT_FIRST_HIT_AND_END_SEARCH | RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES,
            mask, ray);

    half3 transmittance = half3(1.0h, 1.0h, 1.0h);
    float waterHitT = -1.0;

    while (rq.Proceed()) {
        if (rq.CandidateType() != CANDIDATE_NON_OPAQUE_TRIANGLE) continue;

        uint instId = rq.CandidateInstanceID();
        uint pid = rq.CandidatePrimitiveIndex();
        uint geomIdx = rq.CandidateGeometryIndex();

#ifndef CAUSTICA_NEAR_ONLY
        if (isLodInstance(instId)) {
            LodPrimitive prim;
            if (!lodLoad(worldPush, instId, pid, prim)) continue;
            float hitT = rq.CandidateTriangleRayT();
            float3 outward = lodFaceNormal(prim.surface & 7u);
            if (lodNearCovered(worldPush, origin + dir * hitT, outward)) continue;
            if (lodMaterial(prim.surface) == 12u) {
                float2 attribs = rq.CandidateTriangleBarycentrics();
                float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
                transmittance *= half3(lerp(float3(1.0), lodAlbedo(prim, bary), WATER_SHADOW_TINT));
                recordWaterCrossing(waterHitT, hitT);
                continue;
            }
            rq.CommitNonOpaqueTriangleHit();
            break;
        }
#endif

        uint instanceKind = instId & (ENTITY_BIT | PARTICLE_BIT);
        if (instanceKind != 0u) {
            EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[instId & IDX_MASK];
            uint epid = pid + g.triBase[geomIdx];
            Prim epr = ConstPtr<Prim>(g.primAddr)[epid];
            if ((epr.flags & (ENTITY_LIGHTNING_FLAG | WEATHER_RAIN_FLAG)) != 0u) {
                continue;
            }
            float2 attribs = rq.CandidateTriangleBarycentrics();
            float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
            float hitT = rq.CandidateTriangleRayT();
            float2 uv = entityTriangleUv(g, epid, bary);
            int texSlot = int(epr.tint.w + 0.5);
            float4 texel = entityAlbedoTex[NonUniformResourceIndex(texSlot)].SampleLevel(uv, 0.0);
            MaterialHeader materialHeader = ConstPtr<MaterialHeader>(pc.materialTableAddr)[epr.materialId];
            bool stochasticAlpha = (materialHeader.features & MATERIAL_FEATURE_STOCHASTIC_ALPHA) != 0u;
            if (!entityAlphaAccepts(texel, epr, stochasticAlpha, pixel, pc.frameIndex, epid, instId, hitT)) {
                continue;
            }
            if (instanceKind == ENTITY_BIT && materialHeader.model == MATERIAL_DIELECTRIC) {
                float3 tint = lerp(float3(1.0, 1.0, 1.0),
                        srgbToLinear(texel.rgb) * epr.tint.rgb, texel.a);
                transmittance *= half3(tint * clamp(materialHeader.params.w, 0.0, 1.0));
                continue;
            }
            if (instanceKind == ENTITY_BIT && materialHeader.model == MATERIAL_WATER) {
                float3 tint = srgbToLinear(texel.rgb) * epr.tint.rgb;
                transmittance *= half3(shadowWaterTint(tint) * clamp(materialHeader.params.w, 0.0, 1.0));
                recordWaterCrossing(waterHitT, hitT);
                continue;
            }
            rq.CommitNonOpaqueTriangleHit();
            break;
        }

        Section sec = ConstPtr<Section>(pc.tableAddr)[instId];
        uint tri = pid + sec.triBase[geomIdx];
        if (geomIdx == BUCKET_WATER) {
            float hitT = rq.CandidateTriangleRayT();
            if (waterSuppressedByBoatMaskInline(origin + dir * hitT)) {
                continue;
            }
            TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
            transmittance *= half3(shadowWaterTint(pr.tint.rgb));
            recordWaterCrossing(waterHitT, hitT);
            continue;
        }
        if (geomIdx == BUCKET_TRANSLUCENT) {
            TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
            MaterialHeader materialHeader = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];
            transmittance *= half3(shadowTranslucentTransmittance(
                    materialHeader.average.rgb, pr.tint.rgb, materialHeader.average.a));
            continue;
        }

        float2 attribs = rq.CandidateTriangleBarycentrics();
        float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
        ConstPtr<float2> uvs = ConstPtr<float2>(sec.uvAddr);
        float2 uv = bary.x * uvs[3u * tri + 0u] + bary.y * uvs[3u * tri + 1u] + bary.z * uvs[3u * tri + 2u];
        if (blockAlbedoAtlas.SampleLevel(uv, 0.0).a >= ALPHA_CUTOFF) {
            rq.CommitNonOpaqueTriangleHit();
            break;
        }
    }

    VisibilityResult result;
    bool blocked = (rq.CommittedStatus() != COMMITTED_NOTHING);
    result.transmittance = blocked ? float3(0.0, 0.0, 0.0) : float3(transmittance);
    result.waterHitT = waterHitT;
    result.blockerId = 0u;
    result.blockerDistance = -1.0;
    return result;
}

// Thin-foliage canopy SSS visibility (leaves, grass, flowers, vines): traverses up to ~5 stacked
// SSS-thin layers within `maxPenetration` blocks (even when VK_EXT_opacity_micromap marks opaque leaf
// micro-triangles) while blocking 100% cleanly on solid tree trunks, cliffs, walls, and distant trees.
#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
public VisibilityResult visibilitySssCanopyInline(float3 origin, float3 dir, float tmax,
                                                  float maxPenetration, uint2 pixel,
                                                  out float outThickness, uint customMask = 0u) {
    outThickness = 0.14;
    VisibilityResult blockedRes;
    blockedRes.transmittance = float3(0.0, 0.0, 0.0);
    blockedRes.waterHitT = -1.0;
    blockedRes.blockerId = 0u;
    blockedRes.blockerDistance = -1.0;

    float nearMax = min(tmax, maxPenetration);
    half3 transmittance = half3(1.0h, 1.0h, 1.0h);
    float waterHitT = -1.0;
    float canopyLayers = 0.0;
    uint nearMask = customMask != 0u ? customMask : SHADOW_CULL_SECONDARY;

    if (nearMax > RAY_TMIN) {
        RayDesc nearRay;
        nearRay.Origin = origin;
        nearRay.TMin = RAY_TMIN;
        nearRay.Direction = dir;
        nearRay.TMax = nearMax;

        // FORCE_NON_OPAQUE ensures OMM-promoted opaque leaf micro-triangles still enter Proceed()
        // within the short canopy thickness window while solid non-foliage blocks commit immediately.
        RayQuery<RAY_FLAG_FORCE_NON_OPAQUE | RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES> rq;
        rq.TraceRayInline(topLevelAS,
                RAY_FLAG_FORCE_NON_OPAQUE | RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES,
                nearMask, nearRay);

        while (rq.Proceed()) {
            if (rq.CandidateType() != CANDIDATE_NON_OPAQUE_TRIANGLE) continue;

            uint instId = rq.CandidateInstanceID();
            uint pid = rq.CandidatePrimitiveIndex();
            uint geomIdx = rq.CandidateGeometryIndex();
            float2 attribs = rq.CandidateTriangleBarycentrics();
            float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
            float hitT = rq.CandidateTriangleRayT();

            uint instanceKind = instId & (ENTITY_BIT | PARTICLE_BIT);
            if (instanceKind != 0u) {
                EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[instId & IDX_MASK];
                uint epid = pid + g.triBase[geomIdx];
                Prim epr = ConstPtr<Prim>(g.primAddr)[epid];
                if ((epr.flags & (ENTITY_LIGHTNING_FLAG | WEATHER_RAIN_FLAG)) != 0u) continue;
                float2 uv = entityTriangleUv(g, epid, bary);
                int texSlot = int(epr.tint.w + 0.5);
                float4 texel = entityAlbedoTex[NonUniformResourceIndex(texSlot)].SampleLevel(uv, 0.0);
                MaterialHeader mh = ConstPtr<MaterialHeader>(pc.materialTableAddr)[epr.materialId];
                bool stochasticAlpha = (mh.features & MATERIAL_FEATURE_STOCHASTIC_ALPHA) != 0u;
                if (!entityAlphaAccepts(texel, epr, stochasticAlpha, pixel, pc.frameIndex, epid, instId, hitT)) {
                    continue;
                }
                if (instanceKind == ENTITY_BIT && mh.model == MATERIAL_DIELECTRIC) {
                    float3 tint = lerp(float3(1.0), srgbToLinear(texel.rgb) * epr.tint.rgb, texel.a);
                    transmittance *= half3(tint * clamp(mh.params.w, 0.0, 1.0));
                    continue;
                }
                if (instanceKind == ENTITY_BIT && mh.model == MATERIAL_WATER) {
                    float3 tint = srgbToLinear(texel.rgb) * epr.tint.rgb;
                    transmittance *= half3(shadowWaterTint(tint) * clamp(mh.params.w, 0.0, 1.0));
                    recordWaterCrossing(waterHitT, hitT);
                    continue;
                }
                rq.CommitNonOpaqueTriangleHit();
                break;
            }

            Section sec = ConstPtr<Section>(pc.tableAddr)[instId];
            uint tri = pid + sec.triBase[geomIdx];
            if (geomIdx == BUCKET_WATER) {
                if (waterSuppressedByBoatMaskInline(origin + dir * hitT)) {
                    continue;
                }
                TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
                transmittance *= half3(shadowWaterTint(pr.tint.rgb));
                recordWaterCrossing(waterHitT, hitT);
                continue;
            }
            if (geomIdx == BUCKET_TRANSLUCENT) {
                TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
                MaterialHeader mh = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];
                transmittance *= half3(shadowTranslucentTransmittance(
                        mh.average.rgb, pr.tint.rgb, mh.average.a));
                continue;
            }
            if (geomIdx == BUCKET_CUTOUT) {
                ConstPtr<float2> uvs = ConstPtr<float2>(sec.uvAddr);
                float2 uv = bary.x * uvs[3u * tri + 0u] + bary.y * uvs[3u * tri + 1u] + bary.z * uvs[3u * tri + 2u];
                if (blockAlbedoAtlas.SampleLevel(uv, 0.0).a < ALPHA_CUTOFF) continue;
            }
            TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
            MaterialHeader mh = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];
            if ((mh.features & MATERIAL_FEATURE_SSS_THIN) != 0u) {
                canopyLayers += 1.0;
                if (canopyLayers < 6.5) continue;
            }
            rq.CommitNonOpaqueTriangleHit();
            break;
        }
        if (rq.CommittedStatus() != COMMITTED_NOTHING) {
            return blockedRes;
        }
    }

    outThickness = 0.14 + canopyLayers * 0.24;
    if (tmax > nearMax + 0.01) {
        bool includeDist = tmax > 500.0;
        VisibilityResult farVis = visibilityInline(origin + dir * nearMax, dir, tmax - nearMax,
                pixel, includeDist, customMask);
        if (max(farVis.transmittance.r, max(farVis.transmittance.g, farVis.transmittance.b)) <= 0.0) {
            return blockedRes;
        }
        transmittance *= half3(farVis.transmittance);
        if (farVis.waterHitT > 0.0) {
            recordWaterCrossing(waterHitT, nearMax + farVis.waterHitT);
        }
    }
    VisibilityResult res;
    res.transmittance = float3(transmittance);
    res.waterHitT = waterHitT;
    res.blockerId = 0u;
    res.blockerDistance = -1.0;
    return res;
}

// Fast surface-parallel visibility guard shared by concave room-corner SSS sealing and SHaRC
// tangent-plane bilinear taps. Starts 0.0005 blocks behind `origin` along `-dir` with TMin = 0 so
// a perpendicular wall or closed door even 0.1 mm away blocks cross-wall bleeding.
bool sharcSegmentClearInline(float3 origin, float3 dir, float tmax) {
    if (tmax <= 1.0e-4) return true;
    RayDesc ray;
    ray.Origin = origin - dir * 0.0005;
    ray.TMin = 0.0;
    ray.Direction = dir;
    ray.TMax = tmax + 0.0005;
    RayQuery<RAY_FLAG_ACCEPT_FIRST_HIT_AND_END_SEARCH | RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES> rq;
    rq.TraceRayInline(topLevelAS,
            RAY_FLAG_ACCEPT_FIRST_HIT_AND_END_SEARCH | RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES,
            SHADOW_CULL_SECONDARY, ray);
    while (rq.Proceed()) {
        if (rq.CandidateType() != CANDIDATE_NON_OPAQUE_TRIANGLE) continue;
        uint instId = rq.CandidateInstanceID();
        if ((instId & (ENTITY_BIT | PARTICLE_BIT)) != 0u) continue;
        uint geomIdx = rq.CandidateGeometryIndex();
        if (geomIdx == BUCKET_WATER || geomIdx == BUCKET_TRANSLUCENT) continue;
        Section sec = ConstPtr<Section>(pc.tableAddr)[instId];
        uint tri = rq.CandidatePrimitiveIndex() + sec.triBase[geomIdx];
        float2 attribs = rq.CandidateTriangleBarycentrics();
        float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
        ConstPtr<float2> uvs = ConstPtr<float2>(sec.uvAddr);
        float2 uv = bary.x * uvs[3u * tri + 0u] + bary.y * uvs[3u * tri + 1u] + bary.z * uvs[3u * tri + 2u];
        if (blockAlbedoAtlas.SampleLevel(uv, 0.0).a >= ALPHA_CUTOFF) {
            rq.CommitNonOpaqueTriangleHit();
            break;
        }
    }
    return rq.CommittedStatus() == COMMITTED_NOTHING;
}

bool isEmissiveTerrainPrim(TerrainPrim pr, MaterialHeader mh) {
    if ((pr.flags & TERRAIN_PRIM_IN_LIGHT_BUFFER) != 0u) return true;
    float ew = pr.normal.w;
    float stateEm = ew >= 1.5 ? (ew - 2.0) : ew;
    if (stateEm > 0.01) return true;
    uint emStrength = (mh.features >> MATERIAL_EMISSION_STRENGTH_SHIFT) & MATERIAL_EMISSION_STRENGTH_MASK;
    return emStrength > 0u && (mh.features & MATERIAL_FEATURE_SPEC) != 0u;
}

// Micro-probe across a coplanar SSS contact plane (e.g. non-culled carpet/slab/stair bottom face
// flush against a sea lantern/glowstone/lava top face). FORCE_NON_OPAQUE visits every coplanar
// triangle so the SSS block's own exit face (+outwardN) cannot occlude the touching emitter (-outwardN).
bool sssHasTouchingEmitterInline(float3 exitPos, float3 outwardN, uint customMask) {
    RayDesc ray;
    ray.Origin = exitPos - outwardN * 0.015;
    ray.TMin = 0.0;
    ray.Direction = outwardN;
    ray.TMax = 0.040;
    uint mask = customMask != 0u ? customMask : SHADOW_CULL_SECONDARY;
    RayQuery<RAY_FLAG_FORCE_NON_OPAQUE> rq;
    rq.TraceRayInline(topLevelAS, RAY_FLAG_FORCE_NON_OPAQUE, mask, ray);
    while (rq.Proceed()) {
        if (rq.CandidateType() != CANDIDATE_NON_OPAQUE_TRIANGLE) continue;
        uint instId = rq.CandidateInstanceID();
        if ((instId & (ENTITY_BIT | PARTICLE_BIT)) != 0u) continue;
        uint geomIdx = rq.CandidateGeometryIndex();
        if (geomIdx == BUCKET_WATER || geomIdx == BUCKET_TRANSLUCENT) continue;
        Section sec = ConstPtr<Section>(pc.tableAddr)[instId];
        uint tri = rq.CandidatePrimitiveIndex() + sec.triBase[geomIdx];
        if (geomIdx == BUCKET_CUTOUT) {
            float2 attribs = rq.CandidateTriangleBarycentrics();
            float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
            ConstPtr<float2> uvs = ConstPtr<float2>(sec.uvAddr);
            float2 uv = bary.x * uvs[3u * tri + 0u] + bary.y * uvs[3u * tri + 1u] + bary.z * uvs[3u * tri + 2u];
            if (blockAlbedoAtlas.SampleLevel(uv, 0.0).a < ALPHA_CUTOFF) continue;
        }
        TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
        if (dot(normalize(pr.normal.xyz), outwardN) >= -0.5) continue;
        MaterialHeader mh = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];
        if (isEmissiveTerrainPrim(pr, mh)) {
            rq.CommitNonOpaqueTriangleHit();
            break;
        }
    }
    return rq.CommittedStatus() != COMMITTED_NOTHING;
}

// Core thick volumetric solid SSS visibility (snow, packed ice, honey, wax, slime, coral, mushroom,
// quartz, wool, player/mob skin): traces a 2D blue-noise diffused subsurface probe inside the volume
// along `-geoN` to the nearest outward SSS exit face (or a directly touching emissive block face for
// local lights), seals concave missing-outer-corner room seams, weights by physical entry irradiance,
// and validates sun/light visibility beyond the exit point without overshooting local emitter faces.
VisibilityResult visibilitySssSolidCoreInline(float3 hitPos, float3 geoN, float3 lightDir,
                                              bool isDirectional, float3 targetPos,
                                              float maxPenetration, float sssUnit, uint2 pixel,
                                              uint frameIndex, uint salt, uint customMask,
                                              out float outThickness, out float3 outExitPos) {
    outThickness = maxPenetration;
    outExitPos = hitPos;
    VisibilityResult blockedRes;
    blockedRes.transmittance = float3(0.0, 0.0, 0.0);
    blockedRes.waterHitT = -1.0;
    blockedRes.blockerId = 0u;
    blockedRes.blockerDistance = -1.0;

    float3 origin = hitPos - geoN * 0.015;
    float3 dirToLight = lightDir;
    float probeMax = maxPenetration;
    if (!isDirectional) {
        float3 toTarget = targetPos - origin;
        float targetDist = length(toTarget);
        if (targetDist <= 1.0e-4) {
            outThickness = 0.02;
            VisibilityResult tinyOk;
            tinyOk.transmittance = float3(1.0);
            tinyOk.waterHitT = -1.0;
            tinyOk.blockerId = 0u;
            tinyOk.blockerDistance = -1.0;
            return tinyOk;
        }
        dirToLight = toTarget / targetDist;
        // Allow small angular margin so a diffused probe reaches a touching emitter plane cleanly.
        probeMax = min(targetDist + 0.08, maxPenetration);
    }
    if (probeMax <= 0.02) return blockedRes;

    float3 probeDir = sssDiffusedProbeDir(geoN, dirToLight, sssUnit, !isDirectional,
            pixel, frameIndex, salt);
    RayDesc ray;
    ray.Origin = origin;
    ray.TMin = 0.0005;
    ray.Direction = probeDir;
    ray.TMax = probeMax;

    uint probeMask = customMask != 0u ? customMask : SHADOW_CULL_SECONDARY;
    RayQuery<RAY_FLAG_NONE> rq;
    rq.TraceRayInline(topLevelAS, RAY_FLAG_NONE, probeMask, ray);
    while (rq.Proceed()) {
        if (rq.CandidateType() != CANDIDATE_NON_OPAQUE_TRIANGLE) continue;
        uint instId = rq.CandidateInstanceID();
        uint pid = rq.CandidatePrimitiveIndex();
        uint geomIdx = rq.CandidateGeometryIndex();
        float2 attribs = rq.CandidateTriangleBarycentrics();
        float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
        uint instanceKind = instId & (ENTITY_BIT | PARTICLE_BIT);
        if (instanceKind != 0u) {
            if (instanceKind == PARTICLE_BIT) continue;
            EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[instId & IDX_MASK];
            uint epid = pid + g.triBase[geomIdx];
            Prim epr = ConstPtr<Prim>(g.primAddr)[epid];
            if ((epr.flags & (ENTITY_LIGHTNING_FLAG | WEATHER_RAIN_FLAG)) != 0u) continue;
            float2 uv = entityTriangleUv(g, epid, bary);
            int texSlot = int(epr.tint.w + 0.5);
            if (entityAlbedoTex[NonUniformResourceIndex(texSlot)].SampleLevel(uv, 0.0).a >= ALPHA_CUTOFF) {
                rq.CommitNonOpaqueTriangleHit();
            }
            continue;
        }
        if (geomIdx == BUCKET_WATER || geomIdx == BUCKET_TRANSLUCENT) continue;
        Section sec = ConstPtr<Section>(pc.tableAddr)[instId];
        uint tri = pid + sec.triBase[geomIdx];
        ConstPtr<float2> uvs = ConstPtr<float2>(sec.uvAddr);
        float2 uv = bary.x * uvs[3u * tri + 0u] + bary.y * uvs[3u * tri + 1u] + bary.z * uvs[3u * tri + 2u];
        if (blockAlbedoAtlas.SampleLevel(uv, 0.0).a >= ALPHA_CUTOFF) {
            rq.CommitNonOpaqueTriangleHit();
        }
    }

    // Missing all geometry inside a closed solid block means the volume exceeds maxPenetration -> dark.
    if (rq.CommittedStatus() != COMMITTED_TRIANGLE_HIT) {
        return blockedRes;
    }

    float tExit = rq.CommittedRayT();
    uint cInst = rq.CommittedInstanceID();
    uint cPid = rq.CommittedPrimitiveIndex();
    uint cGeom = rq.CommittedGeometryIndex();
    float3 outwardN = float3(0.0, 0.0, 0.0);
    bool exitHasSss = false;
    bool exitIsEmitter = false;
    if ((cInst & ENTITY_BIT) != 0u) {
        EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[cInst & IDX_MASK];
        Prim epr = ConstPtr<Prim>(g.primAddr)[cPid + g.triBase[cGeom]];
        float3x3 o2w = (float3x3)rq.CommittedObjectToWorld3x4();
        outwardN = normalize(mul(o2w, epr.normal.xyz));
        MaterialHeader mh = ConstPtr<MaterialHeader>(pc.materialTableAddr)[epr.materialId];
        exitHasSss = (mh.extensionOffset & 0xFFu) != 0u || (mh.features & MATERIAL_FEATURE_SSS_AUTHORED) != 0u;
    } else if ((cInst & PARTICLE_BIT) == 0u) {
        Section sec = ConstPtr<Section>(pc.tableAddr)[cInst];
        TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[cPid + sec.triBase[cGeom]];
        outwardN = normalize(pr.normal.xyz);
        MaterialHeader mh = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];
        exitHasSss = (mh.extensionOffset & 0xFFu) != 0u || (mh.features & MATERIAL_FEATURE_SSS_AUTHORED) != 0u;
        exitIsEmitter = !isDirectional && isEmissiveTerrainPrim(pr, mh);
    }

    // Direct contact with a touching solid emissive block (e.g. sea lantern, glowstone, lava,
    // shroomlight, redstone lamp placed directly against snow/ice/wool/quartz/slabs/carpets/stairs):
    // the emitter's retained shared face points back into the SSS volume (dot(outwardN, probeDir) < 0).
    if (exitIsEmitter && dot(outwardN, probeDir) < -0.05) {
        float3 hitPt = origin + probeDir * tExit;
        float emitFacing = dot(outwardN, -dirToLight);
        if (emitFacing > 0.005 && length(hitPt - targetPos) <= 1.5) {
            outThickness = tExit;
            outExitPos = hitPt;
            VisibilityResult directOk;
            float facing = max(max(emitFacing, -dot(outwardN, probeDir)), 0.18);
            directOk.transmittance = float3(pow(facing, 0.45));
            directOk.waterHitT = -1.0;
            directOk.blockerId = 0u;
            directOk.blockerDistance = -1.0;
            return directOk;
        }
        return blockedRes;
    }

    // Must exit an outward-facing boundary of an SSS volume (strictly prevents non-SSS wall leaks).
    if (dot(outwardN, probeDir) <= 0.05 || !exitHasSss) {
        return blockedRes;
    }

    outThickness = tExit;
    outExitPos = origin + probeDir * tExit;

    // Coplanar contact with a touching emitter (when the SSS block's own bottom/back face was not
    // culled and beat the coplanar emitter triangle in BVH order): validate directly across the shared
    // contact plane BEFORE the concave room-corner check so side faces of slabs/carpets resting on
    // ground-embedded emitters are not blocked by adjacent floor blocks.
    if (!isDirectional) {
        float planeDepth = dot(targetPos - outExitPos, outwardN);
        if (abs(planeDepth) <= 0.03 && length(targetPos - outExitPos) <= 1.5
                && sssHasTouchingEmitterInline(outExitPos, outwardN, customMask)) {
            VisibilityResult touchOk;
            float touchFacing = max(max(dot(outwardN, dirToLight), dot(outwardN, probeDir)), 0.18);
            touchOk.transmittance = float3(pow(touchFacing, 0.45));
            touchOk.waterHitT = -1.0;
            touchOk.blockerId = 0u;
            touchOk.blockerDistance = -1.0;
            return touchOk;
        }
    }

    // Seal concave interior room corners where builders omit the hidden outer corner block:
    // a 90-degree perpendicular exit must have clear exterior air on the front side of hitPos.
    if (dot(outwardN, -geoN) < 0.25) {
        float perpDist = max(dot(outExitPos - hitPos, outwardN), 0.0);
        if (!sharcSegmentClearInline(hitPos + geoN * 0.02, outwardN, perpDist + 0.03)) {
            return blockedRes;
        }
    }

    float3 exitStart = outExitPos + outwardN * 0.015;
    float3 remDir = lightDir;
    float remDist = 10000.0;
    if (!isDirectional) {
        float3 toRem = targetPos - exitStart;
        remDist = length(toRem);
        if (remDist <= 0.025) {
            float directNdl = max(0.0, dot(outwardN, dirToLight));
            if (directNdl <= 0.002) return blockedRes;
            VisibilityResult directOk;
            directOk.transmittance = float3(pow(directNdl, 0.65));
            directOk.waterHitT = -1.0;
            directOk.blockerId = 0u;
            directOk.blockerDistance = -1.0;
            return directOk;
        }
        remDir = toRem / remDist;
        // Stop strictly short of targetPos so farVis never self-occludes on the emitter's own face.
        remDist = max(remDist - 0.015, remDist * 0.990);
    }

    // Physical entry irradiance on the sunlit/lit exit surface: shaded back/side exits inject zero energy.
    float exitNdl = max(0.0, dot(outwardN, remDir));
    if (exitNdl <= 0.002) {
        return blockedRes;
    }
    VisibilityResult farVis = visibilityInline(exitStart, remDir, remDist, pixel, isDirectional, customMask);
    farVis.transmittance *= pow(exitNdl, 0.72);
    return farVis;
}

// Directional sunlight volumetric solid SSS visibility wrapper.
#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
public VisibilityResult visibilitySssSolidInline(float3 hitPos, float3 geoN, float3 lightDir, float tmax,
                                                 float maxPenetration, float sssUnit, uint2 pixel,
                                                 uint frameIndex, uint salt,
                                                 out float outThickness, out float3 outExitPos) {
    bool isDir = tmax > 500.0;
    float3 targetPos = isDir ? float3(0.0) : (hitPos + lightDir * tmax);
    return visibilitySssSolidCoreInline(hitPos, geoN, lightDir, isDir, targetPos, maxPenetration,
            sssUnit, pixel, frameIndex, salt, 0u, outThickness, outExitPos);
}

// Local emissive-block / handheld / dropped-light volumetric solid SSS visibility wrapper.
#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
public VisibilityResult visibilitySssSolidLocalInline(float3 hitPos, float3 geoN, float3 targetPos,
                                                      float maxPenetration, float sssUnit, uint2 pixel,
                                                      uint frameIndex, uint salt, uint customMask,
                                                      out float outThickness, out float3 outExitPos) {
    return visibilitySssSolidCoreInline(hitPos, geoN, float3(0.0, 1.0, 0.0), false, targetPos,
            maxPenetration, sssUnit, pixel, frameIndex, salt, customMask, outThickness, outExitPos);
}

bool sharcTapNeedsClearance(float3 centerRad, float3 tapRad) {
    float3 diff = abs(centerRad - tapRad);
    float maxDiff = max(diff.x, max(diff.y, diff.z));
    float peak = max(max(centerRad.x, max(centerRad.y, centerRad.z)),
            max(tapRad.x, max(tapRad.y, tapRad.z)));
    // 14% relative contrast threshold skips redundant clearance RayQueries across smooth
    // open-surface gradients & 1-SPP noise while the +1e-5 floor keeps dark enclosed rooms
    // 100% sealed against even dim exterior/corridor leakage.
    return maxDiff > peak * 0.14 + 1.0e-5;
}

// Geometry-guarded 4-tap tangent-plane bilinear pure-indirect SHaRC lookup.
// Keeps smooth C0 continuity across open walls/floors while rejecting any neighbor voxel separated
// by a perpendicular room wall, floor, ceiling, corner pillar, or closed door (zero enclosed-room
// perimeter light leaks).
// Kept inlined (never [noinline]): single callsite in Pass B1 (50% of diffuse pixels); outlining
// saves zero code size while causing 74% Branch Resolving stalls on its indirect RET.
public bool sharcReadIndirectIrradBilinearGuarded(uint64_t configAddr, uint centerSlot,
                                                  float3 hitPos, float3 geoN, float3 camOffset,
                                                  out float3 outIrradiance) {
    outIrradiance = float3(0.0, 0.0, 0.0);
    if (configAddr == 0 || centerSlot == SHARC_INVALID_SLOT) return false;

    SharcConfig cfg = ConstPtr<SharcConfig>(configAddr)[0];
    uint mask = cfg.params.x;
    if (mask == 0u || cfg.hashKeysAddr == 0 || cfg.indResolvedAddr == 0) {
        return false;
    }
    uint minCount = max(cfg.params.z, SHARC_MIN_INDIRECT_SAMPLES);
    ConstPtr<uint4> indResolved = ConstPtr<uint4>(cfg.indResolvedAddr);

    uint4 cRes = indResolved[centerSlot];
    if ((cRes.w & 0xffffu) < minCount) return false;
    float3 cRad = asfloat(cRes.xyz);
    if (!all(isfinite(cRad))) return false;
    cRad = max(cRad, float3(0.0, 0.0, 0.0));

    uint lod = sharcComputeLod(length(hitPos - camOffset));
    uint nBin = sharcNormalBin(geoN);
    float vSize = 0.5 * exp2(float(lod));
    float3 shifted = hitPos + geoN * (0.01 * vSize);
    float3 relPos;
    int3 originOffset;
    if (lod == 0u) {
        relPos = shifted * 2.0;
        originOffset = cfg.worldOrigin.xyz << 1;
    } else {
        int shift = int(lod - 1u);
        int remMask = (1 << shift) - 1;
        int3 rem = cfg.worldOrigin.xyz & int3(remMask, remMask, remMask);
        relPos = (shifted + float3(rem)) / vSize;
        originOffset = cfg.worldOrigin.xyz >> shift;
    }
    float3 baseF = floor(relPos);
    int3 vCoord = int3(baseF) + originOffset;
    float3 f = relPos - baseF;

    int3 axisU, axisV;
    float fU, fV;
    if (nBin < 2u) {
        axisU = int3(0, 1, 0); fU = f.y;
        axisV = int3(0, 0, 1); fV = f.z;
    } else if (nBin < 4u) {
        axisU = int3(1, 0, 0); fU = f.x;
        axisV = int3(0, 0, 1); fV = f.z;
    } else {
        axisU = int3(1, 0, 0); fU = f.x;
        axisV = int3(0, 1, 0); fV = f.y;
    }

    int stepU = fU < 0.5 ? -1 : 1;
    int stepV = fV < 0.5 ? -1 : 1;
    float wU = abs(fU - 0.5);
    float wV = abs(fV - 0.5);

    float w00 = (1.0 - wU) * (1.0 - wV);
    float3 sumRad = cRad * w00;
    float sumW = w00;

    ConstPtr<uint> keys = ConstPtr<uint>(cfg.hashKeysAddr);
    int3 off10 = axisU * stepU;
    int3 off01 = axisV * stepV;
    float w10 = wU * (1.0 - wV);
    float w01 = (1.0 - wU) * wV;
    float w11 = wU * wV;

    float3 clearOrigin = hitPos + geoN * 0.02;
    float distU = (min(fU, 1.0 - fU) + 0.5) * vSize;
    float distV = (min(fV, 1.0 - fV) + 0.5) * vSize;
    bool testedU = false, clearU = true;
    bool testedV = false, clearV = true;

    if (w10 > 0.005) {
        uint s10 = sharcQuerySlotDirect(keys, vCoord + off10, nBin, lod, mask);
        if (s10 != SHARC_INVALID_SLOT) {
            uint4 res10 = indResolved[s10];
            if ((res10.w & 0xffffu) >= minCount) {
                float3 r = asfloat(res10.xyz);
                if (all(isfinite(r))) {
                    r = max(r, float3(0.0, 0.0, 0.0));
                    if (sharcTapNeedsClearance(cRad, r)) {
                        clearU = sharcSegmentClearInline(clearOrigin, float3(off10), distU);
                        testedU = true;
                    }
                    if (clearU) {
                        sumRad += r * w10;
                        sumW += w10;
                    }
                }
            }
        }
    }
    if (w01 > 0.005) {
        uint s01 = sharcQuerySlotDirect(keys, vCoord + off01, nBin, lod, mask);
        if (s01 != SHARC_INVALID_SLOT) {
            uint4 res01 = indResolved[s01];
            if ((res01.w & 0xffffu) >= minCount) {
                float3 r = asfloat(res01.xyz);
                if (all(isfinite(r))) {
                    r = max(r, float3(0.0, 0.0, 0.0));
                    if (sharcTapNeedsClearance(cRad, r)) {
                        clearV = sharcSegmentClearInline(clearOrigin, float3(off01), distV);
                        testedV = true;
                    }
                    if (clearV) {
                        sumRad += r * w01;
                        sumW += w01;
                    }
                }
            }
        }
    }
    if (w11 > 0.01 && clearU && clearV) {
        uint s11 = sharcQuerySlotDirect(keys, vCoord + off10 + off01, nBin, lod, mask);
        if (s11 != SHARC_INVALID_SLOT) {
            uint4 res11 = indResolved[s11];
            if ((res11.w & 0xffffu) >= minCount) {
                float3 r = asfloat(res11.xyz);
                if (all(isfinite(r))) {
                    r = max(r, float3(0.0, 0.0, 0.0));
                    bool clearDiag = true;
                    if (sharcTapNeedsClearance(cRad, r)) {
                        if (!testedU) {
                            clearU = sharcSegmentClearInline(clearOrigin, float3(off10), distU);
                        }
                        if (clearU && !testedV) {
                            clearV = sharcSegmentClearInline(clearOrigin, float3(off01), distV);
                        }
                        clearDiag = clearU && clearV;
                        if (clearDiag) {
                            float3 diagVec = float3(off10) * distU + float3(off01) * distV;
                            float diagLen = length(diagVec);
                            clearDiag = sharcSegmentClearInline(clearOrigin, diagVec / max(diagLen, 1.0e-5), diagLen);
                        }
                    }
                    if (clearDiag) {
                        sumRad += r * w11;
                        sumW += w11;
                    }
                }
            }
        }
    }

    outIrradiance = sumRad / max(sumW, 1.0e-6);
    return true;
}
