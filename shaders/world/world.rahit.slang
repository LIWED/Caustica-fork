// Radiance/guide/rain any-hit handling (SBT_RADIANCE groups: terrain cutout, non-opaque entities/
// particles, and LOD meshes). Shadow rays invoke dedicated world_shadow.rahit with ShadowPayload.
import world_common;
import world_push;
import anyhit_common;
import math;
import rain_streak;
import lod;
import lod_math;
import cutout_coverage;

[[vk::push_constant]] WorldPushConstants pc;

[[vk::binding(2, 0)]] Sampler2D blockAlbedoAtlas;
[[vk::binding(0, 1)]] Sampler2D entityAlbedoTex[];

[shader("anyhit")]
void main(inout Payload payload, in BuiltInTriangleIntersectionAttributes attr) {
    uint pid = PrimitiveIndex();
    float2 attribs = attr.barycentrics;
    float3 bary = float3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);

    uint instanceKind = InstanceID() & (ENTITY_BIT | PARTICLE_BIT);
    bool rainQuery = (payload.flags & PAYLOAD_RAIN_QUERY) != 0u;
    if (rainQuery && instanceKind != PARTICLE_BIT) {
        IgnoreHit();
        return;
    }
    if(isLodInstance(InstanceID())){
        LodPrimitive prim;
        if(!lodLoad(worldPush,InstanceID(),pid,prim)){IgnoreHit();return;}
        float3 outward=lodFaceNormal(prim.surface&7u);
        // DH's raster terrain is one-sided. Its open column/section skirts must
        // not become visible surfaces from behind in ordinary radiance/guide rays.
        // Water keeps both crossings.
        if(lodMaterial(prim.surface)!=12u
                && dot(outward,WorldRayDirection())>0.0){IgnoreHit();return;}
        if(lodNearCovered(worldPush,WorldRayOrigin()+WorldRayDirection()*RayTCurrent(),outward)){IgnoreHit();return;}
        return;
    }
    if (instanceKind != 0u) {
        EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[InstanceID() & IDX_MASK];
        pid += g.triBase[GeometryIndex()];
        float2 uv = entityTriangleUv(g, pid, bary);
        Prim epr = ConstPtr<Prim>(g.primAddr)[pid];
        if ((epr.flags & ENTITY_LIGHTNING_FLAG) != 0u) {
            if ((RayFlags() & RAY_FLAG_SKIP_CLOSEST_HIT_SHADER) != 0u) IgnoreHit();
            return;
        }
        int texSlot = int(epr.tint.w + 0.5);
        bool rain = (epr.flags & WEATHER_RAIN_FLAG) != 0u;
        if (rainQuery && !rain) {
            IgnoreHit();
            return;
        }
        if (rain) {
            if (rainQuery) {
                float coverage = rainStreakAlpha(uv) * saturate(asfloat(epr.aux0));
                float3 color = rainLayerColor(worldPush.weatherColor.xyz,
                        worldPush.lightRadiance.xyz, epr.tint.rgb);
                float4 layer = rainLayerAccumulate(float4(asfloat(payload.roughMetal),
                        asfloat(payload.emissionSss), asfloat(payload.iorTransmission), payload.hitT),
                        color, coverage);
                payload.roughMetal = asuint(layer.x);
                payload.emissionSss = asuint(layer.y);
                payload.iorTransmission = asuint(layer.z);
                payload.hitT = layer.w;
            }
            // Background and guides always continue through rain. Only the bounded auxiliary
            // query collects its coverage; snow and ordinary particles keep their material path.
            IgnoreHit();
            return;
        }
        float4 texel = entityAlbedoTex[NonUniformResourceIndex(texSlot)].SampleLevel(uv, 0.0);
        MaterialHeader materialHeader = ConstPtr<MaterialHeader>(pc.materialTableAddr)[epr.materialId];
        bool stochasticAlpha = (materialHeader.features & MATERIAL_FEATURE_STOCHASTIC_ALPHA) != 0u;
        if (!entityAlphaAccepts(texel, epr, stochasticAlpha,
                DispatchRaysIndex().xy, pc.frameIndex, pid, InstanceID(), RayTCurrent())) {
            IgnoreHit();
        }
        return;
    }

    Section sec = ConstPtr<Section>(pc.tableAddr)[InstanceID()];
    uint bucket = GeometryIndex();
    uint tri = pid + sec.triBase[bucket];

    // Cutout geometry: alpha from the atlas. PrimitiveIndex() restarts at 0 per geometry, so re-add this
    // bucket's triangle base to index the section's packed corner-UV array (3 UVs per triangle).
    float2 uv0, uv1, uv2;
    float2 uv = triangleUv(sec.uvAddr, tri, bary, uv0, uv1, uv2);
    float centerAlpha = blockAlbedoAtlas.SampleLevel(uv, 0.0).a;
    bool visible = centerAlpha >= ALPHA_CUTOFF;
    // Only radiance/guide rays have a meaningful ray cone. Host forbids this flag with OMM.
    if (bucket == BUCKET_CUTOUT && (RayFlags() & RAY_FLAG_SKIP_CLOSEST_HIT_SHADER) == 0u
            && !rainQuery) {
        ConstantBuffer<WorldPush> push = worldPush;
        if ((push.flags & 2u) != 0u) {
            TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
            MaterialHeader header = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];
            uint width, height;
            blockAlbedoAtlas.GetDimensions(width, height);
            float2 atlasSize = float2(width, height);
            float2 lower, upper;
            float footprint = cutoutFootprint(unpackHalf2(payload.rayCone), RayTCurrent(), atlasSize,
                    HitTriangleVertexPosition(0), HitTriangleVertexPosition(1), HitTriangleVertexPosition(2),
                    uv0, uv1, uv2);
            if (isfinite(footprint) && footprint > 1.0
                    && cutoutSpriteBounds(header.albedoUv, atlasSize, uv, lower, upper)) {
                // The same pixel/primitive/frame gets the same stratified samples
                // in guide and radiance traversal. A different primitive gets a
                // separate sequence so overlapping leaves do not share opacity.
                uint2 pixel = DispatchRaysIndex().xy;
                uint seed = pixel.x * 1973u ^ pixel.y * 9277u
                        ^ InstanceID() * 26699u ^ tri * 31847u ^ pc.frameIndex * 1013904223u;
                float4 taps;
                [unroll]
                for (uint k = 0u; k < 4u; ++k) {
                    float jx = rndf(seed);
                    float jy = rndf(seed);
                    float2 tapUv = cutoutTapUv(uv, footprint, atlasSize, lower, upper, k, float2(jx,jy));
                    taps[k] = blockAlbedoAtlas.SampleLevel(tapUv, 0.0).a;
                }
                visible = cutoutCoverageAccept(cutoutCoverage(centerAlpha, taps, footprint), rndf(seed));
            }
        }
    }
    if (!visible) {
        IgnoreHit();
    }
}
