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
import sss;
#ifdef CAUSTICA_VOLUME_CLOUDS
import cloud_nubis;
#else
import cloud_volume;
#endif

static const float GI_FULL_TRACE_WIDTH = 0.5 / 12.0;
static const float GI_FULL_REUSE_WIDTH = 0.5 / 5.0;

// When a half-block covers many pixels, a shared indirect estimate can dominate
// the whole patch in shadow. Trace those diffuse paths instead. Fade by pixel
// footprint and direct light without advancing the continuation's RNG stream.
bool allowCheckerboardGi(float coneWidth, float3 directIrrad, float3 indirectIrrad, uint seed) {
    float footprint = smoothstep(GI_FULL_TRACE_WIDTH, GI_FULL_REUSE_WIDTH, coneWidth);
    float direct = luminance(directIrrad);
    float indirect = max(luminance(indirectIrrad), 1.0e-5);
    float lit = smoothstep(0.25, 1.0, direct / indirect);
    uint choice = seed ^ 0x7d82f415u;
    return rndf(choice) < max(footprint, lit);
}

float directFireflyLimit() {
    return lerp(4.5, 20.0, clamp(worldPush.sunDir.w, 0.0, 1.0));
}

float3 clampDirectLuminance(float3 c, float maxLum) {
    float lum = luminance(c);
    return lum > maxLum ? c * (maxLum / lum) : c;
}

void compactAppendWave(uint64_t primaryHitAddr, uint pixelRecords, uint bucket,
                       bool active, uint packedPix) {
    uint count = WaveActiveCountBits(active);
    if (count == 0u) return;
    uint rank = WavePrefixCountBits(active);
    uint base = 0u;
    if (WaveIsFirstLane()) {
        uint64_t cmdAddr = compactHeaderAddr(primaryHitAddr, pixelRecords) + uint64_t(bucket) * 16ull;
        InterlockedAdd(DevicePtr<uint>(cmdAddr)[0], count, base);
    }
    base = WaveReadLaneFirst(base);
    if (active) {
        DevicePtr<uint>(compactListAddr(primaryHitAddr, pixelRecords, bucket))[base + rank] = packedPix;
    }
}

// Kept inlined in Pass B1 compute shader: any DontInline call forces NVIDIA compute ABI stack
// frames (32 B -> 368 B local memory).
float3 shadeDynamicLightsInline(float3 hitPos, float3 n, float3 geoN, float3 v, float3 rd,
                                float3 diffAlb, float3 F0, float rough, bool exactSpecular,
                                float sssEncoded, float sssGlobal, uint sssQuality,
                                bool allowHandLight, uint2 pixel, inout uint seed) {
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
    // Keep soft-shadow jitter on the valid geometric hemisphere; fall back to sphere center near grazing angles.
    if ((selFront ? dot(geoN, shadowDir) : dot(-geoN, shadowDir)) <= 0.0) {
        sToL = selPosRange.xyz - origin;
        sDist = length(sToL);
        if (sDist <= 1.0e-5) return float3(0.0, 0.0, 0.0);
        shadowDir = sToL / sDist;
    }

    float3 vis;
    if (selFront) {
        vis = visibilityInline(origin, shadowDir, sDist * 0.999, pixel, false, SHADOW_CULL_HAND).transmittance;
    } else if (sssThin) {
        float thick = 0.14;
        float maxPen = sssLocalMaxPenetration(sssUnit, true, sssQuality);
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
        float maxPen = sssLocalMaxPenetration(sssUnit, false, sssQuality);
        vis = visibilitySssSolidLocalInline(hitPos, geoN, samplePos, maxPen, sssUnit,
                pixel, worldPush.frameIndex, 9u, SHADOW_CULL_HAND, thick, exitPos).transmittance;
        vis *= sssLocalTransmitWindowed(thick, maxPen, sssUnit, diffAlb, false, sssTintMode);
    }
    if (max(vis.r, max(vis.g, vis.b)) <= 0.0) return float3(0.0, 0.0, 0.0);

    // Evaluate BRDF using the unjittered sphere center + Karis sphere-light roughness broadening so
    // soft shadow jitter never causes random GGX specular fireflies on smooth blocks.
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

float3 shadeReservoirInline(Reservoir s, float3 hitPos, float3 n, float3 geoN, float3 v, float3 diffAlb,
                            float rough, float ps, bool exactSpecular, bool enableMis,
                            float sssEncoded, uint sssQuality,
                            uint2 pixel, out float3 outDiffuseIrrad, out uint outShadowFlags) {
    outDiffuseIrrad = float3(0.0, 0.0, 0.0);
    outShadowFlags = 0u;
    float3 unshadowed = s.contribution * s.W;
    if (s.W <= 0.0 || s.phat <= 0.0 || max(unshadowed.r, max(unshadowed.g, unshadowed.b)) <= 0.0) {
        return float3(0.0, 0.0, 0.0);
    }
    float3 toSurf = s.pos - hitPos;
    float side = dot(geoN, toSurf) > 0.0 ? 1.0 : -1.0;
    if (side < 0.0 && sssEncoded <= 0.0) {
        return float3(0.0, 0.0, 0.0);
    }
    outShadowFlags |= 1u;
    float misWeight = 1.0;
    if (enableMis && s.neeSolidPdf > 0.0) {
        float len2 = dot(toSurf, toSurf);
        if (len2 > 1.0e-6) {
            float3 wi = toSurf * rsqrt(len2);
            float pBsdf = surfaceBsdfPdf(n, v, wi, rough, ps, exactSpecular);
            misWeight = misPowerWeight(s.neeSolidPdf * s.M, pBsdf);
        }
    }
    unshadowed *= misWeight;
    outShadowFlags |= 2u;
    VisibilityResult shadow;
    if (side < 0.0 && sssEncoded > 0.0) {
        float sssUnit = decodeSssStrength(sssEncoded);
        bool sssThin = decodeSssThin(sssEncoded);
        uint sssTintMode = decodeSssTintMode(sssEncoded);
        float maxPen = sssLocalMaxPenetration(sssUnit, sssThin, sssQuality);
        if (sssThin) {
            float thick = 0.14;
            float3 startPos = hitPos - geoN * 0.012;
            float3 toT = s.pos - startPos;
            float tDist = length(toT);
            if (tDist <= 0.02) {
                shadow.transmittance = float3(1.0);
                shadow.waterHitT = -1.0;
                shadow.blockerId = 0u;
                shadow.blockerDistance = -1.0;
            } else {
                shadow = visibilitySssCanopyInline(startPos, toT / tDist,
                        max(tDist - 0.015, tDist * 0.990), maxPen, pixel, thick, 0u);
            }
            shadow.transmittance *= sssLocalTransmitWindowed(thick, maxPen, sssUnit, diffAlb, true, sssTintMode);
        } else {
            float thick = 0.26;
            float3 exitPos;
            shadow = visibilitySssSolidLocalInline(hitPos, geoN, s.pos, maxPen, sssUnit,
                    pixel, worldPush.frameIndex, 7u, 0u, thick, exitPos);
            shadow.transmittance *= sssLocalTransmitWindowed(thick, maxPen, sssUnit, diffAlb, false, sssTintMode);
        }
    } else {
        float3 origin = hitPos + side * geoN * SURF_BIAS;
        float3 toL = s.pos - origin;
        float dist = length(toL);
        shadow = visibilityInline(origin, toL / max(dist, 1.0e-5), dist * 0.999, pixel);
    }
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

    uint pixelRecords = dims.x * dims.y;
    uint pixelIndex = tid.y * dims.x + tid.x;
    bool compactIndirect = (uint(worldPush.lightGridDims.w) & COMPACT_INDIRECT_FLAG) != 0u;
    uint packedPix = packCompactPixel(tid.xy);
    DevicePtr<PackedPathSegment> queue = DevicePtr<PackedPathSegment>(pc.pathQueueAddr);
    PackedPathSegment packed = queue[pixelIndex];

    // Eligibility: bounce-0 primary hit, single segment (no dielectric split), above water.
    bool primaryEligible = (packed.pathFlags & 15u) == 0u
            && (packed.pathFlags & PATH_PRIMARY_HIT) != 0u
            && (packed.pathFlags & (1u << 9u)) == 0u
            && packed.nextRecord == PATH_NO_NEXT;
    if (!primaryEligible) {
        if (compactIndirect && (packed.pathFlags & PATH_DONE) == 0u) {
            bool isPureSky = (packed.pathFlags & 15u) == 0u
                    && (packed.pathFlags & PATH_PRIMARY_HIT) == 0u
                    && (packed.pathFlags & (1u << 9u)) == 0u
                    && (packed.pathFlags & PATH_AIR_VOLUME_CONSUMED) != 0u
                    && packed.nextRecord == PATH_NO_NEXT
                    && abs(unpackHalf2(packed.mediumIors).x - 1.0) < 1.0e-4
                    && ((packed.currentExtinction & 0x07FFFFFFu) == 0u);
            compactAppendWave(worldPush.primaryHitAddr, pixelRecords, COMPACT_CMD_SKY, isPureSky, packedPix);
            compactAppendWave(worldPush.primaryHitAddr, pixelRecords, COMPACT_CMD_COMPLEX, !isPureSky, packedPix);
        }
        return;
    }

    DevicePtr<PackedPrimaryHit> primaryHits = DevicePtr<PackedPrimaryHit>(worldPush.primaryHitAddr);
    PackedPrimaryHit rawHit = primaryHits[pixelIndex];
    float hitT = asfloat(rawHit.meta.x);
    uint hitFlags = rawHit.meta.y;
    uint material = hitFlags & PAYLOAD_MATERIAL_MASK;

    // Leave sky misses, dielectrics/water, particles, DH native surfaces, non-air camera media, and
    // delta mirrors (for PSR chains and deterministic mirror->glass split) to Pass B2 complex track.
    bool deferToComplex = hitT < 0.0 || material != MATERIAL_OPAQUE
            || (hitFlags & PAYLOAD_NATIVE_SURFACE) != 0u;
    if (!deferToComplex) {
        float2 mediumIors = unpackHalf2(packed.mediumIors);
        if (abs(mediumIors.x - 1.0) >= 1.0e-4) {
            deferToComplex = true;
        } else if ((packed.currentExtinction & 0x07FFFFFFu) != 0u) {
            float3 ext = unpackRgb9e5(packed.currentExtinction);
            if (max(ext.x, max(ext.y, ext.z)) >= 1.0e-6) deferToComplex = true;
        }
    }
    if (!deferToComplex) {
        float2 rmEarly = unpackHalf2(rawHit.meta.z);
        bool mirrorEarly = isDeltaAlpha(clamp(rmEarly.x, 0.0, 1.0)) && clamp(rmEarly.y, 0.0, 1.0) >= 1.0;
        if (mirrorEarly && (((worldPush.flags & (1u << 15u)) != 0u) || compactIndirect)) {
            deferToComplex = true;
        }
    }
    if (deferToComplex) {
        if (compactIndirect) {
            compactAppendWave(worldPush.primaryHitAddr, pixelRecords, COMPACT_CMD_COMPLEX, true, packedPix);
        }
        return;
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
    float3 geoN = unpackOpaqueGeoNormal(hit.iorTransmission, n);
    float3 hitPos = ro + rd * hitT;
    bool firstPerson = ((packed.pathFlags & PATH_FIRST_PERSON) != 0u)
            || ((hitFlags & PAYLOAD_FIRST_PERSON) != 0u);

    float3 albedo = float3(hit.albedo);
    float2 rm = unpackHalf2(hit.roughMetal);
    float2 es = unpackHalf2(hit.emissionSss);
    float rough = clamp(rm.x, 0.0, 1.0);
    float metal = clamp(rm.y, 0.0, 1.0);
    float emission = es.x;
    float sssEncoded = es.y;
    float sssGlobal = worldSssStrength(worldPush);
    uint sssQuality = worldSssQuality(worldPush);
    float sss = sssGlobal > 0.0 ? decodeSssStrength(sssEncoded) : 0.0;
    bool sssThin = sss > 0.0 && decodeSssThin(sssEncoded);
    uint sssTintMode = decodeSssTintMode(sssEncoded);
    float activeSssEncoded = sss > 0.0 ? sssEncoded : 0.0;
    bool exactSpecular = isDeltaAlpha(rough);
    rough = exactSpecular ? 0.0 : rough;
    float3 diffAlb = albedo * (1.0 - metal);
    float3 F0 = float3(hit.f0);
    float parallaxShadow = float((hitFlags >> PAYLOAD_PARALLAX_SHADOW_SHIFT) & 255u) / 255.0;

    float3 L = float3(0.0, 0.0, 0.0);
    // Bounce 0 always gathers full direct emission (showCelestial == true).
    if (emission > 0.0) {
        L += throughput * (albedo * emission) * worldPush.lightingScale.w;
    }

    bool sharcOn = false;
    bool flatForSharc = dot(n, geoN) >= 0.70;
    bool sharcSurface = false;
    uint curSharcSlot = SHARC_INVALID_SLOT;
    float sunVisProb = 1.0;
    float risVisProb = 1.0;
    uint sunVisConf = 0u;
    uint risVisConf = 0u;
    {
        SharcConfig sharcCfg = sharcLoadConfig(worldPush.sharcConfigAddr);
        sharcOn = sharcCfg.params.x != 0u;
        sharcSurface = sharcOn && !firstPerson && metal < 0.5 && !exactSpecular && flatForSharc;
        if (sharcOn && !firstPerson) {
            curSharcSlot = sharcInsertSlotCfg(sharcCfg, hitPos, geoN, worldPush.camOffset);
            if (curSharcSlot != SHARC_INVALID_SLOT) {
                sharcShadowProbabilitiesCfg(sharcCfg, curSharcSlot, 0.125,
                        sunVisProb, risVisProb, sunVisConf, risVisConf);
            }
        }
    }
    bool visRecordSubsample = (((tid.x * 5u + tid.y * 7u + worldPush.frameIndex) & 15u) == 0u);

    // 1) Solar / lunar NEE (front-face) + hardware ray-traced 3D volumetric/canopy SSS & Burley bleed.
    float3 lightDir = normalize(worldPush.lightDir.xyz);
    float lightHalfAngle = worldPush.lightDir.w;
    if (lightHalfAngle > 0.0) {
        lightDir = sampleSquare(lightDir, lightHalfAngle, seed);
    }
    float rawNdl = dot(n, lightDir);
    float geoRawNdl = dot(geoN, lightDir);
    float ndl = max(0.0, rawNdl);
    float3 solarDiffuseIrrad = float3(0.0, 0.0, 0.0);
    float3 sunPower = surfaceSunlight(worldPush);
    bool wantFrontSolar = geoRawNdl > 0.0 && ndl > 0.0 && ((sunVisProb >= 1.0) || (rndf(seed) < sunVisProb));
    if (wantFrontSolar) {
        float3 solarOrigin = hitPos + geoN * SURF_BIAS;
        VisibilityResult shadow = visibilityInline(solarOrigin, lightDir, 10000.0, tid.xy);
        bool solarUnocc = max(shadow.transmittance.r, max(shadow.transmittance.g, shadow.transmittance.b)) > 0.0;
        if (sharcOn && curSharcSlot != SHARC_INVALID_SLOT
                && (sunVisProb < 1.0 || sunVisConf < 64u || visRecordSubsample)) {
            sharcRecordSunVis(worldPush.sharcConfigAddr, curSharcSlot, solarUnocc);
        }
        float3 vis = shadow.transmittance * parallaxShadow;
        if (max(vis.r, max(vis.g, vis.b)) > 0.0) {
            vis *= cloudSunTransmittance(worldPush, solarOrigin, lightDir);
            if (max(vis.r, max(vis.g, vis.b)) > 0.0) {
                float invSunProb = sunVisProb < 1.0 ? (1.0 / sunVisProb) : 1.0;
                vis *= invSunProb;
                solarDiffuseIrrad = (INV_PI * ndl) * sunPower * vis;
                float3 brdfCos = directSurfaceBrdfCosine(n, -rd, lightDir, diffAlb, F0, rough, !exactSpecular);
                float3 solarContrib = throughput * brdfCos * sunPower * vis;
                if (sss > 0.0) {
                    float3 wrapIrrad = sssFrontLitWrapIrrad(diffAlb, sss, sssThin, sssTintMode,
                            sssGlobal, rawNdl, sunPower * vis);
                    solarDiffuseIrrad += wrapIrrad;
                    solarContrib += throughput * diffAlb * wrapIrrad;
                }
                if (sunVisProb < 1.0) {
                    float rrLimit = directFireflyLimit();
                    solarContrib = clampDirectLuminance(solarContrib, rrLimit);
                    solarDiffuseIrrad = clampDirectLuminance(solarDiffuseIrrad, rrLimit);
                }
                L += solarContrib;
            }
        } else if (sss > 0.0) {
            // Front face in shadow: canopy-filtered dappled light (thin foliage) or tangent-plane
            // Burley radial subsurface bleed across shadow edges (snow, packed ice, skin, wax, honey).
            float invSunProb = sunVisProb < 1.0 ? (1.0 / sunVisProb) : 1.0;
            if (sssThin) {
                float canopyThick = 0.14;
                float maxPen = sssMaxPenetration(sss, true, sssQuality);
                VisibilityResult cVis = visibilitySssCanopyInline(hitPos + geoN * 0.012, lightDir,
                        10000.0, maxPen, tid.xy, canopyThick);
                float3 visC = cVis.transmittance;
                if (max(visC.r, max(visC.g, visC.b)) > 0.0) {
                    visC *= cloudSunTransmittance(worldPush, hitPos + geoN * 0.012, lightDir) * invSunProb;
                    if (max(visC.r, max(visC.g, visC.b)) > 0.0) {
                        float3 sssIrrad = sssSolarTranslucencyIrrad(diffAlb, sss, true, sssTintMode,
                                sssGlobal, 0.0, dot(lightDir, rd), canopyThick, maxPen, sunPower * visC);
                        float3 sssContrib = throughput * diffAlb * sssIrrad;
                        if (sunVisProb < 1.0) {
                            float rrLimit = directFireflyLimit();
                            sssContrib = clampDirectLuminance(sssContrib, rrLimit);
                            sssIrrad = clampDirectLuminance(sssIrrad, rrLimit);
                        }
                        solarDiffuseIrrad += sssIrrad;
                        L += sssContrib;
                    }
                }
            } else if (sssQuality >= 1u && sss >= 0.18) {
                float bRadius = 0.0;
                float bMaxRadius = 0.25;
                float3 bOff = sssBurleySampleOffset(geoN, sss, sssQuality, tid.xy,
                        worldPush.frameIndex, bRadius, bMaxRadius);
                float3 bBase = hitPos + geoN * 0.02;
                float3 bDir = bOff / max(bRadius, 1.0e-5);
                // Short surface-clearance ray prevents Burley samples from bleeding through indoor walls/corners.
                VisibilityResult clearCheck = visibilityInline(bBase, bDir, bRadius + 0.01, tid.xy, false, 0x01u);
                if (max(clearCheck.transmittance.r, max(clearCheck.transmittance.g, clearCheck.transmittance.b)) > 0.5) {
                    float3 bStart = bBase + bOff;
                    VisibilityResult bVis = visibilityInline(bStart, lightDir, 10000.0, tid.xy);
                    float3 visB = bVis.transmittance;
                    if (max(visB.r, max(visB.g, visB.b)) > 0.0) {
                        visB *= cloudSunTransmittance(worldPush, bStart, lightDir) * invSunProb;
                        if (max(visB.r, max(visB.g, visB.b)) > 0.0) {
                            float3 bleedIrrad = sssBurleyBleedIrrad(diffAlb, sss, sssTintMode,
                                    sssGlobal, geoRawNdl, bRadius, bMaxRadius, sunPower * visB);
                            float3 bleedContrib = throughput * diffAlb * bleedIrrad;
                            if (sunVisProb < 1.0) {
                                float rrLimit = directFireflyLimit();
                                bleedContrib = clampDirectLuminance(bleedContrib, rrLimit);
                                bleedIrrad = clampDirectLuminance(bleedIrrad, rrLimit);
                            }
                            solarDiffuseIrrad += bleedIrrad;
                            L += bleedContrib;
                        }
                    }
                }
            }
        }
    } else if (geoRawNdl <= 0.0 && sss > 0.0) {
        float maxPen = sssMaxPenetration(sss, sssThin, sssQuality);
        float thick = 0.14;
        float3 cloudOrigin = hitPos - geoN * 0.012;
        VisibilityResult sssVis = sssThin
                ? visibilitySssCanopyInline(cloudOrigin, lightDir, 10000.0, maxPen, tid.xy, thick)
                : visibilitySssSolidInline(hitPos, geoN, lightDir, 10000.0, maxPen, sss,
                        tid.xy, worldPush.frameIndex, 3u, thick, cloudOrigin);
        float3 visS = sssVis.transmittance;
        if (max(visS.r, max(visS.g, visS.b)) > 0.0) {
            visS *= cloudSunTransmittance(worldPush, cloudOrigin, lightDir);
            if (max(visS.r, max(visS.g, visS.b)) > 0.0) {
                float3 sssIrrad = sssSolarTranslucencyIrrad(diffAlb, sss, sssThin, sssTintMode,
                        sssGlobal, geoRawNdl, dot(lightDir, rd), thick, maxPen, sunPower * visS);
                solarDiffuseIrrad += sssIrrad;
                L += throughput * diffAlb * sssIrrad;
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
            Reservoir r = risInitialWithBudgetAndContext(hitPos, n, geoN, -rd, rd, diffAlb, F0, rough,
                    false, activeSssEncoded, worldPush.risCandidates, seed, proposalSeed, curRisCtx);
            uint risShadowFlags = 0u;
            float3 risIrrad = float3(0.0, 0.0, 0.0);
            float3 contribution = throughput * shadeReservoirInline(r, hitPos, n, geoN, -rd, diffAlb, rough, ps,
                    exactSpecular, emitterMisActive, activeSssEncoded, sssQuality, tid.xy, risIrrad, risShadowFlags);
            contribution *= worldPush.lightingScale.w;
            risIrrad *= worldPush.lightingScale.w;
            bool risUnocc = ((risShadowFlags & 2u) != 0u) && ((risShadowFlags & 4u) == 0u);
            if (sharcOn && curSharcSlot != SHARC_INVALID_SLOT
                    && (risVisProb < 1.0 || risVisConf < 64u || visRecordSubsample)) {
                sharcRecordRisVis(worldPush.sharcConfigAddr, curSharcSlot, risUnocc);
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
    if ((!firstPerson && worldPush.handLightPos.w > 0.0) || worldPush.dynamicLightCount > 0u) {
        float3 dynContrib = throughput * shadeDynamicLightsInline(hitPos, n, geoN, -rd, rd, diffAlb, F0, rough,
                exactSpecular, activeSssEncoded, sssGlobal, sssQuality, !firstPerson, tid.xy, seed);
        L += clampDirectLuminance(dynContrib * worldPush.lightingScale.w, directFireflyLimit() * 1.5);
    }
    float3 directDiffuseIrrad = solarDiffuseIrrad + risDiffuseIrrad;

    // 4) Sample bounce-1 continuation, resolve geometry-guarded 4-tap bilinear SHaRC checkerboard GI, or finish.
    bool pathDone = (maxBounces <= 0);
    float3 prevV = -rd;
    float3 nextRo = hitPos + geoN * SURF_BIAS;
    float3 nextRd = geoN;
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
                float gdot = dot(nextRd, geoN);
                if (gdot < 0.02) nextRd = normalize(nextRd + geoN * (0.02 - gdot));
                nextThroughput *= fresnelSchlick(clamp(dot(n, prevV), 0.0, 1.0), F0) / ps;
                prevBsdfPdf = 0.0;
                if (max(nextThroughput.r, max(nextThroughput.g, nextThroughput.b)) <= 1.0e-5) {
                    pathDone = true;
                }
            } else {
                float3 h = sampleGGXVNDF(n, prevV, rough, seed);
                nextRd = reflect(rd, h);
                float ndl2 = dot(n, nextRd);
                if (ndl2 <= 0.0 || dot(nextRd, geoN) <= 0.0) {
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
            float pTrans = sssIndirectThinProb(sss, sssThin, sssGlobal);
            if (pTrans > 0.0 && rndf(seed) < pTrans) {
                nextThroughput *= sssIndirectThinTint(diffAlb, sssTintMode) / (1.0 - ps);
                if (max(nextThroughput.r, max(nextThroughput.g, nextThroughput.b)) <= 1.0e-5) {
                    pathDone = true;
                } else {
                    nextRo = hitPos - geoN * SURF_BIAS;
                    nextRd = cosineDir(-geoN, seed);
                    rayConeSpread = max(rayConeSpread, RAY_CONE_DIFFUSE_SPREAD);
                    prevBsdfPdf = 0.0;
                    nextShowCelestial = false;
                }
            } else {
                nextThroughput *= diffAlb / (1.0 - ps);
                if (max(nextThroughput.r, max(nextThroughput.g, nextThroughput.b)) <= 1.0e-5) {
                    pathDone = true;
                } else {
                    // Only retire a diffuse path when its guarded SHaRC estimate is usable
                    // at this footprint. The fallback still feeds the same cache in Pass B2.
                    float3 cachedIndIrrad = float3(0.0, 0.0, 0.0);
                    if (sharcSurface && curSharcSlot != SHARC_INVALID_SLOT
                            && sharcCheckerboardEnabled(worldPush.sharcConfigAddr)
                            && (((tid.x ^ tid.y ^ worldPush.frameIndex) & 1u) != 0u)
                            // Zero reuse is known before the four cache taps and clearance rays.
                            && (rayConeWidth > GI_FULL_TRACE_WIDTH || any(directDiffuseIrrad > 0.0))
                            && sharcReadIndirectIrradBilinearGuarded(worldPush.sharcConfigAddr, curSharcSlot,
                                    hitPos, geoN, worldPush.camOffset, cachedIndIrrad)
                            && allowCheckerboardGi(rayConeWidth, directDiffuseIrrad, cachedIndIrrad, seed)) {
                        float3 indContrib = clampDirectLuminance(nextThroughput * cachedIndIrrad, directFireflyLimit());
                        L += indContrib;
                        pathDone = true;
                    } else {
                        nextRd = cosineDir(n, seed);
                        if (dot(nextRd, geoN) <= 0.01) {
                            nextRd = cosineDir(geoN, seed);
                        }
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
    }

    // Accumulate bounce-0 direct (plus optional Stage 3-v3 bilinear SHaRC diffuse GI) onto Pass A's prefix.
    outImage[pix] = float4(outImage[pix].xyz + L, 1.0);

    if (pathDone) {
        packed.pathFlags = (packed.pathFlags & ~PATH_PRIMARY_HIT) | PATH_DONE;
        queue[pixelIndex] = packed;
    } else {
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

    if (compactIndirect) {
        compactAppendWave(worldPush.primaryHitAddr, pixelRecords, COMPACT_CMD_BOUNCE, !pathDone, packedPix);
    }
}
