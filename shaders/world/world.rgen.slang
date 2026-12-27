// Indirect pass (pass B of the wavefront split — see docs/WAVEFRONT_PLAN.md).
//
// Resumes the continuations the primary pass queued and runs the bounce loop: NEE toward the sun, RIS
// emitter lighting, thin-surface SSS, BSDF continuation and Russian roulette. Pass A supplies
// fallback guides; the actual deterministic mirror prefix may replace them for RR (PSR).
//
// Lighting is iterative here rather than recursive from closest-hit, so maxRayRecursionDepth stays 1.
// At each surface vertex:
//   * NEE toward the sun — a single analytic directional light, gated by one hit-object visibility
//     query (TerminateOnFirstHit | SkipClosestHit). Lambertian BRDF = albedo/PI.
//   * a cosine-weighted Lambertian continuation ray (throughput *= albedo; the PI and cos cancel).
// Sky / ambient light needs no separate AO pass: continuation rays that escape land in world.rmiss,
// which returns sky radiance — so soft sky fill and contact AO both fall out of the path integral.
//
// Each frame emits a single SPP-averaged (still noisy) estimate; temporal convergence is the denoiser's
// job. With RR disabled the output is the raw noisy path trace — a reference view, not a converged
// image. Output is HDR (R16G16B16A16_SFLOAT); the HDR -> LDR tonemap happens at the display.comp seam.
//
// The build emits an ordinary TraceRay fallback and an optional EXT SER variant from this source.
import world_common;
import world_core;
import math;
import medium;
import radiance_pack;
import segment;
import water;
import water_packets;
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
#ifndef CAUSTICA_LIGHTING_PROBE
import shadow_query;
#endif
import lighting_probe;
import lighting_probe_math;
import lod_emission_policy;
import lod;
import lod_shadow_math;
import native_surface;
#ifdef CAUSTICA_PSR
import psr_actual;
#ifdef CAUSTICA_FG_MIRROR
import fg_mirror_motion;
#endif
import psr_glass;
import rr_guide_math;
#endif

bool worldWaterWavesEnabled() { return (worldPush.flags & 16u) != 0u; }
float worldWaterWaveStrength() { return worldWaterWavesEnabled() ? clamp(worldPush.waterTuning.x, 0.0, 2.0) : 0.0; }
bool worldWaterFogEnabled() { return (worldPush.flags & 32u) != 0u; }
float worldWaterFogStrength() { return clamp(worldPush.waterAnchor.w, 0.0, 2.0); }

// Compact per-path state carried across bounce TraceRay/SER boundaries in a single uint.
static const uint LOOP_BOUNCE_MASK     = 0xFFu;
static const uint LOOP_DEPTH_SHIFT     = 8u;
static const uint LOOP_DEPTH_MASK      = 0xFF00u;
static const uint LOOP_CUR_WATER       = 1u << 16u;
static const uint LOOP_OUT_WATER       = 1u << 17u;
static const uint LOOP_SHOW_CELESTIAL  = 1u << 18u;
static const uint LOOP_FIRST_PERSON    = 1u << 19u;
static const uint LOOP_AIR_CONSUMED    = 1u << 20u;
static const uint LOOP_USE_PRIMARY_HIT = 1u << 21u;
static const uint LOOP_TWO_POINT_PUFFS = 1u << 22u;
static const uint LOOP_PSR_PREFIX      = 1u << 23u;
static const uint LOOP_CAPTURE_PSR     = 1u << 24u;
static const uint LOOP_OPTICAL_PENDING = 1u << 25u;
static const uint LOOP_BOUNCE_SCALED = 1u << 26u;
static const uint LOOP_SURFACE_WATER = 1u << 27u;

// Only the diffuse continuation is thinned. Both optical legs and their
// first-hit lighting are deterministic with respect to this sampling choice.
float waterDiffuseSurvival(uint mode, float3 weight) {
    if (mode == 0u) return 1.0;
    float peak = max(weight.r, max(weight.g, weight.b));
    float low = mode == 1u ? 0.5 : 0.25;
    return lerp(low, 1.0, smoothstep(0.08, mode == 1u ? 0.65 : 1.0, peak));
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

#if defined(CAUSTICA_OUTLINE_RAYGEN) && !defined(CAUSTICA_LIGHTING_PROBE)
[noinline]
#endif
float3 shadeDynamicLightsRay(float3 hitPos, float3 n, float3 geoN, float3 v, float3 rd,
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
#ifdef CAUSTICA_LIGHTING_PROBE
        vis = visibilityHandLight(origin, shadowDir, max(sDist - 0.015, sDist * 0.990));
        vis *= sssLocalTransmitWindowed(sssThin ? 0.22 : 0.30, maxPen, sssUnit, diffAlb, sssThin, sssTintMode);
#else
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
#endif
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
// The finite-segment fallback is rare for ground-level paths. Keep its
// cloud integration outside the hot bounce loop, without copying WorldPush.
#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
float4 indirectCloudSegment(float3 origin, float3 direction, float limit) {
    VolumeCloudResult segment = integrateCloudCoarse(worldPush, origin, direction, limit);
    return float4(segment.radiance, segment.transmittance);
}
#endif

// Cold particle billboard direct shading (hits < 0.5% of pixels, bounce 0 only). Outlining the
// entire particle handler keeps risInitialWithBudgetAndContext single-site and inlined in tracePath
// without duplicating RIS/sun/hand-light code inside the hot bounce loop.
#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
float3 shadeParticleVertex(float3 hitPos, float3 n, float3 rd, float3 throughput, float3 albedo,
                           bool risOn, int bounce, inout uint seed, inout uint proposalSeed) {
    float3 particleL = float3(0.0, 0.0, 0.0);
    float3 lightDir = worldPush.lightDir.xyz;
    float lightHalfAngle = worldPush.lightDir.w;
    if (lightHalfAngle > 0.0) {
        lightDir = sampleSquare(lightDir, lightHalfAngle, seed);
    }
    float signedNdl = dot(n, lightDir);
    float ndl = abs(signedNdl);
    if (ndl > 0.0) {
        float3 shadowOrigin = hitPos + (signedNdl >= 0.0 ? n : -n) * SURF_BIAS;
        float3 vis = visibility(shadowOrigin, lightDir, 10000.0).transmittance;
        if (max(vis.r, max(vis.g, vis.b)) > 0.0) {
            vis *= cloudSunTransmittance(worldPush, shadowOrigin, lightDir);
            if (max(vis.r, max(vis.g, vis.b)) > 0.0) {
                float3 contribution = throughput * albedo * INV_PI * surfaceSunlight(worldPush) * ndl * vis;
                particleL += contribution;
                lightingProbeAdd(2u, contribution);
            }
        }
    }
    if (risOn) {
        float3 v = -rd;
        Reservoir r = risInitial(hitPos, n, v, rd, albedo, float3(0.0, 0.0, 0.0), 1.0,
                                 true, 0.0, seed, proposalSeed);
        float3 contribution = throughput * shadeReservoir(r, hitPos, n) * worldPush.lightingScale.w;
        contribution = clampLuminance(contribution, indirectContribLimit() * 2.0);
        particleL += contribution;
        lightingProbeAdd(3u, contribution);
        lightingProbeSource(1u, contribution, r.pos, 0u, hitPos, uint(bounce));
    }
    bool hasHand = worldPush.handLightPos.w > 0.0;
    uint dynCount = min(worldPush.dynamicLightCount, 16u);
    uint totalDyn = dynCount + (hasHand ? 1u : 0u);
    if (totalDyn > 0u) {
        float3 selPos = float3(0.0, 0.0, 0.0);
        float3 selColor = float3(0.0, 0.0, 0.0);
        float selAtten = 0.0;
        float selSignedNdl = 0.0;
        float selW = 0.0;
        float wSum = 0.0;
        uint activeCount = 0u;
        for (uint idx = 0u; idx < totalDyn; ++idx) {
            float4 posRange = (hasHand && idx == 0u)
                    ? worldPush.handLightPos
                    : worldPush.dynamicLights[idx - (hasHand ? 1u : 0u)].posRange;
            float4 colorRadius = (hasHand && idx == 0u)
                    ? worldPush.handLightColor
                    : worldPush.dynamicLights[idx - (hasHand ? 1u : 0u)].colorRadius;
            float distBias = (hasHand && idx == 0u) ? 0.06 : 0.08;
            float maxRange = posRange.w;
            if (maxRange <= 0.0) continue;
            float3 toL = posRange.xyz - hitPos;
            float dist2 = dot(toL, toL);
            if (dist2 <= 1.0e-6 || dist2 >= maxRange * maxRange) continue;
            float dist = sqrt(dist2);
            float ratio = dist / maxRange;
            float ratio2 = ratio * ratio;
            float win = saturate(1.0 - ratio2 * ratio2);
            float atten = (win * win) / (dist2 + distBias);
            float signedNdl = dot(n, toL / dist);
            float absNdl = abs(signedNdl);
            if (absNdl <= 0.0) continue;
            float w = luminance(colorRadius.xyz) * atten * absNdl;
            if (w <= 1.0e-7) continue;
            wSum += w;
            activeCount++;
            if (activeCount == 1u || rndf(seed) * wSum < w) {
                selPos = posRange.xyz;
                selColor = colorRadius.xyz;
                selAtten = atten;
                selSignedNdl = signedNdl;
                selW = w;
            }
        }
        if (activeCount > 0u && selW > 0.0) {
            float risWeight = activeCount == 1u ? 1.0 : min(wSum / selW, 4.0);
            float3 origin = hitPos + (selSignedNdl >= 0.0 ? n : -n) * SURF_BIAS;
            float3 sToL = selPos - origin;
            float sDist = length(sToL);
            if (sDist > 1.0e-5) {
                float3 vis = visibilityHandLight(origin, sToL / sDist, sDist * 0.999);
                if (max(vis.r, max(vis.g, vis.b)) > 0.0) {
                    float3 contribution = throughput * albedo * INV_PI * abs(selSignedNdl)
                            * selColor * (selAtten * risWeight) * vis;
                    contribution *= worldPush.lightingScale.w;
                    particleL += clampLuminance(contribution, indirectContribLimit() * 1.5);
                    lightingProbeAdd(3u, contribution);
                }
            }
        }
    }
    return particleL;
}

bool traceMediumIsAir(bool water, float ior, uint extBits) {
    if (water || abs(ior - 1.0) >= 1.0e-4) return false;
    if ((extBits & 0x07FFFFFFu) == 0u) return true;
    float3 ext = unpackRgb9e5(extBits);
    return max(ext.x, max(ext.y, ext.z)) < 1.0e-6;
}

public float3 tracePath(PackedPathSegment packed, uint sampleIndex, uint opticalRecord,
                        uint pixelIndex, uint splitRecordSlot, uint2 startPix, uint2 renderDims,
                        bool compactIndirect, out uint outNextRecord) {
    outNextRecord = PATH_NO_NEXT;
    float3 L = float3(0.0, 0.0, 0.0);
    float3 ro = packed.ro;
    float3 rd = octDecode(unpackUnorm16x2(packed.rd));
    float3 throughput = unpackRgb9e5(packed.throughput);
    // Pass A is fixed at one sample per pixel. Decorrelate each Pass B resample here so configured SPP
    // produces independent lighting/BSDF paths from the shared terminal continuation.
    uint seed = packed.seed ^ sampleIndex * 2246822519u;
    seed = pcg(seed);
    float2 cone = unpackHalf2(packed.rayCone);
    float rayConeWidth = cone.x;
    float rayConeSpread = max(cone.y, RAY_CONE_MIN_SPREAD);
    // Independent light-proposal RNG. Screen-space coherent selection is intentionally deferred until
    // there is a real presampled RIS tile buffer; direct sharing made tile-shaped lighting noise visible.
    uint proposalSeed = startPix.x * 1973u + startPix.y * 9277u + 26699u
            ^ worldPush.frameIndex * 2654435761u ^ sampleIndex * 2246822519u;
    proposalSeed = pcg(proposalSeed);
    // Keep medium extinctions in rgb9e5 (matching PackedPathSegment) and both IORs in fp16 so
    // bounce-to-bounce live state across TraceRay / SER stays compact without altering segment handoff.
    uint curExtBits = packed.currentExtinction;
    uint outExtBits = packed.outerExtinction;
    uint mediumIors = packed.mediumIors;
    int startBounce = int(packed.pathFlags & 15u);
    uint pathState = uint(startBounce);
    if ((packed.pathFlags & PATH_SURFACE_WATER) != 0u) pathState |= LOOP_SURFACE_WATER;
    if ((packed.pathFlags & (1u << 9u)) != 0u) pathState |= LOOP_CUR_WATER;
    if ((packed.pathFlags & (1u << 10u)) != 0u) pathState |= LOOP_OUT_WATER;
    if ((packed.pathFlags & (1u << 8u)) != 0u) pathState |= LOOP_SHOW_CELESTIAL;
    if ((packed.pathFlags & PATH_FIRST_PERSON) != 0u) pathState |= LOOP_FIRST_PERSON;
    bool debugModeInit = false;
#ifdef CAUSTICA_PSR
    debugModeInit = pc.debugView != 0u;
    bool psrPrefix = (worldPush.flags & (1u << 15u)) != 0u && startBounce == 0;
    bool capturePsr = psrPrefix && sampleIndex == 0u;
    if (debugModeInit && !capturePsr) return outImage[int2(startPix)].xyz;
    if (psrPrefix) pathState |= LOOP_PSR_PREFIX;
    if (capturePsr) pathState |= LOOP_CAPTURE_PSR;
    PsrMirrorChain psrChain = emptyPsrChain();
    float2 psrSize = float2(renderDims);
#endif
    if (debugModeInit || (packed.pathFlags & PATH_AIR_VOLUME_CONSUMED) != 0u) {
        pathState |= LOOP_AIR_CONSUMED;
    }
    if (startBounce == 0 && (packed.pathFlags & PATH_PRIMARY_HIT) != 0u
            && worldPush.primaryHitAddr != 0) {
        pathState |= LOOP_USE_PRIMARY_HIT;
    }
    if (startBounce == 0 && worldPush.fogFeatures.z > 0.5) {
        pathState |= LOOP_TWO_POINT_PUFFS;
    }
    if (opticalRecord != PATH_NO_NEXT) {
        pathState |= LOOP_OPTICAL_PENDING;
    }

    // Previous vertex's non-delta BSDF PDF and RIS grid context for NEE <-> BSDF emitter MIS.
    // prevBsdfPdf == 0 marks camera rays, delta reflections/refractions, or vertices without RIS MIS.
    float prevBsdfPdf = 0.0;
    RisGridContext prevRisCtx = risGridContextEmpty();

    // World-space SHaRC irradiance cache state (8 B live across bounces: slot + rgb9e5 direct irrad).
    uint diagFlags = uint(worldPush.lightGridDims.w);
    bool diagNoSolar = (diagFlags & 1u) != 0u;
    bool diagNoIndAirCloud = (diagFlags & 2u) != 0u;
    bool diagNoMis = (diagFlags & 4u) != 0u;
    bool diagNoVisRr = (diagFlags & 16u) != 0u;
    uint64_t diagStatsAddr = (pc.debugView == 0u && sampleIndex == 0u
            && (((startPix.x ^ startPix.y) & 15u) == 0u))
            ? sharcDiagStatsAddr(worldPush.sharcConfigAddr) : 0;
    if (diagStatsAddr != 0) sharcDiagAdd(diagStatsAddr, 56u, 1u); // totalSampledPaths
    float diagDirectLum = 0.0;
    float diagIndirectLum = 0.0;
    float diagDeepLum = 0.0;
    bool diagHadBounce1 = false;
    bool diagHadBounce3 = false;

    bool sharcOn = pc.debugView == 0u && sharcEnabled(worldPush.sharcConfigAddr);
    bool sharcUpdatePath = sharcOn && (((startPix.x * 3u + startPix.y * 5u + worldPush.frameIndex) & 7u) == 0u);
    uint prevSharcSlot = SHARC_INVALID_SLOT;
    uint prevSharcDirectBits = 0u;

    bool fromBounce1Handoff = (packed.pathFlags & PATH_BOUNCE1_HANDOFF) != 0u
            && worldPush.primaryHitAddr != 0;
    if (fromBounce1Handoff) {
        Bounce1Handoff handoff = unpackBounce1Handoff(
                ConstPtr<PackedPrimaryHit>(worldPush.primaryHitAddr)[pixelIndex]);
        seed = packed.seed;
        proposalSeed = handoff.proposalSeed;
        prevBsdfPdf = handoff.prevBsdfPdf;
        prevRisCtx.cellCoord = handoff.risCellCoord;
        prevRisCtx.invWeightSum = handoff.risInvWeightSum;
        prevRisCtx.localProb = handoff.risLocalProb;
        prevRisCtx.risM = handoff.risM;
        prevSharcSlot = handoff.prevSharcSlot;
        prevSharcDirectBits = handoff.prevSharcDirectBits;
        pathState |= (1u << LOOP_DEPTH_SHIFT); // bounce 0 surface already shaded in Pass B1
    }

    for (;; pathState += 1u) {
        if (int(pathState & LOOP_BOUNCE_MASK) > int(worldPush.maxBounces)) break;

        // Clear module-global payload at bounce entry so previous-bounce fields never merge across loop OpPhis.
        payload = {};
        // Radiance SBT records run any-hit only for true alpha cutout. Translucent/water go straight to
        // closest-hit for dielectric handling. Geometry is double-sided; the chit flips the normal.
        // Primary (bounce 0) is the camera ray (CULL_PRIMARY): sees particles but not the first-person
        // player. Bounce rays are secondary (CULL_SECONDARY): exclude particles, include the player.
        uint preSecondaryMask = CULL_SECONDARY | ((pathState & LOOP_FIRST_PERSON) != 0u ? CULL_FIRST_PERSON : 0u);
        // Far geometry serves camera hits, direct shadows and optics. Diffuse continuation
        // traces the local scene, avoiding repeated path segments against the coarse world.
        bool preDistantOptics = (pathState & (LOOP_SHOW_CELESTIAL | LOOP_CUR_WATER)) != 0u;
        bool nativeWaterExit = (pathState & LOOP_BOUNCE_MASK) != 0u && (pathState & LOOP_CUR_WATER) != 0u
                && traceNativeWaterExitOnly(preSecondaryMask, ro, 0.0, rd, 10000.0, rayConeWidth, rayConeSpread);
        bool nativeContinuation = !nativeWaterExit && (pathState & LOOP_BOUNCE_MASK) != 0u
                && (pathState & LOOP_DEPTH_MASK) == 0u && preDistantOptics
                && traceNativeContinuationOnly(preSecondaryMask, ro, 0.0, rd, 10000.0, rayConeWidth, rayConeSpread);
        if ((pathState & LOOP_BOUNCE_MASK) == 0u && (pathState & LOOP_USE_PRIMARY_HIT) != 0u) {
            payload = unpackPrimaryHit(ConstPtr<PackedPrimaryHit>(worldPush.primaryHitAddr)[pixelIndex]);
        } else if (!nativeWaterExit && !nativeContinuation) {
            bool preShowCelestial = (pathState & LOOP_SHOW_CELESTIAL) != 0u;
            int preBounce = int(pathState & LOOP_BOUNCE_MASK);
            bool needTrace = true;
            uint traceMask = preSecondaryMask;
            bool traceIncludeDist = preDistantOptics;
            bool traceCamCloud = false;
            if (preBounce == 0) {
                if (worldPush.primaryHitAddr != 0) {
                    traceMask = 0u;
                    traceIncludeDist = false;
                    traceCamCloud = true;
                } else {
                    needTrace = !traceCameraNativeOnly(ro, 0.0, rd, 10000.0, rayConeWidth, rayConeSpread);
                    traceMask = CULL_PRIMARY;
                    traceIncludeDist = true;
                }
            }
            if (needTrace) {
                uint cloudPackedPix = packCompactPixel(startPix);
                bool hasCloudPix = compactIndirect && traceCamCloud;
#ifdef CAUSTICA_ENABLE_EXT_SER
                // SER lifetime phase: keep paths that are not roulette-eligible, paths that may terminate via
                // roulette, and paths guaranteed to end at the bounce cap in separate coherence groups.
                int preMax = int(worldPush.maxBounces);
                int preRr = preMax <= 3 ? 1 : 2;
                uint pathPhaseHint = preBounce >= preMax ? 2u : (preBounce >= preRr ? 1u : 0u);
                traceRadianceReordered(traceMask, ro, 0.0, rd, 10000.0,
                        preShowCelestial, rayConeWidth, rayConeSpread, pathPhaseHint,
                        traceIncludeDist, traceCamCloud, cloudPackedPix, hasCloudPix);
#else
                traceRadiance(traceMask, ro, 0.0, rd, 10000.0,
                        preShowCelestial, rayConeWidth, rayConeSpread,
                        traceIncludeDist, traceCamCloud, cloudPackedPix, hasCloudPix);
#endif
            }
        }
        int bounce = int(pathState & LOOP_BOUNCE_MASK);
        if (diagStatsAddr != 0) {
            uint bSlot = min(uint(bounce), 8u);
            sharcDiagAdd(diagStatsAddr, bSlot, 1u); // activePaths[b]
            if (bounce >= 1) diagHadBounce1 = true;
            if (bounce >= 3) diagHadBounce3 = true;
        }
        bool curWater = (pathState & LOOP_CUR_WATER) != 0u;
        bool showCelestial = (pathState & LOOP_SHOW_CELESTIAL) != 0u;
        bool firstPerson = (pathState & LOOP_FIRST_PERSON) != 0u;
        bool curIsAir = traceMediumIsAir(curWater, unpackHalf2(mediumIors).x, curExtBits);
        bool columnReflection = bounce > 0 && (pathState & LOOP_DEPTH_MASK) == 0u && showCelestial && curIsAir
                && traceNativeColumnReflection(ro, rd, RAY_TMIN, 10000.0);
        if ((pathState & LOOP_OPTICAL_PENDING) != 0u) {
            lightingProbeOpticalHit(opticalRecord, ro, rd, curWater, nativeWaterExit, nativeContinuation,
                    columnReflection);
            pathState &= ~LOOP_OPTICAL_PENDING;
        }
        if (bounce == 0) {
            firstPerson = (payload.flags & PAYLOAD_FIRST_PERSON) != 0u;
            pathState = firstPerson ? (pathState | LOOP_FIRST_PERSON) : (pathState & ~LOOP_FIRST_PERSON);
        }

        // Before shading can overwrite the payload, extend the deterministic prefix or
        // commit its actual terminal. Only sample zero writes; all samples share the
        // same bounded roulette deferral so survival does not randomly select guides.
#ifdef CAUSTICA_PSR
        bool psrContinue = false;
        if ((pathState & LOOP_PSR_PREFIX) != 0u) {
            uint reason = psrActualPrimaryReason(firstPerson || (payload.flags & PAYLOAD_FIRST_PERSON) != 0u, curIsAir,
                    uint(int(worldPush.maxBounces) - bounce));
            psrContinue = reason == PSR_APPLIED && uint(bounce) < psrMirrorLimit();
            if (psrContinue) {
                PsrActualMirror mirror = captureActualMirror(ro + rd * payload.hitT, rd);
                if ((pathState & LOOP_CAPTURE_PSR) != 0u) appendPsrMirror(psrChain, mirror);
                if (pc.debugView != 0u) {
                    // A pure delta metal has exactly one continuation; the same origin, direction
                    // and cone are used by the normal lighting branch below, without evaluating NEE.
                    rayConeWidth = max(rayConeWidth + rayConeSpread * max(payload.hitT, 0.0), RAY_CONE_MIN_WIDTH);
                    ro = ro + rd * payload.hitT + mirror.normal * SURF_BIAS;
                    rd = reflect(rd, mirror.normal);
                    pathState = (pathState | LOOP_SHOW_CELESTIAL) + (1u << LOOP_DEPTH_SHIFT);
                    continue;
                }
            } else {
                int2 psrPix = int2(startPix);
                if ((pathState & LOOP_CAPTURE_PSR) != 0u && psrChain.count > 0u) {
                    if (psrGlassEnabled() && payload.hitT > 0.0
                            && payloadMaterial() == MATERIAL_DIELECTRIC && curIsAir
                            && !firstPerson) {
                        // Guide-only deterministic probe: actual stochastic dielectric shading below
                        // sees exactly the original payload, RNG and medium state.
                        Payload original = payload;
                        reason = resolvePsrGlass(psrPix,psrSize,psrChain,ro,rd,
                                rayConeWidth,rayConeSpread,uint(int(worldPush.maxBounces)-bounce));
                        payload = original;
                    } else {
                        reason = writeActualPsrGuides(psrPix, psrSize, psrChain, ro, rd);
                    }
#ifdef CAUSTICA_FG_MIRROR
                    if ((pathState & LOOP_USE_PRIMARY_HIT) != 0u
                            && (worldPush.flags & FIRST_INTERFACE_GUIDES_FLAG) != 0u) {
                        if (actualPsrApplied(reason)) {
                            writeFgMirrorMotion(psrPix, int2(psrSize), fgReflectionMotion);
                        } else if (payload.hitT >= 0.0 && psrChain.count <= psrMirrorLimit()) {
                            // Even when RR keeps its conservative guide (e.g. water, ice, mixed glass,
                            // or rough metal reflected inside a mirror), still unfold virtual depth and
                            // motion for DLSS-FG so the mirror has no physical-motion holes.
                            float3 fgHit = (ro - worldPush.camOffset) + rd * payload.hitT;
                            PsrVirtualGeometry fgGeom = unfoldPsrChain(psrChain, fgHit,
                                    float3(payload.motionPrev), float3(payload.normal));
                            float4 fgCur = mul(worldPush.curViewProj, float4(fgGeom.position, 1.0));
                            float4 fgPrev = mul(worldPush.prevViewProj,
                                    float4(fgGeom.previousPosition + worldPush.camDelta, 1.0));
                            if (all(isfinite(fgCur)) && all(isfinite(fgPrev))
                                    && fgCur.w > 1.0e-5 && fgPrev.w > 1.0e-5) {
                                float vDepth = fgCur.z / fgCur.w;
                                float2 vMv = (fgPrev.xy / fgPrev.w - fgCur.xy / fgCur.w) * 0.5 * psrSize;
                                writeFgMirrorMotionWithDepth(psrPix, int2(psrSize), vDepth, vMv);
                            }
                        }
                    }
#endif
                }
                if (pc.debugView != 0u) return actualPsrDebugColor(psrPix, reason);
                pathState &= ~LOOP_PSR_PREFIX;
            }
        }
#endif

        float segmentDistance = payload.hitT < 0.0 ? 10000.0 : payload.hitT;
        bool airVolumeConsumed = (pathState & LOOP_AIR_CONSUMED) != 0u;
        bool skipConsumedCameraSegment = airVolumeConsumed && bounce == 0;
        bool skipDiagAirCloud = diagNoIndAirCloud && bounce > 0;
        float3 segRad = float3(0.0, 0.0, 0.0);
        float3 segTrans = float3(1.0, 1.0, 1.0);
        if (curIsAir && !skipConsumedCameraSegment && !skipDiagAirCloud) {
            AirVolumeResult air = integrateIndirectAirFog(ro, rd, segmentDistance);
            float3 contribution=throughput*air.radiance;L+=contribution;lightingProbeAdd(6u,contribution);
            throughput *= air.transmittance;
            segRad += segTrans * air.radiance;
            segTrans *= air.transmittance;
        }
#ifdef CAUSTICA_VOLUME_CLOUDS
        // Pass A already integrated its terminal finite segment, including a
        // queued dielectric branch. Other finite rays may also cross a deck;
        // guard by cloud-deck altitude so low-altitude indoor bounces skip the march.
        if (!airVolumeConsumed && !skipDiagAirCloud && payload.hitT >= 0.0 && curIsAir
                && segmentMayCrossClouds(worldPush, ro, rd, segmentDistance)) {
            float4 cloud = indirectCloudSegment(ro, rd, segmentDistance);
            float3 contribution = throughput * cloud.rgb;
            L += contribution;
            lightingProbeAdd(6u, contribution);
            throughput *= cloud.a;
            segRad += segTrans * cloud.rgb;
            segTrans *= cloud.a;
        }
#endif
        pathState &= ~LOOP_AIR_CONSUMED;
        if ((curExtBits & 0x07FFFFFFu) != 0u) {
            float3 curExt = unpackRgb9e5(curExtBits);
            if (any(curExt > 0.0)) {
                float3 effectiveExtinction = waterEffectiveExtinction(
                        curExt, curWater, worldPush.waterTuning.y);
                float3 segmentTransmittance = exp(-effectiveExtinction * segmentDistance);
                if (bounce > 0 && curWater && worldWaterFogEnabled() && worldWaterFogStrength() > 0.0) {
                    float3 waterScatter = waterSecondaryScatter(segmentTransmittance,
                            worldPush.lightRadiance.xyz, worldWaterFogStrength());
                    float3 contribution = throughput * waterScatter;
                    L+=contribution;lightingProbeAdd(7u,contribution);
                    segRad += segTrans * waterScatter;
                }
                throughput *= segmentTransmittance;
                segTrans *= segmentTransmittance;
            }
        }

        if (payload.hitT < 0.0) {
            // world.rmiss writes sky radiance (gradient + sun/moon disc + stars) into payload.albedo. The
            // packed show-celestial flag decides whether this path segment may see the bright disc.
            float3 sky = payload.albedo;
            if (prevSharcSlot != SHARC_INVALID_SLOT) {
                sharcDepositSplit(worldPush.sharcConfigAddr, prevSharcSlot,
                        unpackRgb9e5(prevSharcDirectBits),
                        clampIndirectContribution(segRad + segTrans * sky), seed);
                prevSharcSlot = SHARC_INVALID_SLOT;
            }
            float3 contribution = throughput * sky;
            if (bounce > 0 && (!showCelestial || rayConeSpread >= 0.008)) {
                contribution = clampIndirectContribution(contribution);
            }
            L += contribution;
            lightingProbeAdd(5u, contribution);
            if (diagStatsAddr != 0) {
                sharcDiagAdd(diagStatsAddr, 9u + min(uint(bounce), 8u), 1u); // skyMiss[b]
                float skyL = luminance(contribution);
                sharcDiagAdd(diagStatsAddr, 59u, uint(clamp(skyL * 256.0, 0.0, 65535.0)));
                if (bounce == 0) diagDirectLum += skyL;
                else { diagIndirectLum += skyL; if (bounce >= 3) diagDeepLum += skyL; }
            }
            break;
        }

        // Beer–Lambert: attenuate along the segment just travelled by the medium it lay inside. Applies
        // to every hit reached while inside a volume dielectric (its own exit face, or whatever content
        // lies within it), shifting the transmitted radiance with distance. Air's extinction is zero, so
        // the ordinary case costs one comparison.
        float3 n = normalize(float3(payload.normal)); // recover unit length after half-normal storage
        float3 hitPos = ro + rd * payload.hitT;
        rayConeWidth = max(rayConeWidth + rayConeSpread * max(payload.hitT, 0.0), RAY_CONE_MIN_WIDTH);
        uint material = payloadMaterial();
        lightingProbeHit(payload.flags);
        int hitDepth = int((pathState & LOOP_DEPTH_MASK) >> LOOP_DEPTH_SHIFT);
        pathState += (1u << LOOP_DEPTH_SHIFT);

        // ---- Dielectric interface: water, stained glass, ice. ONE handler and one behaviour — every
        // dielectric is a volume. Fresnel from the relative index across the face, then reflect or
        // refract; no diffuse response and no sun NEE, because the surface is specular. Transmission
        // pushes or pops a participating medium, and the segment travelled inside it is attenuated by
        // that medium's extinction rather than by a tint multiply at the interface.
        //
        // Water is the only material that adds anything: the animated wave normal, and a medium marked
        // for the caustic term. Which side of the face we are on comes from the geometry
        // (payloadDielectricEntering), so a stray or missing face cannot desync the medium for the rest
        // of the path.
        if (material == MATERIAL_WATER || material == MATERIAL_DIELECTRIC) {
#ifndef CAUSTICA_LIGHTING_PROBE
            if (material == MATERIAL_WATER && payloadDielectricEntering()
                    && !curWater && n.y > 0.5
                    && (payload.flags & PAYLOAD_NATIVE_SURFACE) == 0u
                    && waterSuppressedByBoatMaskInline(hitPos)) {
                ro = hitPos + rd * 1.0e-3;
                pathState -= (1u << LOOP_DEPTH_SHIFT);
                continue;
            }
#endif
            prevSharcSlot = SHARC_INVALID_SLOT;
            pathState &= ~LOOP_TWO_POINT_PUFFS;
            // A dielectric has no local shading term. At the path cap its continuation cannot be traced,
            // so avoid computing an unused Fresnel choice, medium update, and roulette step.
            int maxBouncesDiel = int(worldPush.maxBounces);
            if (bounce >= maxBouncesDiel) {
                break;
            }
            bool isWater = material == MATERIAL_WATER;
            bool entering = payloadDielectricEntering();
            float3 tint = payload.albedo;
            float transmission = clamp(payloadTransmission(), 0.0, 1.0);

            // Ripple the (near-flat) surface normal for Fresnel and reflection glints. Water transmission
            // uses its independently bounded low-frequency role. The pushed anchor (terrain origin mod
            // 4096) survives the per-move terrain rebase.
            float3 geometricNormal = n; // unrippled; ray origins offset along this
            float2 waterDomain = hitPos.xz + worldPush.waterAnchor.xy;
            float waterFootprint = rayConeWidth / max(abs(dot(-rd, geometricNormal)), 0.2);
            float waterWaveDensity = worldWaterWaveDensity(worldPush.waterWaveShape);
            bool useHpWater = isWater && worldPush.waterRipples != 0u && hpWaterActive(worldPush.hpWaterConfigAddr);
            // In 0.5 Lite only resolve fine slopes on optical paths. Diffuse GI
            // still crosses the water interface with the same IOR and absorption.
            bool diffuseWater = !showCelestial && (pathState & LOOP_SURFACE_WATER) != 0u;
            bool shadeWaves = isWater && !diffuseWater && (showCelestial || worldPush.waterSystem != WATER_SYSTEM_V05);
            if (shadeWaves) {
                if (useHpWater) {
                    float2 curGrad = hpWaterViewSurfaceGradAddr(worldPush.hpWaterConfigAddr, waterDomain, hitPos.xz,
                            rd, geometricNormal, rayConeWidth, worldPush.waterParams.w,
                            worldWaterWaveStrength(), worldPush.weather.x,
                            payloadRainExposure(payload.flags), false, waterWaveDensity);
                    n = waterNormalFromGrad(geometricNormal, curGrad);
                } else {
                    n = applyWaterWaves(geometricNormal, waterDomain,
                            worldPush.waterParams.w, waterFootprint, worldWaterWaveStrength(),
                            worldPush.weather.x, payloadRainExposure(payload.flags),
                            worldPush.waterSystem == WATER_SYSTEM_V05, waterWaveDensity);
                }
                n = waterReflectionNormal(rd, geometricNormal, n);
            }

            // The medium this face opens into, and the one it returns to on the way out — which is what
            // the stack remembers.
            Medium entered = makeDielectricMedium(isWater, max(payloadIor(), 1.0), tint, transmission);
            bool outsideWater = !isWater && !entering
                    && (payload.flags & PAYLOAD_DIELECTRIC_OUTSIDE_WATER) != 0u;
            bool outsideAir = !isWater && !entering
                    && (payload.flags & PAYLOAD_DIELECTRIC_OUTSIDE_AIR) != 0u;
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
            float3 mappedFace = mappedGlassFace(payload);
            if (dot(mappedFace,mappedFace)>0.5) {
                n = guardMappedGlass(rd,n,mappedFace,etaI/etaT,transmittedDir);
            }
            float F = fresnelDielectric(clamp(dot(-rd,n),0.0,1.0),etaI,etaT);
            if (dot(transmittedDir, transmittedDir) <= 0.0) {
                F = 1.0;
            }
            // The translucent terrain layer is recessed by TRANSLUCENT_INSET (RtTerrainMesher), so a
            // glass/ice face touching a slab or stair sits a hair behind that neighbour's surface. A full
            // SURF_BIAS would restart the transmitted ray past the neighbour and see through it. Water
            // comes from the fluid mesher, which applies no inset, so it takes the ordinary bias.
            float transmitBias = isWater ? SURF_BIAS : INSET_TRANSMIT_BIAS;

            // Deterministic first-dielectric split behind mirrors (reuses the pixel's already-allocated
            // empty splitRecord slot — 0 extra VRAM, 0 local arrays, 0 cost on non-mirror pixels).
            // Eliminates 1-SPP Fresnel salt-and-pepper noise on oblique glass/water seen inside mirrors.
            bool doMirrorSplit = splitRecordSlot != PATH_NO_NEXT && bounce < maxBouncesDiel
                    && dot(transmittedDir, transmittedDir) > 0.0 && F > 0.01 && F < 0.99
                    && showCelestial && rayConeSpread < 0.008;
            if (doMirrorSplit) {
                float3 reflDir = normalize(reflect(rd, n));
                PackedPathSegment deferredRefl;
                deferredRefl.ro = dielectricOrigin(hitPos, geometricNormal, mappedFace, reflDir, SURF_BIAS);
                deferredRefl.rd = packUnorm16x2(octEncode(reflDir));
                deferredRefl.throughput = packRgb9e5(throughput * F);
                deferredRefl.currentExtinction = curExtBits;
                deferredRefl.outerExtinction = outExtBits;
                deferredRefl.mediumIors = mediumIors;
                deferredRefl.rayCone = packHalf2(float2(rayConeWidth, rayConeSpread));
                deferredRefl.seed = seed ^ 0xa511e9b3u;
                deferredRefl.pathFlags = (uint(bounce + 1) & 15u)
                        | (1u << 8u)
                        | (curWater ? (1u << 9u) : 0u)
                        | ((pathState & LOOP_OUT_WATER) != 0u ? (1u << 10u) : 0u)
                        | (firstPerson ? PATH_FIRST_PERSON : 0u);
                deferredRefl.nextRecord = PATH_NO_NEXT;
                DevicePtr<PackedPathSegment>(pc.pathQueueAddr)[splitRecordSlot] = deferredRefl;
                outNextRecord = splitRecordSlot;
                splitRecordSlot = PATH_NO_NEXT;
                throughput *= (1.0 - F);
            }

            bool chooseReflection = !doMirrorSplit && (rndf(seed) < F);
            if (chooseReflection) {
                rd = reflect(rd, n);
                ro = dielectricOrigin(hitPos, geometricNormal,mappedFace,rd,SURF_BIAS);
            } else {
                if (dot(transmittedDir, transmittedDir) <= 0.0) break; // TIR with F < 1 cannot happen
                rd = normalize(transmittedDir);
                ro = dielectricOrigin(hitPos, geometricNormal,mappedFace,rd,transmitBias);
                // Crossing into or out of the volume. Absorption is the medium's job from here, so the
                // tint is NOT also multiplied into the throughput — that would double-count it.
                if (entering) {
                    outExtBits = curExtBits;
                    curExtBits = packRgb9e5(entered.extinction);
                    mediumIors = packHalf2(float2(entered.ior, curIors.x));
                    pathState = (pathState & ~(LOOP_CUR_WATER | LOOP_OUT_WATER))
                            | (entered.water ? LOOP_CUR_WATER : 0u)
                            | (curWater ? LOOP_OUT_WATER : 0u);
                } else if (outsideWater) {
                    curExtBits = packRgb9e5(waterExtinction(float3(payload.f0)));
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
            // Preserve LOOP_SHOW_CELESTIAL across dielectric interfaces rather than forcing it on:
            // primary/mirror rays (showCelestial == true) continue seeing sun/moon/lamps through glass
            // and water, while diffuse rays (showCelestial == false) already evaluated Sun & RIS NEE
            // straight through glass/water — flipping showCelestial back on double-counted indoor lamps
            // and sun discs through windows as severe caustic fireflies.
            prevBsdfPdf = 0.0;
            // Defer Russian roulette along pure specular camera/mirror/glass prefixes so multi-glass
            // transmissions and mirrors behind glass do not suffer 50%-85% black-pixel dropout noise.
            bool sharpSpecPrefix = showCelestial && rayConeSpread < 0.008;
            if (max(throughput.r, max(throughput.g, throughput.b)) <= 1.0e-4) {
                break;
            }
            int rrStartDiel = maxBouncesDiel <= 3 ? 1 : 2;
            if (bounce >= rrStartDiel && !sharpSpecPrefix) {
                float q = clamp(max(throughput.r, max(throughput.g, throughput.b)), 0.02, 1.0);
                if (rndf(seed) > q) {
                    break;
                }
                throughput /= q;
            }
            continue;
        }

        bool risOn = worldPush.risCandidates > 0u && worldPush.lightCount > 0u && pc.lightBufAddr != 0;

        // Particles (material == 2): camera-facing receiver billboard. The instance mask keeps particles
        // off secondary rays, so this only fires at bounce 0; they receive direct light and one diffuse
        // path continuation into the scene, but never appear in shadows/reflections/GI or emit radiance.
        if (material == MATERIAL_PARTICLE) {
            prevSharcSlot = SHARC_INVALID_SLOT;
            float3 albedo = payload.albedo;
            payload = {};
            uint pSeed = seed;
            uint pPropSeed = proposalSeed;
            L += shadeParticleVertex(hitPos, n, rd, throughput, albedo, risOn, bounce, pSeed, pPropSeed);
            seed = pSeed;
            proposalSeed = pPropSeed;

            if (bounce >= int(worldPush.maxBounces)) {
                break;
            }
            throughput *= albedo;
            ro = hitPos + n * SURF_BIAS;
            rd = cosineDir(n, seed);
            rayConeSpread = max(rayConeSpread, RAY_CONE_DIFFUSE_SPREAD);
            pathState &= ~LOOP_SHOW_CELESTIAL; // diffuse receiver: direct sun/moon was handled by NEE above
            prevBsdfPdf = 0.0;
            continue;
        }

        float3 albedo = payload.albedo;
        float3 geoN = unpackOpaqueGeoNormal(payload.iorTransmission, n);
        float sssEncoded = payloadSssEncoded();
        float sssGlobal = worldSssStrength(worldPush);
        uint sssQuality = worldSssQuality(worldPush);
        float sss = sssGlobal > 0.0 ? decodeSssStrength(sssEncoded) : 0.0;
        bool sssThin = sss > 0.0 && decodeSssThin(sssEncoded);
        uint sssTintMode = decodeSssTintMode(sssEncoded);
        int maxSssDepth = sssQuality >= 2u ? 2 : MAX_SSS_INDIRECT_DEPTH;

        // Material split. Metals tint F0 by albedo and have no diffuse lobe; dielectrics use a fixed
        // 0.04 F0, sourced from the chit (LabPBR custom/metal F0, or the dielectric default it applies).
        float rough = clamp(payloadRoughness(), 0.0, 1.0);
        float metal = clamp(payloadMetalness(), 0.0, 1.0);
        // Unresolvably tight lobes become exact delta mirrors; everything else keeps its authored value.
        // Snapping to 0 also propagates into the guide buffers, which is what tells RR to hold the
        // reflection sharp instead of accumulating it as a glossy lobe.
        bool exactSpecular = isDeltaAlpha(rough);
        // Path space regularization on secondary bounces: widens diffuse->glossy (D->S) and
        // non-mirror glossy->glossy (S->S) caustics without blurring primary reflections, mirrors,
        // water, glass, or wet puddles (rayConeSpread < 0.008 at bounce 1).
        if (bounce > 0) {
            if (!showCelestial) {
                rough = max(rough, 0.35);
                exactSpecular = false;
            } else if (rayConeSpread >= 0.008 || (bounce >= 2 && !exactSpecular)) {
                rough = max(rough, 0.25);
                exactSpecular = false;
            }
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

        // Emissive surfaces (lava, glowstone, torches, ...) add radiance directly, colored by albedo.
        // RIS emitter NEE: the direct-hit emission term is gated only for emitters RIS actually samples
        // (payload emitter-in-list bit) — and then only off diffuse continuation rays (showCelestial
        // false), which the previous vertex's RIS already accounted for; the primary ray and
        // specular/dielectric bounces (showCelestial true) still add it, since no emitter NEE happened
        // along those. Emitters NOT in the light buffer (sparse/sub-threshold footprints, entities) are
        // never NEE-sampled, so they always gather — bit-identical to the no-NEE path, no energy lost.
        // Emission is already the full HDR strength (EMISSIVE_STRENGTH baseline * any override
        // multiplier baked in Java at material-compile time — see MaterialHeader.features packing).
        float emission = payloadEmission();
        bool sharpMirrorRay = showCelestial && rayConeSpread < 0.008;
        bool entityEmitter = (payload.flags & PAYLOAD_ENTITY_EMITTER) != 0u;
        if (bounce > 0 && entityEmitter && emission > 0.0) {
            // Un-MIS'd micro entity emitters (held light blocks on the 3rd-person player body,
            // dropped emissive items, mob eyes) stay full-HDR on camera rays and crisp mirror/water
            // reflections (rayConeSpread <= 0.004), but fade out on glossy and diffuse bounces where
            // tiny solid angles produce severe fireflies.
            float entityScale = showCelestial ? (1.0 - smoothstep(0.004, 0.012, rayConeSpread)) : 0.0;
            emission *= entityScale;
        }
        // One gate drives both the RIS call below and the direct-hit emission weighting here. When the
        // previous bounce traced a non-delta BSDF continuation from a vertex that evaluated RIS with
        // power-alias MIS, both NEE and BSDF hits participate via Veach power heuristic (eliminating
        // glossy double-counting and 1/ps fireflies while smoothing near-field diffuse hits).
        bool gateEmitter = risOn && !useNativeLightmap && payloadEmitterInList();
        bool allowEmitterMis = !diagNoMis && prevBsdfPdf > 0.0 && gateEmitter && pc.lightAliasAddr != 0;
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
                float areaPdf = emitterAreaProposalPdf(luminance(emitted), lightSec,
                        prevRisCtx.invWeightSum, prevRisCtx.cellCoord, prevRisCtx.localProb);
                float neeSolidPdf = areaPdf * (dist2 / cosL) * prevRisCtx.risM;
                misWeight = misPowerWeight(prevBsdfPdf, neeSolidPdf);
            }
            // Scale energy after MIS. Proposal probabilities use the unscaled light table.
            gatheredEmission = emitted * misWeight * worldPush.lightingScale.w;
            if (bounce > 0 && !sharpMirrorRay && !gateEmitter && !entityEmitter) {
                float sparseLimit = lerp(1.5, 6.0, clamp(worldPush.sunDir.w, 0.0, 1.0));
                gatheredEmission = clampLuminance(gatheredEmission, sparseLimit);
            }
            float3 contribution = throughput * gatheredEmission;
            if (bounce > 0) {
                float emitLimit = (bounce == 1 && sharpMirrorRay)
                        ? MAX_INDIRECT_CONTRIB_LUM : indirectContribLimit();
                contribution = clampLuminance(contribution, emitLimit);
            }
            L += contribution;
            if (diagStatsAddr != 0) {
                float emL = luminance(contribution);
                if (bounce == 0) diagDirectLum += emL;
                else { diagIndirectLum += emL; if (bounce >= 3) diagDeepLum += emL; }
            }
            lightingProbeAdd(4u, contribution);
            lightingProbeSource(2u, contribution, hitPos, payload.flags, ro, uint(bounce));
        }

        float hitDist = payload.hitT;
        // Any non-metallic, non-delta surface has a view-independent Lambertian diffuse lobe
        // (diffAlb * E/pi), regardless of LabPBR microfacet roughness. Specular/mirror rays
        // (showCelestial == true) are strictly excluded from SHaRC termination below so glossy
        // and mirror reflections stay razor-sharp while smooth indoor walls gain full SHaRC GI.
        bool flatForSharc = dot(n, geoN) >= 0.70;
        // A diffuse ray escaping to sky or terminating at an emitter above
        // is direct lighting. Only its reflected component is indirect.
        // Scale camera throughput once, never the irradiance fed back to SHaRC.
        if (!showCelestial && (pathState & LOOP_BOUNCE_SCALED) == 0u) {
            throughput *= worldPush.lightingScale.z;
            pathState |= LOOP_BOUNCE_SCALED;
        }
        bool sharcSurface = sharcOn && !useNativeLightmap && !firstPerson
                && metal < 0.5 && !exactSpecular && flatForSharc;
        bool wantSharcSlot = sharcOn && !useNativeLightmap && !firstPerson;
        bool mayInsertSharcSlot = wantSharcSlot
                && (bounce == 0 || sharcUpdatePath || (bounce == 1 && hitDist < 1.5));
        SharcConfig sharcCfg = {};
        if (wantSharcSlot) {
            sharcCfg = sharcLoadConfig(worldPush.sharcConfigAddr);
        }
        uint64_t sharcVisAccumAddr = wantSharcSlot ? sharcCfg.visAccumAddr : 0;
        uint curSharcSlot = wantSharcSlot
                ? (mayInsertSharcSlot
                        ? sharcInsertSlotCfg(sharcCfg, hitPos, geoN, worldPush.camOffset)
                        : sharcQuerySlotCfg(sharcCfg, hitPos, geoN, worldPush.camOffset))
                : SHARC_INVALID_SLOT;
        if (diagStatsAddr != 0 && bounce >= 1 && sharcSurface) {
            sharcDiagAdd(diagStatsAddr, 51u, 1u); // sharcEligible
        }
        float3 cachedIrrad = float3(0.0, 0.0, 0.0);
        uint cachedCount = 0u;
        bool hasWarmCache = (bounce >= 1) && sharcSurface && curSharcSlot != SHARC_INVALID_SLOT
                && sharcReadIrradCfg(sharcCfg, curSharcSlot, cachedIrrad, cachedCount);
        if (diagStatsAddr != 0 && bounce >= 1 && sharcSurface && !hasWarmCache) {
            sharcDiagAdd(diagStatsAddr, 62u, 1u); // sharcQueryMiss
        }
        if (prevSharcSlot != SHARC_INVALID_SLOT && hasWarmCache) {
            // Cap bounce-propagation reflectance at 0.88 so infinite-bounce SHaRC radiosity cannot
            // over-amplify white/high-albedo surfaces beyond finite 8-bounce path tracing.
            float3 propAlb = min(diffAlb, float3(0.88, 0.88, 0.88));
            sharcDepositSplit(worldPush.sharcConfigAddr, prevSharcSlot,
                    unpackRgb9e5(prevSharcDirectBits),
                    clampIndirectContribution(segRad + segTrans * (gatheredEmission + propAlb * cachedIrrad)), seed);
            prevSharcSlot = SHARC_INVALID_SLOT;
        }
        // Terminate diffuse indirect bounces (!showCelestial) on a warm world-space SHaRC entry:
        // - Query paths (87.5%): terminate at bounce 1 past 1.5 blocks (preserving crisp corner AO),
        //   or at bounce >= 2 regardless of distance.
        // - Update paths (12.5%): continue past warm voxels so deep multi-bounce GI stays unbiased
        //   and responsive to dynamic lights/doors.
        if (diagStatsAddr != 0 && hasWarmCache && !showCelestial && bounce == 1 && !sharcUpdatePath && hitDist < 1.5) {
            sharcDiagAdd(diagStatsAddr, 53u, 1u); // sharcRejectedClose
        }
        if (hasWarmCache && !showCelestial && !sharcUpdatePath
                && ((bounce == 1 && hitDist >= 1.5) || bounce >= 2)) {
            float3 sharcContrib = throughput * diffAlb * cachedIrrad;
            if (bounce > 0) {
                sharcContrib = clampIndirectContribution(sharcContrib);
            }
            L += sharcContrib;
            if (diagStatsAddr != 0) {
                sharcDiagAdd(diagStatsAddr, 36u + min(uint(bounce), 8u), 1u); // sharcHit[b]
                float scL = luminance(sharcContrib);
                sharcDiagAdd(diagStatsAddr, 61u, uint(clamp(scL * 256.0, 0.0, 65535.0)));
                diagIndirectLum += scL;
                if (bounce >= 3) diagDeepLum += scL;
            }
            lightingProbeAdd(5u, sharcContrib);
            break;
        }

        // NEE: direct light from the dominant celestial body (sun by day, moon by night) — Lambert
        // diffuse + GGX specular, one shadow ray. Jitter the light direction within its square angular
        // extent (worldPush.lightDir.w half-angle) so the shadow ray samples the light's quad — soft penumbrae
        // over accumulation. The same sampled direction drives ndl, the shadow ray, and the specular
        // half-vector.
        // Payload is unread past this point; clearing it keeps all 54B off shadow TraceRay live state.
        bool nativeSurfaceHit = (payload.flags & PAYLOAD_NATIVE_SURFACE) != 0u;
        float parallaxShadow = payloadParallaxShadow();
        payload = {};
        float3 lightDir = normalize(worldPush.lightDir.xyz);
        float lightHalfAngle = worldPush.lightDir.w;
        if (lightHalfAngle > 0.0) {
            lightDir = sampleSquare(lightDir, lightHalfAngle, seed);
        }
        bool recordPrimarySun = bounce == 0 && lightingProbeWantsPrimarySun();
        float sunVisProb = 1.0;
        float risVisProb = 1.0;
        uint sunVisConf = 0u;
        uint risVisConf = 0u;
        if (sharcOn && !diagNoVisRr && !recordPrimarySun && curSharcSlot != SHARC_INVALID_SLOT) {
            float minShadowProb = bounce == 0 ? 0.125 : 0.0625;
            sharcShadowProbabilitiesCfg(sharcCfg, curSharcSlot, minShadowProb,
                    sunVisProb, risVisProb, sunVisConf, risVisConf);
        }
        bool visRecordSubsample = (((startPix.x * 5u + startPix.y * 7u + worldPush.frameIndex) & 15u) == 0u);

        float rawNdl = dot(n, lightDir);
        float geoRawNdl = dot(geoN, lightDir);
        float ndl = max(0.0, rawNdl);
        float3 solarDiffuseIrrad = float3(0.0, 0.0, 0.0);
        if (geoRawNdl > 0.0 && ndl > 0.0 && !diagNoSolar) {
            bool doSolarShadow = (sunVisProb >= 1.0) || (rndf(seed) < sunVisProb);
            if (doSolarShadow) {
                if (diagStatsAddr != 0) sharcDiagAdd(diagStatsAddr, 49u, 1u); // solarShadowCast
                float3 solarOrigin = hitPos + geoN * SURF_BIAS;
                VisibilityResult shadow = visibilityAt(solarOrigin, lightDir, 10000.0, startPix, curWater, recordPrimarySun);
                bool solarUnocc = max(shadow.transmittance.r, max(shadow.transmittance.g, shadow.transmittance.b)) > 0.0;
                if (diagStatsAddr != 0 && !solarUnocc) {
                    sharcDiagAdd(diagStatsAddr, 50u, 1u); // solarShadowOccluded
                }
                if (sharcOn && curSharcSlot != SHARC_INVALID_SLOT
                        && (sunVisProb < 1.0 || sunVisConf < 64u || visRecordSubsample)) {
                    sharcRecordSunVisAddr(sharcVisAccumAddr, curSharcSlot, solarUnocc);
                }
                float3 vis = shadow.transmittance * parallaxShadow;
#ifndef CAUSTICA_NEAR_ONLY
                if (bounce == 0 && nativeSurfaceHit && worldPush.lodShadowAddr != 0
                        && any(shadow.transmittance > 0.0)) {
                    LodShadowReader reader;
                    float hit = traceLodShadowColumns(reader, worldPush.lodShadowOrigin.xyz,
                            solarOrigin, lightDir, 10000.0);
                    if (hit >= 0.0) {
                        shadow.transmittance = float3(0.0);
                        vis = float3(0.0);
                        if (recordPrimarySun) {
                            shadow.blockerId = SHADOW_PROBE_COLUMN_BLOCKER;
                            shadow.blockerDistance = hit;
                        }
                    }
                }
#endif
                float cloudTransmittance = (recordPrimarySun || max(vis.r, max(vis.g, vis.b)) > 0.0)
                        ? cloudSunTransmittance(worldPush, solarOrigin, lightDir)
                        : 1.0;
                vis *= cloudTransmittance;
                if (curWater && worldWaterFogEnabled())
                    vis *= waterSunTransmission(unpackRgb9e5(curExtBits), shadow.waterHitT, worldWaterFogStrength());
                if (recordPrimarySun) lightingProbeRecordPrimarySun(shadow, cloudTransmittance);
                // Underwater receiver whose shadow ray crossed a water surface: scale the direct light by
                // the wave-refraction caustic at the exit point. Focusing scales the incident irradiance,
                // so it applies to the whole NEE term (diffuse + specular).
                if (curWater && (worldWaterWavesEnabled() || hpWaterActive(worldPush.hpWaterConfigAddr))
                        && worldPush.waterCaustics != 0u && shadow.waterHitT > 0.0
                        && max(vis.x,max(vis.y,vis.z)) > 0.0) {
                    float causticDepth = shadow.waterHitT * max(lightDir.y, 0.0);
                    float3 stableCausticDir = normalize(worldPush.lightDir.xyz);
                    if (worldPush.waterCaustics == WATER_CAUSTICS_PHOTONS && hpWaterActive(worldPush.hpWaterConfigAddr)) {
                        if (showCelestial && rayConeSpread < 0.02) {
                            hpWaterMarkCausticVisible(worldPush.hpWaterConfigAddr);
                        }
                        float hpWaveAmp = worldWaterWavesEnabled() ? worldWaterWaveStrength() : 0.0;
                        vis *= hpWaterCausticLookupAddr(worldPush.hpWaterConfigAddr,
                                solarOrigin, stableCausticDir,
                                causticDepth, hpWaveAmp, worldPush.sunDir.w,
                                worldWaterWaveDensity(worldPush.waterWaveShape),
                                rayConeWidth / max(.25, abs(dot(geoN,rd))));
                    } else if (worldPush.waterCaustics == WATER_CAUSTICS_ANALYTIC) {
                        vis *= waterCaustic(solarOrigin, stableCausticDir,
                                causticDepth, worldWaterWaveStrength());
                    }
                }
                float3 v = -rd;
                if (max(vis.r, max(vis.g, vis.b)) > 0.0) {
                    float invSunProb = sunVisProb < 1.0 ? (1.0 / sunVisProb) : 1.0;
                    vis *= invSunProb;
                    solarDiffuseIrrad = (INV_PI * ndl) * surfaceSunlight(worldPush) * vis;
                    float3 brdfCos = directSurfaceBrdfCosine(n, v, lightDir, diffAlb, F0, rough, !exactSpecular);
                    float3 solarContribution = throughput * brdfCos * surfaceSunlight(worldPush) * vis;
                    if (sss > 0.0 && hitDepth <= maxSssDepth) {
                        float3 wrapIrrad = sssFrontLitWrapIrrad(diffAlb, sss, sssThin, sssTintMode,
                                sssGlobal, rawNdl, surfaceSunlight(worldPush) * vis);
                        solarDiffuseIrrad += wrapIrrad;
                        solarContribution += throughput * diffAlb * wrapIrrad;
                    }
                    if (bounce > 0 || sunVisProb < 1.0) {
                        solarContribution = clampIndirectContribution(solarContribution);
                        solarDiffuseIrrad = clampIndirectContribution(solarDiffuseIrrad);
                    }
                    L += solarContribution;
                    if (diagStatsAddr != 0) {
                        float sL = luminance(solarContribution);
                        if (bounce == 0) diagDirectLum += sL;
                        else { diagIndirectLum += sL; if (bounce >= 3) diagDeepLum += sL; }
                    }
                    lightingProbeAdd(2u,solarContribution);
                }
            }
        }

        if (useNativeLightmap) {
            float3 fill = nativeDiffuseFill(nativeLight, n.y, worldPush.sunDir.w,
                    worldPush.weather.x, worldPush.weather.y);
            float3 contribution = throughput * diffAlb * fill * worldPush.lightingScale.x;
            L += contribution;
            lightingProbeAdd(5u, contribution);
            break;
        }

        int maxBounces = int(worldPush.maxBounces);
        float ps = bsdfLobeProbability(diffAlb, F0, max(dot(n, -rd), 0.0), exactSpecular);
        bool emitterMisActive = !diagNoMis && risOn && (risVisProb >= 1.0) && pc.lightAliasAddr != 0 && bounce < maxBounces;
        RisGridContext curRisCtx = risGridContextEmpty();

        // RIS direct lighting from block emitters with NEE<->BSDF MIS (single reservoir per vertex
        // to keep world.rgen compact and L1 I-cache resident; local 1/d^4 light grid focuses
        // candidates onto the active room without spatial/temporal correlation).
        float3 risDiffuseIrrad = float3(0.0, 0.0, 0.0);
        if (risOn) {
            bool doRisShadow = (risVisProb >= 1.0) || (rndf(seed) < risVisProb);
            if (doRisShadow) {
                float activeSss = (sss > 0.0 && hitDepth <= maxSssDepth) ? sssEncoded : 0.0;
                uint risBudget = risCandidateBudget(worldPush.risCandidates, hitDepth);
                Reservoir r = risInitialWithBudgetAndContext(hitPos, n, geoN, -rd, rd, diffAlb, F0, rough, false, activeSss,
                                                             risBudget, seed, proposalSeed, curRisCtx);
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
                    sharcRecordRisVisAddr(sharcVisAccumAddr, curSharcSlot, risUnocc);
                }
                if (risVisProb < 1.0) {
                    float invRisProb = 1.0 / risVisProb;
                    contribution = clampIndirectContribution(contribution * invRisProb);
                    risIrrad = clampIndirectContribution(risIrrad * invRisProb);
                } else if (bounce == 0) {
                    float directCap = indirectContribLimit() * 2.0;
                    contribution = clampLuminance(contribution, directCap);
                    risIrrad = clampLuminance(risIrrad, directCap);
                }
                risDiffuseIrrad = risIrrad;
                if (bounce > 0) {
                    contribution = clampIndirectContribution(contribution);
                }
                L += contribution;
                if (diagStatsAddr != 0) {
                    sharcDiagAdd(diagStatsAddr, 45u, 1u); // risCalls
                    if ((risShadowFlags & 1u) != 0u) sharcDiagAdd(diagStatsAddr, 46u, 1u); // risNonZero
                    if ((risShadowFlags & 2u) != 0u) sharcDiagAdd(diagStatsAddr, 47u, 1u); // risShadowCast
                    if ((risShadowFlags & 4u) != 0u) sharcDiagAdd(diagStatsAddr, 48u, 1u); // risShadowOccluded
                    float rL = luminance(contribution);
                    sharcDiagAdd(diagStatsAddr, 60u, uint(clamp(rL * 256.0, 0.0, 65535.0)));
                    if (bounce == 0) diagDirectLum += rL;
                    else { diagIndirectLum += rL; if (bounce >= 3) diagDeepLum += rL; }
                }
                lightingProbeAdd(3u, contribution);
                lightingProbeSource(1u, contribution, r.pos, 0u, hitPos, uint(bounce));
            }
        }
        if ((bounce <= 1 || (showCelestial && bounce <= 4)) && !useNativeLightmap
                && ((!firstPerson && worldPush.handLightPos.w > 0.0) || worldPush.dynamicLightCount > 0u)) {
            float activeHandSss = (sss > 0.0 && hitDepth <= maxSssDepth) ? sssEncoded : 0.0;
            uint hSeed = seed;
            float3 dynContrib = throughput * shadeDynamicLightsRay(hitPos, n, geoN, -rd, rd, diffAlb, F0, rough,
                    exactSpecular, activeHandSss, sssGlobal, sssQuality, startPix, !firstPerson, hSeed);
            dynContrib *= worldPush.lightingScale.w;
            seed = hSeed;
            if (bounce > 0 && !sharpMirrorRay) {
                dynContrib = clampIndirectContribution(dynContrib);
            } else {
                dynContrib = clampLuminance(dynContrib, indirectContribLimit() * 1.5);
            }
            L += dynContrib;
            lightingProbeAdd(3u, dynContrib);
        }

        // Hardware ray-traced 3D volumetric / thin-canopy SSS transmission (reflections, underwater
        // kelp/coral, stained-glass views, and indirect bounces) — evaluated BEFORE sharcDepositSplit
        // so bounced SSS irradiance propagates consistently into SHaRC (eliminating checkerboard drift).
        if (sss > 0.0 && hitDepth <= maxSssDepth && !diagNoSolar) {
            float backNdl = max(0.0, -geoRawNdl);
            if (backNdl > 0.0) {
                float maxPen = sssMaxPenetration(sss, sssThin, sssQuality);
                float thick = sssThin ? 0.18 : 0.32;
                float3 sssCloudOrigin = hitPos - geoN * 0.012;
#ifdef CAUSTICA_LIGHTING_PROBE
                VisibilityResult shadowBack = visibility(hitPos - geoN * SURF_BIAS, lightDir, 10000.0, curWater);
#else
                VisibilityResult shadowBack = sssThin
                        ? visibilitySssCanopyInline(sssCloudOrigin, lightDir, 10000.0, maxPen, startPix, thick)
                        : visibilitySssSolidInline(hitPos, geoN, lightDir, 10000.0, maxPen, sss,
                                startPix, worldPush.frameIndex, 3u, thick, sssCloudOrigin);
#endif
                float3 visB = shadowBack.transmittance;
                if (max(visB.r, max(visB.g, visB.b)) > 0.0) {
                    visB *= cloudSunTransmittance(worldPush, sssCloudOrigin, lightDir);
                    if (curWater && worldWaterFogEnabled())
                        visB *= waterSunTransmission(unpackRgb9e5(curExtBits), shadowBack.waterHitT, worldWaterFogStrength());
                    if (curWater && (worldWaterWavesEnabled() || hpWaterActive(worldPush.hpWaterConfigAddr))
                            && worldPush.waterCaustics != 0u && shadowBack.waterHitT > 0.0) {
                        float causticDepthBack = shadowBack.waterHitT * max(lightDir.y, 0.0);
                        float3 stableCausticDirBack = normalize(worldPush.lightDir.xyz);
                        if (worldPush.waterCaustics == WATER_CAUSTICS_PHOTONS && hpWaterActive(worldPush.hpWaterConfigAddr)) {
                            if (showCelestial && rayConeSpread < 0.02) {
                                hpWaterMarkCausticVisible(worldPush.hpWaterConfigAddr);
                            }
                            float hpWaveAmpBack = worldWaterWavesEnabled() ? worldWaterWaveStrength() : 0.0;
                            visB *= hpWaterCausticLookupAddr(worldPush.hpWaterConfigAddr,
                                    sssCloudOrigin, stableCausticDirBack,
                                    causticDepthBack, hpWaveAmpBack, worldPush.sunDir.w,
                                    worldWaterWaveDensity(worldPush.waterWaveShape),
                                rayConeWidth / max(.25, abs(dot(geoN,rd))));
                        } else if (worldPush.waterCaustics == WATER_CAUSTICS_ANALYTIC) {
                            visB *= waterCaustic(sssCloudOrigin, stableCausticDirBack,
                                    causticDepthBack, worldWaterWaveStrength());
                        }
                    }
                    if (max(visB.r, max(visB.g, visB.b)) > 0.0) {
                        float cosT = dot(lightDir, rd);
                        float3 sssIrrad = sssSolarTranslucencyIrrad(diffAlb, sss, sssThin, sssTintMode,
                                sssGlobal, geoRawNdl, cosT, thick, maxPen, surfaceSunlight(worldPush) * visB);
                        float3 contribution = throughput * diffAlb * sssIrrad;
                        if (bounce > 0) {
                            contribution = clampIndirectContribution(contribution);
                            sssIrrad = clampIndirectContribution(sssIrrad);
                        }
                        solarDiffuseIrrad += sssIrrad;
                        L += contribution; lightingProbeAdd(2u, contribution);
                    }
                }
            }
        }

        float3 directDiffuseIrrad = solarDiffuseIrrad + risDiffuseIrrad;
        if (prevSharcSlot != SHARC_INVALID_SLOT) {
            // Cold-cache or glossy/emissive endpoint: seed previous diffuse vertex with fresh 1-bounce direct + SSS + emission.
            float3 propAlb = min(diffAlb, float3(0.88, 0.88, 0.88));
            sharcDepositSplit(worldPush.sharcConfigAddr, prevSharcSlot,
                    unpackRgb9e5(prevSharcDirectBits),
                    clampIndirectContribution(segRad + segTrans * (gatheredEmission + propAlb * directDiffuseIrrad)), seed);
            prevSharcSlot = SHARC_INVALID_SLOT;
        }

        // Preserve all local lighting at the terminal hit, but do not sample a continuation that the
        // bounce loop cannot trace.
        if (bounce >= maxBounces) {
            break;
        }
        int rrStart = maxBounces <= 3 ? 1 : 2;

        // Indirect continuation: importance-sample the diffuse OR the GGX specular lobe, chosen by their
        // relative reflectance.
        float3 prevV = -rd;
        if (rndf(seed) < ps) {
            pathState &= ~LOOP_TWO_POINT_PUFFS;
            float3 l;
            if (exactSpecular) {
                // Authored zero is a delta distribution, not a narrow finite GGX lobe. This avoids the
                // degenerate VNDF at alpha=0 and preserves a genuinely sharp reflection without a floor.
                l = reflect(rd, n);
                float gdot = dot(l, geoN);
                if (gdot < 0.02) l = normalize(l + geoN * (0.02 - gdot));
                throughput *= fresnelSchlick(clamp(dot(n, -rd), 0.0, 1.0), F0) / ps;
                prevBsdfPdf = 0.0;
#ifdef CAUSTICA_PSR
                psrContinue = psrContinue && ps == 1.0;
#endif
            } else {
#ifdef CAUSTICA_PSR
                psrContinue = false;
#endif
                float3 h = sampleGGXVNDF(n, -rd, rough, seed);
                l = reflect(rd, h); // rd = -v: reflect the incoming ray about the microfacet normal
                float ndl2 = dot(n, l);
                if (ndl2 <= 0.0 || dot(l, geoN) <= 0.0) {
                    break; // microfacet reflects below the surface: terminate this path
                }
                // VNDF + separable Smith ⇒ weight = F · G2/G1(v) = F · G1(l); divide by the lobe pdf ps.
                float3 F = fresnelSchlick(max(0.0, dot(-rd, h)), F0);
                throughput *= F * ggxG1(ndl2, rough) / ps;
                rayConeSpread = max(rayConeSpread, rough * RAY_CONE_GLOSSY_SPREAD_SCALE);
                prevBsdfPdf = emitterMisActive ? surfaceBsdfPdf(n, prevV, l, rough, ps, false) : 0.0;
                prevRisCtx = curRisCtx;
            }
            ro = hitPos + geoN * SURF_BIAS;
            rd = l;
            pathState |= LOOP_SHOW_CELESTIAL; // specular lobe: this ray is a (glossy) mirror — show the disc
            prevSharcSlot = SHARC_INVALID_SLOT;
        } else {
#ifdef CAUSTICA_PSR
            psrContinue = false;
#endif
            float pTrans = sssIndirectThinProb(sss, sssThin, sssGlobal);
            if (pTrans > 0.0 && rndf(seed) < pTrans) {
                throughput *= sssIndirectThinTint(diffAlb, sssTintMode) / (1.0 - ps);
                ro = hitPos - geoN * SURF_BIAS;
                rd = cosineDir(-geoN, seed);
                rayConeSpread = max(rayConeSpread, RAY_CONE_DIFFUSE_SPREAD);
                prevBsdfPdf = 0.0;
                prevRisCtx = curRisCtx;
                pathState &= ~LOOP_SHOW_CELESTIAL;
                prevSharcSlot = SHARC_INVALID_SLOT;
            } else {
                throughput *= diffAlb / (1.0 - ps);
                if (bounce == 1 && (pathState & LOOP_SURFACE_WATER) != 0u && !sharcUpdatePath
                        && !firstPerson && !entityEmitter && !sssThin && sss < 0.5) {
                    // Sample once per split leaf. Do not change the BSDF RNG or
                    // the MIS PDFs. Retained paths account for the skipped ones.
                    float q = waterDiffuseSurvival(worldPush.waterIndirect, throughput);
                    uint roulette = seed ^ 0x732f831bu;
                    if (rndf(roulette) >= q) break;
                    throughput /= q;
                }
                ro = hitPos + geoN * SURF_BIAS;
                rd = cosineDir(n, seed);
                if (dot(rd, geoN) <= 0.01) {
                    rd = cosineDir(geoN, seed);
                }
                rayConeSpread = max(rayConeSpread, RAY_CONE_DIFFUSE_SPREAD);
                prevBsdfPdf = emitterMisActive ? surfaceBsdfPdf(n, prevV, rd, rough, ps, exactSpecular) : 0.0;
                prevRisCtx = curRisCtx;
                pathState &= ~LOOP_SHOW_CELESTIAL; // diffuse lobe: disc covered by NEE, hide it (anti-firefly)
                if (sharcSurface && mayInsertSharcSlot) {
                    prevSharcSlot = curSharcSlot;
                    if (diagStatsAddr != 0 && prevSharcSlot == SHARC_INVALID_SLOT) {
                        sharcDiagAdd(diagStatsAddr, 54u, 1u); // sharcProbeFull
                    }
                    prevSharcDirectBits = packRgb9e5(directDiffuseIrrad);
                } else {
                    prevSharcSlot = SHARC_INVALID_SLOT;
                }
            }
        }

        // Defer roulette along pure specular mirror/glass prefixes (not only the initial mirror
        // prefix) so Glass->Mirror->Mirror and Mirror->Glass->Mirror chains stay unbiased and free
        // of Russian-roulette dropout noise. Max bounces and throughput floor still bound path depth.
        bool deferSpecRr = exactSpecular && ps == 1.0 && showCelestial && rayConeSpread < 0.008;
#ifdef CAUSTICA_PSR
        if (!psrContinue) pathState &= ~LOOP_PSR_PREFIX;
        deferSpecRr = deferSpecRr || psrContinue;
        if (!deferSpecRr && max(throughput.r, max(throughput.g, throughput.b)) <= 1.0e-5) {
            break;
        }
        if (deferSpecRr && max(throughput.r, max(throughput.g, throughput.b)) <= 1.0e-4) {
            break;
        }
        if (bounce >= rrStart && !deferSpecRr) {
#else
        if (max(throughput.r, max(throughput.g, throughput.b)) <= 1.0e-5) {
            break;
        }
        if (bounce >= rrStart && !deferSpecRr) {
#endif
            float q = clamp(max(throughput.r, max(throughput.g, throughput.b)), 0.02, 1.0);
            if (rndf(seed) > q) {
                if (diagStatsAddr != 0) sharcDiagAdd(diagStatsAddr, 27u + min(uint(bounce), 8u), 1u); // rrKilled[b]
                break;
            }
            if (diagStatsAddr != 0) sharcDiagAdd(diagStatsAddr, 18u + min(uint(bounce), 8u), 1u); // rrSurvived[b]
            throughput /= q;
        }
    }
    if (diagStatsAddr != 0) {
        if (diagHadBounce1 && diagIndirectLum < 1.0e-3) sharcDiagAdd(diagStatsAddr, 55u, 1u); // zeroIndirectPaths
        if (diagHadBounce3 && diagDeepLum < 1.0e-3)     sharcDiagAdd(diagStatsAddr, 63u, 1u); // deepBounceZeroContrib
        sharcDiagAdd(diagStatsAddr, 57u, uint(clamp(diagDirectLum * 256.0, 0.0, 65535.0)));
        sharcDiagAdd(diagStatsAddr, 58u, uint(clamp(diagIndirectLum * 256.0, 0.0, 65535.0)));
    }
    return L;
}

[shader("raygeneration")]
void main() {
#ifdef CAUSTICA_PSR
    bool debugMode = pc.debugView != 0u;
    if (debugMode && (worldPush.flags & (1u << 15u)) == 0u) return;
#else
    if (pc.debugView != 0u) return;
    bool debugMode = false;
#endif
    bool compactIndirect = !debugMode && worldPush.primaryHitAddr != 0
            && (uint(worldPush.lightGridDims.w) & COMPACT_INDIRECT_FLAG) != 0u;
    uint2 dimensions;
    uint2 dispatchIndex;
    if (compactIndirect) {
        outImage.GetDimensions(dimensions.x, dimensions.y);
        uint pixelRecords = dimensions.x * dimensions.y;
        uint packedPix = ConstPtr<uint>(compactListAddr(
                worldPush.primaryHitAddr, pixelRecords, COMPACT_CMD_COMPLEX))[DispatchRaysIndex().x];
        dispatchIndex = unpackCompactPixel(packedPix);
    } else {
        dispatchIndex = DispatchRaysIndex().xy;
        dimensions = DispatchRaysDimensions().xy;
    }
    int2 pix = int2(dispatchIndex);
    uint spp = debugMode ? 1u : max(worldPush.spp, 1u);
    uint pixelIndex = dispatchIndex.y * dimensions.x + dispatchIndex.x;
    float3 frameRadiance = float3(0.0, 0.0, 0.0);
#ifdef CAUSTICA_FG_MIRROR
    float3 fgReflRad = float3(0.0, 0.0, 0.0);
    float3 fgTransRad = float3(0.0, 0.0, 0.0);
    bool fgSplitDielectric = false;
#endif
    uint recordIndex = pixelIndex;
    bool opticalProbe = false;
    bool opticalWritten = false;
    uint leafLimit = debugMode ? 1u : MAX_PATH_SEGMENTS;
    for (uint leaf = 0u; leaf < leafLimit; ++leaf) {
        uint nextRecord = PATH_NO_NEXT;
        bool stopAfterLeaf = true;
        for (uint s = 0u; s < spp; ++s) {
            PackedPathSegment packed = ConstPtr<PackedPathSegment>(pc.pathQueueAddr)[recordIndex];
            if (leaf == 0u && spp == 1u && !debugMode
                    && (packed.pathFlags & PATH_DONE) != 0u
                    && packed.nextRecord == PATH_NO_NEXT) {
                return;
            }
            if (debugMode && (packed.pathFlags & 15u) != 0u) return;
#ifdef CAUSTICA_FG_MIRROR
            if (leaf == 0u && s == 0u && !debugMode
                    && (packed.pathFlags & PATH_FG_DIELECTRIC) != 0u
                    && packed.nextRecord != PATH_NO_NEXT) {
                fgSplitDielectric = true;
            }
#endif
            nextRecord = packed.nextRecord;
            stopAfterLeaf = debugMode || nextRecord == PATH_NO_NEXT;
            if (leaf == 0u && s == 0u && !debugMode) {
                lightingProbeBegin(nextRecord == PATH_NO_NEXT);
                opticalProbe = lightingProbeOwnsSplit(nextRecord, pixelIndex,
                        dimensions.x * dimensions.y);
            }
            bool captureLeaf = !debugMode && opticalProbe && int(packed.pathFlags & 15u) <= int(worldPush.maxBounces)
                    && (leaf == 0u || nextRecord == PATH_NO_NEXT);
            uint sampleRecord = captureLeaf && s == 0u ? recordIndex : PATH_NO_NEXT;
            uint splitSlot = (leaf == 0u && nextRecord == PATH_NO_NEXT && spp == 1u
                    && !debugMode && !opticalProbe)
                    ? (dimensions.x * dimensions.y + pixelIndex) : PATH_NO_NEXT;
            uint spawnedNext = PATH_NO_NEXT;
            float3 radiance = tracePath(packed, s + leaf * spp, sampleRecord, pixelIndex,
                    splitSlot, dispatchIndex, dimensions, compactIndirect, spawnedNext);
            if (spawnedNext != PATH_NO_NEXT) {
                nextRecord = spawnedNext;
                stopAfterLeaf = false;
            }
            frameRadiance += radiance;
#ifdef CAUSTICA_FG_MIRROR
            if (fgSplitDielectric) {
                if (leaf == 0u) fgReflRad += radiance;
                else fgTransRad += radiance;
            }
#endif
            if (sampleRecord != PATH_NO_NEXT) {
                lightingProbeOpticalRadiance(sampleRecord, radiance);
                opticalWritten = leaf == 1u;
            }
        }
        if (stopAfterLeaf) {
            break;
        }
        recordIndex = nextRecord;
    }
    if (debugMode) {
        outImage[pix] = float4(frameRadiance, 1.0);
        return;
    }
#ifdef CAUSTICA_FG_MIRROR
    if (fgSplitDielectric && worldPush.primaryHitAddr != 0
            && (worldPush.flags & FIRST_INTERFACE_GUIDES_FLAG) != 0u) {
        PackedPrimaryHit fgRec = ConstPtr<PackedPrimaryHit>(worldPush.primaryHitAddr)[pixelIndex];
        uint4 fgMeta = fgRec.meta;
        float reflDepth = asfloat(fgMeta.x);
        float2 reflMv = float2(asfloat(fgMeta.y), asfloat(fgMeta.z));
        uint fgFlags = fgMeta.w;
        bool reflValid = (fgFlags & 1u) != 0u;
        bool isWater = (fgFlags & 2u) != 0u;
        bool transValid = (fgFlags & 4u) != 0u;
        bool transExplicit = (fgFlags & 8u) != 0u;
        bool glassReflDom = (fgFlags & 16u) != 0u;
        bool behindMirror = (fgFlags & 32u) != 0u;
        float F = float(fgFlags >> 16u) / 65535.0;
        float mvCap = max(64.0, 0.75 * float(max(dimensions.x, dimensions.y)));
        if (!isWater) {
            // Stained glass / dielectric blocks: never switch FG layer on noisy 1-SPP radiance.
            // Use deterministic Fresnel/optical dominance and the paired virtual transmission guide
            // (with a 1-pixel plane border guard). Reflective mirrors/grazing glass behind glass
            // must also pass a 2-pixel flat-plane interior check so narrow iron slats and grazing
            // secondary glass edges stay pinned to their refracted solid surface instead of jumping.
            if (reflValid && (F >= 0.50 || glassReflDom)) {
                writeFgGlassMotionWithDepth(pix, int2(dimensions), reflDepth, reflMv);
            } else if (behindMirror
                    && fgGlassBehindMirrorInterior(pix, int2(dimensions), fgRec.surf1.w, fgRec.surf1.y)) {
                writeFgGlassMotionWithDepth(pix, int2(dimensions), gDepth[pix], gMotion[pix]);
            } else if (transValid) {
                float transDepth = asfloat(fgRec.surf0.x);
                float2 transMv = float2(asfloat(fgRec.surf0.y), asfloat(fgRec.surf0.z));
                writeFgGlassMotionWithDepth(pix, int2(dimensions), transDepth, transMv);
            } else if (!transExplicit) {
                float transDepth = gDepth[pix];
                float2 transMv = gMotion[pix];
                writeFgGlassMotionWithDepth(pix, int2(dimensions), transDepth, transMv);
            }
        } else {
            float reflLum = luminance(max(fgReflRad, float3(0.0)));
            float transLum = luminance(max(fgTransRad, float3(0.0)));
            if (reflValid && (F >= 0.45 || (F >= 0.05 && reflLum > max(transLum * 1.25, 0.015 * float(spp))))) {
                gFirstInterfaceDepth[pix] = reflDepth;
                gFgMotion[pix] = reflMv;
            } else {
                float transDepth = gDepth[pix];
                float2 transMv = gMotion[pix];
                if (isfinite(transDepth) && transDepth >= 0.0 && transDepth <= 1.0
                        && all(isfinite(transMv))
                        && max(abs(transMv.x), abs(transMv.y)) <= mvCap) {
                    gFirstInterfaceDepth[pix] = transDepth;
                    gFgMotion[pix] = transMv;
                }
            }
        }
    }
#endif
    outImage[pix] = float4(outImage[pix].xyz + frameRadiance / float(spp), 1.0);
    lightingProbeFinish(opticalWritten);
}
