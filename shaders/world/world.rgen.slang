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
import segment;
import water;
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

public float3 tracePath(PathSegment seg, uint2 pix, uint sampleIndex, bool airVolumeConsumed,
                        uint opticalRecord, bool usePrimaryHit = false, uint pixelIndex = 0u) {
    float3 L = float3(0.0, 0.0, 0.0);
    float3 ro = seg.ro;
    float3 rd = seg.rd;
    float3 throughput = seg.throughput;
    // Near sunset the last stretch through the lower atmosphere attenuates
    // sunlight reaching walls and foliage. The sky and suspended droplets
    // see light earlier along that path. Exclude the active moon direction.
    float west = smoothstep(0.0, 0.8, -worldPush.sunDir.x);
    float setting = (1.0 - smoothstep(0.0, 0.36, worldPush.sunDir.y))
            * smoothstep(-0.05, 0.0, worldPush.sunDir.y);
    float3 surfaceLight = worldPush.lightRadiance.xyz
            * (1.0 - 0.91 * west * setting * (1.0 - saturate(worldPush.weather.x)));
    // Pass A is fixed at one sample per pixel. Decorrelate each Pass B resample here so configured SPP
    // produces independent lighting/BSDF paths from the shared terminal continuation.
    uint seed = seg.seed ^ sampleIndex * 2246822519u;
    seed = pcg(seed);
    float rayConeWidth = seg.rayConeWidth;
    float rayConeSpread = max(seg.rayConeSpread, RAY_CONE_MIN_SPREAD);
    int maxBounces = int(worldPush.maxBounces);
    int rrStart = maxBounces <= 3 ? 1 : 2;
    // RIS emitter NEE: direct lighting from block emitters is active when lights are published and the
    // candidate count is non-zero. Off => emitters are gathered only on path hits (legacy behaviour).
    bool risOn = worldPush.risCandidates > 0u && worldPush.lightCount > 0u && pc.lightBufAddr != 0;
    // Independent light-proposal RNG. Screen-space coherent selection is intentionally deferred until
    // there is a real presampled RIS tile buffer; direct sharing made tile-shaped lighting noise visible.
    // Measured: making a 16x16 tile share this seed recovers at most 1.3ms, so a future pool should share
    // the POOL rather than the seed — the win is in removing dependent loads, not in coherence.
    uint proposalSeed = pix.x * 1973u + pix.y * 9277u + 26699u
            ^ worldPush.frameIndex * 2654435761u ^ sampleIndex * 2246822519u;
    proposalSeed = pcg(proposalSeed);
    // The medium the segment starts in. For the camera segment that is water when the eye is submerged
    // (so the first ray already carries the right relative index and absorption); for a segment split off
    // a dielectric it is whatever the parent was travelling through.
    MediumStack medium = seg.medium;
    // Sky-disc gate (see world.rmiss): the sun/moon disc is shown to the primary ray and to rays spawned
    // by a specular/dielectric bounce (mirror reflections + refractions of the sun/moon), but hidden from
    // diffuse-sampled continuation rays — those are already covered by the sun NEE, so the tiny disc
    // would be a double-counted firefly. Reset true on every specular/water bounce, false on a diffuse one.
    bool showCelestial = seg.showCelestial;
    // Pass B treats every hit it sees as one indirect-depth step, regardless of material or selected
    // continuation lobe. Deliberately start at zero instead of seg.bounce: the first hit of either
    // queued split branch is still the primary-terminal shading point. Hits 0 and 1 retain SSS; RIS
    // remains active with its full configured candidate count at every hit. Pass A's primary/interface
    // prefix is outside this SSS quality budget.
    int indirectDepth = 0;
    bool firstPerson = seg.firstPerson;
    // Only the first sample of the unsplit camera leaf may replace guide images.
    // All other SPP/optical leaves leave them untouched.
#ifdef CAUSTICA_PSR
    bool psrPrefix = (worldPush.flags & (1u << 15u)) != 0u && seg.bounce == 0;
    bool capturePsr = psrPrefix && sampleIndex == 0u;
    bool psrDebug = pc.debugView != 0u;
    PsrMirrorChain psrChain = emptyPsrChain();
    float2 psrSize = float2(DispatchRaysDimensions().xy);
    if (psrDebug && !capturePsr) return outImage[int2(pix)].xyz;
#endif
    bool twoPointFogPuffs = seg.bounce == 0 && worldPush.fogFeatures.z > 0.5;
    for (int bounce = seg.bounce; bounce <= maxBounces; bounce++) {
        // Clear module-global payload at bounce entry so previous-bounce fields never merge across loop OpPhis.
        payload = {};
        // Radiance SBT records run any-hit only for true alpha cutout. Translucent/water go straight to
        // closest-hit for dielectric handling. Geometry is double-sided; the chit flips the normal.
        // Primary (bounce 0) is the camera ray (CULL_PRIMARY): sees particles but not the first-person
        // player. Bounce rays are secondary (CULL_SECONDARY): exclude particles, include the player.
        uint secondaryMask = CULL_SECONDARY | (firstPerson ? CULL_FIRST_PERSON : 0u);
        // Far geometry serves camera hits, direct shadows and optics. Diffuse continuation
        // traces the local scene, avoiding repeated path segments against the coarse world.
        bool distantOptics = showCelestial || medium.current.water;
        bool nativeWaterExit = bounce > 0 && medium.current.water
                && traceNativeWaterExitOnly(secondaryMask, ro, 0.0, rd, 10000.0, rayConeWidth, rayConeSpread);
        bool nativeContinuation = !nativeWaterExit && bounce > 0 && indirectDepth == 0 && distantOptics
                && traceNativeContinuationOnly(secondaryMask, ro, 0.0, rd, 10000.0, rayConeWidth, rayConeSpread);
        if (bounce == 0 && usePrimaryHit) {
            payload = unpackPrimaryHit(ConstPtr<PackedPrimaryHit>(worldPush.primaryHitAddr)[pixelIndex]);
        } else if (!nativeWaterExit && !nativeContinuation) {
#ifdef CAUSTICA_ENABLE_EXT_SER
        // SER lifetime phase: keep paths that are not roulette-eligible, paths that may terminate via
        // roulette, and paths guaranteed to end at the bounce cap in separate coherence groups.
        uint pathPhaseHint = bounce >= maxBounces ? 2u : (bounce >= rrStart ? 1u : 0u);
        if (bounce == 0) {
            if (worldPush.primaryHitAddr != 0) {
                traceRadianceReordered(0u, ro, 0.0, rd, 10000.0,
                        showCelestial, rayConeWidth, rayConeSpread, pathPhaseHint, false, true);
            } else if (!traceCameraNativeOnly(ro, 0.0, rd, 10000.0, rayConeWidth, rayConeSpread)) {
                traceRadianceReordered(CULL_PRIMARY, ro, 0.0, rd, 10000.0,
                        showCelestial, rayConeWidth, rayConeSpread, pathPhaseHint);
            }
        } else {
            traceRadianceReordered(secondaryMask, ro, 0.0, rd, 10000.0,
                    showCelestial, rayConeWidth, rayConeSpread, pathPhaseHint, distantOptics);
        }
#else
        if (bounce == 0) {
            if (worldPush.primaryHitAddr != 0) {
                traceRadiance(0u, ro, 0.0, rd, 10000.0,
                        showCelestial, rayConeWidth, rayConeSpread, false, true);
            } else {
                traceCameraRadiance(ro, 0.0, rd, 10000.0, showCelestial, rayConeWidth, rayConeSpread);
            }
        } else {
            traceRadiance(secondaryMask, ro, 0.0, rd, 10000.0,
                    showCelestial, rayConeWidth, rayConeSpread, distantOptics);
        }
#endif
        }
        bool columnReflection = bounce > 0 && indirectDepth == 0 && showCelestial && mediumIsAir(medium.current)
                && traceNativeColumnReflection(ro, rd, RAY_TMIN, 10000.0);
        if (opticalRecord != PATH_NO_NEXT && bounce == seg.bounce) {
            lightingProbeOpticalHit(opticalRecord, ro, rd, medium.current.water, nativeWaterExit, nativeContinuation,
                    columnReflection);
        }
        if (bounce == 0) firstPerson = (payload.flags & PAYLOAD_FIRST_PERSON) != 0u;

        // Before shading can overwrite the payload, extend the deterministic prefix or
        // commit its actual terminal. Only sample zero writes; all samples share the
        // same bounded roulette deferral so survival does not randomly select guides.
#ifdef CAUSTICA_PSR
        bool psrContinue = false;
        if (psrPrefix) {
            uint reason = psrActualPrimaryReason(firstPerson || (payload.flags & PAYLOAD_FIRST_PERSON) != 0u, mediumIsAir(medium.current),
                    uint(maxBounces - bounce));
            psrContinue = reason == PSR_APPLIED && uint(bounce) < psrMirrorLimit();
            if (psrContinue) {
                PsrActualMirror mirror = captureActualMirror(ro + rd * payload.hitT, rd);
                if (capturePsr) appendPsrMirror(psrChain, mirror);
                if (psrDebug) {
                    // A pure delta metal has exactly one continuation; the same origin, direction
                    // and cone are used by the normal lighting branch below, without evaluating NEE.
                    rayConeWidth = max(rayConeWidth + rayConeSpread * max(payload.hitT, 0.0), RAY_CONE_MIN_WIDTH);
                    ro = ro + rd * payload.hitT + mirror.normal * SURF_BIAS;
                    rd = reflect(rd, mirror.normal);
                    showCelestial = true;
                    indirectDepth++;
                    continue;
                }
            } else {
                if (capturePsr && psrChain.count > 0u) {
                    if (psrGlassEnabled() && payload.hitT > 0.0
                            && payloadMaterial() == MATERIAL_DIELECTRIC && mediumIsAir(medium.current)
                            && !firstPerson) {
                        // Guide-only deterministic probe: actual stochastic dielectric shading below
                        // sees exactly the original payload, RNG and medium state.
                        Payload original = payload;
                        reason = resolvePsrGlass(int2(pix),psrSize,psrChain,ro,rd,
                                rayConeWidth,rayConeSpread,uint(maxBounces-bounce));
                        payload = original;
                    } else {
                        reason = writeActualPsrGuides(int2(pix), psrSize, psrChain, ro, rd);
#ifdef CAUSTICA_FG_MIRROR
                        if (usePrimaryHit && psrChain.count == 1u && (reason == PSR_APPLIED
                                || reason == PSR_APPLIED_THIN_SSS || reason == PSR_APPLIED_SKY)) {
                            writeFgMirrorMotion(int2(pix), int2(psrSize), fgReflectionMotion);
                        }
#endif
                    }
                }
                if (psrDebug) return actualPsrDebugColor(int2(pix), reason);
                psrPrefix = false;
            }
        }
#endif

        float segmentDistance = payload.hitT < 0.0 ? 10000.0 : payload.hitT;
        bool skipConsumedCameraSegment = airVolumeConsumed && bounce == 0;
        if (mediumIsAir(medium.current) && !skipConsumedCameraSegment) {
            AirVolumeResult air = integrateAirVolume(ro, rd, segmentDistance, false, seed,
                    twoPointFogPuffs && bounce > 0 && !firstPerson);
            float3 contribution=throughput*air.radiance;L+=contribution;lightingProbeAdd(6u,contribution);
            throughput *= air.transmittance;
        }
#ifdef CAUSTICA_VOLUME_CLOUDS
        // Pass A already integrated its terminal finite segment, including a
        // queued dielectric branch. Other finite rays may also cross a deck;
        // use the bounded fallback rather than leaving reflected terrain clear.
        if (!airVolumeConsumed && payload.hitT >= 0.0 && mediumIsAir(medium.current)) {
            VolumeCloudResult cloud = integrateCloudCoarse(worldPush, ro, rd, segmentDistance);
            float3 contribution=throughput*cloud.radiance;L+=contribution;lightingProbeAdd(6u,contribution);
            throughput *= cloud.transmittance;
        }
#endif
        airVolumeConsumed = false;
        if (any(medium.current.extinction > 0.0)) {
            float3 effectiveExtinction = waterEffectiveExtinction(
                    medium.current.extinction, medium.current.water, worldPush.waterTuning.y);
            float3 segmentTransmittance = exp(-effectiveExtinction * segmentDistance);
            if (bounce > 0 && medium.current.water && worldWaterFogEnabled() && worldWaterFogStrength() > 0.0) {
                float3 contribution = throughput * waterSecondaryScatter(segmentTransmittance,
                        worldPush.lightRadiance.xyz, worldWaterFogStrength());
                L += contribution;
                lightingProbeAdd(7u, contribution);
            }
            throughput *= segmentTransmittance;
        }

        if (payload.hitT < 0.0) {
            // world.rmiss writes sky radiance (gradient + sun/moon disc + stars) into payload.albedo. The
            // packed show-celestial flag decides whether this path segment may see the bright disc.
            float3 sky = payload.albedo;
            float3 contribution=throughput*sky;L+=contribution;lightingProbeAdd(5u,contribution);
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
        int hitDepth = indirectDepth++;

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
            twoPointFogPuffs = false;
            // A dielectric has no local shading term. At the path cap its continuation cannot be traced,
            // so avoid computing an unused Fresnel choice, medium update, and roulette step.
            if (bounce >= maxBounces) {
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
            if (isWater) {
                n = applyWaterWaves(geometricNormal, waterDomain,
                        worldPush.waterParams.w, waterFootprint, worldWaterWaveStrength(),
                        worldPush.weather.x, payloadRainExposure(payload.flags));
                n = waterReflectionNormal(rd, geometricNormal, n);
            }

            // The medium this face opens into, and the one it returns to on the way out — which is what
            // the stack remembers.
            Medium entered = makeDielectricMedium(isWater, max(payloadIor(), 1.0), tint, transmission);
            float etaI = medium.current.ior;
            float etaT = entering ? entered.ior : medium.outer.ior;

            float3 refractionNormal = isWater ? waterRefractionNormal(
                    geometricNormal, waterDomain, worldPush.waterParams.w,
                    waterFootprint, worldWaterWaveStrength()) : n;
            float3 transmittedDir = refract(rd, refractionNormal, etaI / etaT);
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

            bool chooseReflection = rndf(seed) < F;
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
                    mediumPush(medium, entered);
                } else {
                    mediumPop(medium);
                }
            }
            showCelestial = true; // specular interface: the continuation ray may see the sun/moon disc
            if (bounce >= rrStart) {
                float q = clamp(max(throughput.r, max(throughput.g, throughput.b)), 0.02, 1.0);
                if (rndf(seed) > q) {
                    break;
                }
                throughput /= q;
            }
            continue;
        }

        // Particles (material == 2): camera-facing receiver billboard. The instance mask keeps particles
        // off secondary rays, so this only fires at bounce 0; they receive direct light and one diffuse
        // path continuation into the scene, but never appear in shadows/reflections/GI or emit radiance.
        if (material == MATERIAL_PARTICLE) {
            float3 albedo = payload.albedo;
            payload = {};

            float3 lightDir = worldPush.lightDir.xyz;
            float lightHalfAngle = worldPush.lightDir.w;
            if (lightHalfAngle > 0.0) {
                lightDir = sampleSquare(lightDir, lightHalfAngle, seed);
            }
            // Billboards are effectively two-sided receivers. Bias from the side facing the light; shadow
            // rays exclude particles anyway, but this keeps the origin sane when the light is behind the
            // camera side.
            float signedNdl = dot(n, lightDir);
            float ndl = abs(signedNdl);
            if (ndl > 0.0) {
                float3 shadowOrigin = hitPos + (signedNdl >= 0.0 ? n : -n) * SURF_BIAS;
                float3 vis = visibility(shadowOrigin, lightDir, 10000.0).transmittance;
                vis *= cloudSunTransmittance(worldPush, shadowOrigin, lightDir);
                if (max(vis.r, max(vis.g, vis.b)) > 0.0) {
                    float3 contribution=throughput*albedo*INV_PI*surfaceLight*ndl*vis;
                    L+=contribution;lightingProbeAdd(2u,contribution);
                }
            }

            // RIS direct lighting from block emitters (lava, glowstone, torches, ...) — same reservoir
            // sampler as terrain/entities, but two-sided: a billboard has no back face, so light
            // striking either side of the quad should still land (matches the sun/moon NEE above).
            if (risOn) {
                float3 v = -rd;
                Reservoir r = risInitial(hitPos, n, v, rd, albedo, float3(0.0, 0.0, 0.0), 1.0,
                                         true, 0.0, seed, proposalSeed);
                float3 contribution=throughput*shadeReservoir(r,hitPos,n);
                L+=contribution;lightingProbeAdd(3u,contribution);lightingProbeSource(1u,contribution,r.pos,0u,hitPos,uint(bounce));
            }

            if (bounce >= maxBounces) {
                break;
            }
            throughput *= albedo;
            ro = hitPos + n * SURF_BIAS;
            rd = cosineDir(n, seed);
            rayConeSpread = max(rayConeSpread, RAY_CONE_DIFFUSE_SPREAD);
            showCelestial = false; // diffuse receiver: direct sun/moon was handled by NEE above
            continue;
        }

        float3 albedo = payload.albedo;
        float sss = payloadSss(); // LabPBR SSS strength (0 when absent)

        // Material split. Metals tint F0 by albedo and have no diffuse lobe; dielectrics use a fixed
        // 0.04 F0, sourced from the chit (LabPBR custom/metal F0, or the dielectric default it applies).
        float rough = clamp(payloadRoughness(), 0.0, 1.0);
        float metal = clamp(payloadMetalness(), 0.0, 1.0);
        // Unresolvably tight lobes become exact delta mirrors; everything else keeps its authored value.
        // Snapping to 0 also propagates into the guide buffers, which is what tells RR to hold the
        // reflection sharp instead of accumulating it as a glossy lobe.
        bool exactSpecular = isDeltaAlpha(rough);
        rough = exactSpecular ? 0.0 : rough;
        float3 diffAlb = albedo * (1.0 - metal);
        float3 F0 = payload.f0;
        uint nativeLight = payloadNativeLight();
        bool useNativeLightmap = nativeDiffuseCanUseLightmap(nativeLight,
                material == MATERIAL_OPAQUE, metal, exactSpecular);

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
        // One gate drives both the RIS call below and the direct-hit emission suppression here. They must
        // agree: gateEmitter exists only because RIS already accounted for this emitter, so a bounce where
        // RIS is skipped must also gather emission directly or that light is lost outright.
        bool gateEmitter = risOn && !useNativeLightmap && payloadEmitterInList();
        if (surfaceMayGatherEmission(payload.flags,uint(bounce),emission,gateEmitter,showCelestial)) {
            float3 contribution=throughput*albedo*emission;L+=contribution;
            lightingProbeAdd(4u,contribution);lightingProbeSource(2u,contribution,hitPos,payload.flags,ro,uint(bounce));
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
        float ndl = max(0.0, dot(n, lightDir));
        if (ndl > 0.0) {
            bool recordPrimarySun = bounce == 0 && lightingProbeWantsPrimarySun();
            VisibilityResult shadow = visibility(hitPos + n * SURF_BIAS, lightDir, 10000.0, medium.current.water, recordPrimarySun);
            float3 shadowOrigin = hitPos + n * SURF_BIAS;
#ifndef CAUSTICA_NEAR_ONLY
            if (bounce == 0 && nativeSurfaceHit && worldPush.lodShadowAddr != 0
                    && any(shadow.transmittance > 0.0)) {
                LodShadowReader reader;
                float hit = traceLodShadowColumns(reader, worldPush.lodShadowOrigin.xyz, shadowOrigin, lightDir, 10000.0);
                if (hit >= 0.0) {
                    shadow.transmittance = float3(0.0);
                    if (recordPrimarySun) {
                        shadow.blockerId = SHADOW_PROBE_COLUMN_BLOCKER;
                        shadow.blockerDistance = hit;
                    }
                }
            }
#endif
            float3 vis = shadow.transmittance * parallaxShadow;
            float cloudTransmittance = cloudSunTransmittance(worldPush, shadowOrigin, lightDir);
            vis *= cloudTransmittance;
            if (medium.current.water && worldWaterFogEnabled())
                vis *= waterSunTransmission(medium.current.extinction, shadow.waterHitT, worldWaterFogStrength());
            if (recordPrimarySun) lightingProbeRecordPrimarySun(shadow, cloudTransmittance);
            // Underwater receiver whose shadow ray crossed a water surface: scale the direct light by
            // the wave-refraction caustic at the exit point. Focusing scales the incident irradiance,
            // so it applies to the whole NEE term (diffuse + specular).
            if (medium.current.water && worldWaterWavesEnabled() && shadow.waterHitT > 0.0) {
                float causticDepth = shadow.waterHitT * max(lightDir.y, 0.0);
                vis *= waterCaustic(shadowOrigin, normalize(worldPush.lightDir.xyz), causticDepth, worldWaterWaveStrength());
            }
            float3 v = -rd;
            if (max(vis.r, max(vis.g, vis.b)) > 0.0) {
                float3 brdfCos = directSurfaceBrdfCosine(n, v, lightDir, diffAlb, F0, rough, !exactSpecular);
                float3 solarContribution = throughput * brdfCos * surfaceLight * vis;
                L += solarContribution;
                lightingProbeAdd(2u,solarContribution);
            }
        }

        if (useNativeLightmap) {
            float3 fill = nativeDiffuseFill(nativeLight, n.y, worldPush.sunDir.w,
                    worldPush.weather.x, worldPush.weather.y);
            float3 contribution = throughput * diffAlb * fill;
            L += contribution;
            lightingProbeAdd(5u, contribution);
            break;
        }

        // RIS direct lighting from block emitters (single-frame only, no temporal reservoir reuse).
        // Front lobe + SSS backlighting are resampled together and share ONE shadow ray — a light can
        // only be in front of n or behind it, never both, so combining them into one target function is
        // exact, not an approximation. The SSS term is gated off past MAX_SSS_INDIRECT_DEPTH by passing
        // sss=0 there (falls back to plain front-only RIS).
        if (risOn) {
            float activeSss = hitDepth <= MAX_SSS_INDIRECT_DEPTH ? sss : 0.0;
            uint risBudget = risCandidateBudget(worldPush.risCandidates, hitDepth);
            Reservoir r = risInitialWithBudget(hitPos, n, -rd, rd, diffAlb, F0, rough, false, activeSss,
                                               risBudget, seed, proposalSeed);
            float3 contribution=throughput*shadeReservoir(r,hitPos,n);
            L+=contribution;lightingProbeAdd(3u,contribution);lightingProbeSource(1u,contribution,r.pos,0u,hitPos,uint(bounce));
        }

        // Thin-surface SSS transmission. Light entering from the back face scatters through toward the
        // viewer via a forward-biased HG phase (leaves/grass backlit by the sun glow when you look
        // through them toward the light source). Shadow ray fires from the back face to avoid
        // self-occlusion. cosT = dot(lightDir, rd): rd tracks the ray toward the sun when the sun is
        // behind the slab, giving cosT ≈ 1 → forward-scatter peak.
        if (sss > 0.0 && hitDepth <= MAX_SSS_INDIRECT_DEPTH) {
            float backNdl = max(0.0, dot(-n, lightDir));
            if (backNdl > 0.0) {
                VisibilityResult shadowBack = visibility(hitPos - n * SURF_BIAS, lightDir, 10000.0,medium.current.water);
                float3 visB = shadowBack.transmittance;
                visB *= cloudSunTransmittance(worldPush, hitPos - n * SURF_BIAS, lightDir);
                if (medium.current.water && worldWaterFogEnabled())
                    visB *= waterSunTransmission(medium.current.extinction, shadowBack.waterHitT, worldWaterFogStrength());
                // Same caustic as the front-face NEE — underwater kelp/seagrass transmission should
                // flicker with the same light bands as the floor around it.
                if (medium.current.water && worldWaterWavesEnabled() && shadowBack.waterHitT > 0.0) {
                    float causticDepthBack = shadowBack.waterHitT * max(lightDir.y, 0.0);
                    visB *= waterCaustic(
                            hitPos, normalize(worldPush.lightDir.xyz), causticDepthBack, worldWaterWaveStrength());
                }
                if (max(visB.r, max(visB.g, visB.b)) > 0.0) {
                    float cosT = dot(lightDir, rd);
                    float3 contribution=throughput*diffAlb*sss*SSS_STRENGTH*hg(cosT,SSS_G)*backNdl*surfaceLight*visB;
                    L+=contribution;lightingProbeAdd(2u,contribution);
                }
            }
        }

        // Preserve all local lighting at the terminal hit, but do not sample a continuation that the
        // bounce loop cannot trace.
        if (bounce >= maxBounces) {
            break;
        }

        // Indirect continuation: importance-sample the diffuse OR the GGX specular lobe, chosen by their
        // relative reflectance.
        float ps = exactSpecular && luminance(diffAlb) <= 1.0e-6
                       ? 1.0
                       : clamp(luminance(F0) / (luminance(F0) + luminance(diffAlb) + 1.0e-4), 0.1, 0.9);
        if (rndf(seed) < ps) {
            twoPointFogPuffs = false;
            float3 l;
            if (exactSpecular) {
                // Authored zero is a delta distribution, not a narrow finite GGX lobe. This avoids the
                // degenerate VNDF at alpha=0 and preserves a genuinely sharp reflection without a floor.
                l = reflect(rd, n);
                throughput *= fresnelSchlick(clamp(dot(n, -rd), 0.0, 1.0), F0) / ps;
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
                if (ndl2 <= 0.0) {
                    break; // microfacet reflects below the surface: terminate this path
                }
                // VNDF + separable Smith ⇒ weight = F · G2/G1(v) = F · G1(l); divide by the lobe pdf ps.
                float3 F = fresnelSchlick(max(0.0, dot(-rd, h)), F0);
                throughput *= F * ggxG1(ndl2, rough) / ps;
                rayConeSpread = max(rayConeSpread, rough * RAY_CONE_GLOSSY_SPREAD_SCALE);
            }
            ro = hitPos + n * SURF_BIAS;
            rd = l;
            showCelestial = true; // specular lobe: this ray is a (glossy) mirror — show the disc
        } else {
#ifdef CAUSTICA_PSR
            psrContinue = false;
#endif
            throughput *= diffAlb / (1.0 - ps);
            ro = hitPos + n * SURF_BIAS;
            rd = cosineDir(n, seed);
            rayConeSpread = max(rayConeSpread, RAY_CONE_DIFFUSE_SPREAD);
            showCelestial = false; // diffuse lobe: disc covered by NEE, hide it (anti-firefly)
        }

        // Defer roulette only over the bounded deterministic mirror prefix.
        // This keeps the estimator unbiased (survival probability 1), while avoiding
        // a random missing terminal guide. Max bounces is unchanged.
#ifdef CAUSTICA_PSR
        psrPrefix = psrPrefix && psrContinue;
        if (bounce >= rrStart && !psrContinue) {
#else
        if (bounce >= rrStart) {
#endif
            float q = clamp(max(throughput.r, max(throughput.g, throughput.b)), 0.02, 1.0);
            if (rndf(seed) > q) {
                break;
            }
            throughput /= q;
        }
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
    uint2 dispatchIndex = DispatchRaysIndex().xy;
    uint2 dimensions = DispatchRaysDimensions().xy;
    int2 pix = int2(dispatchIndex);
    uint spp = debugMode ? 1u : max(worldPush.spp, 1u);
    uint pixelIndex = dispatchIndex.y * dimensions.x + dispatchIndex.x;
    ConstPtr<PackedPathSegment> queue = ConstPtr<PackedPathSegment>(pc.pathQueueAddr);
    float3 frameRadiance = float3(0.0, 0.0, 0.0);
    uint recordIndex = pixelIndex;
    bool opticalProbe = false;
    bool opticalWritten = false;
    uint leafLimit = debugMode ? 1u : MAX_PATH_SEGMENTS;
    for (uint leaf = 0u; leaf < leafLimit; ++leaf) {
        PackedPathSegment packed = queue[recordIndex];
        if (debugMode && (packed.pathFlags & 15u) != 0u) return;
        uint nextRecord = packed.nextRecord;
        if (leaf == 0u && !debugMode) {
            lightingProbeBegin(nextRecord == PATH_NO_NEXT);
            opticalProbe = lightingProbeOwnsSplit(nextRecord, pixelIndex,
                    DispatchRaysDimensions().x * DispatchRaysDimensions().y);
        }
        PathSegment segment = unpackPathSegment(packed);
        bool airVolumeConsumed = debugMode || (packed.pathFlags & PATH_AIR_VOLUME_CONSUMED) != 0u;
        bool usePrimaryHit = segment.bounce == 0 && (packed.pathFlags & PATH_PRIMARY_HIT) != 0u
                && worldPush.primaryHitAddr != 0;
        bool captureLeaf = !debugMode && opticalProbe && segment.bounce <= int(worldPush.maxBounces)
                && (leaf == 0u || nextRecord == PATH_NO_NEXT);
        for (uint s = 0u; s < spp; ++s) {
            uint sampleRecord = captureLeaf && s == 0u ? recordIndex : PATH_NO_NEXT;
            float3 radiance = tracePath(segment, uint2(pix), s + leaf * spp, airVolumeConsumed,
                    sampleRecord, usePrimaryHit, pixelIndex);
            frameRadiance += radiance;
            if (sampleRecord != PATH_NO_NEXT) {
                lightingProbeOpticalRadiance(sampleRecord, radiance);
                opticalWritten = leaf == 1u;
            }
        }
        if (debugMode || nextRecord == PATH_NO_NEXT) {
            break;
        }
        recordIndex = nextRecord;
    }
    if (debugMode) {
        outImage[pix] = float4(frameRadiance, 1.0);
        return;
    }
    outImage[pix] = float4(outImage[pix].xyz + frameRadiance / float(spp), 1.0);
    lightingProbeFinish(opticalWritten);
}
