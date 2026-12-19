// Dedicated shadow any-hit shader (SBT_SHADOW groups: terrain cutout/translucent/water,
// non-opaque entities, and LOD meshes). Uses the compact 12B ShadowPayload (no closest-hit stage).
// Cutout paths alpha-test without ray-cone mip coverage; water/translucent/dielectric hits attenuate
// payload.transmittance and call IgnoreHit() to keep walking toward the light.
import world_common;
import world_push;
import anyhit_common;
import math;
import lod;
import lod_math;
import lighting_probe_math;

[[vk::push_constant]] WorldPushConstants pc;

[[vk::binding(2, 0)]] Sampler2D blockAlbedoAtlas;
[[vk::binding(0, 1)]] Sampler2D entityAlbedoTex[];

[shader("anyhit")]
void main(inout ShadowPayload payload, in BuiltInTriangleIntersectionAttributes attr) {
    uint pid = PrimitiveIndex();
    float2 attribs = attr.barycentrics;
    float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);

    uint instanceKind = InstanceID() & (ENTITY_BIT | PARTICLE_BIT);
    if(isLodInstance(InstanceID())){
        LodPrimitive prim;
        if(!lodLoad(worldPush,InstanceID(),pid,prim)){IgnoreHit();return;}
        float3 outward=lodFaceNormal(prim.surface&7u);
        if(lodNearCovered(worldPush,WorldRayOrigin()+WorldRayDirection()*RayTCurrent(),outward)){IgnoreHit();return;}
        if(lodMaterial(prim.surface)==12u){
            payload.transmittance*=half3(lerp(float3(1.0),lodAlbedo(prim,bary),WATER_SHADOW_TINT));
            payload.waterHitT=payload.waterHitT<0?RayTCurrent():min(payload.waterHitT,RayTCurrent());
            IgnoreHit();
            return;
        }
#ifdef CAUSTICA_LIGHTING_PROBE
        if (payload.blockerId == SHADOW_PROBE_UNTESTED) {
            payload.blockerId = InstanceID();
            payload.blockerDistance = RayTCurrent();
        }
#endif
        return;
    }
    if (instanceKind != 0u) {
        EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[InstanceID() & IDX_MASK];
        pid += g.triBase[GeometryIndex()];
        Prim epr = ConstPtr<Prim>(g.primAddr)[pid];
        if ((epr.flags & (ENTITY_LIGHTNING_FLAG | WEATHER_RAIN_FLAG)) != 0u) {
            // Lightning emitters and rain streaks never occlude shadow/visibility rays.
            IgnoreHit();
            return;
        }
        float2 uv = entityTriangleUv(g, pid, bary);
        int texSlot = int(epr.tint.w + 0.5);
        float4 texel = entityAlbedoTex[NonUniformResourceIndex(texSlot)].SampleLevel(uv, 0.0);
        MaterialHeader materialHeader = ConstPtr<MaterialHeader>(pc.materialTableAddr)[epr.materialId];
        bool stochasticAlpha = (materialHeader.features & MATERIAL_FEATURE_STOCHASTIC_ALPHA) != 0u;
        if (!entityAlphaAccepts(texel, epr, stochasticAlpha,
                DispatchRaysIndex().xy, pc.frameIndex, pid, InstanceID(), RayTCurrent())) {
            IgnoreHit();
            return;
        }

        // Non-opaque entities accept opaque texels or tint/pass through dielectrics and water.
        if (instanceKind == ENTITY_BIT && materialHeader.model == MATERIAL_DIELECTRIC) {
            float3 tint = lerp(float3(1.0, 1.0, 1.0),
                    srgbToLinear(texel.rgb) * epr.tint.rgb, texel.a);
            payload.transmittance *= half3(tint * clamp(materialHeader.params.w, 0.0, 1.0));
            IgnoreHit();
            return;
        }
        if (instanceKind == ENTITY_BIT && materialHeader.model == MATERIAL_WATER) {
            float3 tint = srgbToLinear(texel.rgb) * epr.tint.rgb;
            payload.transmittance *= half3(shadowWaterTint(tint) * clamp(materialHeader.params.w, 0.0, 1.0));
            recordWaterCrossing(payload.waterHitT, RayTCurrent());
            IgnoreHit();
            return;
        }
        return;
    }

    Section sec = ConstPtr<Section>(pc.tableAddr)[InstanceID()];
    uint bucket = GeometryIndex();
    uint tri = pid + sec.triBase[bucket];

    if (bucket == BUCKET_WATER) {
        TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
        payload.transmittance *= half3(shadowWaterTint(pr.tint.rgb));
        recordWaterCrossing(payload.waterHitT, RayTCurrent());
        IgnoreHit();
        return;
    }

    if (bucket == BUCKET_TRANSLUCENT) {
        TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
        MaterialHeader materialHeader = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];
        payload.transmittance *= half3(shadowTranslucentTransmittance(
                materialHeader.average.rgb, pr.tint.rgb, materialHeader.average.a));
        IgnoreHit();
        return;
    }

    ConstPtr<float2> uvs = ConstPtr<float2>(sec.uvAddr);
    float2 uv = bary.x * uvs[3u * tri + 0u] + bary.y * uvs[3u * tri + 1u] + bary.z * uvs[3u * tri + 2u];
    float centerAlpha = blockAlbedoAtlas.SampleLevel(uv, 0.0).a;
    if (centerAlpha < ALPHA_CUTOFF) {
        IgnoreHit();
    }
}
