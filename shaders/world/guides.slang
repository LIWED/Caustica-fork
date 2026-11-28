// DLSS-RR guide state and everything that resolves it: the gv_* captures, the foreground specular
// surface and its reflection motion vector, and the image writes.
// PRIMARY PASS ONLY. Depends on trace, water and segment.

// Primary-visibility guide attributes. Pass A traces exactly one sample per pixel; a split reflection
// leaf supplies the spec endpoint and its transmission leaf may replace the ordinary tuple.

import world_common;
import world_core;
import math;
import medium;
import water;
import trace;
import water_volume;
import rr_guide_math;
import psr_actual;

public static float3 gv_normal = float3(0.0, 0.0, 0.0);
public static float3 gv_albedo = float3(0.0, 0.0, 0.0);
public static float gv_rough = 0.0;
public static float3 gv_hitCamRel = float3(0.0, 0.0, 0.0);       // primary-surface hit position relative to the current camera
public static float3 gv_previousHitCamRel = float3(0.0, 0.0, 0.0); // previous optical endpoint, before endpoint object motion
public static bool gv_motionUseRefracted = false; // true when the MV tracks the refracted hit (its own reprojection delta)
public static bool gv_directGlassApplied = false;
public static bool gv_directGlassSky = false;
public static bool gv_transmittedMirrorApplied = false;
public static bool gv_transmittedMirrorAttempted = false;
public static float3 gv_transmittedSpecAlbedo = float3(0);
// World-space displacement of the motion-guide surface since the previous frame (0 for static
// terrain/sky, an entity's per-vertex/object motion for a dynamic hit).
public static float3 gv_motionObjDisp = float3(0.0, 0.0, 0.0);
// Transmission replaces the ordinary guide tuple with the visible destination, so RR's specular inputs
// (specular albedo + reflection MV) need the foreground glass/water interface kept separately. This is
// the surface the reflection physically lives on; for an opaque primary hit it is that hit itself.
public struct SpecSurface {
    public float3 camRel;         // interface position relative to the current camera
    public float3 normal;         // FP32: reflection reprojection amplifies normal quantization at distance
    public float3 previousNormal; // the same normal one frame ago; equal to `normal` unless the surface animates
    public float3 biasNormal;     // geometric normal, used only to offset a ray origin off the surface
    public float3 motionPrev;     // current-minus-previous displacement of the reflecting surface
    public float roughness;
    public float3 albedo;         // specular albedo fed to DLSS-RR for demodulation (0 = pure diffuse)
};
public static SpecSurface gv_spec = {};
public static bool gv_psrEligible = false;
public static uint gv_psrReason = PSR_OFF;
public static float3 gv_psrProbeOrigin = float3(0.0);
public static float gv_psrProbeWidth = 0.0;
public static float gv_psrProbeSpread = 0.0;
public static bool gv_primaryOpaqueLod = false;
public static bool gv_primaryWaterLod = false;
public static bool gv_primaryNativeSurface = false;

// Capture before any lighting/reflection probe overwrites the shared payload.
public void capturePrimaryLodSource(uint flags) {
    gv_primaryNativeSurface=(flags&PAYLOAD_NATIVE_SURFACE)!=0u;
    gv_primaryWaterLod = (flags & PAYLOAD_LOD) != 0u
            && (flags & PAYLOAD_MATERIAL_MASK) == MATERIAL_WATER
            && (flags & PAYLOAD_FIRST_PERSON) == 0u;
    gv_primaryOpaqueLod = (flags & PAYLOAD_LOD) != 0u
            && (flags & PAYLOAD_MATERIAL_MASK) == MATERIAL_OPAQUE
            && (flags & PAYLOAD_FIRST_PERSON) == 0u;
}

// Static surfaces reuse one normal for all three roles. Water overrides them (wave-displaced shading
// normal now and last frame, flat geometric normal for the bias) via the six-argument form.
public SpecSurface makeSpecSurface(float3 camRel, float3 normal, float3 previousNormal,
                            float3 biasNormal, float3 motionPrev, float roughness, float3 albedo) {
    SpecSurface s;
    s.camRel = camRel;
    s.normal = normal;
    s.previousNormal = previousNormal;
    s.biasNormal = biasNormal;
    s.motionPrev = motionPrev;
    s.roughness = roughness;
    s.albedo = albedo;
    return s;
}

public SpecSurface makeSpecSurface(float3 camRel, float3 normal, float roughness, float3 albedo) {
    return makeSpecSurface(camRel, normal, normal, normal,
            float3(0.0, 0.0, 0.0), roughness, albedo);
}

public SpecSurface makeSpecSurface(float3 camRel, float3 normal, float3 motionPrev,
                            float roughness, float3 albedo) {
    return makeSpecSurface(camRel, normal, normal, normal, motionPrev, roughness, albedo);
}
// Reflection guides remain owned by the physical foreground interface even when transmission later
// replaces the ordinary guide tuple. The same non-SER probe resolves both motion and, for exact
// mirrors, the reflected terminal's diffuse content. Destinations without a stable diffuse albedo keep
// the foreground material reflectance: sky, emissive surfaces, metals, and another dielectric/mirror
// would otherwise give RR a zero or recursively defined demodulation signal.
public float2 resolveSpecularGuides(SpecSurface surface, float3 primaryDir,
                             float2 size, float primaryConeSpread,
                             out float3 specAlbedo) {
    specAlbedo = surface.albedo;
    if (length(surface.normal) < 0.5
            || max(surface.albedo.r, max(surface.albedo.g, surface.albedo.b)) <= 0.001
            || surface.roughness > SPEC_MOTION_ALPHA_MAX) {
        if (gv_psrEligible) gv_psrReason = PSR_INVALID_GEOMETRY;
        return float2(0.0, 0.0);
    }

    float3 surfacePos = surface.camRel + worldPush.camOffset;
    float3 n = normalize(surface.normal);
    float3 specDir = reflect(primaryDir, n);

    // Pass A stops radiance traversal at the first split, so reflection motion keeps one dedicated,
    // deterministic guide probe.
    float3 probeOrigin = offsetSurfaceOrigin(surfacePos, surface.biasNormal, specDir, SURF_BIAS);
    if (gv_psrEligible) {
        // Match Pass B's delta continuation (same shading-normal bias, tmin and
        // accumulated cone). DH/native optics are excluded by the host PSR gate.
        probeOrigin = gv_psrProbeOrigin;
        traceGuide(CULL_SECONDARY, probeOrigin, 0.0, specDir, 10000.0,
                gv_psrProbeWidth, gv_psrProbeSpread);
    } else {
        traceCameraContinuationGuide(CULL_SECONDARY,
            probeOrigin,
            RAY_TMIN, specDir, 10000.0,
            max(length(surface.camRel) * primaryConeSpread, RAY_CONE_MIN_WIDTH),
            max(primaryConeSpread, RAY_CONE_MIN_SPREAD));
    }
    float3 previousN = length(surface.previousNormal) >= 0.5
            ? normalize(surface.previousNormal) : n;
    if (payload.hitT > 0.0) {
        // hitT is measured from probeOrigin, not from the unshifted reflecting surface.
        float3 reflectedHit = (probeOrigin - worldPush.camOffset) + specDir * payload.hitT;
        uint reflectedMaterial = payloadMaterial();
        // Closest-hit writes motionPrev for every material. Terrain/water are zero; dynamic opaque and
        // dielectric entities carry their per-vertex/object displacement.
        float3 reflectedMotionPrev = payload.motionPrev;
        // Keep the physical fallback tuple. Only Pass B can commit a replacement.
        if (surface.roughness <= MIRROR_ALPHA_MAX
                && (reflectedMaterial == MATERIAL_OPAQUE
                    || reflectedMaterial == MATERIAL_PARTICLE)
                && payloadEmission() <= 0.0) {
            float3 reflectedDiffuse = reflectedMaterial == MATERIAL_PARTICLE
                    ? float3(payload.albedo)
                    : float3(payload.albedo) * (1.0 - clamp(payloadMetalness(), 0.0, 1.0));
            if (max(reflectedDiffuse.r, max(reflectedDiffuse.g, reflectedDiffuse.b)) > 0.001) {
                specAlbedo = surface.albedo * reflectedDiffuse;
            }
        }
        // Compare the same feature in both frames, not the primary sample's NDC.
        return reflectionHitMotion(worldPush.curViewProj, worldPush.prevViewProj,
                surface.camRel, n, previousN, surface.motionPrev, reflectedHit,
                reflectedMotionPrev, worldPush.camDelta, size);
    }
    // Sky is a direction at infinity, not a point one million blocks away.
    if (gv_psrEligible) gv_psrReason = PSR_ENDPOINT_SKY;
    // w=0 removes camera/reflector translation, but preserves camera and wave rotation.
    return reflectionSkyMotion(worldPush.curViewProj, worldPush.prevViewProj,
            specDir, n, previousN, size);
}

public void setTransmissionGuide(float3 hitCamRel, float3 previousHitCamRel,
                          float3 motionPrev, float3 normal,
                          float roughness, float3 diffuseAlbedo) {
    gv_hitCamRel = hitCamRel;
    gv_previousHitCamRel = previousHitCamRel;
    gv_motionObjDisp = motionPrev;
    gv_motionUseRefracted = true;
    gv_normal = normal;
    gv_rough = roughness;
    gv_albedo = diffuseAlbedo;
}

// Solve x_clip=y_clip=w_clip=0 for the perspective eye. Unlike assuming the
// eye is (0,0,0), this also accounts for a view-bobbing translation in VP.
public bool glassProjectionEye(float4x4 vp, out float3 eye) {
    float4 a=vp[0], b=vp[1], c=vp[3];
    float3 bc=cross(b.xyz,c.xyz), ca=cross(c.xyz,a.xyz), ab=cross(a.xyz,b.xyz);
    float det=dot(a.xyz,bc);
    eye=float3(0);
    if (!isfinite(det) || abs(det)<1e-8) return false;
    eye=(-a.w*bc-b.w*ca-c.w*ab)/det;
    return all(isfinite(eye));
}

public bool directGlassGeometry(float4x4 curVP, float4x4 prevVP, float3 camDelta,
        float3 entry, float3 endpoint, float3 endpointMotion, float3 axis,
        float thickness, float ior, float3 normal, float2 size,
        out PsrVirtualGeometry geometry) {
    geometry.position=endpoint;
    geometry.previousPosition=endpoint-endpointMotion;
    geometry.normal=normal;
    float3 curEye,prevEye;
    if (!glassProjectionEye(curVP,curEye) || !glassProjectionEye(prevVP,prevEye)) return false;
    float shift,prevShift;
    if (!psrGlassSlabShift(curEye,entry,endpoint,axis,thickness,ior,shift)
            || !psrGlassSlabShift(prevEye-camDelta,entry,geometry.previousPosition,
                                axis,thickness,ior,prevShift)) return false;
    geometry.position-=axis*shift;
    geometry.previousPosition-=axis*prevShift;
    return psrProjectionValid(curVP,prevVP,geometry,camDelta,size);
}

public bool directGlassExitValid(bool dielectric, bool entering, float3 normal,
        float3 motion, float3 entryNormal, float entryIor, float exitIor,
        float thickness) {
    return dielectric && !entering && all(isfinite(normal))
            && dot(normal,normal)>0.25 && dot(normalize(normal),entryNormal)>0.9999
            && all(isfinite(motion)) && all(abs(motion)<=0.0001)
            && isfinite(exitIor) && abs(exitIor-entryIor)<=0.002
            && isfinite(thickness) && thickness>0.0001 && thickness<=4.0;
}

public struct TransmittedMirrorGuide {
    public PsrVirtualGeometry geometry;
    public float roughness;
    public float3 diffuse;
    public float3 specular;
    public bool sky;
};

// The slab precedes the mirror chain, so first unfold the mirrors, then
// solve the slab apparent position in that virtual air space. This is a
// deterministic GUIDE walk, not the stochastic radiance continuation.
// Caller restores the original payload and retains the old tuple on failure.
public uint resolveTransmittedMirrorGuide(float3 entry, float3 axis, float thickness, float ior,
        float3 filter, float3 ro, float3 direction, float coneWidth, float coneSpread,
        uint remaining, float2 size, out TransmittedMirrorGuide result) {
    result = {};
    PsrMirrorChain chain=emptyPsrChain();
    chain.weight=filter;
    [loop] for(uint i=0u;i<=PSR_MAX_MIRRORS;i++) {
        if (!all(isfinite(chain.weight)) || any(chain.weight<0.0)) return PSR_INVALID_GEOMETRY;
        if (payload.hitT>=0.0 && (payload.flags&PAYLOAD_FIRST_PERSON)!=0u) return PSR_GLASS_ENTRY;
        if (payload.hitT>0.0 && psrActualPrimaryReason(false,true,1u)==PSR_APPLIED) {
            if (remaining==0u || chain.count>=psrMirrorLimit()) return PSR_GLASS_BUDGET;
            float3 hit=ro+direction*payload.hitT;
            PsrActualMirror mirror=captureActualMirror(hit,direction);
            appendPsrMirror(chain,mirror);
            if (chain.count>psrMirrorLimit()) return PSR_INVALID_GEOMETRY;
            direction=reflect(direction,mirror.normal);
            ro=hit+mirror.normal*SURF_BIAS;
            traceGuide(CULL_SECONDARY,ro,0.0,direction,10000.0,coneWidth,coneSpread);
            coneWidth=max(coneWidth+coneSpread*max(payload.hitT,0.0),RAY_CONE_MIN_WIDTH);
            remaining--;
            continue;
        }
        if (chain.count==0u) return PSR_PRIMARY_UNSUPPORTED;
        if (payload.hitT<0.0) {
            float3 sky=mul(chain.linear,normalize(direction));
            float4 cur=mul(worldPush.curViewProj,float4(sky,0.0));
            float4 prev=mul(worldPush.prevViewProj,float4(sky,0.0));
            if (!all(isfinite(cur)) || !all(isfinite(prev)) || cur.w<=0.0 || prev.w<=0.0)
                return PSR_GLASS_PROJECTION;
            float2 mv=(prev.xy/prev.w-cur.xy/cur.w)*0.5*size;
            if (!all(isfinite(mv)) || any(abs(mv)>65504.0)) return PSR_GLASS_PROJECTION;
            result.geometry.position=sky; result.geometry.previousPosition=sky;
            result.geometry.normal=float3(0); result.roughness=1.0;
            result.diffuse=chain.weight*SKY_DIFF_ALBEDO;
            result.specular=chain.weight*SKY_SPEC_ALBEDO;
            result.sky=true;
            return PSR_APPLIED_SKY;
        }
        uint reason=psrActualEndpointReason(payloadMaterial()==MATERIAL_OPAQUE,
                isDeltaAlpha(payloadRoughness()),payloadEmission(),payloadSss(),float3(payload.normal));
        if (!actualPsrApplied(reason)) return reason;
        float3 hit=ro-worldPush.camOffset+direction*payload.hitT;
        PsrVirtualGeometry unfolded=unfoldPsrChain(chain,hit,float3(payload.motionPrev),float3(payload.normal));
        if (!all(isfinite(unfolded.normal)) || !directGlassGeometry(
                worldPush.curViewProj,worldPush.prevViewProj,worldPush.camDelta,entry,
                unfolded.position,unfolded.position-unfolded.previousPosition,
                axis,thickness,ior,unfolded.normal,size,result.geometry)) return PSR_GLASS_PROJECTION;
        result.roughness=clamp(payloadRoughness(),0.0,1.0);
        result.diffuse=chain.weight*float3(payload.albedo)*(1.0-clamp(payloadMetalness(),0.0,1.0));
        result.specular=chain.weight*rrSpecularAlbedo(payload.f0,result.roughness,
                dot(normalize(float3(payload.normal)),-direction));
        if (!all(isfinite(result.diffuse)) || !all(isfinite(result.specular))) return PSR_INVALID_GEOMETRY;
        return reason;
    }
    return PSR_GLASS_BUDGET;
}

// Resolve the guide behind the first interface. If a distant-water transmission misses, share
// the validated straight-through direction with the queued radiance continuation.
public void resolveTransmissionGuide(float3 surfacePos, inout float3 transmittedDir,
                              float3 previousTransmittedDir,
                              float3 surfaceBiasNormal, MediumStack medium, float rayBias,
                              float rayConeWidth, float rayConeSpread, float3 guideFilter,
                              bool firstPerson, float3 distantWaterFallbackDirection,
                              bool directGlass, float3 incidentDir) {
    if (dot(transmittedDir, transmittedDir) <= 0.0) return;

    float3 direction = normalize(transmittedDir);
    bool previousOpticalValid = dot(previousTransmittedDir, previousTransmittedDir) > 0.0;
    float3 previousDirection = previousOpticalValid
            ? normalize(previousTransmittedDir) : direction;
    float3 ro = offsetSurfaceOrigin(surfacePos, surfaceBiasNormal, direction, rayBias);
    float3 previousRo = offsetSurfaceOrigin(
            surfacePos, surfaceBiasNormal, previousDirection, rayBias);
    // Reuse the existing transmission walk: only the accepted single static
    // parallel slab gets an apparent-depth correction, with no extra trace.
    bool slabCandidate=directGlass;
    bool slabClosed=false;
    // A diagnostic stays visible even when the old transmission walk succeeds.
    if (directGlass) gv_psrReason=PSR_GLASS_EXIT;
    float slabIor=medium.current.ior;
    float slabThickness=0.0;
    float3 slabAxis=-surfaceBiasNormal;
    float slabExitF=0.0;

    // The camera interface consumed bounce 0; the remaining configured bounce budget is the natural
    // cap for deterministic guide crossings too.
    uint mask = CULL_PRIMARY | (firstPerson ? CULL_FIRST_PERSON : 0u);
    for (uint crossing = 0u; crossing < worldPush.maxBounces; ++crossing) {
        traceCameraContinuationGuide(mask, ro, RAY_TMIN, direction, 10000.0,
                rayConeWidth, rayConeSpread);
        if (crossing == 0u && payload.hitT <= 0.0 && distantWaterFallbackDirection.y < 0.0) {
            Payload miss = payload;
            float3 straight = distantWaterFallbackDirection;
            float3 origin = offsetSurfaceOrigin(surfacePos, surfaceBiasNormal, straight, rayBias);
            if (traceNativeContinuationOnly(mask, origin, RAY_TMIN, straight, 10000.0,
                            rayConeWidth, rayConeSpread, true) && payload.hitT > 0.0 && payloadMaterial() == MATERIAL_OPAQUE) {
                transmittedDir = straight;
                direction = previousDirection = straight;
                ro = previousRo = origin;
                previousOpticalValid = true;
            } else {
                payload = miss;
            }
        }
        float segmentDistance = payload.hitT > 0.0 ? payload.hitT : 10000.0;
        if (any(medium.current.extinction > 0.0)) {
            float3 effectiveExtinction = waterEffectiveExtinction(
                    medium.current.extinction, medium.current.water, worldPush.waterTuning.y);
            guideFilter *= exp(-effectiveExtinction * segmentDistance);
        }
        if (payload.hitT <= 0.0) {
            if (slabClosed && crossing==1u) {
                gv_psrReason=PSR_GLASS_PROJECTION;
                float4 cur=mul(worldPush.curViewProj,float4(direction,0.0));
                float4 prev=mul(worldPush.prevViewProj,float4(direction,0.0));
                if (all(isfinite(cur)) && all(isfinite(prev)) && cur.w>0.0 && prev.w>0.0) {
                    float2 mv=(prev.xy/prev.w-cur.xy/cur.w)*0.5*float2(DispatchRaysDimensions().xy);
                    if (all(isfinite(mv)) && all(abs(mv)<=65504.0)) {
                        setTransmissionGuide(direction,direction,float3(0),float3(0),1.0,
                                guideFilter*SKY_DIFF_ALBEDO);
                        gv_directGlassApplied=true;
                        gv_directGlassSky=true;
                        return;
                    }
                }
            }
            float3 endpoint = ro + direction * 1.0e6;
            float3 previousEndpoint = previousRo + previousDirection * 1.0e6;
            if (!previousOpticalValid) previousEndpoint = endpoint;
            setTransmissionGuide(endpoint - worldPush.camOffset,
                    previousEndpoint - worldPush.camOffset,
                    float3(0.0, 0.0, 0.0), float3(0.0, 0.0, 0.0), 1.0,
                    guideFilter * SKY_DIFF_ALBEDO);
            return;
        }

        rayConeWidth = max(rayConeWidth + rayConeSpread * max(payload.hitT, 0.0),
                           RAY_CONE_MIN_WIDTH);
        uint material = payloadMaterial();
        float3 interfacePos = ro + direction * payload.hitT;
        float3 previousInterfacePos = previousRo + previousDirection * payload.hitT;
        if (material == MATERIAL_OPAQUE || material == MATERIAL_PARTICLE) {
            float endpointRoughness = material == MATERIAL_PARTICLE
                    ? 1.0 : clamp(payloadRoughness(), 0.0, 1.0);
            float3 endpointAlbedo = material == MATERIAL_PARTICLE
                    ? payload.albedo
                    : payload.albedo * (1.0 - clamp(payloadMetalness(), 0.0, 1.0));
            if (slabClosed && crossing==1u && material==MATERIAL_OPAQUE
                    && (payload.flags & PAYLOAD_FIRST_PERSON)==0u) {
                if ((uint(worldPush.fogFeatures.w)&256u)!=0u
                        && psrActualPrimaryReason(false,true,1u)==PSR_APPLIED) {
                    gv_transmittedMirrorAttempted=true;
                    float entryF=gv_spec.albedo.x;
                    float3 filter=guideFilter*(1.0-entryF)*(1.0-slabExitF);
                    // Conservative dominant-transmission guard, as in reflected glass.
                    if (dot(filter,float3(0.2126,0.7152,0.0722))>2.0*entryF) {
                        Payload original=payload;
                        TransmittedMirrorGuide terminal;
                        uint reason=resolveTransmittedMirrorGuide(surfacePos-worldPush.camOffset,slabAxis,
                                slabThickness,slabIor,filter,ro,direction,rayConeWidth,rayConeSpread,
                                worldPush.maxBounces-(crossing+1u),float2(DispatchRaysDimensions().xy),terminal);
                        payload=original;
                        if (actualPsrApplied(reason)) {
                            setTransmissionGuide(terminal.geometry.position,terminal.geometry.previousPosition,
                                    float3(0),terminal.geometry.normal,terminal.roughness,terminal.diffuse);
                            gv_directGlassApplied=true;
                            gv_directGlassSky=terminal.sky;
                            gv_transmittedMirrorApplied=true;
                            gv_transmittedSpecAlbedo=terminal.specular;
                            return;
                        }
                        gv_psrReason=reason;
                    } else gv_psrReason=PSR_GLASS_ABSORPTION;
                }
                if (!gv_transmittedMirrorAttempted) gv_psrReason=PSR_GLASS_PROJECTION;
                PsrVirtualGeometry geometry;
                if (directGlassGeometry(worldPush.curViewProj,worldPush.prevViewProj,worldPush.camDelta,
                        surfacePos-worldPush.camOffset,interfacePos-worldPush.camOffset,
                        float3(payload.motionPrev),slabAxis,slabThickness,slabIor,float3(payload.normal),
                        float2(DispatchRaysDimensions().xy),geometry)) {
                    // previousPosition already contains endpoint motion, but not cameraDelta.
                    setTransmissionGuide(geometry.position,geometry.previousPosition,float3(0),
                            geometry.normal,endpointRoughness,guideFilter*endpointAlbedo);
                    gv_directGlassApplied=true;
                    return;
                }
            }
            if (!previousOpticalValid) previousInterfacePos = interfacePos;
            setTransmissionGuide(interfacePos - worldPush.camOffset,
                    previousInterfacePos - worldPush.camOffset, payload.motionPrev,
                    payload.normal, endpointRoughness, guideFilter * endpointAlbedo);
            return;
        }
        if (material != MATERIAL_WATER && material != MATERIAL_DIELECTRIC) return;

        bool isWater = material == MATERIAL_WATER;
        bool entering = payloadDielectricEntering();
        float3 geometricNormal = normalize(payload.normal);
        float3 interfaceNormal = geometricNormal;
        slabClosed=false;
        if (slabCandidate && crossing==0u) {
            slabThickness=dot(interfacePos-surfacePos,slabAxis);
            if (!isWater && !entering && all(isfinite(float3(payload.normal)))
                    && dot(float3(payload.normal),float3(payload.normal))>0.25
                    && dot(geometricNormal,surfaceBiasNormal)<=0.9999)
                gv_psrReason=PSR_GLASS_NORMAL;
            slabCandidate=directGlassExitValid(!isWater,entering,float3(payload.normal),
                    float3(payload.motionPrev),surfaceBiasNormal,slabIor,payloadIor(),slabThickness)
                    && mediumIsAir(medium.outer)
                    && (payload.flags & PAYLOAD_FIRST_PERSON)==0u;
        } else {
            if (directGlass && crossing>0u && slabCandidate) gv_psrReason=PSR_GLASS_EXIT;
            slabCandidate=false;
        }
        bool waterWaves = (worldPush.flags & 16u) != 0u;
        float waterWaveStrength = waterWaves
                ? clamp(worldPush.waterTuning.x, 0.0, 2.0) : 0.0;
        float waterFootprint = rayConeWidth
                / max(abs(dot(-direction, geometricNormal)), 0.2);
        float previousWaterFootprint = rayConeWidth
                / max(abs(dot(-previousDirection, geometricNormal)), 0.2);
        if (isWater) {
            interfaceNormal = applyWaterWaves(geometricNormal,
                    interfacePos.xz + worldPush.waterAnchor.xy,
                    worldPush.waterParams.w, waterFootprint, waterWaveStrength,
                    worldPush.weather.x, payloadRainExposure(payload.flags));
        }

        float transmission = clamp(payloadTransmission(), 0.0, 1.0);
        Medium entered = makeDielectricMedium(isWater, max(payloadIor(), 1.0),
                                              payload.albedo, transmission);
        float etaT = entering ? entered.ior : medium.outer.ior;
        float3 refractionNormal = isWater ? waterRefractionNormal(
                geometricNormal, interfacePos.xz + worldPush.waterAnchor.xy,
                worldPush.waterParams.w, waterFootprint, waterWaveStrength) : interfaceNormal;
        float3 previousRefractionNormal = isWater ? waterRefractionNormal(
                geometricNormal, previousInterfacePos.xz + worldPush.waterAnchor.xy,
                worldPush.waterAnchor.z, previousWaterFootprint, waterWaveStrength) : interfaceNormal;
        float3 nextDirection = refract(direction, refractionNormal, medium.current.ior / etaT);
        if (dot(nextDirection, nextDirection) <= 0.0) {
            if (slabCandidate) gv_psrReason=PSR_GLASS_NORMAL;
            // Never let a TIR reflection become ordinary diffuse/depth.
            if (!previousOpticalValid) previousInterfacePos = interfacePos;
            setTransmissionGuide(interfacePos - worldPush.camOffset,
                    previousInterfacePos - worldPush.camOffset,
                    isWater ? float3(0.0, 0.0, 0.0) : float3(payload.motionPrev),
                    interfaceNormal, 0.0, float3(0.0, 0.0, 0.0));
            return;
        }
        float3 previousNextDirection = refract(
                previousDirection, previousRefractionNormal, medium.current.ior / etaT);
        if (previousOpticalValid
                && dot(previousNextDirection, previousNextDirection) <= 0.0) {
            previousOpticalValid = false;
            previousDirection = normalize(nextDirection);
        }
        if (entering) {
            mediumPush(medium, entered);
        } else {
            mediumPop(medium);
        }
        direction = normalize(nextDirection);
        if (slabCandidate && dot(direction,incidentDir)<=0.9999) gv_psrReason=PSR_GLASS_NORMAL;
        else if (slabCandidate && psrGlassMode(fresnelDielectric(clamp(dot(-normalize(interfacePos-ro),geometricNormal),0.0,1.0),slabIor,1.0))!=1u)
            gv_psrReason=PSR_GLASS_MIXED;
        slabClosed=slabCandidate && !entering && mediumIsAir(medium.current)
                && dot(direction,incidentDir)>0.9999
                && psrGlassMode(fresnelDielectric(clamp(dot(-normalize(interfacePos-ro),geometricNormal),0.0,1.0),
                        slabIor,1.0))==1u;
        if (slabClosed) slabExitF=fresnelDielectric(
                clamp(dot(-normalize(interfacePos-ro),geometricNormal),0.0,1.0),slabIor,1.0);
        ro = offsetSurfaceOrigin(interfacePos, geometricNormal, direction,
                isWater ? SURF_BIAS : INSET_TRANSMIT_BIAS);
        if (previousOpticalValid) {
            previousDirection = normalize(previousNextDirection);
            previousRo = offsetSurfaceOrigin(previousInterfacePos, geometricNormal,
                    previousDirection, isWater ? SURF_BIAS : INSET_TRANSMIT_BIAS);
        } else {
            previousDirection = direction;
            previousRo = ro;
        }
    }
}

// Resolve the captured gv_* guide state into the DLSS-RR guide images after Pass A queues continuations.
public void writeGuides(int2 pix, float3 primaryDir, float2 jndc, float2 size, float primaryConeSpread) {
    // Reflection remains owned by the foreground interface even when a dielectric replaced the ordinary
    // tuple with the transmitted destination.
    float3 specAlbedo;
    float2 specMotion;
    if (gv_transmittedMirrorApplied) {
        specAlbedo=gv_transmittedSpecAlbedo;
        specMotion=float2(0);
    } else {
        specMotion=resolveSpecularGuides(gv_spec,primaryDir,size,primaryConeSpread,specAlbedo);
    }

    // Hardware (non-linear, reversed-Z) depth for DLSS-RR + Frame Generation: project the camera-relative
    // primary hit through the forward view-projection and take ndc z/w — exactly the value a rasterizer
    // would write. Reversed-Z (near=1, far=0), so DLSS gets the DepthInverted flag; sky's far hit -> ~0.
    // Clear transmission uses destination depth so the entire ordinary tuple describes one layer.
    float opticalW=gv_directGlassSky ? 0.0 : 1.0;
    float4 curClip = mul(worldPush.curViewProj, float4(gv_hitCamRel, opticalW));
    float depth = !gv_directGlassSky && curClip.w > 0.0 ? curClip.z / curClip.w : 0.0;

    // Motion vector: reproject this guide point through the previous frame's view-projection.
    // The primary ray was cast through the JITTERED ndc (jndc), so this hit's current screen position is
    // jndc, NOT the pixel centre. Subtract jndc so the MV is jitter-free (= 0 when static), which is
    // what DLSS expects with MVJittered unset. Scaled from NDC into render-pixel space.
    // For a dynamic surface, previous-frame position is the current point minus its world-space
    // displacement; subtracting gv_motionObjDisp de-cameras the MV.
    float3 previousMotionCamRel = gv_motionUseRefracted
            ? gv_previousHitCamRel : gv_hitCamRel;
    float4 prevClip = mul(worldPush.prevViewProj,
            float4(previousMotionCamRel + opticalW*(worldPush.camDelta - gv_motionObjDisp), opticalW));
    float2 curNdc = jndc; // primary hit's current screen position is exactly the jittered ray ndc
    // Transmitted content is its own feature: compare its previous and current projections rather than
    // subtracting the primary interface's jittered NDC.
    float4 curClipMotion = gv_motionUseRefracted
            ? curClip
            : float4(0.0, 0.0, 0.0, 1.0); // unused; keeps the guard below uniform
    // Guard both perspective divides the way the depth above does. A guide point can land behind either
    // camera — most easily a transmitted destination seen at a grazing angle, or one that leaves the
    // frustum as the camera turns — and w at or below zero turns the divide into an arbitrarily large
    // vector that DLSS-RR reprojects with. No valid previous position exists in that case, so report no
    // motion and let RR fall back instead of handing it garbage.
    float2 motion;
    if (prevClip.w > 0.0 && (!gv_motionUseRefracted || curClipMotion.w > 0.0)) {
        if (gv_motionUseRefracted) curNdc = curClipMotion.xy / curClipMotion.w;
        motion = (prevClip.xy / prevClip.w - curNdc) * 0.5 * size;
    } else {
        motion = float2(0.0, 0.0);
    }

    // Guide buffers: first-hit or coherently replaced attributes consumed by the denoiser/DLSS-RR.
    gNormal[pix] = float4(gv_normal, gv_rough);
    gAlbedo[pix] = float4(gv_albedo, 1.0);
    gDepth[pix] = depth;
    gMotion[pix] = motion;
    gSpecAlbedo[pix] = float4(specAlbedo, 1.0);
    gSpecMotion[pix] = gv_transmittedMirrorApplied ? motion : specMotion;
    // Only a live camera-LOD capture consumes this guide. Sky has no physical first
    // normal; dielectric transmission keeps its first interface in gv_spec.
    if ((worldPush.flags & (1u << 13u)) != 0u) {
        // The partial RT LOD scene can miss a nearer DH-only surface. Let the
        // full DH depth occlude an opaque LOD hit; keep near/hand/water ownership.
        float4 ownership = float4(0.0);
        if(gv_primaryNativeSurface) {
            // This is the complete current native first surface, already shaded before RR.
            ownership=float4(0,0,0,1);
        } else if (dot(gv_spec.normal, gv_spec.normal) > 0.25 && !gv_primaryOpaqueLod) {
            ownership = float4(0.0, 0.0, 0.0, 1.0);
            if (gv_primaryWaterLod && all(isfinite(gv_spec.biasNormal))
                    && all(isfinite(gv_spec.camRel))
                    && dot(gv_spec.biasNormal, gv_spec.biasNormal) > 0.25) {
                // Compare native terrain with the physical first plane, never the
                // refracted Guide endpoint. Geometric normals avoid animated waves.
                ownership = float4(gv_spec.biasNormal,
                        dot(gv_spec.biasNormal, gv_spec.camRel));
            }
        }
        gPrimaryProtection[pix] = ownership;
    }
}

// 48-byte queue record. float3 + uint intentionally share the first 16-byte lane; every remaining

public void writeDebugView(int2 pix) {
    float4 normalRough = gNormal[pix];
    float3 dbg;
    if (pc.debugView == 1u) {
        dbg = normalRough.xyz * 0.5 + 0.5;
    } else if (pc.debugView == 2u) {
        dbg = gAlbedo[pix].rgb;
    } else if (pc.debugView == 3u) {
        dbg = float3(gDepth[pix], gDepth[pix], gDepth[pix]);
    } else if (pc.debugView == 4u) {
        dbg = float3(normalRough.w, normalRough.w, normalRough.w);
    } else if (pc.debugView == 6u) {
        dbg = gSpecAlbedo[pix].rgb;
    } else if (pc.debugView == 7u) {
        dbg = float3(clamp(0.5 + gSpecMotion[pix] * 0.05, 0.0, 1.0), 0.5);
    } else if (pc.debugView == 8u) {
        dbg = gv_directGlassApplied ? float3(1.0) : float3(0.0); // Pass B owns mirror coverage
    } else if (pc.debugView == 9u) {
        dbg = glassRejectColor(gv_psrReason);
        if (gv_directGlassApplied && !gv_transmittedMirrorAttempted) dbg=float3(0.15,0.85,0.75);
        if (gv_transmittedMirrorApplied) dbg=float3(0.35,0.2,0.95);
    } else {
        dbg = float3(clamp(0.5 + gMotion[pix] * 0.05, 0.0, 1.0), 0.5);
    }
    outImage[pix] = float4(dbg, 1.0);
}
