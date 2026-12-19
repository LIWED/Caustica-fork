// Inline VK_KHR_ray_query shadow/visibility traversal matching world_shadow.rahit semantics.
// Used by Pass B1 (world_direct.comp) so bounce-0 direct lighting runs as a pure compute shader
// with zero RT pipeline continuation splits, zero RT scheduler overhead, and hardware-terminated
// opaque shadow queries (including VK_EXT_opacity_micromap micro-triangles).
module shadow_query;

import world_common;
import world_core;
import anyhit_common;
import math;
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

#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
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

    RayQuery<RAY_FLAG_ACCEPT_FIRST_HIT_AND_END_SEARCH> rq;
    rq.TraceRayInline(topLevelAS, RAY_FLAG_ACCEPT_FIRST_HIT_AND_END_SEARCH, mask, ray);

    half3 transmittance = half3(1.0h, 1.0h, 1.0h);
    float waterHitT = -1.0;

    while (rq.Proceed()) {
        if (rq.CandidateType() != CANDIDATE_NON_OPAQUE_TRIANGLE) continue;

        uint instId = rq.CandidateInstanceID();
        uint pid = rq.CandidatePrimitiveIndex();
        uint geomIdx = rq.CandidateGeometryIndex();
        float2 attribs = rq.CandidateTriangleBarycentrics();
        float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
        float hitT = rq.CandidateTriangleRayT();

#ifndef CAUSTICA_NEAR_ONLY
        if (isLodInstance(instId)) {
            LodPrimitive prim;
            if (!lodLoad(worldPush, instId, pid, prim)) continue;
            float3 outward = lodFaceNormal(prim.surface & 7u);
            if (lodNearCovered(worldPush, origin + dir * hitT, outward)) continue;
            if (lodMaterial(prim.surface) == 12u) {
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
