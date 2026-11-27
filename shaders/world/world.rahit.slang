// Any-hit alpha/tint handling. Radiance rays only invoke this for true alpha cutout. Shadow rays invoke it
// for cutout, translucent, and water buckets so those materials can pass/tint sunlight without closest-hit.
//  * terrain (per-section): InstanceID() indexes the section table → uv buffers, interpolate the atlas
//    UV, discard below the cutoff (leaves/grass/glass see-through).
//  * entity (ENTITY_BIT): InstanceID() (low bits) indexes the entity geometry table → interpolate the
//    entity UV, sample the per-prim bindless entity texture, discard transparent texels (so entity
//    cutout — hat/jacket overlays, eyes, capes, … — is see-through). Accepted hits fall through to the
//    closest-hit. Opaque entity geometry bypasses this shader; every alpha/transmissive material shares
//    one non-opaque geometry and routes here through its SBT record.
//
// Radiance and shadow rays share the exact Payload ABI, as Vulkan requires for every stage reachable by
// a trace. Shadow traversal uses albedo.rgb as accumulated transmittance and hitT as the nearest-water
// crossing; radiance cutout paths do not touch either field.
import world_common;
import math;
import rain_streak;
import lod;
import lod_math;
import lighting_probe_math;
import cutout_coverage;

[[vk::push_constant]] WorldPushConstants pc;

[[vk::binding(2, 0)]] Sampler2D blockAlbedoAtlas;
[[vk::binding(0, 1)]] Sampler2D entityAlbedoTex[];

static const float ALPHA_CUTOFF = 0.5;        // terrain (matches the cutout block models)
static const float ENTITY_ALPHA_CUTOFF = 0.1; // entities: only discard near-fully-transparent texels
// Faint baseline extinction added to every translucent hit regardless of its color, so perfectly clear
// glass/ice still dims a shadow ray a little instead of being fully invisible to it (real glass isn't a
// perfect transmitter either). Additive with the color-derived extinction below, not a floor/clamp — a
// tinted pane still absorbs its own color on top of this.
static const float TRANSLUCENT_NEUTRAL_EXTINCTION = 0.15;
static const float WATER_SHADOW_TINT = WATER_INTERFACE_SHADOW_TINT;

// Progressive 8x8 blue-noise-style alpha threshold pattern, with a golden-ratio temporal rotation. This keeps
// translucent entity hits stochastic, but trades per-pixel white noise for a stable spatial distribution
// that temporal upscaling can integrate with less sparkle.
static const float ALPHA_DITHER_8X8[64] = {
    0.281250, 0.968750, 0.375000, 0.859375, 0.250000, 0.937500, 0.406250, 0.812500,
    0.593750, 0.187500, 0.734375, 0.046875, 0.578125, 0.218750, 0.703125, 0.015625,
    0.453125, 0.765625, 0.328125, 0.921875, 0.484375, 0.796875, 0.343750, 0.890625,
    0.640625, 0.093750, 0.546875, 0.156250, 0.671875, 0.078125, 0.515625, 0.125000,
    0.265625, 0.953125, 0.421875, 0.828125, 0.296875, 0.984375, 0.390625, 0.843750,
    0.562500, 0.234375, 0.687500, 0.000000, 0.609375, 0.203125, 0.718750, 0.031250,
    0.468750, 0.781250, 0.359375, 0.875000, 0.437500, 0.750000, 0.312500, 0.906250,
    0.656250, 0.062500, 0.500000, 0.140625, 0.625000, 0.109375, 0.531250, 0.171875
};

float alphaDitherThreshold(uint salt) {
    uint2 p = (DispatchRaysIndex().xy + uint2(salt * 3u, salt * 5u)) & uint2(7u, 7u);
    float base = ALPHA_DITHER_8X8[int(p.y * 8u + p.x)];
    return frac(base + float((pc.frameIndex + salt) & 255u) * 0.61803398875);
}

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
        WorldPush push=ConstPtr<WorldPush>(pc.worldPushAddr)[0];
        LodPrimitive prim;
        if(!lodLoad(push,InstanceID(),pid,prim)){IgnoreHit();return;}
        float3 outward=lodFaceNormal(prim.surface&7u);
        // DH's raster terrain is one-sided. Its open column/section skirts must
        // not become visible surfaces from behind in ordinary radiance/guide rays.
        // Water keeps both crossings; shadow traversal keeps its existing rule.
        bool shadowRay = (RayFlags() & RAY_FLAG_SKIP_CLOSEST_HIT_SHADER) != 0u;
        if(!shadowRay && lodMaterial(prim.surface)!=12u
                && dot(outward,WorldRayDirection())>0.0){IgnoreHit();return;}
        if(lodNearCovered(push,WorldRayOrigin()+WorldRayDirection()*RayTCurrent(),outward)){IgnoreHit();return;}
        if(shadowRay && lodMaterial(prim.surface)==12u){
            payload.albedo*=half3(lerp(float3(1.0),lodAlbedo(prim,bary),WATER_SHADOW_TINT));
            payload.hitT=payload.hitT<0?RayTCurrent():min(payload.hitT,RayTCurrent());
            IgnoreHit();
            return;
        }
        if (shadowRay && payload.roughMetal == SHADOW_PROBE_UNTESTED) {
            payload.roughMetal = InstanceID();
            payload.emissionSss = asuint(RayTCurrent());
        }
        return;
    }
    if (instanceKind != 0u) {
        EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[InstanceID() & IDX_MASK];
        pid += g.triBase[GeometryIndex()];
        ConstPtr<uint> indices = ConstPtr<uint>(g.idxAddr);
        ConstPtr<float2> uvs = ConstPtr<float2>(g.uvAddr);
        uint i0 = indices[3u * pid + 0u];
        uint i1 = indices[3u * pid + 1u];
        uint i2 = indices[3u * pid + 2u];
        float2 uv = bary.x * uvs[i0] + bary.y * uvs[i1] + bary.z * uvs[i2];
        Prim epr = ConstPtr<Prim>(g.primAddr)[pid];
        if ((epr.flags & ENTITY_LIGHTNING_FLAG) != 0u) {
            // Light itself does not block shadow/visibility rays. No texture lookup is valid here.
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
                WorldPush weatherPush = ConstPtr<WorldPush>(pc.worldPushAddr)[0];
                float coverage = rainStreakAlpha(uv) * saturate(asfloat(epr.aux0));
                float3 color = rainLayerColor(weatherPush.weatherColor.xyz,
                        weatherPush.lightRadiance.xyz, epr.tint.rgb);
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
        static const uint WEATHER_ALPHA_FLAG = 1u << 30u;
        if ((epr.flags & WEATHER_ALPHA_FLAG) != 0u) {
            texel.a *= clamp(asfloat(epr.aux0), 0.0, 1.0);
        }
        if (stochasticAlpha) {
            uint salt = pid * 1664525u
                    ^ (InstanceID() & IDX_MASK) * 1013904223u
                    ^ asuint(RayTCurrent());
            if (alphaDitherThreshold(salt) >= clamp(texel.a, 0.0, 1.0)) {
                IgnoreHit();
            }
        } else if (texel.a < ENTITY_ALPHA_CUTOFF) {
            IgnoreHit();
        }

        // Radiance rays accept the surface and continue to closest-hit. Shadow rays use the same material
        // model here so entity dielectrics transmit instead of becoming opaque shadow blockers.
        bool shadowRay = (RayFlags() & RAY_FLAG_SKIP_CLOSEST_HIT_SHADER) != 0u;
        if (instanceKind == ENTITY_BIT && shadowRay && materialHeader.model == MATERIAL_DIELECTRIC) {
            float3 tint = lerp(float3(1.0, 1.0, 1.0),
                    srgbToLinear(texel.rgb) * epr.tint.rgb, texel.a);
            payload.albedo *= half3(tint * clamp(materialHeader.params.w, 0.0, 1.0));
            IgnoreHit();
        }
        if (instanceKind == ENTITY_BIT && shadowRay && materialHeader.model == MATERIAL_WATER) {
            float3 tint = srgbToLinear(texel.rgb) * epr.tint.rgb;
            payload.albedo *= half3(lerp(float3(1.0, 1.0, 1.0), tint, WATER_SHADOW_TINT)
                    * clamp(materialHeader.params.w, 0.0, 1.0));
            payload.hitT = payload.hitT < 0.0 ? RayTCurrent() : min(payload.hitT, RayTCurrent());
            IgnoreHit();
        }
        return;
    }

    Section sec = ConstPtr<Section>(pc.tableAddr)[InstanceID()];
    uint bucket = GeometryIndex();
    uint tri = pid + sec.triBase[bucket];

    // Water radiance rays use a closest-hit-only SBT record. Shadow rays run this record: tint sunlight by
    // the biome water color, then keep walking so submerged terrain is lit by colored transmission.
    if (bucket == BUCKET_WATER) {
        TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
        payload.albedo *= half3(lerp(float3(1.0, 1.0, 1.0), pr.tint.rgb, WATER_SHADOW_TINT));
        // Record the NEAREST water crossing (any-hit order is arbitrary) in the shadow payload's hitT
        // lane. For an underwater shading point this is the exit point of its sun shadow ray, where
        // world.rgen evaluates the wave-refraction caustic. visibility() seeds the -1 sentinel.
        payload.hitT = payload.hitT < 0.0 ? RayTCurrent() : min(payload.hitT, RayTCurrent());
        IgnoreHit();
    }

    // Translucent radiance rays use a closest-hit-only SBT record; shadow rays tint and pass through here.
    // This doesn't touch the atlas at all: a shadow ray only needs the pane's overall tint/opacity, so
    // MaterialHeader carries a precomputed whole-sprite average {r,g,b,a}; per-primitive biome tint is
    // applied here. The average is compiled once per resource epoch rather than copied per triangle.
    //
    // Modeled as Beer-Lambert absorption (matching the water medium in world.rgen): a per-channel
    // extinction derived from how dark the average is, scaled by the average alpha (how much of the
    // sprite is glass-colorant vs. see-through frame), so saturated panes darken transmitted light
    // non-linearly. Multiplying into payload.albedo compounds correctly across stacked panes.
    if (bucket == BUCKET_TRANSLUCENT) {
        TerrainPrim pr = ConstPtr<TerrainPrim>(sec.primAddr)[tri];
        MaterialHeader materialHeader = ConstPtr<MaterialHeader>(pc.materialTableAddr)[pr.materialId];
        float3 avgColor = max(materialHeader.average.rgb * pr.tint.rgb,
                float3(1.0e-3, 1.0e-3, 1.0e-3));
        float3 colorExtinction = max(-log(avgColor), float3(0.0, 0.0, 0.0));
        // The neutral floor is a flat per-hit dimming, NOT scaled by alpha: vanilla clear glass has a low
        // natural alpha, so folding it into the alpha-scaled term crushed it to near-zero for exactly the
        // white/clear-glass case it's meant to cover.
        payload.albedo *= half3(exp(-colorExtinction * materialHeader.average.a - TRANSLUCENT_NEUTRAL_EXTINCTION));
        IgnoreHit();
    }

    // Cutout geometry: alpha from the atlas. PrimitiveIndex() restarts at 0 per geometry, so re-add this
    // bucket's triangle base to index the section's packed corner-UV array (3 UVs per triangle).
    ConstPtr<float2> uvs = ConstPtr<float2>(sec.uvAddr);
    float2 uv0 = uvs[3u * tri + 0u];
    float2 uv1 = uvs[3u * tri + 1u];
    float2 uv2 = uvs[3u * tri + 2u];
    float2 uv = bary.x * uv0 + bary.y * uv1 + bary.z * uv2;
    float centerAlpha = blockAlbedoAtlas.SampleLevel(uv, 0.0).a;
    bool visible = centerAlpha >= ALPHA_CUTOFF;
    // Only radiance/guide rays have a meaningful ray cone. Keep shadow, water,
    // entity and translucent handling identical. Host forbids this flag with OMM.
    if (bucket == BUCKET_CUTOUT && (RayFlags() & RAY_FLAG_SKIP_CLOSEST_HIT_SHADER) == 0u
            && !rainQuery) {
        WorldPush push = ConstPtr<WorldPush>(pc.worldPushAddr)[0];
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
