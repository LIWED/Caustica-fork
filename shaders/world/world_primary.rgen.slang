// Primary/guide pass (pass A of the wavefront split — see docs/WAVEFRONT_PLAN.md).
//
// Traces one camera radiance ray, captures DLSS-RR guides, and writes one or two resumable
// continuations per pixel. At the first eligible dielectric it queues both post-interface branches and
// stops; every later radiance trace belongs to Pass B. Deterministic guide probes may continue through
// refraction, but Pass A does no NEE, RIS, SSS, or BSDF sampling.
//
// Perspective setup: invViewProj = inverse(proj * viewRot) maps clip to camera-relative world. Primary
// rays are reconstructed from two unprojected points (near and far plane) rather than assuming the eye
// is at the origin, because Minecraft bakes view bobbing into the projection, so the effective eye comes
// from the matrix. camOffset shifts camera-relative space into the terrain's rebased coordinates. Depth
// is reversed-Z (near=1, far=0).
//
// Pass A deliberately uses ordinary TraceRay. Its short, visually coherent direct/interface walk is
// latency-sensitive and does not amortize an SER reorder barrier.
import world_common;
import world_core;
import math;
import medium;
import segment;
import water;
import water_packets;
import hpwater;
import trace;
import shadow_query;
import water_volume;
import air_volume;
import water_glint;
#ifdef CAUSTICA_VOLUME_CLOUDS
import cloud_nubis;
import cloud_nubis_math;
[[vk::binding(4, 2)]] [format("rgba16f")] RWTexture2D<float4> cloudCamera;
#else
import cloud_volume;
#endif
import guides;
#ifdef CAUSTICA_PSR
import psr_actual;
import rr_guide_math;
#endif
import rain_surface;
import first_interface_guide;
[[vk::binding(16, 0)]] [format("rgba16f")] RWTexture2D<float4> waterHighlights;
[[vk::binding(19, 0)]] [format("rgba16f")] RWTexture2D<float4> waterHighlightsHistory;
#ifdef CAUSTICA_FG_MIRROR
import fg_mirror_motion;
#endif

public PathSegment tracePrimary(PathSegment seg,
                                DevicePtr<PackedPathSegment> queue,
                                uint splitRecord,
                                uint pixelIndex,
                                out uint nextRecord,
                                out float waterGlintWeight,
                                out float cameraDistance,
                                out float3 prefixRadiance) {
    float3 ro = seg.ro;
    float3 rd = seg.rd;
    float3 throughput = seg.throughput;
    MediumStack medium = seg.medium;
    float rayConeWidth = seg.rayConeWidth;
    float rayConeSpread = max(seg.rayConeSpread, RAY_CONE_MIN_SPREAD);
    uint seed = seg.seed;
    bool showCelestial = seg.showCelestial;
    nextRecord = PATH_NO_NEXT;
    prefixRadiance = float3(0.0, 0.0, 0.0);
    waterGlintWeight = -1.0; // distinguish non-water from shaded water at silhouette edges

    {
        int bounce = seg.bounce;
        // The first miss supplies fixed sky guides. Pass B evaluates its radiance.
        traceCameraGuide(ro, 0.0, rd, 10000.0, rayConeWidth, rayConeSpread);
        // Suppress flat water surfaces cutting through the hollow interior of floating boats
        // (matching vanilla's depth-only WATER_MASK) so the dry wooden boat floor renders cleanly.
        if ((worldPush.flags & BOAT_WATER_MASK_FLAG) != 0u) {
            for (int maskSkip = 0; maskSkip < 2; ++maskSkip) {
                if (payload.hitT > 0.0 && payloadMaterial() == MATERIAL_WATER
                        && payloadDielectricEntering() && payload.normal.y > 0.5
                        && (payload.flags & PAYLOAD_NATIVE_SURFACE) == 0u
                        && waterSuppressedByBoatMaskInline(ro + rd * payload.hitT)) {
                    traceCameraGuide(ro, payload.hitT + 1.0e-4, rd, 10000.0, rayConeWidth, rayConeSpread);
                    continue;
                }
                break;
            }
        }
        if (payload.hitT > 0.0 && payloadMaterial() == MATERIAL_WATER && payloadDielectricEntering()
                && ((worldPush.flags & 17u) == 16u
                    || ((worldPush.flags & 1u) == 0u && hpWaterActive(worldPush.hpWaterConfigAddr)))
                && payload.normal.y > 0.999
                && (payload.flags & PAYLOAD_NATIVE_SURFACE) == 0u && rd.y < -0.015) {
            float flatHitT = payload.hitT;
            float3 flatPos = ro + rd * flatHitT;
            float2 flat = flatPos.xz + worldPush.waterAnchor.xy;
            float verticalMotion;
            float ambientWaveStrength = (worldPush.flags & 16u) != 0u ? worldPush.waterTuning.x : 0.0;
            float waveHeave = worldWaterWaveHeave(worldPush.waterWaveShape);
            float delta = hpWaterActive(worldPush.hpWaterConfigAddr)
                    ? hpWaterMeshOffset(hpWaterLoadConfig(worldPush.hpWaterConfigAddr),
                            flat, worldPush.waterAnchor.xy, rd, flatHitT, worldPush.waterParams.w,
                            ambientWaveStrength, worldPush.waterAnchor.z, verticalMotion, waveHeave)
                    : waterMeshOffset(flat, rd, flatHitT, worldPush.waterParams.w, worldPush.waterTuning.x,
                            waveHeave, worldPush.waterAnchor.z, verticalMotion);
            bool exposedAboveTrough = false;
            if (delta != 0.0) {
                float rawDelta = delta;
                float horizLen = length(rd.xz);
                if (delta > 0.0) {
                    // Check opaque, cutout, translucent, and entity (boats, oars, players, mobs)
                    // geometry between the flat water proxy and the lowered wave trough.
                    float hitDist;
                    bool hitIsEntity;
                    float hitNormalY;
                    if (waterDisplacementBlockerInline(flatPos, rd, 0.0, delta + 0.015, CULL_PRIMARY,
                            hitDist, hitIsEntity, hitNormalY)) {
                        if (hitDist < delta && hitDist >= 1.0e-4 && (hitIsEntity || abs(hitNormalY) < 0.7)) {
                            // Entity (boat hull, oar, player, mob) or vertical shoreline/glass wall
                            // lies strictly in front of the lowered wave trough: resolve it directly
                            // in air so the waterline hugs the 3D trough with zero missing slices.
                            Payload savedFlatPayload = payload;
                            float retraceTMin = flatHitT + min(hitDist * 0.5, 1.0e-4);
                            traceCameraGuide(ro, retraceTMin, rd, flatHitT + delta + 0.005,
                                    rayConeWidth, rayConeSpread);
                            if (payload.hitT > 0.0 && payloadMaterial() != MATERIAL_WATER) {
                                exposedAboveTrough = true;
                            } else {
                                payload = savedFlatPayload;
                                delta = min(delta, max(0.0, hitDist - 0.015));
                            }
                        } else {
                            delta = min(delta, max(0.0, hitDist - 0.015));
                        }
                    }
                    // Also prevent reflectedOrigin (which stays at flatPos.y + SURF_BIAS) from
                    // entering a shoreline wall, low overhang, or boat hull horizontally.
                    float horizDist = horizLen * delta;
                    if (!exposedAboveTrough && horizDist > 1e-4) {
                        float hDist;
                        bool hIsEntity;
                        float hNormalY;
                        if (waterDisplacementBlockerInline(flatPos + float3(0.0, SURF_BIAS, 0.0),
                                float3(rd.x, 0.0, rd.z) / horizLen, 0.0, horizDist + 0.015,
                                CULL_PRIMARY, hDist, hIsEntity, hNormalY)) {
                            delta = min(delta, max(0.0, hDist - 0.012) / horizLen);
                        }
                    }
                } else {
                    // Prevent crest displacement from backing hitPos through an overhanging oar/boat
                    // hull along -rd, or backing transmittedOrigin.xz into a solid/boat horizontally.
                    float bDist;
                    bool bIsEntity;
                    float bNormalY;
                    if (waterDisplacementBlockerInline(flatPos, -rd, 0.0, (-delta) + 0.015,
                            CULL_PRIMARY, bDist, bIsEntity, bNormalY)) {
                        delta = max(delta, -max(0.0, bDist - 0.015));
                    }
                    float horizDist = horizLen * (-delta);
                    if (horizDist > 1e-4) {
                        float hDist;
                        bool hIsEntity;
                        float hNormalY;
                        if (waterDisplacementBlockerInline(flatPos - float3(0.0, SURF_BIAS, 0.0),
                                float3(-rd.x, 0.0, -rd.z) / horizLen, 0.0, horizDist + 0.015,
                                CULL_PRIMARY, hDist, hIsEntity, hNormalY)) {
                            delta = max(delta, -max(0.0, hDist - 0.012) / horizLen);
                        }
                    }
                    if (delta < 0.0 && waterSuppressedByBoatMaskInline(flatPos + rd * delta)) {
                        delta = 0.0;
                    }
                }
                if (!exposedAboveTrough && delta != rawDelta) {
                    verticalMotion *= clamp(delta / rawDelta, 0.0, 1.0);
                }
            }
            if (!exposedAboveTrough) {
                payload.motionPrev.y = half(verticalMotion);
                payload.hitT += delta;
                gv_waterDisplacement = rd.y * delta;
            }
        }
        cameraDistance = payload.hitT < 0.0 ? 10000.0 : payload.hitT;
        if (bounce == 0) {
            capturePrimaryLodSource(payload.flags);
            if ((worldPush.flags & FIRST_INTERFACE_GUIDES_FLAG) != 0u) {
                bool hit = payload.hitT >= 0.0;
                float3 location = hit ? ro + rd * payload.hitT - worldPush.camOffset : rd;
                float3 displacement = hit ? float3(payload.motionPrev) : float3(0);
                FirstInterfaceGuide first = firstInterfaceGuide(worldPush.curViewProj,worldPush.prevViewProj,
                        location,hit,worldPush.camDelta,displacement,float2(DispatchRaysDimensions().xy));
                int2 pixel = int2(DispatchRaysIndex().xy);
                gFirstInterfaceDepth[pixel] = first.depth;
                gFirstInterfaceMotion[pixel] = first.motion;
#ifdef CAUSTICA_FG_MIRROR
                gFgMotion[pixel] = first.motion;
#endif
            }
        }
        bool firstPerson = (payload.flags & PAYLOAD_FIRST_PERSON) != 0u;

        float segmentDistance = payload.hitT < 0.0 ? 10000.0 : max(payload.hitT, 0.0);
        if (worldPush.weather.x > 0.0 && mediumIsAir(medium.current)) {
            float4 rain = traceRainLayer(ro, rd, segmentDistance);
            prefixRadiance += throughput * rain.xyz;
            throughput *= rain.w;
        }
        if (mediumIsAir(medium.current)) {
            uint airSeed = seed ^ pixelIndex * 2246822519u ^ uint(bounce) * 3266489917u
                    ^ worldPush.frameIndex * 668265263u;
            AirVolumeResult air = integrateAirVolume(ro, rd, segmentDistance, true, airSeed);
            prefixRadiance += throughput * air.radiance;
            throughput *= air.transmittance;
        }

        // A miss already composites clouds over the sky. For a terrain hit, the same
        // cloud segment must be composited before the surface when viewed from above.
        if (payload.hitT >= 0.0 && mediumIsAir(medium.current)
                && (worldPush.flags & (1u << 9u)) != 0u) {
            float rain = clamp(worldPush.weather.x, 0.0, 1.0);
            float thunder = clamp(worldPush.weather.y, 0.0, 1.0);
            float direct = clamp(1.0 - rain * 0.72 - thunder * 0.18, 0.10, 1.0);
            float lightning = thunder * smoothstep(0.78, 1.0, worldPush.weather.z);
            float weatherSky = clamp(direct + lightning * (1.0 - direct) * 0.80, 0.10, 1.0);
            VolumeCloudResult cloud = integrateVolumetricCloud(
                    worldPush, ro, rd, payload.hitT, weatherSky
#ifdef CAUSTICA_VOLUME_CLOUDS
                    , volumeCloudRayPhase(DispatchRaysIndex().xy, worldPush.frameIndex, 0u)
#endif
                    );
            prefixRadiance += throughput * cloud.radiance;
            throughput *= cloud.transmittance;
        }

        if (payload.hitT < 0.0) {
            if (bounce == 0) {
                gv_normal = float3(0.0, 0.0, 0.0);
                gv_albedo = SKY_DIFF_ALBEDO;
                gv_rough = 1.0;
                setPrimaryGuideProjection(rd * 1.0e6,float3(0.0, 0.0, 0.0));
                gv_spec = makeSpecSurface(gv_physicalProjection.position, gv_normal, 1.0, SKY_SPEC_ALBEDO);
            }
            return makePathSegment(ro, rd, throughput, medium, rayConeWidth, rayConeSpread,
                    seed, bounce, showCelestial, firstPerson);
        }

        float3 n = normalize(float3(payload.normal));
        float3 hitPos = ro + rd * payload.hitT;
        uint material = payloadMaterial();
        if (material != MATERIAL_WATER && material != MATERIAL_DIELECTRIC) {
            float rough = material == MATERIAL_PARTICLE
                    ? 1.0 : clamp(payloadRoughness(), 0.0, 1.0);
            bool exactSpecular = material == MATERIAL_OPAQUE && isDeltaAlpha(rough);
            rough = exactSpecular ? 0.0 : rough;
            float metal = material == MATERIAL_PARTICLE
                    ? 0.0 : clamp(payloadMetalness(), 0.0, 1.0);
            float3 diffAlb = material == MATERIAL_PARTICLE
                    ? float3(payload.albedo) : float3(payload.albedo) * (1.0 - metal);
            if (bounce == 0) {
                gv_normal = n;
                setPrimaryGuideProjection(hitPos - worldPush.camOffset,payload.motionPrev);
                if (material == MATERIAL_PARTICLE) {
                    gv_albedo = payload.albedo;
                    gv_rough = 1.0;
                    gv_spec = makeSpecSurface(gv_physicalProjection.position, n, 1.0,
                                              float3(0.0, 0.0, 0.0));
                } else {
                    float3 v = -rd;
                    // Scattered light is additive. A saturated, unattenuated
                    // surface guide otherwise tints RR across fog silhouettes.
                    float mistWeight = mediumIsAir(medium.current) && !exactSpecular && (worldPush.flags & 64u) != 0u
                            ? saturate(1.0 - throughput.x) : 0.0;
                    gv_albedo = lerp(diffAlb, float3(0.35), mistWeight);
                    gv_rough = rough;
                    float3 previousNormal = n;
                    float exposure = payloadRainExposure(payload.flags);
                    if (exposure > 0.0 && worldPush.weather.x > 0.0) {
                        float rain = worldPush.weather.x * exposure;
                        float wet = worldPush.waterTuning.z * exposure;
                        float puddle = rainPuddle(hitPos, float3(0, 1, 0), wet, rain, worldPush.cloudAnchor.xy);
                        float2 cone = unpackHalf2(payload.rayCone);
                        float footprint = max(cone.x + cone.y * max(payload.hitT, 0.0), RAY_CONE_MIN_WIDTH)
                                / max(abs(v.y), 0.2);
                        float2 rainDomain = rainImpactDomain(hitPos.xz, worldPush.cloudAnchor.xy);
                        float3 currentOffset = rainRipple(rainDomain, worldPush.waterParams.w,
                                rain, puddle, footprint);
                        float3 previousOffset = rainRipple(rainDomain, worldPush.waterAnchor.z,
                                rain, puddle, footprint);
                        previousNormal = rainPreviousNormal(n, currentOffset, previousOffset);
                    }
                    gv_spec = makeSpecSurface(gv_physicalProjection.position, n, previousNormal, n,
                                              float3(payload.motionPrev), rough,
                                              rrSpecularAlbedo(payload.f0, rough, dot(n, v)));
#ifdef CAUSTICA_PSR
                    // Align the fallback reflection probe with the radiance ray.
                    // Only Pass B can replace the physical guide tuple.
                    gv_psrEligible = (worldPush.flags & (1u << 15u)) != 0u
                            && worldPush.maxBounces > 0u
                            && psrMirrorEligible(material == MATERIAL_OPAQUE, exactSpecular,
                                    metal, payloadEmission(), payloadSss(), mediumIsAir(medium.current),
                                    firstPerson);
                    if ((worldPush.flags & (1u << 15u)) != 0u) {
                        gv_psrReason = metal < 1.0 ? PSR_PRIMARY_NONMETAL
                                : (!exactSpecular ? PSR_PRIMARY_NOT_DELTA : PSR_PRIMARY_UNSUPPORTED);
                        if (gv_psrEligible) {
                            // Pass B starts from the packed terminal's cone, then adds
                            // the camera hit's travelled distance before the first reflection.
                            float2 packedCone = unpackHalf2(packHalf2(float2(rayConeWidth, rayConeSpread)));
                            gv_psrProbeSpread = max(packedCone.y, RAY_CONE_MIN_SPREAD);
                            gv_psrProbeWidth = max(packedCone.x + gv_psrProbeSpread * max(payload.hitT, 0.0),
                                    RAY_CONE_MIN_WIDTH);
                            gv_psrProbeOrigin = hitPos + n * SURF_BIAS;
                            gv_psrReason = PSR_INVALID_GEOMETRY; // until probe succeeds
                        }
                    }
#endif
#ifdef CAUSTICA_FG_MIRROR
                    if (!gv_psrEligible && !firstPerson && material == MATERIAL_OPAQUE
                            && metal >= 0.95 && rough <= 0.005
                            && all(abs(float3(payload.motionPrev)) <= 0.0001)) {
                        gv_fgDielectric = true;
                        gv_fgDielectricTir = true;
                        gv_fgDielectricWater = false;
                        gv_fgDielectricF = 1.0;
                    }
#endif
                }
            }

            return makePathSegment(ro, rd, throughput, medium, rayConeWidth, rayConeSpread,
                    seed, bounce, showCelestial, firstPerson);
        }

        // This hit is consumed in pass A, so carry its travelled-medium absorption and cone growth into
        // the record for the next trace. The terminal hit above is deliberately not consumed here.
        bool waterWaves = (worldPush.flags & 16u) != 0u;
        float waterWaveStrength = waterWaves ? clamp(worldPush.waterTuning.x, 0.0, 2.0) : 0.0;
        if (any(medium.current.extinction > 0.0)) {
            float3 effectiveExtinction = waterEffectiveExtinction(
                    medium.current.extinction, medium.current.water, worldPush.waterTuning.y);
            float3 segmentTransmittance = exp(-effectiveExtinction * payload.hitT);
            throughput *= segmentTransmittance;
        }
        rayConeWidth = max(rayConeWidth + rayConeSpread * max(payload.hitT, 0.0),
                           RAY_CONE_MIN_WIDTH);

        bool isWater = material == MATERIAL_WATER;
        // Start each continuation on its own side of the flat acceleration
        // proxy. The displaced XZ, shading point, ray length and depth stay intact.
        float3 reflectedOrigin = hitPos;
        float3 transmittedOrigin = hitPos;
        reflectedOrigin.y -= min(0.0, gv_waterDisplacement);
        transmittedOrigin.y -= max(0.0, gv_waterDisplacement);
        bool entering = payloadDielectricEntering();
        float3 geometricNormal = n;
        float3 previousNormal = n;
        float2 waterDomain = hitPos.xz + worldPush.waterAnchor.xy;
        float waterFootprint = rayConeWidth / max(abs(dot(-rd, geometricNormal)), 0.2);
        float3 refractionNormal = n;
        float3 previousRefractionNormal = n;
        float waterWaveDensity = worldWaterWaveDensity(worldPush.waterWaveShape);
        if (isWater) {
            bool useHpWater = hpWaterActive(worldPush.hpWaterConfigAddr);
            if (useHpWater) {
                HpWaterConfig hpCfg = hpWaterLoadConfig(worldPush.hpWaterConfigAddr);
                float rainExp = payloadRainExposure(payload.flags);
                if (bounce == 0 && abs(geometricNormal.y) >= 0.5) {
                    float2 curGrad = hpWaterViewSurfaceGrad(hpCfg, waterDomain, hitPos.xz,
                            rd, geometricNormal, rayConeWidth, worldPush.waterParams.w,
                            waterWaveStrength, worldPush.weather.x, rainExp, false, waterWaveDensity);
                    float2 prevGrad = hpWaterViewSurfaceGrad(hpCfg, waterDomain, hitPos.xz,
                            rd, geometricNormal, rayConeWidth, worldPush.waterAnchor.z,
                            waterWaveStrength, worldPush.weather.x, rainExp, true, waterWaveDensity);
                    n = waterNormalFromGrad(geometricNormal, curGrad);
                    previousNormal = waterNormalFromGrad(geometricNormal, prevGrad);
                } else {
                    float2 curGrad = hpWaterViewSurfaceGrad(hpCfg, waterDomain, hitPos.xz,
                            rd, geometricNormal, rayConeWidth, worldPush.waterParams.w,
                            waterWaveStrength, worldPush.weather.x, rainExp, false, waterWaveDensity);
                    n = waterNormalFromGrad(geometricNormal, curGrad);
                    previousNormal = n;
                }
                n = waterReflectionNormal(rd, geometricNormal, n);
                previousNormal = waterReflectionNormal(rd, geometricNormal, previousNormal);
                if (entering) {
                    float2 curRef = hpWaterRefractionGrad(hpCfg, waterDomain, hitPos.xz, worldPush.waterParams.w,
                            waterFootprint, waterWaveStrength, false, waterWaveDensity);
                    float2 prevRef = hpWaterRefractionGrad(hpCfg, waterDomain, hitPos.xz, worldPush.waterAnchor.z,
                            waterFootprint, waterWaveStrength, true, waterWaveDensity);
                    refractionNormal = waterRefractionNormal(geometricNormal, curRef);
                    previousRefractionNormal = waterRefractionNormal(geometricNormal, prevRef);
                } else {
                    refractionNormal = n;
                    previousRefractionNormal = previousNormal;
                }
            } else {
                float rainExp = payloadRainExposure(payload.flags);
                if (bounce == 0 && abs(geometricNormal.y) >= 0.5) {
                    float2 currentGrad;
                    float2 previousGrad;
                    if (abs(waterWaveDensity - 1.0) <= 0.001) {
                        waterSurfaceGradTemporalWithRain(waterDomain, worldPush.waterParams.w,
                                worldPush.waterAnchor.z, waterFootprint, waterWaveStrength,
                                worldPush.weather.x, rainExp,
                                currentGrad, previousGrad);
                    } else {
                        float2 curWave = waterWaveStrength > 0.0
                                ? waterBoundRoleGrad(waterPacketSlope(waterDomain, worldPush.waterParams.w,
                                        waterFootprint, waterWaveDensity), waterWaveStrength, WATER_SURFACE_MAX_SLOPE)
                                : float2(0.0);
                        float2 prevWave = waterWaveStrength > 0.0
                                ? waterBoundRoleGrad(waterPacketSlope(waterDomain, worldPush.waterAnchor.z,
                                        waterFootprint, waterWaveDensity), waterWaveStrength, WATER_SURFACE_MAX_SLOPE)
                                : float2(0.0);
                        if (worldPush.weather.x > 0.0 && rainExp > 0.0) {
                            curWave = waterBoundRoleGrad(curWave + waterRainGrad(waterDomain, worldPush.waterParams.w,
                                    waterFootprint, worldPush.weather.x, rainExp), 1.0, WATER_SURFACE_MAX_SLOPE);
                            prevWave = waterBoundRoleGrad(prevWave + waterRainGrad(waterDomain, worldPush.waterAnchor.z,
                                    waterFootprint, worldPush.weather.x, rainExp), 1.0, WATER_SURFACE_MAX_SLOPE);
                        }
                        currentGrad = curWave;
                        previousGrad = prevWave;
                    }
                    n = waterNormalFromGrad(geometricNormal, currentGrad);
                    previousNormal = waterNormalFromGrad(geometricNormal, previousGrad);
                } else {
                    if (abs(waterWaveDensity - 1.0) <= 0.001) {
                        n = applyWaterWaves(geometricNormal, waterDomain,
                                worldPush.waterParams.w, waterFootprint, waterWaveStrength,
                                worldPush.weather.x, rainExp);
                    } else if (abs(geometricNormal.y) >= 0.5) {
                        float2 curWave = waterWaveStrength > 0.0
                                ? waterBoundRoleGrad(waterPacketSlope(waterDomain, worldPush.waterParams.w,
                                        waterFootprint, waterWaveDensity), waterWaveStrength, WATER_SURFACE_MAX_SLOPE)
                                : float2(0.0);
                        if (worldPush.weather.x > 0.0 && rainExp > 0.0) {
                            curWave = waterBoundRoleGrad(curWave + waterRainGrad(waterDomain, worldPush.waterParams.w,
                                    waterFootprint, worldPush.weather.x, rainExp), 1.0, WATER_SURFACE_MAX_SLOPE);
                        }
                        n = waterNormalFromGrad(geometricNormal, curWave);
                    }
                    previousNormal = n;
                }
                n = waterReflectionNormal(rd, geometricNormal, n);
                previousNormal = waterReflectionNormal(rd, geometricNormal, previousNormal);
                if (entering) {
                    float2 currentRefractionGrad;
                    float2 previousRefractionGrad;
                    waterRefractionGradTemporal(waterDomain, worldPush.waterParams.w,
                            worldPush.waterAnchor.z, waterFootprint, waterWaveStrength,
                            currentRefractionGrad, previousRefractionGrad);
                    refractionNormal = waterRefractionNormal(geometricNormal, currentRefractionGrad);
                    previousRefractionNormal = waterRefractionNormal(
                            geometricNormal, previousRefractionGrad);
                } else {
                    // Underwater exit (Snell's Window): share the spectral wave normal
                    // between refraction, TIR cutoff, and Fresnel so the window rim
                    // ripples organically with the visible waves instead of forming a
                    // rigid circular arc with detached TIR patches.
                    refractionNormal = n;
                    previousRefractionNormal = previousNormal;
                }
            }
        }

        float transmission = clamp(payloadTransmission(), 0.0, 1.0);
        Medium entered = makeDielectricMedium(isWater, max(payloadIor(), 1.0),
                                              payload.albedo, transmission);
        Medium exitMedium = dielectricOutsideMedium(medium.outer, payload.flags, float3(payload.f0), isWater);
        float etaI = medium.current.ior;
        float etaT = entering ? entered.ior : exitMedium.ior;
        float3 transmittedDir = refract(rd, refractionNormal, etaI / etaT);
        float3 previousTransmittedDir = refract(
                rd, previousRefractionNormal, etaI / etaT);
        if (isWater && !entering) {
            transmittedDir = waterClampExitDirection(transmittedDir, geometricNormal);
            previousTransmittedDir = waterClampExitDirection(previousTransmittedDir, geometricNormal);
        }
        float3 mappedFace = mappedGlassFace(payload);
        if (dot(mappedFace,mappedFace)>0.5) {
            n = guardMappedGlass(rd,n,mappedFace,etaI/etaT,transmittedDir);
            previousNormal = n;
            if (dot(transmittedDir,transmittedDir)>0.0)
                transmittedDir = mappedGlassQueueDirection(transmittedDir,mappedFace,-1.0);
            previousTransmittedDir = transmittedDir;
        }
        float F = fresnelDielectric(clamp(dot(-rd, n), 0.0, 1.0), etaI, etaT);
        gv_flatWaterReflection = isWater && !entering && medium.current.water && !firstPerson
                && waterWaveStrength == 0.0 && worldPush.weather.x <= 0.0
                && !hpWaterActive(worldPush.hpWaterConfigAddr)
                && geometricNormal.y < -0.999 && dot(transmittedDir, transmittedDir) == 0.0;
        if (dot(transmittedDir, transmittedDir) <= 0.0) {
            F = 1.0;
        }
        // Two-layer physical water glitter (smooth micro-capillary sheen + sparse HDR pinpoint stars
        // that bloom softly in RtBloom). Flat water retains the traced disc without synthetic glints.
        if (isWater && entering && mediumIsAir(medium.current) && geometricNormal.y > 0.95
                && (waterWaveStrength > 0.0 || hpWaterActive(worldPush.hpWaterConfigAddr))
                && worldPush.skyTuning.y > 0.0) {
            float response = waterSparkleResponse(n, -rd, worldPush.lightDir.xyz, waterDomain,
                    worldPush.waterParams.w, waterWaveStrength, waterWaveDensity,
                    rayConeWidth, worldPush.sunDir.w);
            waterGlintWeight = response * F * throughput.x * worldPush.skyTuning.y;
        }
        if (isWater && entering && mediumIsAir(medium.current) && geometricNormal.y > 0.5
                && hpWaterActive(worldPush.hpWaterConfigAddr) && (worldPush.flags & 32u) != 0u) {
            prefixRadiance += throughput * (1.0 - F) * hpWaterWaveCrestGlow(
                    n, -rd, normalize(worldPush.lightDir.xyz), worldPush.lightRadiance.xyz,
                    max(gv_waterDisplacement, 0.0), worldPush.waterScatter.z, worldPush.waterAnchor.w,
                    worldPush.sunDir.w);
        }
        float transmitBias = isWater ? SURF_BIAS : INSET_TRANSMIT_BIAS;

        if (bounce == 0) {
#ifdef CAUSTICA_FG_MIRROR
            if (!firstPerson && all(abs(float3(payload.motionPrev)) <= 0.0001)) {
                gv_fgDielectric = true;
                gv_fgDielectricWater = isWater;
                gv_fgDielectricF = F;
                gv_fgDielectricTir = (dot(transmittedDir, transmittedDir) <= 0.0 || F >= 1.0);
                if (!isWater) {
                    gv_fgGlassPlaneKey = fgMirrorPlaneKey(hitPos, geometricNormal, float3(0));
                }
            }
#endif
            gv_normal = n;
            gv_rough = 0.0;
            gv_albedo = float3(0.0, 0.0, 0.0);
            setPrimaryGuideProjection(hitPos - worldPush.camOffset, float3(payload.motionPrev));
            gv_spec = makeSpecSurface(gv_physicalProjection.position, n, previousNormal, geometricNormal,
                                      float3(payload.motionPrev),
                                      gv_rough, float3(F, F, F));
            // Total internal reflection does not provide a transmitted guide.
            // Give RR the diffuse contribution of suspended particles while
            // retaining the true Fresnel, surface normal and reflection motion.
            if (isWater && !entering && medium.current.water && (worldPush.flags & 32u) != 0u
                    && (dot(transmittedDir, transmittedDir) <= 0.0 || F >= 1.0) && !firstPerson) {
                float3 extinction = waterEffectiveExtinction(medium.current.extinction, true, worldPush.waterTuning.y);
                float weight = waterFogGuideWeight(extinction.y, cameraDistance, worldPush.waterAnchor.w);
                gv_albedo = float3(0.35 * weight);
            }
#ifdef CAUSTICA_PSR
            if ((uint(worldPush.fogFeatures.w) & 64u)!=0u && !isWater) {
                gv_psrReason=(!entering || firstPerson || !mediumIsAir(medium.current))
                        ? PSR_GLASS_ENTRY : (!psrDirectGlassEligible(F) ? PSR_GLASS_MIXED : PSR_GLASS_EXIT);
                if (worldPush.maxBounces<2u) gv_psrReason=PSR_GLASS_BUDGET;
            }
#endif
            if (dot(transmittedDir, transmittedDir) > 0.0 && F < 1.0) {
                MediumStack guideMedium = medium;
                if (entering) {
                    mediumPush(guideMedium, entered);
                } else {
                    mediumExit(guideMedium, payload.flags, float3(payload.f0), isWater);
                }
                bool nativeWaterEntry = isWater && entering && !firstPerson && mediumIsAir(medium.current)
                        && geometricNormal.y > 0.5 && (payload.flags & PAYLOAD_NATIVE_SURFACE) != 0u;
#ifdef CAUSTICA_PSR
                bool directGlass = (uint(worldPush.fogFeatures.w) & 64u)!=0u
                        && worldPush.maxBounces>=2u
                        && !isWater && entering && !firstPerson && mediumIsAir(medium.current)
                        && isfinite(etaT) && etaT>=1.0 && etaT<=3.0
                        && all(isfinite(float3(payload.motionPrev)))
                        && all(abs(float3(payload.motionPrev))<=0.0001)
                        && psrDirectGlassEligible(F);
#else
                bool directGlass = false;
#endif
                resolveTransmissionGuide(transmittedOrigin, transmittedDir, previousTransmittedDir, geometricNormal,mappedFace,
                        guideMedium, transmitBias, rayConeWidth, rayConeSpread,
                        float3(1.0, 1.0, 1.0), firstPerson, nativeWaterEntry ? rd : float3(0.0),
                        directGlass, rd);
                // HPWater soft tropical shoreline foam, shallow surf ripples, and wake spray:
                // reuses the underwater hit already resolved above (zero extra rays on open water).
                if (isWater && entering && mediumIsAir(medium.current) && geometricNormal.y > 0.5
                        && hpWaterActive(worldPush.hpWaterConfigAddr) && !firstPerson) {
                    HpWaterConfig foamCfg = hpWaterLoadConfig(worldPush.hpWaterConfigAddr);
                    float3 underHit = gv_physicalProjection.position + worldPush.camOffset;
                    float underDist = length(underHit - hitPos);
                    if (underDist < 1e-4 || underDist > 100.0) underDist = 16.0;
                    float underDepth = max(hitPos.y - underHit.y, 0.0);
                    float foamAlpha = hpWaterShoreFoam(foamCfg, waterDomain, hitPos.xz,
                            underDepth, underDist, waterWaveStrength, worldPush.waterParams.w);
                    if (foamAlpha > 0.005) {
                        float3 foamLightDir = normalize(worldPush.lightDir.xyz);
                        float3 foamStart = hitPos + float3(0.0, SURF_BIAS - min(0.0, gv_waterDisplacement), 0.0);
                        float foamSunVis = 0.0;
                        float foamNdl = saturate(dot(n, foamLightDir));
                        if (foamNdl > 0.0) {
                            float cloudT = cloudSunTransmittance(worldPush, foamStart, foamLightDir);
                            if (cloudT > 0.001) {
                                VisibilityResult sunVis = visibility(foamStart, foamLightDir, 10000.0);
                                foamSunVis = cloudT * dot(saturate(sunVis.transmittance), float3(0.3333, 0.3333, 0.3334));
                            }
                        }
                        float3 directIrrad = (INV_PI * foamNdl * foamSunVis) * max(worldPush.lightRadiance.xyz, 0.0);
                        float3 skyAmb = lerp(float3(0.015, 0.022, 0.038), float3(0.32, 0.42, 0.54), saturate(worldPush.sunDir.w))
                                * (1.0 - 0.45 * saturate(worldPush.weather.x));
                        float3 foamRad = float3(0.88, 0.94, 0.96) * (directIrrad + skyAmb);
                        prefixRadiance += throughput * foamRad * foamAlpha;
                        throughput *= (1.0 - foamAlpha);
                        gv_albedo = lerp(gv_albedo, float3(0.88, 0.94, 0.96), foamAlpha);
                        gv_rough = lerp(gv_rough, 0.65, foamAlpha);
                    }
                }
            }
        }

        // Split once, write both post-interface continuations, and stop Pass A radiance traversal.
        // Pass B owns every radiance trace after this point.
        bool splitEligible = dot(transmittedDir, transmittedDir) > 0.0
                && F > 0.0 && F < 1.0;
        if (splitEligible) {
            MediumStack transmittedMedium = medium;
            if (entering) {
                mediumPush(transmittedMedium, entered);
            } else {
                mediumExit(transmittedMedium, payload.flags, float3(payload.f0), isWater);
            }
            float3 deferredDir = normalize(transmittedDir);
            PathSegment deferred = makePathSegment(
                    dielectricOrigin(transmittedOrigin, geometricNormal,mappedFace,deferredDir,transmitBias),
                    deferredDir, throughput * (1.0 - F), transmittedMedium,
                    rayConeWidth, rayConeSpread, seed, bounce + 1,
                    true, firstPerson);
            PackedPathSegment packedDeferred = packPathSegment(deferred, PATH_NO_NEXT);
            packedDeferred.pathFlags |= PATH_AIR_VOLUME_CONSUMED;
            queue[splitRecord] = packedDeferred;
            nextRecord = splitRecord;
            float3 reflectedDir = mappedGlassQueueDirection(reflect(rd,n),mappedFace,1.0);
            PathSegment reflected = makePathSegment(
                    dielectricOrigin(reflectedOrigin, geometricNormal,mappedFace,reflectedDir,SURF_BIAS),
                    reflectedDir, throughput * F, medium,
                    rayConeWidth, rayConeSpread, seed ^ 0xa511e9b3u, bounce + 1,
                    true, firstPerson);
            return reflected;
        }

        bool hasTransmission = dot(transmittedDir, transmittedDir) > 0.0;
        PathSegment continuation;
        if (!hasTransmission || F >= 1.0) {
            float3 reflectedDir = mappedGlassQueueDirection(reflect(rd,n),mappedFace,1.0);
            continuation = makePathSegment(
                    dielectricOrigin(reflectedOrigin, geometricNormal,mappedFace,reflectedDir,SURF_BIAS),
                    reflectedDir, throughput * F, medium,
                    rayConeWidth, rayConeSpread, seed, bounce + 1,
                    true, firstPerson);
        } else {
            float3 deferredDir = normalize(transmittedDir);
            if (entering) {
                mediumPush(medium, entered);
            } else {
                mediumExit(medium, payload.flags, float3(payload.f0), isWater);
            }
            continuation = makePathSegment(
                    dielectricOrigin(transmittedOrigin, geometricNormal,mappedFace,deferredDir,transmitBias),
                    deferredDir, throughput * (1.0 - F), medium,
                    rayConeWidth, rayConeSpread, seed, bounce + 1,
                    true, firstPerson);
        }
        return continuation;
    }
}

// Visibility uses the actual water intersection after guide serialization.
float3 surfaceGlitter(float3 hit, float weight) {
    float3 light = worldPush.lightDir.xyz;
    float3 start = hit + float3(0.0, SURF_BIAS - min(0.0, gv_waterDisplacement), 0.0);
    float transmission = cloudSunTransmittance(worldPush, start, light);
    float3 power = max(worldPush.lightRadiance.xyz, 0.0);
    float3 energy = power * (weight * transmission * lerp(390.0, 19.0, worldPush.sunDir.w));
    if (max(energy.x, max(energy.y, energy.z)) < 0.002) return float3(0.0);
    VisibilityResult sun = visibility(start, light, 10000.0);
    return energy * saturate(sun.transmittance);
}

[shader("raygeneration")]
void main() {
    uint2 dispatchIndex = DispatchRaysIndex().xy;
    uint2 dimensions = DispatchRaysDimensions().xy;
    int2 pix = int2(dispatchIndex);
    float2 size = float2(dimensions);
    float2 uv = (float2(pix) + 0.5) / size;
    float2 jndc = (uv + worldPush.jitter / size) * 2.0 - 1.0;
    float4x4 invViewProj = worldPush.invViewProj;
    float4 nearH = mul(invViewProj, float4(jndc.x, jndc.y, 1.0, 1.0));
    float4 farH = mul(invViewProj, float4(jndc.x, jndc.y, 0.0, 1.0));
    float3 nearP = nearH.xyz / nearH.w;
    float3 farP = farH.xyz / farH.w;
    float3 origin = nearP + worldPush.camOffset;
    float3 dir = normalize(farP - nearP);
    float rayConeSpread = primaryRayConeSpread(jndc, size, dir);
    uint frameIndex = worldPush.frameIndex;
    uint seed = (dispatchIndex.x * 1973u + dispatchIndex.y * 9277u + 26699u)
            ^ (frameIndex * 2654435761u);
    MediumStack cameraMedium = makeMediumStack((worldPush.flags & 1u) != 0u
            ? makeDielectricMedium(true, WATER_IOR, worldPush.waterParams.xyz, 1.0)
            : airMedium());
    uint pixelIndex = dispatchIndex.y * dimensions.x + dispatchIndex.x;
    uint baseRecordCount = dimensions.x * dimensions.y;
    uint splitRecord = baseRecordCount + pixelIndex;
    DevicePtr<PackedPathSegment> queue = DevicePtr<PackedPathSegment>(pc.pathQueueAddr);

    seed = pcg(seed);
    PathSegment current = makePathSegment(origin, dir, float3(1.0, 1.0, 1.0),
            cameraMedium, 0.0, rayConeSpread, seed, 0, true);
    uint nextRecord;
    float3 prefixRadiance;
    float waterGlintWeight;
    float cameraDistance;
    PathSegment terminal = tracePrimary(
            current, queue, splitRecord, pixelIndex, nextRecord, waterGlintWeight, cameraDistance, prefixRadiance);
#ifdef CAUSTICA_VOLUME_CLOUDS
    // The cloud pass runs before B1 can overwrite the path records. Only
    // unobstructed camera rays are eligible for screen-space reconstruction.
    bool sky = terminal.bounce == 0 && payload.hitT < 0.0;
    cloudCamera[pix] = float4(0, 0, 0, sky ? 1.0 : -128.0);
#endif
    PackedPathSegment packedTerminal = packPathSegment(terminal, nextRecord);
    packedTerminal.pathFlags |= PATH_AIR_VOLUME_CONSUMED;
    if (terminal.bounce == 0 && payload.hitT >= 0.0 && worldPush.primaryHitAddr != 0) {
        PackedPrimaryHit primaryHit = packPrimaryHit(payload);
#ifdef CAUSTICA_FG_MIRROR
        if (psrActualPrimaryReason((payload.flags & PAYLOAD_FIRST_PERSON) != 0u, mediumIsAir(cameraMedium.current),
                worldPush.maxBounces) == PSR_APPLIED) {
            primaryHit.surf1.z = fgMirrorPlaneKey(origin + dir * payload.hitT,
                    normalize(float3(payload.normal)), float3(payload.motionPrev));
        }
#endif
        DevicePtr<PackedPrimaryHit>(worldPush.primaryHitAddr)[pixelIndex] = primaryHit;
        packedTerminal.pathFlags |= PATH_PRIMARY_HIT;
    }
#ifdef CAUSTICA_FG_MIRROR
    else if (worldPush.primaryHitAddr != 0) {
        DevicePtr<PackedPrimaryHit>(worldPush.primaryHitAddr)[pixelIndex].surf1.z = 0u;
        DevicePtr<PackedPrimaryHit>(worldPush.primaryHitAddr)[pixelIndex].surf1.w = gv_fgGlassPlaneKey;
    }
    bool fgSplitDielectric = gv_fgDielectric && !gv_fgDielectricTir
            && nextRecord != PATH_NO_NEXT && worldPush.primaryHitAddr != 0
            && (worldPush.flags & FIRST_INTERFACE_GUIDES_FLAG) != 0u;
    if (fgSplitDielectric) {
        packedTerminal.pathFlags |= PATH_FG_DIELECTRIC;
    }
#endif
    queue[pixelIndex] = packedTerminal;

    writeGuides(pix, dir, jndc, size, rayConeSpread);
#ifdef CAUSTICA_FG_MIRROR
    if (fgSplitDielectric) {
        PackedPrimaryHit fgMeta = {};
        uint fgFlags = (gv_fgReflValid ? 1u : 0u)
                | (gv_fgDielectricWater ? 2u : 0u)
                | (gv_fgTransValid ? 4u : 0u)
                | (gv_fgTransExplicit ? 8u : 0u)
                | (gv_fgGlassReflDominant ? 16u : 0u)
                | (gv_fgBehindMirrorKey != 0u ? 32u : 0u)
                | (uint(clamp(gv_fgDielectricF, 0.0, 1.0) * 65535.0) << 16u);
        fgMeta.meta = uint4(asuint(gv_fgReflDepth), asuint(gv_fgReflMotion.x),
                asuint(gv_fgReflMotion.y), fgFlags);
        fgMeta.surf0 = uint4(asuint(gv_fgTransDepth), asuint(gv_fgTransMotion.x),
                asuint(gv_fgTransMotion.y), 0u);
        fgMeta.surf1 = uint4(0u, gv_fgBehindMirrorKey, 0u, gv_fgGlassPlaneKey);
        DevicePtr<PackedPrimaryHit>(worldPush.primaryHitAddr)[pixelIndex] = fgMeta;
    }
#endif
    // All primary hit attributes and guides have been committed. Shadow
    // payloads cannot affect the cached floor material or its continuation.
    if (cameraMedium.current.water && (worldPush.flags & 32u) != 0u && worldPush.waterAnchor.w > 0.0) {
        float3 base = cameraMedium.current.extinction;
        float3 ext = waterEffectiveExtinction(base, true, worldPush.waterTuning.y);
        float3 light = worldPush.lightDir.xyz;
        // Jimenez Interleaved Gradient Noise with per-frame 2D coordinate shift:
        // aperiodic blue-noise spatial spectrum (zero 4x4 periodic grid) that
        // decorrelates cleanly across frames for smooth, continuous shafts.
        float2 ignPos = float2(dispatchIndex) + 5.588238 * float(frameIndex & 63u);
        float stratum = frac(52.9829189 * frac(dot(ignPos, float2(0.06711056, 0.00583715))));
        float3 scatter = integrateWaterSingleScatter(origin, dir, cameraDistance, base, ext,
                exp(-ext * cameraDistance), worldPush.lightRadiance.xyz,
                light * rsqrt(max(dot(light, light), 1.0e-8)), worldPush.waterAnchor.w, stratum);
        float uReach = min(max(cameraDistance, 0.001), WATER_VOLUME_MAX_DISTANCE);
        float3 accum = scatter;
        if (worldPush.waterScatter.w > 0.5) {
            // Reproject the optical-depth scattering centroid in 3D world space
            // so camera rotation and swimming track the volume itself rather than
            // the water surface's TIR reflection or seabed motion vectors.
            float rRate = max(ext.y * max(clamp(worldPush.waterTuning.w, 0.0, 2.0), 0.35), 0.035);
            float rL = rRate * uReach;
            float tRep = rL > 1e-3 ? (1.0 / rRate - uReach / max(exp(rL) - 1.0, 1e-4)) : (0.5 * uReach);
            float3 volCamRel = origin + dir * tRep - worldPush.camOffset;
            float4 curClip = mul(worldPush.curViewProj, float4(volCamRel, 1.0));
            float4 prevClip = mul(worldPush.prevViewProj, float4(volCamRel + worldPush.camDelta, 1.0));
            if (curClip.w > 1e-5 && prevClip.w > 1e-5) {
                float2 motionPx = (prevClip.xy / prevClip.w - curClip.xy / curClip.w) * 0.5 * size;
                float2 prevPix = float2(pix) + motionPx;
                if (all(isfinite(prevPix))
                        && prevPix.x >= -0.5 && prevPix.y >= -0.5
                        && prevPix.x <= size.x - 0.5 && prevPix.y <= size.y - 0.5) {
                    int2 p0 = int2(floor(prevPix));
                    float2 f = prevPix - float2(p0);
                    int2 hi = int2(dimensions) - 1;
                    float3 histSum = float3(0.0);
                    float wSum = 0.0;
                    float depthScale = max(0.35, 0.22 * uReach);
                    [unroll] for (int oy = 0; oy <= 1; ++oy) {
                        [unroll] for (int ox = 0; ox <= 1; ++ox) {
                            int2 q = clamp(p0 + int2(ox, oy), int2(0), hi);
                            float4 tap = waterHighlightsHistory[q];
                            if (tap.a < 0.0 && all(isfinite(tap.rgb))) {
                                float bw = (ox == 0 ? 1.0 - f.x : f.x) * (oy == 0 ? 1.0 - f.y : f.y);
                                float d = (-tap.a - uReach) / depthScale;
                                float dw = exp(-0.5 * d * d);
                                if (dw > 0.05) {
                                    float w = bw * dw;
                                    histSum += tap.rgb * w;
                                    wSum += w;
                                }
                            }
                        }
                    }
                    if (wSum > 0.05) {
                        float3 prevScatter = histSum / wSum;
                        float speed = length(motionPx);
                        float alpha = lerp(0.0625, 0.24, saturate(speed * 0.10));
                        alpha = max(alpha, 1.0 - 0.9375 * saturate(wSum));
                        accum = lerp(prevScatter, scatter, alpha);
                    }
                }
            }
        }
        waterHighlights[pix] = float4(accum, -uReach);
    } else if ((((worldPush.flags & 17u) == 16u && worldPush.waterTuning.x > 0.0)
            || ((worldPush.flags & 1u) == 0u && hpWaterActive(worldPush.hpWaterConfigAddr)))
            && worldPush.skyTuning.y > 0.0) {
        // Fast subpixel glints stay out of the reflected scene's history.
        // Condition mirrors RtComposite.waterLight so exiting water with Dynamic Water OFF
        // always overwrites stale underwater volume scatter instead of ghosting for a frame.
        float3 glint = float3(0);
        if (waterGlintWeight > 0.000005)
            glint = surfaceGlitter(origin + dir * cameraDistance, waterGlintWeight);
        waterHighlights[pix] = float4(glint, waterGlintWeight >= 0.0 ? 1.0 : 0.0);
    }
    outImage[pix] = float4(prefixRadiance, 1.0);
    if (pc.debugView != 0u) {
        writeDebugView(pix);
    }
}
