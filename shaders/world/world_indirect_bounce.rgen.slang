// Ultra-lean Wavefront Pass B2 Bounce-1+ indirect path tracer.
//
// Dispatched via vkCmdTraceRaysIndirectKHR strictly for surviving opaque bounce-1+ continuations
// compacted by Pass B1 (world_direct.comp). All PSR guide/mirror chains, psr_glass traceGuide
// callsites, FG mirror/dielectric selection, bounce-0 unpacking, particles, debug views, SPP/leaf
// loops, and diagnostic counters are excluded at compile time so every warp runs at 100% lane
// utilization with minimal register pressure, zero PSR live-state spills, and L1 I-cache residency.
// Mirrors, glass, water, particles, DH native surfaces, and underwater cameras route to world.rgen.
import world_common;
import world_core;
import math;
import medium;
import radiance_pack;
import segment;
import water;
import hpwater;
import trace;
import native_lighting_math;
import water_volume;
import air_volume;
#ifdef CAUSTICA_VOLUME_CLOUDS
import cloud_nubis;
#else
import cloud_volume;
#endif
#ifdef CAUSTICA_ENABLE_EXT_SER
import trace_ser;
#endif
import lighting;
import sharc;
import sss;
import shadow_query;
import lod_emission_policy;

bool worldWaterWavesEnabled() { return (worldPush.flags & 16u) != 0u; }
float worldWaterWaveStrength() { return worldWaterWavesEnabled() ? clamp(worldPush.waterTuning.x, 0.0, 2.0) : 0.0; }
bool worldWaterFogEnabled() { return (worldPush.flags & 32u) != 0u; }
float worldWaterFogStrength() { return clamp(worldPush.waterAnchor.w, 0.0, 2.0); }

static const uint LOOP_BOUNCE_MASK    = 0xFFu;
static const uint LOOP_DEPTH_SHIFT    = 8u;
static const uint LOOP_DEPTH_MASK     = 0xFF00u;
static const uint LOOP_CUR_WATER      = 1u << 16u;
static const uint LOOP_OUT_WATER      = 1u << 17u;
static const uint LOOP_SHOW_CELESTIAL = 1u << 18u;
static const uint LOOP_FIRST_PERSON   = 1u << 19u;
static const uint LOOP_SHARC_ON       = 1u << 20u;
static const uint LOOP_SHARC_UPDATE   = 1u << 21u;
static const uint LOOP_RIS_ON         = 1u << 22u;
static const uint LOOP_BOUNCE_SCALED  = 1u << 26u;

uint packRisCellCoord(int3 c) {
    return (uint(c.x) & 0x3ffu)
            | ((uint(c.y) & 0x3ffu) << 10u)
            | ((uint(c.z) & 0x3ffu) << 20u);
}

int3 unpackRisCellCoord(uint p) {
    return int3(int(p << 22u) >> 22, int(p << 12u) >> 22, int(p << 2u) >> 22);
}

static const float MAX_INDIRECT_CONTRIB_LUM = 20.0;
static const float NIGHT_INDIRECT_CONTRIB_LUM = 4.5;

float indirectContribLimit() {
    return lerp(NIGHT_INDIRECT_CONTRIB_LUM, MAX_INDIRECT_CONTRIB_LUM, clamp(worldPush.sunDir.w, 0.0, 1.0));
}

float3 clampLuminance(float3 c, float maxLum) {
    float lum = luminance(c);
    return lum > maxLum ? c * (maxLum / lum) : c;
}

float3 clampIndirectContribution(float3 c) {
    return clampLuminance(c, indirectContribLimit());
}

#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
float3 shadeDynamicLightsBounce(float3 hitPos, float3 n, float3 geoN, float3 v, float3 rd,
                                float3 diffAlb, float3 F0, float rough, bool exactSpecular,
                                float sssEncoded, float sssGlobal, uint sssQuality, uint2 pixel,
                                bool allowHandLight, inout uint seed) {
    bool hasHand = allowHandLight && worldPush.handLightPos.w > 0.0;
    uint dynCount = min(worldPush.dynamicLightCount, 16u);
    uint totalSlots = dynCount + (hasHand ? 1u : 0u);
    if (totalSlots == 0u) return float3(0.0, 0.0, 0.0);

    float sssUnit = sssGlobal > 0.0 ? decodeSssStrength(sssEncoded) : 0.0;
    bool sssThin = sssUnit > 0.0 && decodeSssThin(sssEncoded);
    uint sssTintMode = decodeSssTintMode(sssEncoded);

    float4 selPosRange = float4(0.0, 0.0, 0.0, 0.0);
    float4 selColorRadius = float4(0.0, 0.0, 0.0, 0.0);
    float3 selWi = float3(0.0, 1.0, 0.0);
    float selAtten = 0.0;
    float selDist = 0.0;
    float selRawNdl = 0.0;
    bool selFront = true;
    float selW = 0.0;
    float wSum = 0.0;
    uint activeCount = 0u;

    for (uint idx = 0u; idx < totalSlots; ++idx) {
        float4 posRange;
        float4 colorRadius;
        float distBias;
        if (hasHand && idx == 0u) {
            posRange = worldPush.handLightPos;
            colorRadius = worldPush.handLightColor;
            distBias = 0.06;
        } else {
            DynamicLight dl = worldPush.dynamicLights[idx - (hasHand ? 1u : 0u)];
            posRange = dl.posRange;
            colorRadius = dl.colorRadius;
            distBias = 0.08;
        }
        float maxRange = posRange.w;
        if (maxRange <= 0.0) continue;
        float3 toCenter = posRange.xyz - hitPos;
        float dist2 = dot(toCenter, toCenter);
        if (dist2 >= maxRange * maxRange || dist2 <= 1.0e-6) continue;
        float dist = sqrt(dist2);
        float ratio = dist / maxRange;
        float ratio2 = ratio * ratio;
        float win = saturate(1.0 - ratio2 * ratio2);
        float atten = (win * win) / (dist2 + distBias);

        float3 wiCenter = toCenter / dist;
        float rawNdl = dot(n, wiCenter);
        float geoNdl = dot(geoN, wiCenter);
        bool front = rawNdl > 0.0 && geoNdl > 0.0;
        bool backSss = geoNdl <= 0.0 && sssUnit > 0.0;
        if (!front && !backSss) continue;

        float geomW = front ? rawNdl : (sssUnit * sssGlobal * 0.65 * (0.15 + 0.85 * (-geoNdl)));
        float w = luminance(colorRadius.xyz) * atten * geomW;
        if (w <= 1.0e-7) continue;

        wSum += w;
        activeCount++;
        if (activeCount == 1u || rndf(seed) * wSum < w) {
            selPosRange = posRange;
            selColorRadius = colorRadius;
            selWi = wiCenter;
            selAtten = atten;
            selDist = dist;
            selRawNdl = front ? rawNdl : geoNdl;
            selFront = front;
            selW = w;
        }
    }
    if (activeCount == 0u || selW <= 0.0) return float3(0.0, 0.0, 0.0);

    float risWeight = activeCount == 1u ? 1.0 : min(wSum / selW, 4.0);
    float3 samplePos = selPosRange.xyz;
    float jitterRadius = min(selColorRadius.w, selDist * 0.25);
    if (jitterRadius > 1.0e-4) {
        float z = rndf(seed) * 2.0 - 1.0;
        float phi = 6.2831853 * rndf(seed);
        float rxy = sqrt(max(0.0, 1.0 - z * z));
        samplePos += float3(rxy * cos(phi), rxy * sin(phi), z) * jitterRadius;
    }

    float3 origin = hitPos + (selFront ? geoN : -geoN) * SURF_BIAS;
    float3 sToL = samplePos - origin;
    float sDist = length(sToL);
    if (sDist <= 1.0e-5) return float3(0.0, 0.0, 0.0);
    float3 shadowDir = sToL / sDist;
    if ((selFront ? dot(geoN, shadowDir) : dot(-geoN, shadowDir)) <= 0.0) {
        sToL = selPosRange.xyz - origin;
        sDist = length(sToL);
        if (sDist <= 1.0e-5) return float3(0.0, 0.0, 0.0);
        shadowDir = sToL / sDist;
    }
    float3 vis;
    if (selFront) {
        vis = visibilityHandLightAt(origin, shadowDir, sDist * 0.999, pixel);
    } else {
        float maxPen = sssLocalMaxPenetration(sssUnit, sssThin, sssQuality);
        if (sssThin) {
            float thick = 0.14;
            float3 startPos = hitPos - geoN * 0.012;
            float3 toT = samplePos - startPos;
            float tDist = length(toT);
            vis = tDist <= 0.02
                    ? float3(1.0)
                    : visibilitySssCanopyInline(startPos, toT / tDist,
                            max(tDist - 0.015, tDist * 0.990), maxPen, pixel, thick, SHADOW_CULL_HAND).transmittance;
            vis *= sssLocalTransmitWindowed(thick, maxPen, sssUnit, diffAlb, true, sssTintMode);
        } else {
            float thick = 0.26;
            float3 exitPos;
            vis = visibilitySssSolidLocalInline(hitPos, geoN, samplePos, maxPen, sssUnit,
                    pixel, worldPush.frameIndex, 9u, SHADOW_CULL_HAND, thick, exitPos).transmittance;
            vis *= sssLocalTransmitWindowed(thick, maxPen, sssUnit, diffAlb, false, sssTintMode);
        }
    }
    if (max(vis.r, max(vis.g, vis.b)) <= 0.0) return float3(0.0, 0.0, 0.0);

    float3 radiance = selColorRadius.xyz * (selAtten * risWeight) * vis;
    if (selFront) {
        float specRough = saturate(rough + selColorRadius.w / max(2.0 * selDist, 0.1));
        float3 res = directSurfaceBrdfCosine(n, v, selWi, diffAlb, F0, specRough, !exactSpecular) * radiance;
        if (sssUnit > 0.0) {
            res += sssFrontLitWrap(diffAlb, sssUnit, sssThin, sssTintMode, sssGlobal, selRawNdl, radiance);
        }
        return res;
    }
    float cosT = dot(selWi, rd);
    return sssLocalLightFactor(diffAlb, sssEncoded, sssGlobal, selRawNdl, cosT) * radiance;
}

#ifdef CAUSTICA_VOLUME_CLOUDS
#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
float4 indirectCloudSegmentBounce(float3 origin, float3 direction, float limit) {
    VolumeCloudResult segment = integrateCloudCoarse(worldPush, origin, direction, limit);
    return float4(segment.radiance, segment.transmittance);
}
#endif

#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
float3 underwaterSolarModifierBounce(float3 solarOrigin, float3 lightDir, float waterHitT, uint curExtBits, float footprint) {
    float3 mod = float3(1.0, 1.0, 1.0);
    if (worldWaterFogEnabled()) {
        mod *= waterSunTransmission(unpackRgb9e5(curExtBits), waterHitT, worldWaterFogStrength());
    }
    if ((worldWaterWavesEnabled() || hpWaterActive(worldPush.hpWaterConfigAddr))
            && worldPush.waterCaustics != 0u && waterHitT > 0.0) {
        float causticDepth = waterHitT * max(lightDir.y, 0.0);
        float3 stableCausticDir = normalize(worldPush.lightDir.xyz);
        if (worldPush.waterCaustics == WATER_CAUSTICS_PHOTONS && hpWaterActive(worldPush.hpWaterConfigAddr)) {
            float hpWaveAmp = worldWaterWavesEnabled() ? worldWaterWaveStrength() : 0.0;
            mod *= hpWaterCausticLookupAddr(worldPush.hpWaterConfigAddr,
                    solarOrigin, stableCausticDir,
                    causticDepth, hpWaveAmp, worldPush.sunDir.w,
                    worldWaterWaveDensity(worldPush.waterWaveShape), footprint);
        } else if (worldPush.waterCaustics == WATER_CAUSTICS_ANALYTIC) {
            mod *= waterCaustic(solarOrigin, stableCausticDir,
                    causticDepth, worldWaterWaveStrength());
        }
    }
    return mod;
}

#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
float3 shadeBackSssSolarBounce(float3 hitPos, float3 geoN, float3 lightDir, float3 rd,
                               float3 diffAlb, float sss, bool sssThin, uint sssTintMode,
                               float sssGlobal, uint sssQuality, float geoRawNdl,
                               uint2 startPix, bool curWater, uint curExtBits,
                               float3 throughput, float rayConeWidth, out float3 outSssIrrad) {
    outSssIrrad = float3(0.0, 0.0, 0.0);
    float maxPen = sssMaxPenetration(sss, sssThin, sssQuality);
    float thick = sssThin ? 0.18 : 0.32;
    float3 sssCloudOrigin = hitPos - geoN * 0.012;
    VisibilityResult shadowBack = sssThin
            ? visibilitySssCanopyInline(sssCloudOrigin, lightDir, 10000.0, maxPen, startPix, thick)
            : visibilitySssSolidInline(hitPos, geoN, lightDir, 10000.0, maxPen, sss,
                    startPix, worldPush.frameIndex, 3u, thick, sssCloudOrigin);
    float3 visB = shadowBack.transmittance;
    if (max(visB.r, max(visB.g, visB.b)) <= 0.0) return float3(0.0, 0.0, 0.0);
    visB *= cloudSunTransmittance(worldPush, sssCloudOrigin, lightDir);
    if (curWater) {
        visB *= underwaterSolarModifierBounce(sssCloudOrigin, lightDir, shadowBack.waterHitT, curExtBits,
                        rayConeWidth / max(.25, abs(dot(geoN, rd))));
    }
    if (max(visB.r, max(visB.g, visB.b)) <= 0.0) return float3(0.0, 0.0, 0.0);
    float cosT = dot(lightDir, rd);
    float3 sssIrrad = sssSolarTranslucencyIrrad(diffAlb, sss, sssThin, sssTintMode,
            sssGlobal, geoRawNdl, cosT, thick, maxPen, surfaceSunlight(worldPush) * visB);
    float3 contribution = clampIndirectContribution(throughput * diffAlb * sssIrrad);
    outSssIrrad = clampIndirectContribution(sssIrrad);
    return contribution;
}

// Kept inlined: water/glass bounce hits pass 22 live values and adding [noinline] caused a +3.6 ms
// RT call-ABI slowdown on RTX 4060 without reducing group0Stack (160 B either way).
bool stepDielectricBounce(bool isWater, bool entering, float3 tint, float3 hitF0,
                          uint hitFlags, uint hitIorTrans, uint hitRayCone,
                          float3 hitPos, float3 geometricNormal,
                          float rayConeWidth, float rayConeSpread, int bounce, int rrStart,
                          inout float3 ro, inout float3 rd, inout float3 throughput,
                          inout uint curExtBits, inout uint outExtBits, inout uint mediumIors,
                          inout uint pathState, inout uint seed) {
    bool curWater = (pathState & LOOP_CUR_WATER) != 0u;
    bool showCelestial = (pathState & LOOP_SHOW_CELESTIAL) != 0u;
    float2 iorTrans = unpackHalf2(hitIorTrans);
    float transmission = clamp(iorTrans.y, 0.0, 1.0);
    float3 n = geometricNormal;
    float2 waterDomain = hitPos.xz + worldPush.waterAnchor.xy;
    float waterFootprint = rayConeWidth / max(abs(dot(-rd, geometricNormal)), 0.2);
    float waterWaveDensity = worldWaterWaveDensity(worldPush.waterWaveShape);
    bool useHpWater = isWater && worldPush.waterRipples != 0u && hpWaterActive(worldPush.hpWaterConfigAddr);
    bool shadeWaves = isWater && (showCelestial || worldPush.waterSystem != WATER_SYSTEM_V05);
    if (shadeWaves) {
        if (useHpWater) {
            float2 curGrad = hpWaterViewSurfaceGradAddr(worldPush.hpWaterConfigAddr, waterDomain, hitPos.xz,
                    rd, geometricNormal, rayConeWidth, worldPush.waterParams.w,
                    worldWaterWaveStrength(), worldPush.weather.x,
                    payloadRainExposure(hitFlags), false, waterWaveDensity);
            n = waterNormalFromGrad(geometricNormal, curGrad);
        } else {
            n = applyWaterWaves(geometricNormal, waterDomain,
                    worldPush.waterParams.w, waterFootprint, worldWaterWaveStrength(),
                    worldPush.weather.x, payloadRainExposure(hitFlags),
                    worldPush.waterSystem == WATER_SYSTEM_V05, waterWaveDensity);
        }
        n = waterReflectionNormal(rd, geometricNormal, n);
    }

    Medium entered = makeDielectricMedium(isWater, max(iorTrans.x, 1.0), tint, transmission);
    bool outsideWater = !isWater && !entering
            && (hitFlags & PAYLOAD_DIELECTRIC_OUTSIDE_WATER) != 0u;
    bool outsideAir = !isWater && !entering
            && (hitFlags & PAYLOAD_DIELECTRIC_OUTSIDE_AIR) != 0u;
    float2 curIors = unpackHalf2(mediumIors);
    float etaI = curIors.x;
    float etaT = entering ? entered.ior : (outsideWater ? WATER_IOR : (outsideAir ? 1.0 : curIors.y));

    float3 refractionNormal = n;
    if (shadeWaves && entering) {
        if (useHpWater) {
            refractionNormal = waterRefractionNormal(geometricNormal,
                    hpWaterRefractionGradAddr(worldPush.hpWaterConfigAddr, waterDomain, hitPos.xz,
                            worldPush.waterParams.w, waterFootprint,
                            worldWaterWaveStrength(), false, waterWaveDensity));
        } else {
            refractionNormal = waterRefractionNormal(
                    geometricNormal, waterDomain, worldPush.waterParams.w,
                    waterFootprint, worldWaterWaveStrength());
        }
    }
    float3 transmittedDir = refract(rd, refractionNormal, etaI / etaT);
    if (isWater && !entering) {
        transmittedDir = waterClampExitDirection(transmittedDir, geometricNormal);
    }
    float3 mappedFace = (hitFlags & PAYLOAD_MAPPED_GLASS) != 0u
            ? unpackMappedGlassFace(hitRayCone) : float3(0.0, 0.0, 0.0);
    if (dot(mappedFace, mappedFace) > 0.5) {
        n = guardMappedGlass(rd, n, mappedFace, etaI / etaT, transmittedDir);
    }
    float F = fresnelDielectric(clamp(dot(-rd, n), 0.0, 1.0), etaI, etaT);
    if (dot(transmittedDir, transmittedDir) <= 0.0) {
        F = 1.0;
    }
    float transmitBias = isWater ? SURF_BIAS : INSET_TRANSMIT_BIAS;

    if (rndf(seed) < F) {
        rd = reflect(rd, n);
        ro = dielectricOrigin(hitPos, geometricNormal, mappedFace, rd, SURF_BIAS);
    } else {
        if (dot(transmittedDir, transmittedDir) <= 0.0) return false;
        rd = normalize(transmittedDir);
        ro = dielectricOrigin(hitPos, geometricNormal, mappedFace, rd, transmitBias);
        if (entering) {
            outExtBits = curExtBits;
            curExtBits = packRgb9e5(entered.extinction);
            mediumIors = packHalf2(float2(entered.ior, curIors.x));
            pathState = (pathState & ~(LOOP_CUR_WATER | LOOP_OUT_WATER))
                    | (entered.water ? LOOP_CUR_WATER : 0u)
                    | (curWater ? LOOP_OUT_WATER : 0u);
        } else if (outsideWater) {
            curExtBits = packRgb9e5(waterExtinction(hitF0));
            outExtBits = 0u;
            mediumIors = packHalf2(float2(WATER_IOR, 1.0));
            pathState = (pathState & ~LOOP_OUT_WATER) | LOOP_CUR_WATER;
        } else if (outsideAir) {
            curExtBits = 0u;
            outExtBits = 0u;
            mediumIors = packHalf2(float2(1.0, 1.0));
            pathState &= ~(LOOP_CUR_WATER | LOOP_OUT_WATER);
        } else {
            curExtBits = outExtBits;
            outExtBits = 0u;
            mediumIors = packHalf2(float2(curIors.y, 1.0));
            bool outWater = (pathState & LOOP_OUT_WATER) != 0u;
            pathState = (pathState & ~(LOOP_CUR_WATER | LOOP_OUT_WATER))
                    | (outWater ? LOOP_CUR_WATER : 0u);
        }
    }
    bool sharpSpecPrefix = showCelestial && rayConeSpread < 0.008;
    if (max(throughput.r, max(throughput.g, throughput.b)) <= 1.0e-4) return false;
    if (bounce >= rrStart && !sharpSpecPrefix) {
        float q = clamp(max(throughput.r, max(throughput.g, throughput.b)), 0.02, 1.0);
        if (rndf(seed) > q) return false;
        throughput /= q;
    }
    return true;
}

bool bounceMediumIsAir(bool water, float ior, uint extBits) {
    if (water || abs(ior - 1.0) >= 1.0e-4) return false;
    if ((extBits & 0x07FFFFFFu) == 0u) return true;
    float3 ext = unpackRgb9e5(extBits);
    return max(ext.x, max(ext.y, ext.z)) < 1.0e-6;
}

[shader("raygeneration")]
void main() {
    uint2 dimensions;
    outImage.GetDimensions(dimensions.x, dimensions.y);
    uint pixelRecords = dimensions.x * dimensions.y;
    uint idx = DispatchRaysIndex().x;
    uint packedPix = ConstPtr<uint>(compactListAddr(
            worldPush.primaryHitAddr, pixelRecords, COMPACT_CMD_BOUNCE))[idx];
    uint2 initPix = unpackCompactPixel(packedPix);
    uint pixelIndex = initPix.y * dimensions.x + initPix.x;

    PackedPathSegment packed = ConstPtr<PackedPathSegment>(pc.pathQueueAddr)[pixelIndex];
    Bounce1Handoff handoff = unpackBounce1Handoff(
            ConstPtr<PackedPrimaryHit>(worldPush.primaryHitAddr)[pixelIndex]);

    float3 L = float3(0.0, 0.0, 0.0);
    float3 ro = packed.ro;
    float3 rd = octDecode(unpackUnorm16x2(packed.rd));
    float3 throughput = unpackRgb9e5(packed.throughput);
    uint seed = packed.seed;
    uint proposalSeed = handoff.proposalSeed;
    float2 cone = unpackHalf2(packed.rayCone);
    float rayConeWidth = cone.x;
    float rayConeSpread = max(cone.y, RAY_CONE_MIN_SPREAD);
    uint curExtBits = packed.currentExtinction;
    uint outExtBits = packed.outerExtinction;
    uint mediumIors = packed.mediumIors;

    // Bounce-1 handoff from Pass B1: bounce = 1, hitDepth = 1 (bounce 0 opaque surface already shaded).
    // Pack loop-invariant flags into pathState to minimize raygen continuation stack across TraceRay.
    uint pathState = (packed.pathFlags & 15u) | (1u << LOOP_DEPTH_SHIFT);
    if ((packed.pathFlags & (1u << 9u)) != 0u) pathState |= LOOP_CUR_WATER;
    if ((packed.pathFlags & (1u << 10u)) != 0u) pathState |= LOOP_OUT_WATER;
    if ((packed.pathFlags & (1u << 8u)) != 0u) pathState |= LOOP_SHOW_CELESTIAL;
    if ((packed.pathFlags & PATH_FIRST_PERSON) != 0u) pathState |= LOOP_FIRST_PERSON;
    if (sharcEnabled(worldPush.sharcConfigAddr)) {
        pathState |= LOOP_SHARC_ON;
        if (((initPix.x * 3u + initPix.y * 5u + worldPush.frameIndex) & 7u) == 0u) {
            pathState |= LOOP_SHARC_UPDATE;
        }
    }
    if (worldPush.risCandidates > 0u && worldPush.lightCount > 0u && pc.lightBufAddr != 0) {
        pathState |= LOOP_RIS_ON;
    }

    float prevBsdfPdf = handoff.prevBsdfPdf;
    uint prevRisCellPacked = packRisCellCoord(handoff.risCellCoord);
    float prevRisInvWeightSum = handoff.risInvWeightSum;
    uint prevRisProbM = packHalf2(float2(handoff.risLocalProb, handoff.risM));

    uint prevSharcSlot = handoff.prevSharcSlot;
    uint prevSharcDirectBits = handoff.prevSharcDirectBits;

#ifdef CAUSTICA_ENABLE_EXT_SER
    // Workaround for NVIDIA RT compiler codegen bug (driver 621.24, Ada):
    // A raygen module executing OpReorderThreadWithHitObjectEXT + OpHitObjectExecuteShaderEXT
    // inside a bounce loop with zero OpTraceRayKHR instructions faults with IP_INVALID upon
    // resuming bounce >= 2. Keeping one unreachable outside-loop OpTraceRayKHR (never taken at
    // runtime) satisfies the compiler while preserving a SINGLE continuation copy for the bounce
    // loop in L1 I-cache (avoiding the dual-trace-callsite continuation duplication that caused
    // 44.6% Stalled on No Instructions in Nsight trace 114734) and shrinking group0Stack 192->160 B.
    if (worldPush.maxBounces == 0xFFFFFFFFu) {
        traceRadiance(CULL_SECONDARY, ro, 0.0, rd, 10000.0, false,
                rayConeWidth, rayConeSpread, false, false);
    }
#endif

    for (;; pathState += 1u) {
        int bounce = int(pathState & LOOP_BOUNCE_MASK);
        int maxBounces = int(worldPush.maxBounces);
        if (bounce > maxBounces) break;
        int rrStart = maxBounces <= 3 ? 1 : 2;

        payload = {};
        uint preSecondaryMask = CULL_SECONDARY | ((pathState & LOOP_FIRST_PERSON) != 0u ? CULL_FIRST_PERSON : 0u);
        bool preDistantOptics = (pathState & (LOOP_SHOW_CELESTIAL | LOOP_CUR_WATER)) != 0u;
#ifdef CAUSTICA_NEAR_ONLY
        const bool nativeWaterExit = false;
#else
        bool nativeWaterExit = (pathState & LOOP_CUR_WATER) != 0u
                && traceNativeWaterExitOnly(preSecondaryMask, ro, 0.0, rd, 10000.0, rayConeWidth, rayConeSpread);
#endif
        if (!nativeWaterExit) {
            bool preShowCelestial = (pathState & LOOP_SHOW_CELESTIAL) != 0u;
#ifdef CAUSTICA_ENABLE_EXT_SER
            uint pathPhaseHint = bounce >= maxBounces ? 2u : (bounce >= rrStart ? 1u : 0u);
            traceRadianceReordered(preSecondaryMask, ro, 0.0, rd, 10000.0,
                    preShowCelestial, rayConeWidth, rayConeSpread, pathPhaseHint,
                    preDistantOptics, false);
#else
            traceRadiance(preSecondaryMask, ro, 0.0, rd, 10000.0,
                    preShowCelestial, rayConeWidth, rayConeSpread,
                    preDistantOptics, false);
#endif
        }

        bool curWater = (pathState & LOOP_CUR_WATER) != 0u;
        bool showCelestial = (pathState & LOOP_SHOW_CELESTIAL) != 0u;
        bool firstPerson = (pathState & LOOP_FIRST_PERSON) != 0u;
        bool curIsAir = bounceMediumIsAir(curWater, unpackHalf2(mediumIors).x, curExtBits);

        float segmentDistance = payload.hitT < 0.0 ? 10000.0 : payload.hitT;
        float3 segRad = float3(0.0, 0.0, 0.0);
        float3 segTrans = float3(1.0, 1.0, 1.0);
        if (curIsAir) {
            AirVolumeResult air = integrateIndirectAirFog(ro, rd, segmentDistance);
            L += throughput * air.radiance;
            throughput *= air.transmittance;
            segRad += segTrans * air.radiance;
            segTrans *= air.transmittance;
        }
#ifdef CAUSTICA_VOLUME_CLOUDS
        if (payload.hitT >= 0.0 && curIsAir && segmentMayCrossClouds(worldPush, ro, rd, segmentDistance)) {
            float4 cloud = indirectCloudSegmentBounce(ro, rd, segmentDistance);
            L += throughput * cloud.rgb;
            throughput *= cloud.a;
            segRad += segTrans * cloud.rgb;
            segTrans *= cloud.a;
        }
#endif
        if ((curExtBits & 0x07FFFFFFu) != 0u) {
            float3 curExt = unpackRgb9e5(curExtBits);
            if (any(curExt > 0.0)) {
                float3 effectiveExtinction = waterEffectiveExtinction(
                        curExt, curWater, worldPush.waterTuning.y);
                float3 segmentTransmittance = exp(-effectiveExtinction * segmentDistance);
                if (curWater && worldWaterFogEnabled() && worldWaterFogStrength() > 0.0) {
                    float3 waterScatter = waterSecondaryScatter(segmentTransmittance,
                            worldPush.lightRadiance.xyz, worldWaterFogStrength());
                    L += throughput * waterScatter;
                    segRad += segTrans * waterScatter;
                }
                throughput *= segmentTransmittance;
                segTrans *= segmentTransmittance;
            }
        }

        if (payload.hitT < 0.0) {
            float3 sky = payload.albedo;
            if (prevSharcSlot != SHARC_INVALID_SLOT) {
                sharcDepositSplit(worldPush.sharcConfigAddr, prevSharcSlot,
                        unpackRgb9e5(prevSharcDirectBits),
                        clampIndirectContribution(segRad + segTrans * sky), seed);
                prevSharcSlot = SHARC_INVALID_SLOT;
            }
            float3 contribution = throughput * sky;
            if (!showCelestial || rayConeSpread >= 0.008) {
                contribution = clampIndirectContribution(contribution);
            }
            L += contribution;
            break;
        }

        float3 n = normalize(float3(payload.normal));
        float3 hitPos = ro + rd * payload.hitT;
        rayConeWidth = max(rayConeWidth + rayConeSpread * max(payload.hitT, 0.0), RAY_CONE_MIN_WIDTH);
        uint material = payloadMaterial();
        int hitDepth = int((pathState & LOOP_DEPTH_MASK) >> LOOP_DEPTH_SHIFT);
        pathState += (1u << LOOP_DEPTH_SHIFT);

        if (material == MATERIAL_WATER || material == MATERIAL_DIELECTRIC) {
            if (material == MATERIAL_WATER && payloadDielectricEntering()
                    && !curWater && n.y > 0.5
                    && (payload.flags & PAYLOAD_NATIVE_SURFACE) == 0u
                    && waterSuppressedByBoatMaskInline(hitPos)) {
                ro = hitPos + rd * 1.0e-3;
                pathState -= (1u << LOOP_DEPTH_SHIFT);
                continue;
            }
            prevSharcSlot = SHARC_INVALID_SLOT;
            if (bounce >= maxBounces) break;
            if (!stepDielectricBounce(material == MATERIAL_WATER, payloadDielectricEntering(),
                    float3(payload.albedo), float3(payload.f0), payload.flags,
                    payload.iorTransmission, payload.rayCone, hitPos, n,
                    rayConeWidth, rayConeSpread, bounce, rrStart,
                    ro, rd, throughput, curExtBits, outExtBits, mediumIors, pathState, seed)) {
                break;
            }
            prevBsdfPdf = 0.0;
            continue;
        }

        uint2 startPix = unpackCompactPixel(packedPix);
        bool sharcOn = (pathState & LOOP_SHARC_ON) != 0u;
        bool sharcUpdatePath = (pathState & LOOP_SHARC_UPDATE) != 0u;
        bool risOn = (pathState & LOOP_RIS_ON) != 0u;

        float3 albedo = payload.albedo;
        float3 geoN = unpackOpaqueGeoNormal(payload.iorTransmission, n);
        float sssEncoded = payloadSssEncoded();
        float sssGlobal = worldSssStrength(worldPush);
        uint sssQuality = worldSssQuality(worldPush);
        float sss = sssGlobal > 0.0 ? decodeSssStrength(sssEncoded) : 0.0;
        bool sssThin = sss > 0.0 && decodeSssThin(sssEncoded);
        uint sssTintMode = decodeSssTintMode(sssEncoded);
        int maxSssDepth = sssQuality >= 2u ? 2 : MAX_SSS_INDIRECT_DEPTH;

        float rough = clamp(payloadRoughness(), 0.0, 1.0);
        float metal = clamp(payloadMetalness(), 0.0, 1.0);
        bool exactSpecular = isDeltaAlpha(rough);
        // Secondary bounce path-space regularization (bounce >= 1 always).
        if (!showCelestial) {
            rough = max(rough, 0.35);
            exactSpecular = false;
        } else if (rayConeSpread >= 0.008 || (bounce >= 2 && !exactSpecular)) {
            rough = max(rough, 0.25);
            exactSpecular = false;
        }
        rough = exactSpecular ? 0.0 : rough;
        float3 diffAlb = albedo * (1.0 - metal);
        float3 F0 = payload.f0;
#ifdef CAUSTICA_NEAR_ONLY
        const uint nativeLight = 0u;
        const bool useNativeLightmap = false;
#else
        uint nativeLight = payloadNativeLight();
        bool useNativeLightmap = nativeDiffuseCanUseLightmap(nativeLight,
                material == MATERIAL_OPAQUE, metal, exactSpecular);
#endif

        float emission = payloadEmission();
        bool sharpMirrorRay = showCelestial && rayConeSpread < 0.008;
        bool entityEmitter = (payload.flags & PAYLOAD_ENTITY_EMITTER) != 0u;
        if (entityEmitter && emission > 0.0) {
            float entityScale = showCelestial ? (1.0 - smoothstep(0.004, 0.012, rayConeSpread)) : 0.0;
            emission *= entityScale;
        }
        bool gateEmitter = risOn && !useNativeLightmap && payloadEmitterInList();
        bool allowEmitterMis = prevBsdfPdf > 0.0 && gateEmitter && pc.lightAliasAddr != 0;
        float3 gatheredEmission = float3(0.0, 0.0, 0.0);
        if (surfaceMayGatherEmission(payload.flags, uint(bounce), emission, gateEmitter,
                showCelestial || allowEmitterMis)) {
            float3 emitted = albedo * emission;
            float misWeight = 1.0;
            if (allowEmitterMis) {
                float cosL = max(abs(dot(n, -rd)), 1.0e-4);
                float dist2 = max(payload.hitT * payload.hitT, 1.0e-6);
                int3 lightSec = int3(floor((hitPos - worldPush.lightGridOrigin.xyz)
                        / max(worldPush.lightGridOrigin.w, 1.0e-4)));
                float2 prevProbM = unpackHalf2(prevRisProbM);
                float areaPdf = emitterAreaProposalPdf(luminance(emitted), lightSec,
                        prevRisInvWeightSum, unpackRisCellCoord(prevRisCellPacked), prevProbM.x);
                float neeSolidPdf = areaPdf * (dist2 / cosL) * prevProbM.y;
                misWeight = misPowerWeight(prevBsdfPdf, neeSolidPdf);
            }
            gatheredEmission = emitted * misWeight * worldPush.lightingScale.w;
            if (!sharpMirrorRay && !gateEmitter && !entityEmitter) {
                float sparseLimit = lerp(1.5, 6.0, clamp(worldPush.sunDir.w, 0.0, 1.0));
                gatheredEmission = clampLuminance(gatheredEmission, sparseLimit);
            }
            float emitLimit = (bounce == 1 && sharpMirrorRay)
                    ? MAX_INDIRECT_CONTRIB_LUM : indirectContribLimit();
            L += clampLuminance(throughput * gatheredEmission, emitLimit);
        }

        float hitDist = payload.hitT;
        bool flatForSharc = dot(n, geoN) >= 0.70;
        if (!showCelestial && (pathState & LOOP_BOUNCE_SCALED) == 0u) {
            throughput *= worldPush.lightingScale.z;
            pathState |= LOOP_BOUNCE_SCALED;
        }
        bool sharcSurface = sharcOn && !useNativeLightmap && !firstPerson
                && metal < 0.5 && !exactSpecular && flatForSharc;
        bool wantSharcSlot = sharcOn && !useNativeLightmap && !firstPerson;
        bool mayInsertSharcSlot = wantSharcSlot && (sharcUpdatePath || (bounce == 1 && hitDist < 1.5));
        uint curSharcSlot = SHARC_INVALID_SLOT;
        float3 cachedIrrad = float3(0.0, 0.0, 0.0);
        uint cachedCount = 0u;
        bool hasWarmCache = false;
        float sunVisProb = 1.0;
        float risVisProb = 1.0;
        uint sunVisConf = 0u;
        uint risVisConf = 0u;
        if (wantSharcSlot) {
            SharcConfig sharcCfg = sharcLoadConfig(worldPush.sharcConfigAddr);
            curSharcSlot = mayInsertSharcSlot
                    ? sharcInsertSlotCfg(sharcCfg, hitPos, geoN, worldPush.camOffset)
                    : sharcQuerySlotCfg(sharcCfg, hitPos, geoN, worldPush.camOffset);
            if (curSharcSlot != SHARC_INVALID_SLOT) {
                hasWarmCache = sharcSurface && sharcReadIrradCfg(sharcCfg, curSharcSlot, cachedIrrad, cachedCount);
                sharcShadowProbabilitiesCfg(sharcCfg, curSharcSlot, 0.0625,
                        sunVisProb, risVisProb, sunVisConf, risVisConf);
            }
        }
        if (prevSharcSlot != SHARC_INVALID_SLOT && hasWarmCache) {
            float3 propAlb = min(diffAlb, float3(0.88, 0.88, 0.88));
            sharcDepositSplit(worldPush.sharcConfigAddr, prevSharcSlot,
                    unpackRgb9e5(prevSharcDirectBits),
                    clampIndirectContribution(segRad + segTrans * (gatheredEmission + propAlb * cachedIrrad)), seed);
            prevSharcSlot = SHARC_INVALID_SLOT;
        }
        if (hasWarmCache && !showCelestial && !sharcUpdatePath
                && ((bounce == 1 && hitDist >= 1.5) || bounce >= 2)) {
            L += clampIndirectContribution(throughput * diffAlb * cachedIrrad);
            break;
        }

        float parallaxShadow = payloadParallaxShadow();
        payload = {};
        float3 lightDir = normalize(worldPush.lightDir.xyz);
        float lightHalfAngle = worldPush.lightDir.w;
        if (lightHalfAngle > 0.0) {
            lightDir = sampleSquare(lightDir, lightHalfAngle, seed);
        }
        bool visRecordSubsample = (((startPix.x * 5u + startPix.y * 7u + worldPush.frameIndex) & 15u) == 0u);

        float rawNdl = dot(n, lightDir);
        float geoRawNdl = dot(geoN, lightDir);
        float ndl = max(0.0, rawNdl);
        float3 solarDiffuseIrrad = float3(0.0, 0.0, 0.0);
        if (geoRawNdl > 0.0 && ndl > 0.0) {
            bool doSolarShadow = (sunVisProb >= 1.0) || (rndf(seed) < sunVisProb);
            if (doSolarShadow) {
                float3 solarOrigin = hitPos + geoN * SURF_BIAS;
                VisibilityResult shadow = visibilityAt(solarOrigin, lightDir, 10000.0, startPix, curWater, false);
                bool solarUnocc = max(shadow.transmittance.r, max(shadow.transmittance.g, shadow.transmittance.b)) > 0.0;
                if (sharcOn && curSharcSlot != SHARC_INVALID_SLOT
                        && (sunVisProb < 1.0 || sunVisConf < 64u || visRecordSubsample)) {
                    sharcRecordSunVis(worldPush.sharcConfigAddr, curSharcSlot, solarUnocc);
                }
                float3 vis = shadow.transmittance * parallaxShadow;
                float cloudTransmittance = max(vis.r, max(vis.g, vis.b)) > 0.0
                        ? cloudSunTransmittance(worldPush, solarOrigin, lightDir)
                        : 1.0;
                vis *= cloudTransmittance;
                if (curWater) {
                    vis *= underwaterSolarModifierBounce(solarOrigin, lightDir, shadow.waterHitT, curExtBits,
                        rayConeWidth / max(.25, abs(dot(geoN, rd))));
                }
                if (max(vis.r, max(vis.g, vis.b)) > 0.0) {
                    float invSunProb = sunVisProb < 1.0 ? (1.0 / sunVisProb) : 1.0;
                    vis *= invSunProb;
                    float3 sunRad = surfaceSunlight(worldPush);
                    solarDiffuseIrrad = (INV_PI * ndl) * sunRad * vis;
                    float3 brdfCos = directSurfaceBrdfCosine(n, -rd, lightDir, diffAlb, F0, rough, !exactSpecular);
                    float3 solarContribution = throughput * brdfCos * sunRad * vis;
                    if (sss > 0.0 && hitDepth <= maxSssDepth) {
                        float3 wrapIrrad = sssFrontLitWrapIrrad(diffAlb, sss, sssThin, sssTintMode,
                                sssGlobal, rawNdl, sunRad * vis);
                        solarDiffuseIrrad += wrapIrrad;
                        solarContribution += throughput * diffAlb * wrapIrrad;
                    }
                    solarContribution = clampIndirectContribution(solarContribution);
                    solarDiffuseIrrad = clampIndirectContribution(solarDiffuseIrrad);
                    L += solarContribution;
                }
            }
        }

        if (useNativeLightmap) {
            float3 fill = nativeDiffuseFill(nativeLight, n.y, worldPush.sunDir.w,
                    worldPush.weather.x, worldPush.weather.y);
            L += throughput * diffAlb * fill * worldPush.lightingScale.x;
            break;
        }

        float ps = bsdfLobeProbability(diffAlb, F0, max(dot(n, -rd), 0.0), exactSpecular);
        bool emitterMisActive = risOn && (risVisProb >= 1.0) && pc.lightAliasAddr != 0 && bounce < maxBounces;
        RisGridContext curRisCtx = risGridContextEmpty();

        float3 risDiffuseIrrad = float3(0.0, 0.0, 0.0);
        if (risOn) {
            bool doRisShadow = (risVisProb >= 1.0) || (rndf(seed) < risVisProb);
            if (doRisShadow) {
                float activeSss = (sss > 0.0 && hitDepth <= maxSssDepth) ? sssEncoded : 0.0;
                uint risBudget = risCandidateBudget(worldPush.risCandidates, hitDepth);
                Reservoir r = risInitialWithBudgetAndContext(hitPos, n, geoN, -rd, rd, diffAlb, F0, rough,
                        false, activeSss, risBudget, seed, proposalSeed, curRisCtx);
                uint risShadowFlags = 0u;
                float3 risIrrad = float3(0.0, 0.0, 0.0);
                float3 contribution = throughput * shadeReservoirMisWithIrrad(r, hitPos, n, geoN, -rd,
                        diffAlb, rough, ps, exactSpecular, emitterMisActive, activeSss, sssQuality, startPix,
                        risIrrad, risShadowFlags);
                contribution *= worldPush.lightingScale.w;
                risIrrad *= worldPush.lightingScale.w;
                bool risUnocc = ((risShadowFlags & 2u) != 0u) && ((risShadowFlags & 4u) == 0u);
                if (sharcOn && curSharcSlot != SHARC_INVALID_SLOT
                        && (risVisProb < 1.0 || risVisConf < 64u || visRecordSubsample)) {
                    sharcRecordRisVis(worldPush.sharcConfigAddr, curSharcSlot, risUnocc);
                }
                if (risVisProb < 1.0) {
                    float invRisProb = 1.0 / risVisProb;
                    contribution = clampIndirectContribution(contribution * invRisProb);
                    risIrrad = clampIndirectContribution(risIrrad * invRisProb);
                } else {
                    contribution = clampIndirectContribution(contribution);
                }
                risDiffuseIrrad = risIrrad;
                L += contribution;
            }
        }
        if ((bounce <= 1 || (showCelestial && bounce <= 4))
                && ((!firstPerson && worldPush.handLightPos.w > 0.0) || worldPush.dynamicLightCount > 0u)) {
            float activeHandSss = (sss > 0.0 && hitDepth <= maxSssDepth) ? sssEncoded : 0.0;
            uint hSeed = seed;
            float3 dynContrib = throughput * shadeDynamicLightsBounce(hitPos, n, geoN, -rd, rd, diffAlb, F0, rough,
                    exactSpecular, activeHandSss, sssGlobal, sssQuality, startPix, !firstPerson, hSeed);
            dynContrib *= worldPush.lightingScale.w;
            seed = hSeed;
            if (!sharpMirrorRay) {
                dynContrib = clampIndirectContribution(dynContrib);
            } else {
                dynContrib = clampLuminance(dynContrib, indirectContribLimit() * 1.5);
            }
            L += dynContrib;
        }

        if (sss > 0.0 && hitDepth <= maxSssDepth && -geoRawNdl > 0.0) {
            float3 sssIrrad;
            L += shadeBackSssSolarBounce(hitPos, geoN, lightDir, rd, diffAlb, sss, sssThin,
                    sssTintMode, sssGlobal, sssQuality, geoRawNdl, startPix, curWater,
                    curExtBits, throughput, rayConeWidth, sssIrrad);
            solarDiffuseIrrad += sssIrrad;
        }

        float3 directDiffuseIrrad = solarDiffuseIrrad + risDiffuseIrrad;
        if (prevSharcSlot != SHARC_INVALID_SLOT) {
            float3 propAlb = min(diffAlb, float3(0.88, 0.88, 0.88));
            sharcDepositSplit(worldPush.sharcConfigAddr, prevSharcSlot,
                    unpackRgb9e5(prevSharcDirectBits),
                    clampIndirectContribution(segRad + segTrans * (gatheredEmission + propAlb * directDiffuseIrrad)), seed);
            prevSharcSlot = SHARC_INVALID_SLOT;
        }

        if (bounce >= maxBounces) break;

        float3 prevV = -rd;
        if (rndf(seed) < ps) {
            float3 l;
            if (exactSpecular) {
                l = reflect(rd, n);
                float gdot = dot(l, geoN);
                if (gdot < 0.02) l = normalize(l + geoN * (0.02 - gdot));
                throughput *= fresnelSchlick(clamp(dot(n, -rd), 0.0, 1.0), F0) / ps;
                prevBsdfPdf = 0.0;
            } else {
                float3 h = sampleGGXVNDF(n, -rd, rough, seed);
                l = reflect(rd, h);
                float ndl2 = dot(n, l);
                if (ndl2 <= 0.0 || dot(l, geoN) <= 0.0) break;
                float3 F = fresnelSchlick(max(0.0, dot(-rd, h)), F0);
                throughput *= F * ggxG1(ndl2, rough) / ps;
                rayConeSpread = max(rayConeSpread, rough * RAY_CONE_GLOSSY_SPREAD_SCALE);
                prevBsdfPdf = emitterMisActive ? surfaceBsdfPdf(n, prevV, l, rough, ps, false) : 0.0;
                prevRisCellPacked = packRisCellCoord(curRisCtx.cellCoord);
                prevRisInvWeightSum = curRisCtx.invWeightSum;
                prevRisProbM = packHalf2(float2(curRisCtx.localProb, curRisCtx.risM));
            }
            ro = hitPos + geoN * SURF_BIAS;
            rd = l;
            pathState |= LOOP_SHOW_CELESTIAL;
            prevSharcSlot = SHARC_INVALID_SLOT;
        } else {
            float pTrans = sssIndirectThinProb(sss, sssThin, sssGlobal);
            if (pTrans > 0.0 && rndf(seed) < pTrans) {
                throughput *= sssIndirectThinTint(diffAlb, sssTintMode) / (1.0 - ps);
                ro = hitPos - geoN * SURF_BIAS;
                rd = cosineDir(-geoN, seed);
                rayConeSpread = max(rayConeSpread, RAY_CONE_DIFFUSE_SPREAD);
                prevBsdfPdf = 0.0;
                prevRisCellPacked = packRisCellCoord(curRisCtx.cellCoord);
                prevRisInvWeightSum = curRisCtx.invWeightSum;
                prevRisProbM = packHalf2(float2(curRisCtx.localProb, curRisCtx.risM));
                pathState &= ~LOOP_SHOW_CELESTIAL;
                prevSharcSlot = SHARC_INVALID_SLOT;
            } else {
                throughput *= diffAlb / (1.0 - ps);
                ro = hitPos + geoN * SURF_BIAS;
                rd = cosineDir(n, seed);
                if (dot(rd, geoN) <= 0.01) {
                    rd = cosineDir(geoN, seed);
                }
                rayConeSpread = max(rayConeSpread, RAY_CONE_DIFFUSE_SPREAD);
                prevBsdfPdf = emitterMisActive ? surfaceBsdfPdf(n, prevV, rd, rough, ps, exactSpecular) : 0.0;
                prevRisCellPacked = packRisCellCoord(curRisCtx.cellCoord);
                prevRisInvWeightSum = curRisCtx.invWeightSum;
                prevRisProbM = packHalf2(float2(curRisCtx.localProb, curRisCtx.risM));
                pathState &= ~LOOP_SHOW_CELESTIAL;
                if (sharcSurface && mayInsertSharcSlot) {
                    prevSharcSlot = curSharcSlot;
                    prevSharcDirectBits = packRgb9e5(directDiffuseIrrad);
                } else {
                    prevSharcSlot = SHARC_INVALID_SLOT;
                }
            }
        }

        bool deferSpecRr = exactSpecular && ps == 1.0 && showCelestial && rayConeSpread < 0.008;
        if (!deferSpecRr && max(throughput.r, max(throughput.g, throughput.b)) <= 1.0e-5) break;
        if (deferSpecRr && max(throughput.r, max(throughput.g, throughput.b)) <= 1.0e-4) break;
        if (bounce >= rrStart && !deferSpecRr) {
            float q = clamp(max(throughput.r, max(throughput.g, throughput.b)), 0.02, 1.0);
            if (rndf(seed) > q) break;
            throughput /= q;
        }
    }

    int2 pix = int2(unpackCompactPixel(packedPix));
    outImage[pix] = float4(outImage[pix].xyz + L, 1.0);
}
