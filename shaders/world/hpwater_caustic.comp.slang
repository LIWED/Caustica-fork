// HPWater 2-cascade photon-splatting caustic compute pass upgraded for Caustica Vulkan Ray Tracing.
// Replaces HDRP's shadow-atlas 16-step depth raymarch with exact hardware VK_KHR_ray_query against
// topLevelAS, supporting:
//  - Exact shadow occlusion onto the water surface (trees, bridges, overhangs, leaves).
//  - Live synchronization with HPWater's 2D Wave Equation ripples, ambient swell, and rain impacts.
//  - Physical RGB 3-wavelength spectral dispersion (eta_R / eta_G / eta_B) intersected with the true
//    3D underwater receiver tangent plane (flat seabed, slanted banks, and vertical walls/pillars).
//  - 2x2 bilinear atomic InterlockedAdd splatting for zero-flicker energy-conserving focus.
import world_common;
import world_core;
import world_push;
import anyhit_common;
import hpwater;

[[vk::binding(2, 0)]] Sampler2D blockAlbedoAtlas;

static const uint CAUSTIC_CULL_MASK = 0x01u; // near terrain + solid entities (excludes viewmodel & rain)

void splatBilinear(DevicePtr<uint> accum, uint cascadeIdx, float2 uv, float weight) {
    if (weight <= 0.0) return;
    if (uv.x < 0.0 || uv.x >= 1.0 || uv.y < 0.0 || uv.y >= 1.0) return;

    float2 tc = uv * float(HPWATER_CASCADE_RES) - 0.5;
    int2 base = int2(floor(tc));
    float2 f = frac(tc);

    float w00 = (1.0 - f.x) * (1.0 - f.y);
    float w10 = f.x * (1.0 - f.y);
    float w01 = (1.0 - f.x) * f.y;
    float w11 = f.x * f.y;

    uint xOff = cascadeIdx * HPWATER_CASCADE_RES;
    int res = int(HPWATER_CASCADE_RES);

    uint q00 = uint(round(weight * w00 * HPWATER_CAUSTIC_SCALE));
    uint q10 = uint(round(weight * w10 * HPWATER_CAUSTIC_SCALE));
    uint q01 = uint(round(weight * w01 * HPWATER_CAUSTIC_SCALE));
    uint q11 = uint(round(weight * w11 * HPWATER_CAUSTIC_SCALE));

    if (q00 > 0u && base.x >= 0 && base.x < res && base.y >= 0 && base.y < res) {
        InterlockedAdd(accum[uint(base.y) * HPWATER_ATLAS_WIDTH + xOff + uint(base.x)], q00);
    }
    if (q10 > 0u && base.x + 1 >= 0 && base.x + 1 < res && base.y >= 0 && base.y < res) {
        InterlockedAdd(accum[uint(base.y) * HPWATER_ATLAS_WIDTH + xOff + uint(base.x + 1)], q10);
    }
    if (q01 > 0u && base.x >= 0 && base.x < res && base.y + 1 >= 0 && base.y + 1 < res) {
        InterlockedAdd(accum[uint(base.y + 1) * HPWATER_ATLAS_WIDTH + xOff + uint(base.x)], q01);
    }
    if (q11 > 0u && base.x + 1 >= 0 && base.x + 1 < res && base.y + 1 >= 0 && base.y + 1 < res) {
        InterlockedAdd(accum[uint(base.y + 1) * HPWATER_ATLAS_WIDTH + xOff + uint(base.x + 1)], q11);
    }
}

float2 projectToCascadeUv(float3 pos, float3 center, float3 sunRight, float3 sunUp, float invSpan) {
    float3 rel = pos - center;
    return float2(dot(rel, sunRight), dot(rel, sunUp)) * invSpan + 0.5;
}

float3 intersectPlane(float3 origin, float3 dir, float3 planePoint, float3 planeNormal, float fallbackT) {
    float denom = dot(dir, planeNormal);
    if (abs(denom) > 0.12) {
        float t = dot(planePoint - origin, planeNormal) / denom;
        if (t > 0.0 && t < fallbackT * 1.65) {
            return origin + dir * t;
        }
    }
    return origin + dir * fallbackT;
}

[shader("compute")]
[numthreads(16, 16, 1)]
void main(uint3 tid : SV_DispatchThreadID) {
    if (tid.x >= HPWATER_ATLAS_WIDTH || tid.y >= HPWATER_ATLAS_HEIGHT) return;
    if (worldPush.hpWaterConfigAddr == 0 || pc.tableAddr == 0) return;

    HpWaterConfig cfg = hpWaterLoadConfig(worldPush.hpWaterConfigAddr);
    if ((cfg.meta.x & HPWATER_FLAG_CAUSTICS) == 0u) return;

    uint cascadeIdx = tid.x >= HPWATER_CASCADE_RES ? 1u : 0u;
    uint localX = tid.x - cascadeIdx * HPWATER_CASCADE_RES;
    uint localY = tid.y;
    uint auxIdx = tid.y * HPWATER_ATLAS_WIDTH + tid.x;
    DevicePtr<uint> auxBuf = DevicePtr<uint>(cfg.causticAuxAddr);

    float3 sunDir = cfg.sunDir.xyz;
    if (sunDir.y <= 0.06) {
        auxBuf[auxIdx] = 0u;
        return;
    }

    float halfExtent = (cascadeIdx == 0u) ? cfg.sunRight.w : cfg.sunUp.w;
    float invSpan = 1.0 / max(2.0 * halfExtent, 1.0);
    float texelWorld = (2.0 * halfExtent) / float(HPWATER_CASCADE_RES);
    float3 center = (cascadeIdx == 0u) ? cfg.cascade0Center.xyz : cfg.cascade1Center.xyz;

    float2 uv = (float2(float(localX), float(localY)) + 0.5) / float(HPWATER_CASCADE_RES);
    float3 worldOffset = cfg.sunRight.xyz * ((uv.x * 2.0 - 1.0) * halfExtent)
            + cfg.sunUp.xyz * ((uv.y * 2.0 - 1.0) * halfExtent);
    float3 rayOrigin = center + worldOffset + sunDir * cfg.sunDir.w;
    float3 inc = -sunDir;

    // ---- Ray 1: Sun -> Closest terrain/water hit ----
    RayDesc ray1;
    ray1.Origin = rayOrigin;
    ray1.TMin = 0.01;
    ray1.Direction = inc;
    ray1.TMax = cfg.sunDir.w * 2.5;

    RayQuery<RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES> rq1;
    rq1.TraceRayInline(topLevelAS, RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES, CAUSTIC_CULL_MASK, ray1);
    while (rq1.Proceed()) {
        if (rq1.CandidateType() != CANDIDATE_NON_OPAQUE_TRIANGLE) continue;
        uint instId = rq1.CandidateInstanceID();
        if ((instId & (ENTITY_BIT | PARTICLE_BIT)) != 0u) {
            if ((instId & PARTICLE_BIT) != 0u) continue;
            EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[instId & IDX_MASK];
            uint epid = rq1.CandidatePrimitiveIndex() + g.triBase[rq1.CandidateGeometryIndex()];
            Prim epr = ConstPtr<Prim>(g.primAddr)[epid];
            if ((epr.flags & (ENTITY_LIGHTNING_FLAG | WEATHER_RAIN_FLAG)) != 0u) continue;
            rq1.CommitNonOpaqueTriangleHit();
            continue;
        }
        uint geomIdx = rq1.CandidateGeometryIndex();
        if (geomIdx == BUCKET_WATER) {
            rq1.CommitNonOpaqueTriangleHit();
            continue;
        }
        if (geomIdx == BUCKET_TRANSLUCENT) {
            // Let sunlight through glass roofs onto indoor pools.
            continue;
        }
        // Cutout foliage / leaves cast shadows on the water surface.
        Section sec = ConstPtr<Section>(pc.tableAddr)[instId];
        uint tri = rq1.CandidatePrimitiveIndex() + sec.triBase[geomIdx];
        float2 att = rq1.CandidateTriangleBarycentrics();
        float3 bary = float3(1.0 - att.x - att.y, att.x, att.y);
        ConstPtr<float2> uvs = ConstPtr<float2>(sec.uvAddr);
        float2 tuv = bary.x * uvs[3u * tri + 0u] + bary.y * uvs[3u * tri + 1u] + bary.z * uvs[3u * tri + 2u];
        if (blockAlbedoAtlas.SampleLevel(tuv, 0.0).a >= ALPHA_CUTOFF) {
            rq1.CommitNonOpaqueTriangleHit();
        }
    }

    if (rq1.CommittedStatus() != COMMITTED_TRIANGLE_HIT) {
        auxBuf[auxIdx] = 0u;
        return;
    }
    uint waterInst = rq1.CommittedInstanceID();
    uint waterGeom = rq1.CommittedGeometryIndex();
    if ((waterInst & (ENTITY_BIT | PARTICLE_BIT)) != 0u || waterGeom != BUCKET_WATER) {
        auxBuf[auxIdx] = 0u;
        return;
    }

    Section wSec = ConstPtr<Section>(pc.tableAddr)[waterInst];
    uint wTri = rq1.CommittedPrimitiveIndex() + wSec.triBase[waterGeom];
    TerrainPrim wPrim = ConstPtr<TerrainPrim>(wSec.primAddr)[wTri];
    if (wPrim.normal.y < 0.5) {
        auxBuf[auxIdx] = 0u;
        return;
    }
    if ((worldPush.flags & BOAT_WATER_MASK_FLAG) != 0u) {
        float3 wHit = rayOrigin + inc * rq1.CommittedRayT();
        RayDesc mRay;
        mRay.Origin = float3(wHit.x, wHit.y - 0.22, wHit.z);
        mRay.Direction = float3(0.0, 1.0, 0.0);
        mRay.TMin = 0.0;
        mRay.TMax = 0.80;
        RayQuery<RAY_FLAG_ACCEPT_FIRST_HIT_AND_END_SEARCH | RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES> mrq;
        mrq.TraceRayInline(topLevelAS,
                RAY_FLAG_ACCEPT_FIRST_HIT_AND_END_SEARCH | RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES,
                CULL_WATER_MASK, mRay);
        mrq.Proceed();
        if (mrq.CommittedStatus() == COMMITTED_TRIANGLE_HIT) {
            auxBuf[auxIdx] = 0u;
            return;
        }
    }

    float3 waterPos = rayOrigin + inc * rq1.CommittedRayT();
    float2 waterDomain = waterPos.xz + worldPush.waterAnchor.xy;

    // Reuse the visible wave phase, density, live ripple field and rain.
    // The solar footprint filters sub-texel capillaries, not the camera-dependent
    // grazing-angle correction used by reflection rays.
    float waveStrength = (worldPush.flags & 16u) != 0u ? clamp(worldPush.waterTuning.x, 0.0, 2.0) : 0.0;
    float waveDensity = worldWaterWaveDensity(worldPush.waterWaveShape);
    float rain = (cfg.meta.x & HPWATER_FLAG_RAIN_ACTIVE) != 0u ? worldPush.weather.x : 0.0;
    float rainExposure = (wPrim.flags & worldPush.rainBiomeMask) != 0u ? 1.0 : 0.0;
    float2 entryXZ = waterPos.xz;
    if (worldPush.waterSystem != WATER_SYSTEM_V05) {
        // First-order parallax at the displaced interface. Keep the visibility
        // ray on the flat RT proxy to avoid re-entering the same water face.
        float height = hpWaterVertexHeight(cfg, waterDomain, entryXZ, worldPush.waterParams.w,
                waveStrength, false, worldWaterWaveHeave(worldPush.waterWaveShape));
        entryXZ += sunDir.xz * clamp(height / max(sunDir.y, .18), -.6, .6);
    }
    float footprint = max(.108, texelWorld * 1.85 / max(sunDir.y, .45));
    float2 lensGrad = 1.35 * hpWaterSurfaceGrad(cfg, entryXZ + worldPush.waterAnchor.xy,
            entryXZ, worldPush.waterParams.w, footprint, waveStrength, rain, rainExposure, false, waveDensity);
    float3 worldNormal = normalize(float3(-lensGrad.x, 1.0, -lensGrad.y));

    // ---- HPWater Physical RGB Chromatic Dispersion (HPWaterCausticCompute.compute:179-195) ----
    // Tight prismatic dispersion (dEta = 0.015) keeps R/G/B overlapping in the blazing white-gold
    // filament core while tinting the crisp filament rims with jewel-like rainbow edges.
    const float etaG = 1.0 / WATER_IOR;
    float dEta = 0.015 * clamp(cfg.simParams.z, 0.0, 2.0);
    float etaR = min(etaG + dEta, 0.90);
    float etaB = max(etaG - dEta, 0.60);
    float3 refFixG = refract(inc, float3(0.0, 1.0, 0.0), etaG);
    float3 dirG = refract(inc, worldNormal, etaG) - refFixG + inc;
    float lenG = length(dirG);
    if (lenG <= 1e-4) {
        auxBuf[auxIdx] = 0u;
        return;
    }
    dirG /= lenG;

    // ---- Ray 2: Refracted water entry -> True 3D underwater receiver ----
    RayDesc ray2;
    ray2.Origin = waterPos + dirG * 0.02;
    ray2.TMin = 0.005;
    ray2.Direction = dirG;
    ray2.TMax = clamp(cfg.cascade1Center.w * 1.8, 24.0, 120.0);

    RayQuery<RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES> rq2;
    rq2.TraceRayInline(topLevelAS, RAY_FLAG_SKIP_PROCEDURAL_PRIMITIVES, CAUSTIC_CULL_MASK, ray2);
    while (rq2.Proceed()) {
        if (rq2.CandidateType() != CANDIDATE_NON_OPAQUE_TRIANGLE) continue;
        uint instId = rq2.CandidateInstanceID();
        if ((instId & (ENTITY_BIT | PARTICLE_BIT)) != 0u) {
            if ((instId & PARTICLE_BIT) != 0u) continue;
            EntityGeom g = ConstPtr<EntityGeom>(pc.entityTableAddr)[instId & IDX_MASK];
            uint epid = rq2.CandidatePrimitiveIndex() + g.triBase[rq2.CandidateGeometryIndex()];
            Prim epr = ConstPtr<Prim>(g.primAddr)[epid];
            if ((epr.flags & (ENTITY_LIGHTNING_FLAG | WEATHER_RAIN_FLAG)) != 0u) continue;
            rq2.CommitNonOpaqueTriangleHit();
            continue;
        }
        uint geomIdx = rq2.CandidateGeometryIndex();
        if (geomIdx == BUCKET_WATER || geomIdx == BUCKET_TRANSLUCENT) continue;
        Section sec = ConstPtr<Section>(pc.tableAddr)[instId];
        uint tri = rq2.CandidatePrimitiveIndex() + sec.triBase[geomIdx];
        float2 att = rq2.CandidateTriangleBarycentrics();
        float3 bary = float3(1.0 - att.x - att.y, att.x, att.y);
        ConstPtr<float2> uvs = ConstPtr<float2>(sec.uvAddr);
        float2 tuv = bary.x * uvs[3u * tri + 0u] + bary.y * uvs[3u * tri + 1u] + bary.z * uvs[3u * tri + 2u];
        if (blockAlbedoAtlas.SampleLevel(tuv, 0.0).a >= ALPHA_CUTOFF) {
            rq2.CommitNonOpaqueTriangleHit();
        }
    }

    if (rq2.CommittedStatus() != COMMITTED_TRIANGLE_HIT) {
        auxBuf[auxIdx] = 0u;
        return;
    }

    float hitTG = rq2.CommittedRayT();
    float3 hitPosG = ray2.Origin + dirG * hitTG;
    float waterDepth = max(waterPos.y - hitPosG.y, 0.03);
    auxBuf[auxIdx] = hpWaterPackAux(lensGrad, waterDepth);

    // Recover underwater receiver normal for exact 3D tangent-plane chromatic landing on walls & slopes.
    float3 hitN = float3(0.0, 1.0, 0.0);
    uint recvInst = rq2.CommittedInstanceID();
    if ((recvInst & (ENTITY_BIT | PARTICLE_BIT)) == 0u) {
        Section rSec = ConstPtr<Section>(pc.tableAddr)[recvInst];
        uint rTri = rq2.CommittedPrimitiveIndex() + rSec.triBase[rq2.CommittedGeometryIndex()];
        hitN = normalize(ConstPtr<TerrainPrim>(rSec.primAddr)[rTri].normal.xyz);
    }

    // Depth-stabilized focal projection on the receiver tangent plane:
    // Keeps optical folds locked at razor-sharp focus from 0.6 m shallow sand down to 16+ m deep
    // reefs without over-crossing into blurry overlapping mush or losing crispness in shallow water.
    float effDepth = (waterDepth * 1.15) / (1.0 + waterDepth * 0.30) + 0.35 * min(waterDepth, 1.0);
    float effT = effDepth / max(-inc.y, 0.42);
    float converge = effT / max(hitTG, 0.01);
    float3 flatHitPos = intersectPlane(ray2.Origin, inc, hitPosG, hitN, hitTG);
    float3 focusPosG = flatHitPos + (hitPosG - flatHitPos) * converge;

    float2 uvG = projectToCascadeUv(focusPosG, center, cfg.sunRight.xyz, cfg.sunUp.xyz, invSpan);
    bool physicalRgb = (cfg.meta.x & HPWATER_FLAG_PHYSICAL_RGB) != 0u;
    if (physicalRgb) {
        float3 refFixR = refract(inc, float3(0.0, 1.0, 0.0), etaR);
        float3 refFixB = refract(inc, float3(0.0, 1.0, 0.0), etaB);
        float3 dirR = refract(inc, worldNormal, etaR) - refFixR + inc;
        float3 dirB = refract(inc, worldNormal, etaB) - refFixB + inc;
        float lenR = length(dirR);
        float lenB = length(dirB);
        dirR = lenR > 1e-4 ? (dirR / lenR) : dirG;
        dirB = lenB > 1e-4 ? (dirB / lenB) : dirG;

        float3 hitPosR = intersectPlane(ray2.Origin, dirR, hitPosG, hitN, hitTG);
        float3 hitPosB = intersectPlane(ray2.Origin, dirB, hitPosG, hitN, hitTG);
        float3 focusPosR = focusPosG + (hitPosR - hitPosG) * converge;
        float3 focusPosB = focusPosG + (hitPosB - hitPosG) * converge;
        float2 uvR = projectToCascadeUv(focusPosR, center, cfg.sunRight.xyz, cfg.sunUp.xyz, invSpan);
        float2 uvB = projectToCascadeUv(focusPosB, center, cfg.sunRight.xyz, cfg.sunUp.xyz, invSpan);

        splatBilinear(DevicePtr<uint>(cfg.causticAccumRAddr), cascadeIdx, uvR, 1.0);
        splatBilinear(DevicePtr<uint>(cfg.causticAccumGAddr), cascadeIdx, uvG, 1.0);
        splatBilinear(DevicePtr<uint>(cfg.causticAccumBAddr), cascadeIdx, uvB, 1.0);
    } else {
        splatBilinear(DevicePtr<uint>(cfg.causticAccumGAddr), cascadeIdx, uvG, 1.0);
    }
}
