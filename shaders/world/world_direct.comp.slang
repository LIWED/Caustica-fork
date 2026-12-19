// Pass B1 (Wavefront Direct Lighting Compute Pass): shades bounce 0 of primary opaque hits
// produced by Pass A using inline VK_KHR_ray_query shadows and writes compact bounce-1
// continuations back into pathQueue + primaryHitBuffer (0 extra VRAM) for Pass B2.
//
// Separating bounce-0 direct shading into a compact compute shader removes bounce-loop OpPhis,
// RT scheduler overhead, water waves, air/fog DDA, and dielectric divergence from ~90-95% of
// screen pixels, fitting comfortably in L1 I-cache with near-100% warp coherence.
// Sky, dielectric/water, particle, split-reflection, and DH native-surface pixels return
// immediately and are handled verbatim by Pass B2.
import world_common;
import world_core;
import math;
import radiance_pack;
import segment;
import lighting_ris;
import shadow_query;
import sharc;
#ifdef CAUSTICA_VOLUME_CLOUDS
import cloud_nubis;
#else
import cloud_volume;
#endif

static const float DIRECT_SSS_STRENGTH = 0.5;
static const float DIRECT_SSS_G = 0.5;

float directFireflyLimit() {
    return lerp(4.5, 20.0, clamp(worldPush.sunDir.w, 0.0, 1.0));
}

float3 clampDirectLuminance(float3 c, float maxLum) {
    float lum = luminance(c);
    return lum > maxLum ? c * (maxLum / lum) : c;
}

float3 shadeHandLightInline(float3 hitPos, float3 n, float3 v, float3 rd,
                            float3 diffAlb, float3 F0, float rough, bool exactSpecular,
                            float sss, uint2 pixel, inout uint seed) {
    float maxRange = worldPush.handLightPos.w;
    if (maxRange <= 0.0) return float3(0.0, 0.0, 0.0);
    float3 toCenter = worldPush.handLightPos.xyz - hitPos;
    float dist2 = dot(toCenter, toCenter);
    if (dist2 >= maxRange * maxRange || dist2 <= 1.0e-6) return float3(0.0, 0.0, 0.0);
    float dist = sqrt(dist2);
    float ratio = dist / maxRange;
    float win = saturate(1.0 - ratio * ratio * ratio * ratio);
    float atten = (win * win) / (dist2 + 0.06);

    float3 wiCenter = toCenter / dist;
    float rawNdl = dot(n, wiCenter);
    bool front = rawNdl > 0.0;
    bool backSss = !front && sss > 0.0 && (-rawNdl) > 0.0;
    if (!front && !backSss) return float3(0.0, 0.0, 0.0);

    float3 samplePos = worldPush.handLightPos.xyz;
    float jitterRadius = min(worldPush.handLightColor.w, dist * 0.25);
    if (jitterRadius > 1.0e-4) {
        float z = rndf(seed) * 2.0 - 1.0;
        float phi = 6.2831853 * rndf(seed);
        float rxy = sqrt(max(0.0, 1.0 - z * z));
        samplePos += float3(rxy * cos(phi), rxy * sin(phi), z) * jitterRadius;
    }

    float3 origin = hitPos + (front ? n : -n) * SURF_BIAS;
    float3 sToL = samplePos - origin;
    float sDist = length(sToL);
    if (sDist <= 1.0e-5) return float3(0.0, 0.0, 0.0);
    float3 shadowDir = sToL / sDist;
    // Keep soft-shadow jitter on the valid hemisphere; fall back to sphere center near grazing angles.
    if ((front ? dot(n, shadowDir) : dot(-n, shadowDir)) <= 0.0) {
        sToL = worldPush.handLightPos.xyz - origin;
        sDist = length(sToL);
        if (sDist <= 1.0e-5) return float3(0.0, 0.0, 0.0);
        shadowDir = sToL / sDist;
    }
    float3 vis = visibilityInline(origin, shadowDir, sDist * 0.999, pixel, false, SHADOW_CULL_HAND).transmittance;
    if (max(vis.r, max(vis.g, vis.b)) <= 0.0) return float3(0.0, 0.0, 0.0);

    // Evaluate BRDF using the unjittered sphere center + Karis sphere-light roughness broadening so
    // soft shadow jitter never causes random GGX specular fireflies on smooth blocks.
    float3 radiance = worldPush.handLightColor.xyz * atten * vis;
    if (front) {
        float specRough = saturate(rough + worldPush.handLightColor.w / max(2.0 * dist, 0.1));
        return directSurfaceBrdfCosine(n, v, wiCenter, diffAlb, F0, specRough, !exactSpecular) * radiance;
    }
    float cosT = dot(wiCenter, rd);
    return diffAlb * sss * DIRECT_SSS_STRENGTH * hg(cosT, DIRECT_SSS_G) * (-rawNdl) * radiance;
}

float3 shadeReservoirInline(Reservoir s, float3 hitPos, float3 n, float3 v,
                            float rough, float ps, bool exactSpecular, bool enableMis,
                            uint2 pixel, out float3 outDiffuseIrrad, out uint outShadowFlags) {
    outDiffuseIrrad = float3(0.0, 0.0, 0.0);
    outShadowFlags = 0u;
    float3 unshadowed = s.contribution * s.W;
    if (s.W <= 0.0 || s.phat <= 0.0 || max(unshadowed.r, max(unshadowed.g, unshadowed.b)) <= 0.0) {
        return float3(0.0, 0.0, 0.0);
    }
    outShadowFlags |= 1u;
    float misWeight = 1.0;
    if (enableMis && s.neeSolidPdf > 0.0) {
        float3 toSurf = s.pos - hitPos;
        float len2 = dot(toSurf, toSurf);
        if (len2 > 1.0e-6) {
            float3 wi = toSurf * rsqrt(len2);
            float pBsdf = surfaceBsdfPdf(n, v, wi, rough, ps, exactSpecular);
            misWeight = misPowerWeight(s.neeSolidPdf * s.M, pBsdf);
        }
    }
    unshadowed *= misWeight;
    float side = dot(n, s.pos - hitPos) >= 0.0 ? 1.0 : -1.0;
    float3 origin = hitPos + side * n * SURF_BIAS;
    float3 toL = s.pos - origin;
    float dist = length(toL);
    outShadowFlags |= 2u;
    VisibilityResult shadow = visibilityInline(origin, toL / dist, dist * 0.999, pixel);
    if (max(shadow.transmittance.r, max(shadow.transmittance.g, shadow.transmittance.b)) <= 0.0) {
        outShadowFlags |= 4u;
    }
    outDiffuseIrrad = s.diffuseIrrad * (s.W * misWeight) * shadow.transmittance;
    return unshadowed * shadow.transmittance;
}

[shader("compute")]
[numthreads(8, 8, 1)]
void main(uint3 tid : SV_DispatchThreadID) {
    uint2 dims;
    outImage.GetDimensions(dims.x, dims.y);
    if (tid.x >= dims.x || tid.y >= dims.y) return;
    if (pc.debugView != 0u || worldPush.primaryHitAddr == 0) return;

    uint pixelIndex = tid.y * dims.x + tid.x;
    DevicePtr<PackedPathSegment> queue = DevicePtr<PackedPathSegment>(pc.pathQueueAddr);
    PackedPathSegment packed = queue[pixelIndex];

    // Eligibility: bounce-0 primary hit, single segment (no dielectric split), above water.
    if ((packed.pathFlags & 15u) != 0u
            || (packed.pathFlags & PATH_PRIMARY_HIT) == 0u
            || (packed.pathFlags & (1u << 9u)) != 0u
            || packed.nextRecord != PATH_NO_NEXT) {
        return;
    }

    DevicePtr<PackedPrimaryHit> primaryHits = DevicePtr<PackedPrimaryHit>(worldPush.primaryHitAddr);
    PackedPrimaryHit rawHit = primaryHits[pixelIndex];
    float hitT = asfloat(rawHit.meta.x);
    uint hitFlags = rawHit.meta.y;
    uint material = hitFlags & PAYLOAD_MATERIAL_MASK;

    // Leave sky misses, dielectrics/water, particles, and DH native surfaces to Pass B2.
    if (hitT < 0.0 || material != MATERIAL_OPAQUE || (hitFlags & PAYLOAD_NATIVE_SURFACE) != 0u) {
        return;
    }

    // Match world.rgen's medium-is-air check; non-air camera medium falls back to Pass B2.
    float2 mediumIors = unpackHalf2(packed.mediumIors);
    if (abs(mediumIors.x - 1.0) >= 1.0e-4) return;
    if ((packed.currentExtinction & 0x07FFFFFFu) != 0u) {
        float3 ext = unpackRgb9e5(packed.currentExtinction);
        if (max(ext.x, max(ext.y, ext.z)) >= 1.0e-6) return;
    }

    // Unpack segment & primary hit surface state (exact parity with world.rgen bounce 0).
    float3 ro = packed.ro;
    float3 rd = octDecode(unpackUnorm16x2(packed.rd));
    float3 throughput = unpackRgb9e5(packed.throughput);
    float2 cone = unpackHalf2(packed.rayCone);
    float rayConeWidth = max(cone.x + max(cone.y, RAY_CONE_MIN_SPREAD) * max(hitT, 0.0), RAY_CONE_MIN_WIDTH);
    float rayConeSpread = max(cone.y, RAY_CONE_MIN_SPREAD);

    uint seed = packed.seed;
    seed = pcg(seed);
    uint proposalSeed = tid.x * 1973u + tid.y * 9277u + 26699u
            ^ worldPush.frameIndex * 2654435761u;
    proposalSeed = pcg(proposalSeed);

    Payload hit = unpackPrimaryHit(rawHit);
    float3 n = normalize(float3(hit.normal));
    float3 hitPos = ro + rd * hitT;
    bool firstPerson = ((packed.pathFlags & PATH_FIRST_PERSON) != 0u)
            || ((hitFlags & PAYLOAD_FIRST_PERSON) != 0u);

    float3 albedo = float3(hit.albedo);
    float2 rm = unpackHalf2(hit.roughMetal);
    float2 es = unpackHalf2(hit.emissionSss);
    float rough = clamp(rm.x, 0.0, 1.0);
    float metal = clamp(rm.y, 0.0, 1.0);
    float emission = es.x;
    float sss = es.y;
    bool exactSpecular = isDeltaAlpha(rough);
    // Pass B2 needs the untouched primary record (including the FG plane
    // key) to walk a mirror chain. All other opaque surfaces can use B1.
    if ((worldPush.flags & (1u << 15u)) != 0u && exactSpecular && metal >= 1.0) return;
    rough = exactSpecular ? 0.0 : rough;
    float3 diffAlb = albedo * (1.0 - metal);
    float3 F0 = float3(hit.f0);
    float parallaxShadow = float((hitFlags >> PAYLOAD_PARALLAX_SHADOW_SHIFT) & 255u) / 255.0;

    float3 L = float3(0.0, 0.0, 0.0);
    // Bounce 0 always gathers full direct emission (showCelestial == true).
    if (emission > 0.0) {
        L += throughput * (albedo * emission);
    }

    SharcConfig sharcCfg = sharcLoadConfig(worldPush.sharcConfigAddr);
    bool sharcOn = sharcCfg.params.x != 0u;
    bool sharcSurface = sharcOn && !firstPerson && metal < 0.5 && !exactSpecular;
    bool wantSharcSlot = sharcOn && !firstPerson;
    uint64_t sharcVisAccumAddr = wantSharcSlot ? sharcCfg.visAccumAddr : 0;
    uint curSharcSlot = wantSharcSlot
            ? sharcInsertSlotCfg(sharcCfg, hitPos, n, worldPush.camOffset)
            : SHARC_INVALID_SLOT;

    float sunVisProb = 1.0;
    float risVisProb = 1.0;
    uint sunVisConf = 0u;
    uint risVisConf = 0u;
    if (sharcOn && curSharcSlot != SHARC_INVALID_SLOT) {
        sharcShadowProbabilitiesCfg(sharcCfg, curSharcSlot, 0.125,
                sunVisProb, risVisProb, sunVisConf, risVisConf);
    }
    bool visRecordSubsample = (((tid.x * 5u + tid.y * 7u + worldPush.frameIndex) & 15u) == 0u);

    // 1) Solar / lunar NEE (front-face) OR thin-surface SSS transmission (back-face).
    // dot(n, lightDir) > 0 and dot(-n, lightDir) > 0 are mutually exclusive, so sharing one
    // visibilityInline + cloudSunTransmittance site cuts Pass B1 code size by ~1,150 ops.
    float3 lightDir = normalize(worldPush.lightDir.xyz);
    float lightHalfAngle = worldPush.lightDir.w;
    if (lightHalfAngle > 0.0) {
        lightDir = sampleSquare(lightDir, lightHalfAngle, seed);
    }
    float rawNdl = dot(n, lightDir);
    float ndl = max(0.0, rawNdl);
    float backNdl = max(0.0, -rawNdl);
    float3 solarDiffuseIrrad = float3(0.0, 0.0, 0.0);
    bool wantFrontSolar = ndl > 0.0 && ((sunVisProb >= 1.0) || (rndf(seed) < sunVisProb));
    bool wantBackSss = !wantFrontSolar && ndl <= 0.0 && sss > 0.0 && backNdl > 0.0;
    if (wantFrontSolar || wantBackSss) {
        float3 solarOrigin = hitPos + (wantFrontSolar ? n : -n) * SURF_BIAS;
        VisibilityResult shadow = visibilityInline(solarOrigin, lightDir, 10000.0, tid.xy);
        bool solarUnocc = max(shadow.transmittance.r, max(shadow.transmittance.g, shadow.transmittance.b)) > 0.0;
        if (wantFrontSolar && sharcOn && curSharcSlot != SHARC_INVALID_SLOT
                && (sunVisProb < 1.0 || sunVisConf < 64u || visRecordSubsample)) {
            sharcRecordSunVisAddr(sharcVisAccumAddr, curSharcSlot, solarUnocc);
        }
        float3 vis = shadow.transmittance * (wantFrontSolar ? parallaxShadow : 1.0);
        if (max(vis.r, max(vis.g, vis.b)) > 0.0) {
            vis *= cloudSunTransmittance(worldPush, solarOrigin, lightDir);
            if (max(vis.r, max(vis.g, vis.b)) > 0.0) {
                if (wantFrontSolar) {
                    float invSunProb = sunVisProb < 1.0 ? (1.0 / sunVisProb) : 1.0;
                    vis *= invSunProb;
                    solarDiffuseIrrad = (INV_PI * ndl) * surfaceSunlight(worldPush) * vis;
                    float3 brdfCos = directSurfaceBrdfCosine(n, -rd, lightDir, diffAlb, F0, rough, !exactSpecular);
                    float3 solarContrib = throughput * brdfCos * surfaceSunlight(worldPush) * vis;
                    if (sunVisProb < 1.0) {
                        float rrLimit = directFireflyLimit();
                        solarContrib = clampDirectLuminance(solarContrib, rrLimit);
                        solarDiffuseIrrad = clampDirectLuminance(solarDiffuseIrrad, rrLimit);
                    }
                    L += solarContrib;
                } else {
                    float cosT = dot(lightDir, rd);
                    L += throughput * diffAlb * sss * DIRECT_SSS_STRENGTH * hg(cosT, DIRECT_SSS_G)
                            * backNdl * surfaceSunlight(worldPush) * vis;
                }
            }
        }
    }

    // 2) Local-light RIS NEE with inline RayQuery shadow & Veach MIS
    int maxBounces = int(worldPush.maxBounces);
    bool risOn = worldPush.risCandidates > 0u && worldPush.lightCount > 0u && pc.lightBufAddr != 0;
    float ps = bsdfLobeProbability(diffAlb, F0, max(dot(n, -rd), 0.0), exactSpecular);
    bool emitterMisActive = risOn && (risVisProb >= 1.0) && pc.lightAliasAddr != 0 && 0 < maxBounces;
    RisGridContext curRisCtx = risGridContextEmpty();
    float3 risDiffuseIrrad = float3(0.0, 0.0, 0.0);
    if (risOn) {
        bool doRisShadow = (risVisProb >= 1.0) || (rndf(seed) < risVisProb);
        if (doRisShadow) {
            Reservoir r = risInitialWithBudgetAndContext(hitPos, n, -rd, rd, diffAlb, F0, rough,
                    false, sss, worldPush.risCandidates, seed, proposalSeed, curRisCtx);
            uint risShadowFlags = 0u;
            float3 risIrrad = float3(0.0, 0.0, 0.0);
            float3 contribution = throughput * shadeReservoirInline(r, hitPos, n, -rd, rough, ps,
                    exactSpecular, emitterMisActive, tid.xy, risIrrad, risShadowFlags);
            bool risUnocc = ((risShadowFlags & 2u) != 0u) && ((risShadowFlags & 4u) == 0u);
            if (sharcOn && curSharcSlot != SHARC_INVALID_SLOT
                    && (risVisProb < 1.0 || risVisConf < 64u || visRecordSubsample)) {
                sharcRecordRisVisAddr(sharcVisAccumAddr, curSharcSlot, risUnocc);
            }
            float rrLimit = directFireflyLimit();
            if (risVisProb < 1.0) {
                float invRisProb = 1.0 / risVisProb;
                contribution = clampDirectLuminance(contribution * invRisProb, rrLimit);
                risIrrad = clampDirectLuminance(risIrrad * invRisProb, rrLimit);
            } else {
                float directCap = rrLimit * 2.0;
                contribution = clampDirectLuminance(contribution, directCap);
                risIrrad = clampDirectLuminance(risIrrad, directCap);
            }
            risDiffuseIrrad = risIrrad;
            L += contribution;
        }
    }
    if (!firstPerson && worldPush.handLightPos.w > 0.0) {
        float3 handContrib = throughput * shadeHandLightInline(hitPos, n, -rd, rd, diffAlb, F0, rough,
                exactSpecular, sss, tid.xy, seed);
        L += clampDirectLuminance(handContrib, directFireflyLimit() * 1.5);
    }
    float3 directDiffuseIrrad = solarDiffuseIrrad + risDiffuseIrrad;

    // 4) Sample bounce-1 continuation, resolve 4-tap bilinear SHaRC checkerboard GI, or finish.
    bool pathDone = (maxBounces <= 0);
    float3 prevV = -rd;
    float3 nextRo = hitPos + n * SURF_BIAS;
    float3 nextRd = n;
    float3 nextThroughput = throughput;
    bool nextShowCelestial = false;
    float prevBsdfPdf = 0.0;
    uint prevSharcSlot = SHARC_INVALID_SLOT;
    uint prevSharcDirectBits = 0u;
    int2 pix = int2(tid.xy);

    if (!pathDone) {
        if (rndf(seed) < ps) {
            if (exactSpecular) {
                nextRd = reflect(rd, n);
                nextThroughput *= fresnelSchlick(clamp(dot(n, prevV), 0.0, 1.0), F0) / ps;
                prevBsdfPdf = 0.0;
                if (max(nextThroughput.r, max(nextThroughput.g, nextThroughput.b)) <= 1.0e-5) {
                    pathDone = true;
                }
            } else {
                float3 h = sampleGGXVNDF(n, prevV, rough, seed);
                nextRd = reflect(rd, h);
                float ndl2 = dot(n, nextRd);
                if (ndl2 <= 0.0) {
                    pathDone = true;
                } else {
                    float3 F = fresnelSchlick(max(0.0, dot(prevV, h)), F0);
                    nextThroughput *= F * ggxG1(ndl2, rough) / ps;
                    if (max(nextThroughput.r, max(nextThroughput.g, nextThroughput.b)) <= 1.0e-5) {
                        pathDone = true;
                    } else {
                        rayConeSpread = max(rayConeSpread, rough * RAY_CONE_GLOSSY_SPREAD_SCALE);
                        prevBsdfPdf = emitterMisActive ? surfaceBsdfPdf(n, prevV, nextRd, rough, ps, false) : 0.0;
                    }
                }
            }
            nextShowCelestial = true;
        } else {
            nextThroughput *= diffAlb / (1.0 - ps);
            if (max(nextThroughput.r, max(nextThroughput.g, nextThroughput.b)) <= 1.0e-5) {
                pathDone = true;
            } else {
                // Stage 3-v3: on 50% temporally alternating checkerboard diffuse pixels with a warm
                // pure-indirect SHaRC voxel (count >= 24), evaluate a C0-continuous 4-tap tangent-plane
                // bilinear lookup (zero 0.5m voxel squares, zero cross-wall bleed, zero firefly cloning)
                // and retire the path before Pass B2. Parity ((x ^ y ^ frame) & 1 != 0) guarantees 100%
                // of Pass B2 sharcUpdatePath pixels ((3x + 5y + frame) & 7 == 0) survive for GI training.
                float3 cachedIndIrrad = float3(0.0, 0.0, 0.0);
                if (sharcSurface && curSharcSlot != SHARC_INVALID_SLOT
                        && sharcCheckerboardEnabled(worldPush.sharcConfigAddr)
                        && (((tid.x ^ tid.y ^ worldPush.frameIndex) & 1u) != 0u)
                        && sharcReadIndirectIrradBilinear(worldPush.sharcConfigAddr, curSharcSlot,
                                hitPos, n, worldPush.camOffset, cachedIndIrrad)) {
                    float3 indContrib = clampDirectLuminance(nextThroughput * cachedIndIrrad, directFireflyLimit());
                    L += indContrib;
                    pathDone = true;
                } else {
                    nextRd = cosineDir(n, seed);
                    rayConeSpread = max(rayConeSpread, RAY_CONE_DIFFUSE_SPREAD);
                    prevBsdfPdf = emitterMisActive ? surfaceBsdfPdf(n, prevV, nextRd, rough, ps, exactSpecular) : 0.0;
                    nextShowCelestial = false;
                    if (sharcSurface) {
                        prevSharcSlot = curSharcSlot;
                        prevSharcDirectBits = packRgb9e5(directDiffuseIrrad);
                    }
                }
            }
        }
    }

    // Accumulate bounce-0 direct (plus optional Stage 3-v3 bilinear SHaRC diffuse GI) onto Pass A's prefix.
    outImage[pix] = float4(outImage[pix].xyz + L, 1.0);

    if (pathDone) {
        packed.pathFlags = (packed.pathFlags & ~PATH_PRIMARY_HIT) | PATH_DONE;
        queue[pixelIndex] = packed;
        return;
    }

    // Write bounce-1 continuation back into queue[pixelIndex] and handoff state into primaryHits[pixelIndex].
    packed.ro = nextRo;
    packed.rd = packUnorm16x2(octEncode(nextRd));
    packed.throughput = packRgb9e5(nextThroughput);
    packed.rayCone = packHalf2(float2(rayConeWidth, rayConeSpread));
    packed.seed = seed;
    uint keepMediumWater = packed.pathFlags & ((1u << 9u) | (1u << 10u));
    packed.pathFlags = 1u // bounce = 1
            | (nextShowCelestial ? (1u << 8u) : 0u)
            | keepMediumWater
            | (firstPerson ? PATH_FIRST_PERSON : 0u)
            | PATH_BOUNCE1_HANDOFF;
    queue[pixelIndex] = packed;

    Bounce1Handoff handoff;
    handoff.prevBsdfPdf = prevBsdfPdf;
    handoff.prevSharcSlot = prevSharcSlot;
    handoff.prevSharcDirectBits = prevSharcDirectBits;
    handoff.proposalSeed = proposalSeed;
    handoff.risCellCoord = curRisCtx.cellCoord;
    handoff.risInvWeightSum = curRisCtx.invWeightSum;
    handoff.risLocalProb = curRisCtx.localProb;
    handoff.risM = curRisCtx.risM;
    primaryHits[pixelIndex] = packBounce1Handoff(handoff);
}
