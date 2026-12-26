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
import hpwater;
import trace;
import water_volume;
import rr_guide_math;
#ifdef CAUSTICA_PSR
import psr_actual;
import segment;
#endif
#ifdef CAUSTICA_FG_MIRROR
import fg_mirror_motion;
#endif

public static float3 gv_normal = float3(0.0, 0.0, 0.0);
public static float3 gv_albedo = float3(0.0, 0.0, 0.0);
public static float gv_rough = 0.0;
public static bool gv_flatWaterReflection = false;
public static float gv_waterDisplacement = 0.0;
#ifdef CAUSTICA_FG_MIRROR
public static bool   gv_fgDielectric = false;
public static bool   gv_fgDielectricTir = false;
public static bool   gv_fgDielectricWater = false;
public static float  gv_fgDielectricF = 0.0;
public static bool   gv_fgReflValid = false;
public static float  gv_fgReflDepth = 0.0;
public static float2 gv_fgReflMotion = float2(0.0, 0.0);
public static bool   gv_fgTransValid = false;
public static bool   gv_fgTransExplicit = false;
public static float  gv_fgTransDepth = 0.0;
public static float2 gv_fgTransMotion = float2(0.0, 0.0);
public static bool   gv_fgGlassReflDominant = false;
public static uint   gv_fgGlassPlaneKey = 0u;
public static uint   gv_fgBehindMirrorKey = 0u;
#endif
public struct PhysicalGuideProjection {
    // Ordinary RR projection before virtual replacement. Transmission can
    // store a real destination beyond the primary intersection.
    public float3 position;
    public float3 previousPosition;
    public float3 objectMotion;
    public bool reprojectEndpoint;
};
public static PhysicalGuideProjection gv_physicalProjection = {};
#ifdef CAUSTICA_PSR
public struct RrVirtualProjection {
    // Projection of the optical feature reconstructed by RR.
    public float3 position;
    public float3 previousPosition;
    public bool valid;
    public bool sky;
};
public static RrVirtualProjection gv_virtualProjection = {};
public static bool gv_directGlassApplied = false;
public static bool gv_transmittedMirrorApplied = false;
public static bool gv_transmittedMirrorAttempted = false;
public static bool gv_tirApplied = false;
public static bool gv_wedgeApplied = false;
public static float3 gv_transmittedSpecAlbedo = float3(0);
#else
public static const bool gv_transmittedMirrorApplied = false;
public static const bool gv_tirApplied = false;
public static const float3 gv_transmittedSpecAlbedo = float3(0);
public static const uint gv_psrReason = 0u;
#endif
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
#ifdef CAUSTICA_PSR
public static bool gv_psrEligible = false;
public static uint gv_psrReason = PSR_OFF;
public static float3 gv_psrProbeOrigin = float3(0.0);
public static float gv_psrProbeWidth = 0.0;
public static float gv_psrProbeSpread = 0.0;
#endif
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
#ifdef CAUSTICA_PSR
        if (gv_psrEligible) gv_psrReason = PSR_INVALID_GEOMETRY;
#endif
        return float2(0.0, 0.0);
    }

    float3 surfacePos = surface.camRel + worldPush.camOffset;
    float3 n = normalize(surface.normal);
    float3 specDir = reflect(primaryDir, n);

    // Pass A stops radiance traversal at the first split, so reflection motion keeps one dedicated,
    // deterministic guide probe.
    float3 probeOrigin = offsetSurfaceOrigin(surfacePos, surface.biasNormal, specDir, SURF_BIAS);
    // Leave the coarse water boundary on the same side as the reflected path.
    probeOrigin.y -= min(0.0, gv_waterDisplacement);
#ifdef CAUSTICA_PSR
    if (gv_psrEligible) {
        // Match Pass B's delta continuation (same shading-normal bias, tmin and
        // accumulated cone). DH/native optics are excluded by the host PSR gate.
        probeOrigin = gv_psrProbeOrigin;
        traceGuide(CULL_SECONDARY, probeOrigin, 0.0, specDir, 10000.0,
                gv_psrProbeWidth, gv_psrProbeSpread);
    } else {
#endif
        traceCameraContinuationGuide(CULL_SECONDARY,
            probeOrigin,
            RAY_TMIN, specDir, 10000.0,
            max(length(surface.camRel) * primaryConeSpread, RAY_CONE_MIN_WIDTH),
            max(primaryConeSpread, RAY_CONE_MIN_SPREAD));
#ifdef CAUSTICA_PSR
    }
#endif
    float3 previousN = length(surface.previousNormal) >= 0.5
            ? normalize(surface.previousNormal) : n;
    if (payload.hitT > 0.0) {
        // hitT is measured from probeOrigin, not from the unshifted reflecting surface.
        float3 reflectedHit = (probeOrigin - worldPush.camOffset) + specDir * payload.hitT;
        uint reflectedMaterial = payloadMaterial();
        // Closest-hit writes motionPrev for every material. Terrain/water are zero; dynamic opaque and
        // dielectric entities carry their per-vertex/object displacement.
        float3 reflectedMotionPrev = payload.motionPrev;
#ifdef CAUSTICA_FG_MIRROR
        // Compute wave-stable planar virtual reflection depth & motion for DLSS-FG
        // across glass reflections, underwater TIR seabed reflections, and glossy mirrors.
        if (gv_fgDielectric && all(isfinite(surface.biasNormal))
                && dot(surface.biasNormal, surface.biasNormal) > 0.25
                && all(isfinite(reflectedHit)) && all(isfinite(reflectedMotionPrev))) {
            float3 planeN = normalize(surface.biasNormal);
            float3 fgVirtualPos = surface.camRel + reflect(reflectedHit - surface.camRel, planeN);
            float3 fgVirtualPrev = fgVirtualPos - reflect(reflectedMotionPrev, planeN) + worldPush.camDelta;
            float4 fgCur = mul(worldPush.curViewProj, float4(fgVirtualPos, 1.0));
            float4 fgPrev = mul(worldPush.prevViewProj, float4(fgVirtualPrev, 1.0));
            if (all(isfinite(fgCur)) && all(isfinite(fgPrev))
                    && fgCur.w > 1.0e-5 && fgPrev.w > 1.0e-5) {
                float d = fgCur.z / fgCur.w;
                float2 mv = (fgPrev.xy / fgPrev.w - fgCur.xy / fgCur.w) * 0.5 * size;
                float mvCap = max(64.0, 0.75 * float(max(size.x, size.y)));
                if (isfinite(d) && d >= 0.0 && d <= 1.0 && all(isfinite(mv))
                        && max(abs(mv.x), abs(mv.y)) <= mvCap) {
                    gv_fgReflDepth = d;
                    gv_fgReflMotion = mv;
                    gv_fgReflValid = true;
                }
            }
        }
#endif
        // A flat exit above the critical angle has a single virtual image.
        // Reproject the reflected floor, not the featureless water boundary.
        if (gv_flatWaterReflection && reflectedMaterial == MATERIAL_OPAQUE
                && payloadEmission() <= 0.0 && all(isfinite(reflectedMotionPrev))) {
            float3 virtualHit = surface.camRel + reflect(reflectedHit - surface.camRel, n);
            gv_physicalProjection.position = virtualHit;
            gv_physicalProjection.objectMotion = reflect(reflectedMotionPrev, n);
            gv_physicalProjection.reprojectEndpoint = false;
            gv_normal = reflect(float3(payload.normal), n);
            gv_rough = payloadRoughness();
            float3 ext = waterEffectiveExtinction(waterExtinction(worldPush.waterParams.xyz),
                    true, worldPush.waterTuning.y);
            float3 tr = exp(-ext * length(virtualHit));
            gv_albedo = float3(payload.albedo) * (1.0 - payloadMetalness()) * tr;
            specAlbedo = float3(payload.f0) * tr;
            return reflectionHitMotion(worldPush.curViewProj, worldPush.prevViewProj,
                    surface.camRel, n, previousN, surface.motionPrev, reflectedHit,
                    reflectedMotionPrev, worldPush.camDelta, size);
        }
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
#ifdef CAUSTICA_FG_MIRROR
    if (gv_fgDielectric && all(isfinite(surface.biasNormal))
            && dot(surface.biasNormal, surface.biasNormal) > 0.25) {
        float3 planeN = normalize(surface.biasNormal);
        float2 mv = reflectionSkyMotion(worldPush.curViewProj, worldPush.prevViewProj,
                specDir, planeN, planeN, size);
        float mvCap = max(64.0, 0.75 * float(max(size.x, size.y)));
        if (all(isfinite(mv)) && max(abs(mv.x), abs(mv.y)) <= mvCap) {
            gv_fgReflDepth = 0.0;
            gv_fgReflMotion = mv;
            gv_fgReflValid = true;
        }
    }
#endif
#ifdef CAUSTICA_PSR
    if (gv_psrEligible) gv_psrReason = PSR_ENDPOINT_SKY;
#endif
    // w=0 removes camera/reflector translation, but preserves camera and wave rotation.
    return reflectionSkyMotion(worldPush.curViewProj, worldPush.prevViewProj,
            specDir, n, previousN, size);
}

public void setPrimaryGuideProjection(float3 hitCamRel, float3 motionPrev) {
    gv_physicalProjection.position = hitCamRel;
    gv_physicalProjection.objectMotion = motionPrev;
    gv_physicalProjection.reprojectEndpoint = false;
}

public void captureTransmissionProjection(float3 hitCamRel, float3 previousHitCamRel, float3 motionPrev) {
    gv_physicalProjection.position = hitCamRel;
    gv_physicalProjection.previousPosition = previousHitCamRel;
    gv_physicalProjection.objectMotion = motionPrev;
    gv_physicalProjection.reprojectEndpoint = true;
}

public void setTransmissionGuide(float3 hitCamRel, float3 previousHitCamRel, float3 motionPrev,
        float3 normal, float roughness, float3 diffuseAlbedo) {
    captureTransmissionProjection(hitCamRel,previousHitCamRel,motionPrev);
    gv_normal = normal;
    gv_rough = roughness;
    gv_albedo = diffuseAlbedo;
}

#ifdef CAUSTICA_PSR
public void setVirtualTransmissionGuide(float3 position, float3 previousPosition, bool sky,
        float3 normal, float roughness, float3 diffuseAlbedo) {
    gv_virtualProjection.position = position;
    gv_virtualProjection.previousPosition = previousPosition;
    gv_virtualProjection.sky = sky;
    gv_virtualProjection.valid = true;
    gv_normal = normal;
    gv_rough = roughness;
    gv_albedo = diffuseAlbedo;
}
#ifdef CAUSTICA_FG_MIRROR
public void captureFgVirtualProjection(PsrVirtualGeometry geom, bool sky, float2 size) {
    gv_fgTransExplicit = true;
    float opticalW = sky ? 0.0 : 1.0;
    float4 cur = mul(worldPush.curViewProj, float4(geom.position, opticalW));
    float4 prev = mul(worldPush.prevViewProj,
            float4(geom.previousPosition + opticalW * worldPush.camDelta, opticalW));
    if (!all(isfinite(cur)) || !all(isfinite(prev)) || cur.w <= 1.0e-5 || prev.w <= 1.0e-5) return;
    float d = sky ? 0.0 : (cur.z / cur.w);
    float2 mv = (prev.xy / prev.w - cur.xy / cur.w) * 0.5 * size;
    float mvCap = max(64.0, 0.5 * float(max(size.x, size.y)));
    if (isfinite(d) && d >= 0.0 && d <= 1.0 && all(isfinite(mv))
            && max(abs(mv.x), abs(mv.y)) <= mvCap) {
        gv_fgTransDepth = d;
        gv_fgTransMotion = mv;
        gv_fgTransValid = true;
    }
}
#endif
#endif

#ifdef CAUSTICA_PSR
public bool directGlassGeometryEx(float4x4 curVP, float4x4 prevVP, float3 camDelta,
        float3 entry, float3 endpoint, float3 endpointMotion, float3 axis,
        float thickness, float ior, float3 normal, float2 size,
        float maxThickness, bool allowEmbedded, out PsrVirtualGeometry geometry) {
    geometry.position=endpoint;
    geometry.previousPosition=endpoint-endpointMotion;
    geometry.normal=normal;
    float3 curEye,prevEye;
    if (!glassProjectionEye(curVP,curEye) || !glassProjectionEye(prevVP,prevEye)) return false;
    float shift,prevShift;
    if (!psrGlassSlabShiftEx(curEye,entry,endpoint,axis,thickness,ior,maxThickness,allowEmbedded,shift)
            || !psrGlassSlabShiftEx(prevEye-camDelta,entry,geometry.previousPosition,
                                axis,thickness,ior,maxThickness,allowEmbedded,prevShift)) return false;
    geometry.position-=axis*shift;
    geometry.previousPosition-=axis*prevShift;
    return psrProjectionValid(curVP,prevVP,geometry,camDelta,size);
}

public bool directGlassGeometry(float4x4 curVP, float4x4 prevVP, float3 camDelta,
        float3 entry, float3 endpoint, float3 endpointMotion, float3 axis,
        float thickness, float ior, float3 normal, float2 size,
        out PsrVirtualGeometry geometry) {
    return directGlassGeometryEx(curVP,prevVP,camDelta,entry,endpoint,endpointMotion,axis,
            thickness,ior,normal,size,4.0,false,geometry);
}

public bool directGlassExitValidEx(bool dielectric, bool entering, float3 normal,
        float3 motion, float3 entryNormal, float entryIor, float exitIor,
        float thickness, float maxThickness) {
    return dielectric && !entering && all(isfinite(normal))
            && dot(normal,normal)>0.25 && dot(normalize(normal),entryNormal)>0.9999
            && all(isfinite(motion)) && all(abs(motion)<=0.0001)
            && isfinite(exitIor) && abs(exitIor-entryIor)<=0.002
            && isfinite(thickness) && thickness>0.0001 && thickness<=maxThickness;
}

public bool directGlassExitValid(bool dielectric, bool entering, float3 normal,
        float3 motion, float3 entryNormal, float entryIor, float exitIor,
        float thickness) {
    return directGlassExitValidEx(dielectric,entering,normal,motion,entryNormal,entryIor,exitIor,
            thickness,4.0);
}

public struct TransmittedMirrorGuide {
    public float3 physicalPosition;
    public float3 physicalMotion;
    public PsrVirtualGeometry geometry;
    public float roughness;
    public float3 diffuse;
    public float3 specular;
    public bool sky;
};

// Local primary-pass diagnostics: no change to the Pass B PSR reason ABI.
public static const uint PSR_TIR_UNRESOLVED=23u;
public static const uint PSR_TIR_NONPARALLEL=24u;
public static const uint PSR_WEDGE_SOLVE=25u;
public static const uint PSR_WEDGE_VISIBILITY=26u;
public static const uint PSR_TIR_CURRENT_PATH=27u;
public static const uint PSR_TIR_CURRENT_SOLVE=29u;
public static const uint PSR_TIR_PREVIOUS_SOLVE=30u;
public static const uint PSR_TIR_CLIP=31u;
public static const uint PSR_WEDGE_PREVIOUS_SOLVE=32u;
public static const uint PSR_TIR_PREVIOUS_VISIBILITY=33u;

public bool glassEdgePhysicalFallback(uint options,uint reason) {
    return (options&2048u)!=0u && (reason==PSR_TIR_PREVIOUS_PATH
            || reason==PSR_TIR_PREVIOUS_SOLVE || reason==PSR_WEDGE_VISIBILITY
            || reason==PSR_WEDGE_PREVIOUS_SOLVE);
}

// Verify previous solved interfaces against the CURRENT static geometry,
// including finite-face boundaries. This is not a historical TLAS.
public bool wedgeInterfaceMatch(float3 ro,float3 rd,float3 expected,float3 n,
        float ior,bool entering) {
    return payload.hitT>0.0 && payloadMaterial()==MATERIAL_DIELECTRIC
            && payloadDielectricEntering()==entering
            && (payload.flags&PAYLOAD_FIRST_PERSON)==0u
            && all(isfinite(float3(payload.motionPrev))) && all(abs(float3(payload.motionPrev))<=0.0001)
            && isfinite(payloadIor()) && abs(payloadIor()-ior)<=0.002
            && all(isfinite(float3(payload.normal))) && dot(normalize(float3(payload.normal)),n)>0.9999
            && length(ro+rd*payload.hitT-expected)<0.005;
}

public bool validateWedgePrevious(float3 eye,float3 incoming,WedgePath path,float3 n0,float3 n1,
        float ior,float3 endpoint,bool sky,float coneWidth,float coneSpread) {
    float3 ro=eye+worldPush.camOffset;
    float3 entry=path.entry+worldPush.camOffset,exit=path.exit+worldPush.camOffset;
    traceGuide(CULL_PRIMARY,ro,RAY_TMIN,incoming,length(entry-ro)+0.01,coneWidth,coneSpread);
    if (!wedgeInterfaceMatch(ro,incoming,entry,n0,ior,true)) return false;
    ro=offsetSurfaceOrigin(entry,n0,path.inside,INSET_TRANSMIT_BIAS);
    traceGuide(CULL_PRIMARY,ro,RAY_TMIN,path.inside,length(exit-ro)+0.01,coneWidth,coneSpread);
    if (!wedgeInterfaceMatch(ro,path.inside,exit,n1,ior,false)) return false;
    ro=offsetSurfaceOrigin(exit,n1,path.outgoing,INSET_TRANSMIT_BIAS);
    float3 target=endpoint+worldPush.camOffset;
    traceGuide(CULL_PRIMARY,ro,RAY_TMIN,path.outgoing,sky ? 10000.0 : length(target-ro)+0.01,coneWidth,coneSpread);
    if (sky) return payload.hitT<=0.0;
    return payload.hitT>0.0 && payloadMaterial()==MATERIAL_OPAQUE
            && (payload.flags&PAYLOAD_FIRST_PERSON)==0u
            && all(isfinite(float3(payload.motionPrev))) && all(abs(float3(payload.motionPrev))<=0.0001)
            && length(ro+path.outgoing*payload.hitT-target)<0.01;
}

// Actual current direction supplies the current screen location. Use the
// same endpoint's inverse ray for previous screen location; apparent depth
// uses an explicitly approximate reduced-distance proxy for a wedge.
public uint resolveWedgeGeometry(float3 p0,float3 n0,float3 p1,float3 n1,float ior,
        float3 incoming,float3 endpoint,float3 endpointNormal,bool sky,float3 skyDir,
        float2 size,float coneWidth,float coneSpread,out PsrVirtualGeometry geometry) {
    geometry={};
    float3 eye,prevEye;
    if (!glassProjectionEye(worldPush.curViewProj,eye)
            || !glassProjectionEye(worldPush.prevViewProj,prevEye)) return PSR_WEDGE_SOLVE;
    prevEye-=worldPush.camDelta;
    WedgePath current,previous;
    float3 prevIncoming;
    if (!wedgeForward(eye,incoming,p0,n0,p1,n1,ior,current)
            || length(current.entry-p0)>0.005 || length(current.exit-p1)>0.005)
        return PSR_WEDGE_SOLVE;
    if (sky) {
        if (dot(current.outgoing,skyDir)<0.999999) return PSR_WEDGE_SOLVE;
        if (!wedgeSkyInverse(prevEye,skyDir,p0,n0,p1,n1,ior,prevIncoming,previous))
            return PSR_WEDGE_PREVIOUS_SOLVE;
        geometry.position=incoming; geometry.previousPosition=prevIncoming;
        geometry.normal=float3(0);
        float4 c=mul(worldPush.curViewProj,float4(incoming,0));
        float4 p=mul(worldPush.prevViewProj,float4(prevIncoming,0));
        if (!all(isfinite(c)) || !all(isfinite(p)) || c.w<=0.0 || p.w<=0.0) return PSR_GLASS_PROJECTION;
        float2 mv=(p.xy/p.w-c.xy/c.w)*0.5*size;
        if (!all(isfinite(mv)) || any(abs(mv)>65504.0)) return PSR_GLASS_PROJECTION;
    } else {
        float3 delta=endpoint-current.exit;
        if (dot(delta,current.outgoing)<=0.0 || length(normalize(delta)-current.outgoing)>0.001)
            return PSR_WEDGE_SOLVE;
        if (!wedgeInverse(prevEye,endpoint,incoming,p0,n0,p1,n1,ior,prevIncoming,previous))
            return PSR_WEDGE_PREVIOUS_SOLVE;
        float d0=length(current.entry-eye)+length(current.exit-current.entry)/ior+length(delta);
        float d1=length(previous.entry-prevEye)+length(previous.exit-previous.entry)/ior+length(endpoint-previous.exit);
        geometry.position=eye+incoming*d0;
        geometry.previousPosition=prevEye+prevIncoming*d1;
        geometry.normal=endpointNormal;
        if (!psrProjectionValid(worldPush.curViewProj,worldPush.prevViewProj,geometry,worldPush.camDelta,size))
            return PSR_GLASS_PROJECTION;
    }
    if (length(prevEye-eye)>0.00001 && !validateWedgePrevious(prevEye,prevIncoming,previous,
            n0,n1,ior,endpoint,sky,coneWidth,coneSpread)) return PSR_WEDGE_VISIBILITY;
    return PSR_APPLIED;
}

// Unfolding gives three physical intersection points, not just a valid
// infinite-plane ordering. A second step tests their finite-face visibility.
public struct TirPlanePath {
    public float3 entry;
    public float3 bounce;
    public float3 exit;
};

public bool tirPlanePath(float3 eye, float3 incoming, float3 entry, float3 axis,
        float3 tirPoint, float3 tirNormal, float thickness, float ior, out TirPlanePath path) {
    path={};
    if (!all(isfinite(eye)) || !all(isfinite(incoming)) || dot(incoming,incoming)<0.25) return false;
    incoming=normalize(incoming);
    float cosEntry=dot(incoming,axis);
    if (cosEntry<=0.0001 || !psrDirectGlassEligible(fresnelDielectric(cosEntry,1.0,ior))) return false;
    float tEntry=dot(entry-eye,axis)/cosEntry;
    if (tEntry<=0.0001) return false;
    float3 start=eye+incoming*tEntry;
    float3 inside=refract(incoming,-axis,1.0/ior);
    float axial=dot(inside,axis), normalDot=dot(inside,tirNormal);
    if (axial<=0.0001 || normalDot>=-0.0001) return false;
    float tReflect=dot(tirPoint-start,tirNormal)/normalDot;
    float tExit=thickness/axial;
    if (!isfinite(tReflect) || tReflect<=0.0001 || tReflect>=tExit-0.0001) return false;
    // Require a small margin from the critical angle, to avoid unstable
    // classification when an adjacent frame changes lobe.
    float sin2=ior*ior*(1.0-normalDot*normalDot);
    if (sin2<=1.0001 || !psrDirectGlassEligible(fresnelDielectric(axial,ior,1.0))) return false;
    path.entry=start;
    path.bounce=start+inside*tReflect;
    path.exit=mirrorGuidePoint(start+inside*tExit,tirPoint,tirNormal);
    return all(isfinite(path.entry)) && all(isfinite(path.bounce)) && all(isfinite(path.exit));
}

// Reuse the wedge interface matcher. Verify the previous geometric ray in
// today's TLAS; this cannot prove historical visibility of moving objects.
// All three interfaces share a single loop/trace site. Only run on motion.
public bool validateTirPrevious(float3 eye, float3 incoming, TirPlanePath path,
        float3 entryNormal, float3 tirNormal, float3 exitNormal, float ior,
        float3 terminal, bool sky, float coneWidth, float coneSpread) {
    float3 ro=eye+worldPush.camOffset;
    float3 rd=normalize(incoming);
    // The original along-ray advance and TMin can truncate this segment.
    float3 firstStep=path.bounce-path.entry;
    float nearLimit=INSET_TRANSMIT_BIAS+RAY_TMIN;
    bool nearSide=dot(firstStep,firstStep)<=nearLimit*nearLimit;
    [loop] for (uint i=0u;i<3u;i++) {
        float3 target=(i==0u ? path.entry : i==1u ? path.bounce : path.exit)+worldPush.camOffset;
        float3 n=i==0u ? entryNormal : i==1u ? tirNormal : exitNormal;
        float distance=length(target-ro);
        bool nearInside=nearSide && i==1u;
        float tMin=nearInside ? 0.0 : RAY_TMIN;
        if (!isfinite(distance) || distance<=tMin) return false;
        traceGuide(i<2u && !nearInside ? CULL_PRIMARY : CULL_SECONDARY,ro,tMin,rd,
                distance+0.01,coneWidth,coneSpread);
        if (!wedgeInterfaceMatch(ro,rd,target,n,ior,i==0u)) return false;
        coneWidth=max(coneWidth+coneSpread*payload.hitT,RAY_CONE_MIN_WIDTH);
        if (nearSide && i==0u) {
            // Reconstruct the first inside ray from the verified entry using
            // the same inset and oct16 direction as the queued radiance ray.
            float3 hit=ro+rd*payload.hitT;
            float3 normal=normalize(float3(payload.normal));
            float3 inside=normalize(refract(rd,normal,1.0/ior));
            if (!all(isfinite(inside)) || dot(inside,inside)<0.25) return false;
            ro=offsetSurfaceOrigin(hit,normal,inside,INSET_TRANSMIT_BIAS);
            rd=octDecode(unpackUnorm16x2(packUnorm16x2(octEncode(inside))));
            continue;
        }
        rd=i==0u ? normalize(refract(rd,entryNormal,1.0/ior))
                : i==1u ? normalize(reflect(rd,tirNormal)) : normalize(refract(rd,exitNormal,ior));
        if (!all(isfinite(rd)) || dot(rd,rd)<0.25) return false;
        // Step along the verified optical ray instead of translating it sideways.
        ro=target+rd*INSET_TRANSMIT_BIAS;
    }
    float3 target=terminal+worldPush.camOffset;
    traceGuide(CULL_SECONDARY,ro,RAY_TMIN,rd,sky ? 10000.0 : length(target-ro)+0.02,
            coneWidth,coneSpread);
    if (sky) return payload.hitT<=0.0;
    return payload.hitT>0.0 && payloadMaterial()==MATERIAL_OPAQUE
            && (payload.flags&PAYLOAD_FIRST_PERSON)==0u
            && all(isfinite(float3(payload.motionPrev))) && all(abs(float3(payload.motionPrev))<=0.0001)
            && length(ro+rd*payload.hitT-target)<0.02;
}

// One or more orthogonal internal reflections (register-only PsrMirrorChain), then an exit into air
// or an embedded opaque floor/wall hit inside glass. All writes are staged in result.
public uint resolveSingleTirGuide(float3 entry, float3 entryNormal,
        float3 tirPoint, float3 tirNormal, float3 direction, float3 incidentDir,
        float ior, float3 extinction, float3 filter, float entryF,
        float coneWidth, float coneSpread, uint remaining, float2 size,
        out TransmittedMirrorGuide result, uint maxTirBounces = 1u) {
    result={};
    if (remaining<2u) return PSR_GLASS_BUDGET;
    if (!all(isfinite(tirNormal)) || dot(tirNormal,tirNormal)<0.25
            || !all(isfinite(extinction)) || any(extinction<0.0)
            || !all(isfinite(filter)) || any(filter<0.0)
            || ior<=1.0 || ior>3.0) return PSR_TIR_UNRESOLVED;
    float3 axis=-normalize(entryNormal);
    tirNormal=normalize(tirNormal);
    float3 tirLocal=tirPoint-worldPush.camOffset;
    float3 entryLocal=entry-worldPush.camOffset;
    PsrMirrorChain tirChain=emptyPsrChain();
    appendPsrTirPlane(tirChain,tirLocal,tirNormal);
    float3 reflected=normalize(reflect(direction,tirNormal));
    float3 origin=offsetSurfaceOrigin(tirPoint,tirNormal,reflected,SURF_BIAS);
    float insideLen=0.0;
    uint tirCount=1u;
    float3 exitPoint=float3(0);
    float3 exitNormal=float3(0);
    float3 outgoing=float3(0);
    float thickness=0.0;
    float exitF=0.0;
    bool embeddedOpaque=false;
    uint maxSteps=clamp(maxTirBounces,1u,4u);

    [loop] for (uint tirStep=1u;tirStep<=maxSteps;++tirStep) {
        traceGuide(CULL_SECONDARY,origin,0.0,reflected,10000.0,coneWidth,coneSpread);
        if (payload.hitT<=0.0) return PSR_GLASS_EXIT;
        insideLen+=payload.hitT;
        coneWidth=max(coneWidth+coneSpread*payload.hitT,RAY_CONE_MIN_WIDTH);

        // Embedded opaque surface directly touching glass (culled glass-floor/wall face).
        if (payloadMaterial()==MATERIAL_OPAQUE) {
            if ((payload.flags&PAYLOAD_FIRST_PERSON)!=0u) return PSR_GLASS_ENTRY;
            uint endReason=psrActualEndpointReason(true,isDeltaAlpha(payloadRoughness()),
                    payloadEmission(),payloadSss(),float3(payload.normal));
            if (!actualPsrApplied(endReason)) return endReason;
            if (!all(isfinite(float3(payload.motionPrev))) || any(abs(float3(payload.motionPrev))>0.0001))
                return PSR_TIR_PREVIOUS_VISIBILITY;
            float3 hitLocal=(origin+reflected*payload.hitT)-worldPush.camOffset;
            float3 unfoldedHit=mul(tirChain.linear,hitLocal)+tirChain.offset;
            thickness=dot(unfoldedHit-entryLocal,axis);
            if (!isfinite(thickness) || thickness<=0.0001 || thickness>PSR_MAX_GLASS_THICKNESS)
                return PSR_GLASS_EXIT;
            filter*=exp(-extinction*insideLen)*(1.0-entryF);
            if (!all(isfinite(filter)) || dot(filter,float3(0.2126,0.7152,0.0722))<=0.01)
                return PSR_GLASS_ABSORPTION;
            outgoing=reflected;
            embeddedOpaque=true;
            tirCount=tirStep;
            break;
        }

        if (payloadMaterial()!=MATERIAL_DIELECTRIC || payloadDielectricEntering()
                || (payload.flags&(PAYLOAD_FIRST_PERSON|PAYLOAD_DIELECTRIC_OUTSIDE_WATER))!=0u
                || !all(isfinite(float3(payload.motionPrev))) || any(abs(float3(payload.motionPrev))>0.0001)
                || !all(isfinite(float3(payload.normal))) || dot(float3(payload.normal),float3(payload.normal))<0.25
                || !isfinite(payloadIor()) || abs(payloadIor()-ior)>0.002) return PSR_GLASS_EXIT;

        exitNormal=normalize(float3(payload.normal));
        exitPoint=origin+reflected*payload.hitT;
        float3 refracted=refract(reflected,exitNormal,ior);
        if (dot(refracted,refracted)<=0.25) {
            if (tirStep>=maxSteps) {
                return dot(mul(tirChain.linear,exitNormal),entryNormal)<=0.9999
                        ? PSR_TIR_NONPARALLEL : PSR_TIR_UNRESOLVED;
            }
            if (remaining<tirStep+2u) return PSR_GLASS_BUDGET;
            appendPsrTirPlane(tirChain,exitPoint-worldPush.camOffset,exitNormal);
            reflected=normalize(reflect(reflected,exitNormal));
            origin=offsetSurfaceOrigin(exitPoint,exitNormal,reflected,SURF_BIAS);
            tirCount=tirStep+1u;
            continue;
        }

        float3 unfoldedExit=mul(tirChain.linear,exitPoint-worldPush.camOffset)+tirChain.offset;
        thickness=dot(unfoldedExit-entryLocal,axis);
        if (dot(mul(tirChain.linear,exitNormal),entryNormal)<=0.9999
                || !isfinite(thickness) || thickness<=0.0001 || thickness>PSR_MAX_GLASS_THICKNESS)
            return PSR_TIR_NONPARALLEL;
        exitF=fresnelDielectric(clamp(dot(-reflected,exitNormal),0.0,1.0),ior,1.0);
        if (!psrDirectGlassEligible(exitF)) return PSR_GLASS_MIXED;
        outgoing=normalize(refracted);
        float3 unfoldedDir=mul(tirChain.linear,outgoing);
        if (dot(unfoldedDir,incidentDir)<=0.9999) return PSR_TIR_NONPARALLEL;
        // The first inside segment is already accounted for by the caller.
        filter*=exp(-extinction*insideLen)*(1.0-entryF)*(1.0-exitF);
        if (!all(isfinite(filter)) || dot(filter,float3(0.2126,0.7152,0.0722))<=0.01)
            return PSR_GLASS_ABSORPTION;
        tirCount=tirStep;
        break;
    }

    if (!embeddedOpaque) {
        origin=offsetSurfaceOrigin(exitPoint,exitNormal,outgoing,INSET_TRANSMIT_BIAS);
        traceGuide(CULL_SECONDARY,origin,0.0,outgoing,10000.0,coneWidth,coneSpread);
    }
    float3 curEye,prevEye;
    if (!glassProjectionEye(worldPush.curViewProj,curEye)) return PSR_TIR_CURRENT_SOLVE;
    if (!glassProjectionEye(worldPush.prevViewProj,prevEye)) return PSR_TIR_PREVIOUS_SOLVE;
    prevEye-=worldPush.camDelta;
    // The optical solve depends on the effective eye, even when camera
    // translation is zero. Rotations still use their own projection below.
    bool sameOpticalInput=all(curEye==prevEye);
    float3 curIncoming,prevIncoming;
    float3 terminalPoint=float3(0);
    if (!embeddedOpaque && payload.hitT<0.0) {
        float3 unfoldedDir=normalize(mul(tirChain.linear,outgoing));
        result.physicalPosition=origin-worldPush.camOffset+outgoing*1.0e6;
        result.geometry.position=unfoldedDir;
        result.geometry.previousPosition=unfoldedDir;
        result.geometry.normal=float3(0);
        result.roughness=1.0; result.sky=true;
        result.diffuse=filter*SKY_DIFF_ALBEDO;
        result.specular=filter*SKY_SPEC_ALBEDO;
        float4 cur=mul(worldPush.curViewProj,float4(unfoldedDir,0.0));
        float4 prev=mul(worldPush.prevViewProj,float4(unfoldedDir,0.0));
        if (!all(isfinite(cur)) || !all(isfinite(prev)) || cur.w<=0.0 || prev.w<=0.0)
            return PSR_TIR_CLIP;
        float2 mv=(prev.xy/prev.w-cur.xy/cur.w)*0.5*size;
        if (!all(isfinite(mv)) || any(abs(mv)>65504.0)) return PSR_TIR_CLIP;
        curIncoming=prevIncoming=unfoldedDir;
    } else {
        if ((payload.flags&PAYLOAD_FIRST_PERSON)!=0u) return PSR_GLASS_ENTRY;
        uint reason=psrActualEndpointReason(payloadMaterial()==MATERIAL_OPAQUE,
                isDeltaAlpha(payloadRoughness()),payloadEmission(),payloadSss(),float3(payload.normal));
        if (!actualPsrApplied(reason)) {
            if ((payloadMaterial()==MATERIAL_WATER || payloadMaterial()==MATERIAL_DIELECTRIC)
                    && all(isfinite(float3(payload.motionPrev)))
                    && all(abs(float3(payload.motionPrev))<=0.0001)) {
                float3 nonOpaqueHit=origin-worldPush.camOffset+outgoing*payload.hitT;
                PsrVirtualGeometry unfoldedNo=unfoldPsrChain(tirChain,nonOpaqueHit,float3(0),float3(0,1,0));
                float sCur,sPrev;
                if (psrGlassSlabShiftEx(curEye,entryLocal,unfoldedNo.position,axis,thickness,ior,
                                PSR_MAX_GLASS_THICKNESS,embeddedOpaque,sCur)
                        && psrGlassSlabShiftEx(prevEye,entryLocal,unfoldedNo.previousPosition,axis,thickness,ior,
                                PSR_MAX_GLASS_THICKNESS,embeddedOpaque,sPrev)) {
                    unfoldedNo.position-=axis*sCur;
                    unfoldedNo.previousPosition-=axis*sPrev;
                    if (psrProjectionValid(worldPush.curViewProj,worldPush.prevViewProj,
                            unfoldedNo,worldPush.camDelta,size)) {
                        result.geometry=unfoldedNo;
                        result.sky=false;
                    }
                }
            }
            return reason;
        }
        float3 hit=origin-worldPush.camOffset+outgoing*payload.hitT;
        result.physicalPosition=hit;
        result.physicalMotion=payload.motionPrev;
        // Previous dynamic endpoints cannot be verified using a current TLAS.
        if (!all(isfinite(float3(payload.motionPrev))) || any(abs(float3(payload.motionPrev))>0.0001))
            return PSR_TIR_PREVIOUS_VISIBILITY;
        terminalPoint=hit;
        PsrVirtualGeometry unfolded=unfoldPsrChain(tirChain,hit,float3(payload.motionPrev),float3(payload.normal));
        sameOpticalInput=sameOpticalInput && all(unfolded.position==unfolded.previousPosition);
        float shift;
        if (!psrGlassSlabShiftEx(curEye,entryLocal,unfolded.position,axis,thickness,ior,
                PSR_MAX_GLASS_THICKNESS,embeddedOpaque,shift))
            return PSR_TIR_CURRENT_SOLVE;
        float prevShift=shift;
        if (!sameOpticalInput
                && !psrGlassSlabShiftEx(prevEye,entryLocal,unfolded.previousPosition,axis,thickness,ior,
                        PSR_MAX_GLASS_THICKNESS,embeddedOpaque,prevShift))
            return PSR_TIR_PREVIOUS_SOLVE;
        result.geometry=unfolded;
        result.geometry.position-=axis*shift;
        result.geometry.previousPosition-=axis*prevShift;
        if (!psrProjectionValid(worldPush.curViewProj,worldPush.prevViewProj,result.geometry,worldPush.camDelta,size))
            return PSR_TIR_CLIP;
        result.roughness=clamp(payloadRoughness(),0.0,1.0);
        result.diffuse=filter*float3(payload.albedo)*(1.0-clamp(payloadMetalness(),0.0,1.0));
        result.specular=filter*rrSpecularAlbedo(payload.f0,result.roughness,
                dot(normalize(float3(payload.normal)),-outgoing));
        curIncoming=result.geometry.position-curEye;
        prevIncoming=result.geometry.previousPosition-prevEye;
    }
    if (!all(isfinite(result.diffuse)) || !all(isfinite(result.specular))
            || !all(isfinite(result.geometry.normal))) return PSR_INVALID_GEOMETRY;
    if (tirCount==1u && !embeddedOpaque) {
        TirPlanePath current;
        if (dot(normalize(curIncoming),incidentDir)<=0.999
                || !tirPlanePath(curEye,curIncoming,entryLocal,axis,tirLocal,tirNormal,thickness,ior,current)
                // The real trace uses a normal bias; allow a small positional tolerance.
                || length(current.entry-entryLocal)>0.02
                || length(current.bounce-tirLocal)>0.02
                || length(current.exit-(exitPoint-worldPush.camOffset))>0.02)
            return PSR_TIR_CURRENT_PATH;
        if (!sameOpticalInput) {
            TirPlanePath previous;
            if (!tirPlanePath(prevEye,prevIncoming,entryLocal,axis,tirLocal,tirNormal,thickness,ior,previous))
                return PSR_TIR_PREVIOUS_PATH;
            if (length(prevEye-curEye)>0.00001 && !validateTirPrevious(prevEye,prevIncoming,previous,
                    entryNormal,tirNormal,exitNormal,ior,terminalPoint,result.sky,coneWidth,coneSpread))
                return PSR_TIR_PREVIOUS_VISIBILITY;
        }
    }
    return PSR_APPLIED;
}

// Iterative optical guide walk behind one or more foreground parallel glass slabs.
// Handles [Glass 1..K] -> [Mirror | Glass Reflection | Parallel Slab | Single-Bounce TIR | Terminal Wedge]* -> Opaque/Sky.
// Caller restores the original payload and retains the old tuple on failure.
public uint resolveTransmittedMirrorGuide(float3 entry, float3 axis, float thickness, float ior,
        float3 filter, float3 ro, float3 direction, float coneWidth, float coneSpread,
        uint remaining, float2 size, out TransmittedMirrorGuide result, bool allowStartGlass = false) {
    result = {};
    PsrMirrorChain chain = emptyPsrChain();
    chain.weight = filter;
    PsrSlabStack slabs = emptyPsrSlabStack();
    if (!pushPsrSlab(slabs, entry, entry, axis, thickness, ior)) return PSR_GLASS_PROJECTION;
    uint psrOpts = uint(worldPush.fogFeatures.w);
    bool usedGlass = false;

    [loop] for (uint step = 0u; step <= PSR_MAX_MIRRORS; step++) {
        if (!all(isfinite(chain.weight)) || any(chain.weight < 0.0)) return PSR_INVALID_GEOMETRY;
        if (payload.hitT >= 0.0 && (payload.flags & PAYLOAD_FIRST_PERSON) != 0u) return PSR_GLASS_ENTRY;

        // Delta metal mirror hit.
        if (payload.hitT > 0.0 && psrActualPrimaryReason(false, true, 1u) == PSR_APPLIED) {
            if (remaining == 0u || chain.count >= psrMirrorLimit()) return PSR_GLASS_BUDGET;
            float3 hit = ro + direction * payload.hitT;
            PsrActualMirror mirror = captureActualMirror(hit, direction);
            appendPsrMirror(chain, mirror);
            if (chain.count > psrMirrorLimit()) return PSR_INVALID_GEOMETRY;
            direction = reflect(direction, mirror.normal);
            ro = hit + mirror.normal * SURF_BIAS;
            traceGuide(CULL_SECONDARY, ro, 0.0, direction, 10000.0, coneWidth, coneSpread);
            coneWidth = max(coneWidth + coneSpread * max(payload.hitT, 0.0), RAY_CONE_MIN_WIDTH);
            remaining--;
            continue;
        }

        // Additional stained glass block encountered directly behind Glass 1 (allowStartGlass)
        // or behind 1..N mirrors (chain.count > 0).
        if ((chain.count > 0u || allowStartGlass) && psrGlassEnabled()
                && payload.hitT > 0.0 && payloadMaterial() == MATERIAL_DIELECTRIC
                && payloadDielectricEntering()
                && all(isfinite(float3(payload.normal)))
                && dot(float3(payload.normal), float3(payload.normal)) > 0.25
                && all(isfinite(float3(payload.motionPrev)))
                && all(abs(float3(payload.motionPrev)) <= 0.0001)) {
            float ior2 = payloadIor();
            float trans2 = payloadTransmission();
            if (!isfinite(ior2) || ior2 < 1.0 || ior2 > 3.0 || !isfinite(trans2)
                    || !all(isfinite(float3(payload.albedo)))) return PSR_INVALID_GEOMETRY;
            float3 entry2 = ro + direction * payload.hitT;
            float3 n2 = normalize(float3(payload.normal));
            float cosI2 = dot(-direction, n2);
            if (cosI2 <= 0.0) return PSR_GLASS_ENTRY;
            float F2 = fresnelDielectric(cosI2, 1.0, ior2);
            uint mode2 = psrGlassDominantMode(F2);
            coneWidth = max(coneWidth + coneSpread * payload.hitT, RAY_CONE_MIN_WIDTH);
            bool reflectGlass2 = (mode2 == 2u);
            bool embeddedTerminal2 = false;

            if (mode2 == 1u) {
                if (remaining < 2u) return PSR_GLASS_BUDGET;
                float3 inside2 = refract(direction, n2, 1.0 / ior2);
                if (dot(inside2, inside2) <= 0.25) return PSR_GLASS_NORMAL;
                inside2 = normalize(inside2);
                float3 ext2 = volumeExtinction(float3(payload.albedo), trans2);
                float3 entry2Local = entry2 - worldPush.camOffset;
                float3 insideOrigin2 = offsetSurfaceOrigin(entry2, n2, inside2, INSET_TRANSMIT_BIAS);
                float insideCone2 = coneWidth;
                float insideLen2 = 0.0;
                PsrMirrorChain tirChain2 = emptyPsrChain();
                bool handledInside2 = false;

                [loop] for (uint tirBounce2 = 0u; tirBounce2 <= 4u; ++tirBounce2) {
                    traceGuide(CULL_SECONDARY, insideOrigin2, 0.0, inside2, 10000.0, insideCone2, coneSpread);
                    if (payload.hitT <= 0.0) return PSR_GLASS_EXIT;
                    insideLen2 += payload.hitT;
                    insideCone2 = max(insideCone2 + coneSpread * payload.hitT, RAY_CONE_MIN_WIDTH);

                    if (payloadMaterial() == MATERIAL_OPAQUE) {
                        if ((payload.flags & PAYLOAD_FIRST_PERSON) != 0u) return PSR_GLASS_ENTRY;
                        uint endReason2 = psrActualEndpointReason(true, isDeltaAlpha(payloadRoughness()),
                                payloadEmission(), payloadSss(), float3(payload.normal));
                        if (!actualPsrApplied(endReason2)) return endReason2;
                        float3 hitLocal2 = (insideOrigin2 + inside2 * payload.hitT) - worldPush.camOffset;
                        float3 unfoldedLocal2 = mul(tirChain2.linear, hitLocal2) + tirChain2.offset;
                        float embeddedDepth2 = dot(unfoldedLocal2 - entry2Local, -n2);
                        if (!isfinite(embeddedDepth2) || embeddedDepth2 <= 0.0001
                                || embeddedDepth2 > PSR_MAX_GLASS_THICKNESS) return PSR_GLASS_EXIT;
                        float3 filter2 = (1.0 - F2) * exp(-ext2 * insideLen2);
                        float transLum2 = dot(filter2, float3(0.2126, 0.7152, 0.0722));
                        if (!all(isfinite(filter2))) return PSR_GLASS_ABSORPTION;
                        if (transLum2 < F2) {
                            if (transLum2 <= 0.01 && F2 < 0.08) return PSR_GLASS_ABSORPTION;
                            reflectGlass2 = true;
                            handledInside2 = true;
                            break;
                        }
                        float3 axis2 = normalize(mul(chain.linear, -n2));
                        float3 curEntry2 = mul(chain.linear, entry2Local) + chain.offset;
                        float3 prevEntry2 = mul(chain.linear, entry2Local) + chain.previousOffset;
                        if (!pushPsrSlab(slabs, curEntry2, prevEntry2, axis2, embeddedDepth2, ior2))
                            return PSR_GLASS_PROJECTION;
                        composePsrChain(chain, tirChain2);
                        chain.weight *= filter2;
                        usedGlass = true;
                        ro = insideOrigin2;
                        direction = inside2;
                        embeddedTerminal2 = true;
                        handledInside2 = true;
                        break;
                    }

                    if (payloadMaterial() != MATERIAL_DIELECTRIC || payloadDielectricEntering()
                            || (payload.flags & (PAYLOAD_FIRST_PERSON | PAYLOAD_DIELECTRIC_OUTSIDE_WATER)) != 0u
                            || any(abs(float3(payload.motionPrev)) > 0.0001)
                            || !all(isfinite(float3(payload.normal)))
                            || dot(float3(payload.normal), float3(payload.normal)) <= 0.25
                            || abs(payloadIor() - ior2) > 0.002) return PSR_GLASS_EXIT;

                    float3 exit2N = normalize(float3(payload.normal));
                    float3 exit2Pos = insideOrigin2 + inside2 * payload.hitT;
                    float3 dir2 = refract(inside2, exit2N, ior2);

                    if (dot(dir2, dir2) <= 0.25) {
                        if ((psrOpts & 512u) == 0u) return PSR_GLASS_NORMAL;
                        if (tirBounce2 >= 4u || remaining < tirBounce2 + 3u) return PSR_GLASS_BUDGET;
                        appendPsrTirPlane(tirChain2, exit2Pos - worldPush.camOffset, exit2N);
                        if (tirChain2.count > psrMirrorLimit()) return PSR_INVALID_GEOMETRY;
                        inside2 = normalize(reflect(inside2, exit2N));
                        insideOrigin2 = offsetSurfaceOrigin(exit2Pos, exit2N, inside2, SURF_BIAS);
                        continue;
                    }

                    // Subcase B: Terminal 90-degree wedge exit on Glass K (low-IOR glass/ice).
                    if (tirBounce2 == 0u && dot(exit2N, n2) < 0.9999) {
                        if ((psrOpts & 1024u) == 0u) return PSR_GLASS_NORMAL;
                        float Fexit2 = fresnelDielectric(clamp(dot(-inside2, exit2N), 0.0, 1.0), ior2, 1.0);
                        if (psrGlassDominantMode(Fexit2) != 1u) return PSR_GLASS_MIXED;
                        float3 out2 = normalize(dir2);
                        float3 filter2 = (1.0 - F2) * (1.0 - Fexit2) * exp(-ext2 * insideLen2);
                        float transLum2 = dot(filter2, float3(0.2126, 0.7152, 0.0722));
                        if (!all(isfinite(filter2))) return PSR_GLASS_ABSORPTION;
                        if (transLum2 < F2) {
                            if (transLum2 <= 0.01 && F2 < 0.08) return PSR_GLASS_ABSORPTION;
                            reflectGlass2 = true;
                            handledInside2 = true;
                            break;
                        }
                        float3 outOrigin2 = offsetSurfaceOrigin(exit2Pos, exit2N, out2, INSET_TRANSMIT_BIAS);
                        traceGuide(CULL_SECONDARY, outOrigin2, 0.0, out2, 10000.0, insideCone2, coneSpread);
                        chain.weight *= filter2;
                        float3 curEye, prevEye;
                        if (!glassProjectionEye(worldPush.curViewProj, curEye)
                                || !glassProjectionEye(worldPush.prevViewProj, prevEye)) return PSR_GLASS_PROJECTION;
                        float3 exit2Local = exit2Pos - worldPush.camOffset;
                        float3 vP0Cur = mul(chain.linear, entry2Local) + chain.offset;
                        float3 vP0Prev = mul(chain.linear, entry2Local) + chain.previousOffset;
                        float3 vN0 = normalize(mul(chain.linear, n2));
                        float3 vP1Cur = mul(chain.linear, exit2Local) + chain.offset;
                        float3 vP1Prev = mul(chain.linear, exit2Local) + chain.previousOffset;
                        float3 vN1 = normalize(mul(chain.linear, exit2N));
                        float3 vIncoming = normalize(mul(chain.linear, direction));
                        float3 vOutgoing = normalize(mul(chain.linear, out2));
                        float3 vRayOrigin = mul(chain.linear, ro - worldPush.camOffset) + chain.offset;
                        float3 shiftedEye = vRayOrigin - vIncoming * dot(vRayOrigin - curEye, vIncoming);
                        float3 shiftedPrevEye = (prevEye - worldPush.camDelta) + (shiftedEye - curEye);
                        WedgePath curPath2, prevPath2;
                        if (!wedgeForward(shiftedEye, vIncoming, vP0Cur, vN0, vP1Cur, vN1, ior2, curPath2)
                                || length(curPath2.entry - vP0Cur) > 0.005 || length(curPath2.exit - vP1Cur) > 0.005)
                            return PSR_GLASS_PROJECTION;
                        float3 prevIncoming2;
                        if (payload.hitT < 0.0) {
                            if (dot(curPath2.outgoing, vOutgoing) < 0.999999
                                    || !wedgeSkyInverse(shiftedPrevEye, vOutgoing, vP0Prev, vN0, vP1Prev, vN1,
                                            ior2, prevIncoming2, prevPath2)) return PSR_GLASS_PROJECTION;
                            float4 c = mul(worldPush.curViewProj, float4(vIncoming, 0.0));
                            float4 p = mul(worldPush.prevViewProj, float4(prevIncoming2, 0.0));
                            if (!all(isfinite(c)) || !all(isfinite(p)) || c.w <= 0.0 || p.w <= 0.0) return PSR_GLASS_PROJECTION;
                            float2 mv = (p.xy / p.w - c.xy / c.w) * 0.5 * size;
                            if (!all(isfinite(mv)) || any(abs(mv) > 65504.0)) return PSR_GLASS_PROJECTION;
                            result.physicalPosition = outOrigin2 - worldPush.camOffset + out2 * 1.0e6;
                            result.geometry.position = vIncoming;
                            result.geometry.previousPosition = prevIncoming2;
                            result.geometry.normal = float3(0);
                            result.roughness = 1.0;
                            result.diffuse = chain.weight * SKY_DIFF_ALBEDO;
                            result.specular = chain.weight * SKY_SPEC_ALBEDO;
                            result.sky = true;
                            return PSR_APPLIED_GLASS_TRANSMISSION;
                        }
                        if ((payload.flags & PAYLOAD_FIRST_PERSON) != 0u) return PSR_GLASS_ENTRY;
                        uint reason2 = psrActualEndpointReason(payloadMaterial() == MATERIAL_OPAQUE,
                                isDeltaAlpha(payloadRoughness()), payloadEmission(), payloadSss(), float3(payload.normal));
                        if (!actualPsrApplied(reason2)) return reason2;
                        float3 hit2 = outOrigin2 - worldPush.camOffset + out2 * payload.hitT;
                        result.physicalPosition = hit2;
                        result.physicalMotion = payload.motionPrev;
                        PsrVirtualGeometry vEnd2 = unfoldPsrChain(chain, hit2, float3(payload.motionPrev), float3(payload.normal));
                        float3 delta2 = vEnd2.position - curPath2.exit;
                        if (dot(delta2, curPath2.outgoing) <= 0.0 || length(normalize(delta2) - curPath2.outgoing) > 0.002)
                            return PSR_GLASS_PROJECTION;
                        if (!wedgeInverse(shiftedPrevEye, vEnd2.previousPosition, vIncoming, vP0Prev, vN0,
                                vP1Prev, vN1, ior2, prevIncoming2, prevPath2)) return PSR_GLASS_PROJECTION;
                        float d0 = length(curPath2.entry - shiftedEye) + length(curPath2.exit - curPath2.entry) / ior2 + length(delta2);
                        float d1 = length(prevPath2.entry - shiftedPrevEye) + length(prevPath2.exit - prevPath2.entry) / ior2
                                + length(vEnd2.previousPosition - prevPath2.exit);
                        result.geometry.position = curEye + vIncoming * d0;
                        result.geometry.previousPosition = (prevEye - worldPush.camDelta) + prevIncoming2 * d1;
                        result.geometry.normal = vEnd2.normal;
                        if (!all(isfinite(result.geometry.normal))
                                || !psrProjectionValid(worldPush.curViewProj, worldPush.prevViewProj,
                                        result.geometry, worldPush.camDelta, size)) return PSR_GLASS_PROJECTION;
                        result.roughness = clamp(payloadRoughness(), 0.0, 1.0);
                        result.diffuse = chain.weight * float3(payload.albedo) * (1.0 - clamp(payloadMetalness(), 0.0, 1.0));
                        result.specular = chain.weight * rrSpecularAlbedo(payload.f0, result.roughness,
                                dot(normalize(float3(payload.normal)), -out2));
                        if (!all(isfinite(result.diffuse)) || !all(isfinite(result.specular))) return PSR_INVALID_GEOMETRY;
                        return PSR_APPLIED_GLASS_TRANSMISSION;
                    }

                    // Subcase C: Parallel exit (0 TIR) or unfolded 1..4-bounce orthogonal TIR exit on Glass K.
                    if (dot(mul(tirChain2.linear, exit2N), n2) <= 0.9999) return PSR_GLASS_NORMAL;
                    float3 out2 = normalize(dir2);
                    if (dot(mul(tirChain2.linear, out2), direction) <= 0.9999) return PSR_GLASS_NORMAL;
                    float3 unfoldedExit2 = mul(tirChain2.linear, exit2Pos - worldPush.camOffset) + tirChain2.offset;
                    float thick2 = dot(unfoldedExit2 - entry2Local, -n2);
                    if (!isfinite(thick2) || thick2 <= 0.0001 || thick2 > PSR_MAX_GLASS_THICKNESS)
                        return PSR_GLASS_EXIT;
                    float Fexit2 = fresnelDielectric(clamp(dot(-inside2, exit2N), 0.0, 1.0), ior2, 1.0);
                    if (psrGlassDominantMode(Fexit2) != 1u) {
                        reflectGlass2 = true;
                        handledInside2 = true;
                        break;
                    }
                    float3 filter2 = (1.0 - F2) * (1.0 - Fexit2) * exp(-ext2 * insideLen2);
                    float transLum2 = dot(filter2, float3(0.2126, 0.7152, 0.0722));
                    if (!all(isfinite(filter2))) return PSR_GLASS_ABSORPTION;
                    if (transLum2 < F2) {
                        if (transLum2 <= 0.01 && F2 < 0.08) return PSR_GLASS_ABSORPTION;
                        reflectGlass2 = true;
                        handledInside2 = true;
                        break;
                    }
                    float3 axis2 = normalize(mul(chain.linear, -n2));
                    float3 curEntry2 = mul(chain.linear, entry2Local) + chain.offset;
                    float3 prevEntry2 = mul(chain.linear, entry2Local) + chain.previousOffset;
                    if (!pushPsrSlab(slabs, curEntry2, prevEntry2, axis2, thick2, ior2))
                        return PSR_GLASS_PROJECTION;
                    composePsrChain(chain, tirChain2);
                    chain.weight *= filter2;
                    usedGlass = true;
                    coneWidth = insideCone2;
                    direction = out2;
                    ro = offsetSurfaceOrigin(exit2Pos, exit2N, direction, INSET_TRANSMIT_BIAS);
                    traceGuide(CULL_SECONDARY, ro, 0.0, direction, 10000.0, coneWidth, coneSpread);
                    remaining -= (2u + tirBounce2);
                    handledInside2 = true;
                    break;
                }
                if (!handledInside2) return PSR_GLASS_EXIT;
                if (!reflectGlass2 && !embeddedTerminal2) continue;
            }

            if (reflectGlass2) {
                if (remaining == 0u || chain.count >= psrMirrorLimit()) return PSR_GLASS_BUDGET;
                PsrActualMirror glassMirror;
                glassMirror.position = entry2 - worldPush.camOffset;
                glassMirror.normal = n2;
                glassMirror.motion = float3(0);
                glassMirror.weight = float3(F2);
                appendPsrMirror(chain, glassMirror);
                if (chain.count > psrMirrorLimit()) return PSR_INVALID_GEOMETRY;
                usedGlass = true;
                direction = reflect(direction, n2);
                ro = offsetSurfaceOrigin(entry2, n2, direction, SURF_BIAS);
                traceGuide(CULL_SECONDARY, ro, 0.0, direction, 10000.0, coneWidth, coneSpread);
                coneWidth = max(coneWidth + coneSpread * max(payload.hitT, 0.0), RAY_CONE_MIN_WIDTH);
                remaining--;
                continue;
            }
            if (!embeddedTerminal2) return PSR_GLASS_MIXED;
        }

        if (chain.count == 0u && !usedGlass) return PSR_PRIMARY_UNSUPPORTED;
        if (payload.hitT < 0.0) {
            result.physicalPosition = ro - worldPush.camOffset + direction * 1.0e6;
            float3 sky = mul(chain.linear, normalize(direction));
            float4 cur = mul(worldPush.curViewProj, float4(sky, 0.0));
            float4 prev = mul(worldPush.prevViewProj, float4(sky, 0.0));
            if (!all(isfinite(cur)) || !all(isfinite(prev)) || cur.w <= 0.0 || prev.w <= 0.0)
                return PSR_GLASS_PROJECTION;
            float2 mv = (prev.xy / prev.w - cur.xy / cur.w) * 0.5 * size;
            if (!all(isfinite(mv)) || any(abs(mv) > 65504.0)) return PSR_GLASS_PROJECTION;
            result.geometry.position = sky;
            result.geometry.previousPosition = sky;
            result.geometry.normal = float3(0);
            result.roughness = 1.0;
            result.diffuse = chain.weight * SKY_DIFF_ALBEDO;
            result.specular = chain.weight * SKY_SPEC_ALBEDO;
            result.sky = true;
            return usedGlass ? PSR_APPLIED_GLASS_TRANSMISSION : PSR_APPLIED_SKY;
        }
        uint reason = psrActualEndpointReason(payloadMaterial() == MATERIAL_OPAQUE,
                isDeltaAlpha(payloadRoughness()), payloadEmission(), payloadSss(), float3(payload.normal));
        if (!actualPsrApplied(reason)) return reason;
        float3 curEye, prevEye;
        if (!glassProjectionEye(worldPush.curViewProj, curEye)
                || !glassProjectionEye(worldPush.prevViewProj, prevEye)) return PSR_GLASS_PROJECTION;
        float3 hit = ro - worldPush.camOffset + direction * payload.hitT;
        result.physicalPosition = hit;
        result.physicalMotion = payload.motionPrev;
        PsrVirtualGeometry unfolded = unfoldPsrChain(chain, hit, float3(payload.motionPrev), float3(payload.normal));
        if (!all(isfinite(unfolded.normal))
                || !applyPsrSlabStack(slabs, curEye, prevEye - worldPush.camDelta, unfolded)
                || !psrProjectionValid(worldPush.curViewProj, worldPush.prevViewProj,
                        unfolded, worldPush.camDelta, size)) return PSR_GLASS_PROJECTION;
        result.geometry = unfolded;
        result.roughness = clamp(payloadRoughness(), 0.0, 1.0);
        result.diffuse = chain.weight * float3(payload.albedo) * (1.0 - clamp(payloadMetalness(), 0.0, 1.0));
        result.specular = chain.weight * rrSpecularAlbedo(payload.f0, result.roughness,
                dot(normalize(float3(payload.normal)), -direction));
        if (!all(isfinite(result.diffuse)) || !all(isfinite(result.specular))) return PSR_INVALID_GEOMETRY;
        return usedGlass ? PSR_APPLIED_GLASS_TRANSMISSION : reason;
    }
    return PSR_GLASS_BUDGET;
}
#endif

public static const uint PSR_TIR_PREVIOUS_PATH=28u;

// This reason is emitted after the finite current guide and both projections
// have passed validation. The predicted previous optical path did not exist.
public bool keepCurrentTirGuide(uint options, uint reason, bool sky) {
    return (options & 6144u) == 4096u && reason == PSR_TIR_PREVIOUS_PATH && !sky;
}

// Deliberately narrow first experiment: mark only the measured TIR
// previous-path mismatch, not arbitrary solver errors or all glass pixels.
public float glassDisocclusionMask(uint options,uint reason) {
    return (options&4096u)!=0u && reason==PSR_TIR_PREVIOUS_PATH ? 1.0 : 0.0;
}

#ifdef CAUSTICA_PSR
public bool staticWedgeExit(float3 entryNormal, float ior) {
    float3 normal = float3(payload.normal);
    return payload.hitT > 0.0 && payloadMaterial() == MATERIAL_DIELECTRIC
            && !payloadDielectricEntering() && (payload.flags & PAYLOAD_FIRST_PERSON) == 0u
            && (payload.flags & PAYLOAD_DIELECTRIC_OUTSIDE_WATER) == 0u
            && all(isfinite(float3(payload.motionPrev))) && all(abs(float3(payload.motionPrev)) <= 0.0001)
            && isfinite(payloadIor()) && abs(payloadIor()-ior) <= 0.002
            && all(isfinite(normal)) && dot(normal,normal) > 0.25
            && dot(normalize(normal),entryNormal) < 0.9999;
}
#endif

// Resolve the guide behind the first interface. If a distant-water transmission misses, share
// the validated straight-through direction with the queued radiance continuation.
public void resolveTransmissionGuide(float3 surfacePos, inout float3 transmittedDir,
                              float3 previousTransmittedDir,
                              float3 surfaceBiasNormal, float3 mappedEntryFace, MediumStack medium, float rayBias,
                              float rayConeWidth, float rayConeSpread, float3 guideFilter,
                              bool firstPerson, float3 distantWaterFallbackDirection,
                              bool directGlass, float3 incidentDir) {
    if (dot(transmittedDir, transmittedDir) <= 0.0) return;

    float3 direction = normalize(transmittedDir);
    bool previousOpticalValid = dot(previousTransmittedDir, previousTransmittedDir) > 0.0;
    float3 previousDirection = previousOpticalValid
            ? normalize(previousTransmittedDir) : direction;
    float3 ro = dielectricOrigin(surfacePos,surfaceBiasNormal,mappedEntryFace,direction,rayBias);
    float3 previousRo = dielectricOrigin(surfacePos,surfaceBiasNormal,mappedEntryFace,previousDirection,rayBias);
    // Reuse the existing transmission walk: only the accepted single static
    // parallel slab gets an apparent-depth correction, with no extra trace.
#ifdef CAUSTICA_PSR
    bool slabCandidate=directGlass;
    bool slabClosed=false;
    // A diagnostic stays visible even when the old transmission walk succeeds.
    if (directGlass) gv_psrReason=PSR_GLASS_EXIT;
    float slabIor=medium.current.ior;
    float slabThickness=0.0;
    float3 slabAxis=-surfaceBiasNormal;
    float slabExitF=0.0;
    bool wedgeClosed=false;
    float3 wedgeExit=float3(0),wedgeNormal=float3(0);
#ifdef CAUSTICA_FG_MIRROR
    bool fgSlabCandidate = !directGlass && gv_fgDielectric && !gv_fgDielectricWater
            && mediumIsAir(medium.outer) && !firstPerson
            && isfinite(slabIor) && slabIor >= 1.0 && slabIor <= 3.0;
    bool fgSlabClosed = false;
    float fgSlabThickness = 0.0;
#endif
#endif

    // The camera interface consumed bounce 0; the remaining configured bounce budget is the natural
    // cap for deterministic guide crossings too.
    uint mask = CULL_PRIMARY | (firstPerson ? CULL_FIRST_PERSON : 0u);
    for (uint crossing = 0u; crossing < worldPush.maxBounces; ++crossing) {
        uint traceMask = mask;
        float traceMin = RAY_TMIN;
        if (crossing == 0u && dot(mappedEntryFace,mappedEntryFace)>0.5)
            direction = octDecode(unpackUnorm16x2(packUnorm16x2(octEncode(direction))));
#ifdef CAUSTICA_PSR
        if (directGlass && crossing == 0u && (uint(worldPush.fogFeatures.w) & 512u) != 0u) {
            // The first TIR probe starts at the same inset origin as the queued radiance ray.
            // Match its stored direction and bounds so a nearby side face remains reachable.
            direction = octDecode(unpackUnorm16x2(packUnorm16x2(octEncode(direction))));
            traceMask = CULL_SECONDARY;
            traceMin = 0.0;
        }
#endif
        traceCameraContinuationGuide(traceMask, ro, traceMin, direction, 10000.0,
                rayConeWidth, rayConeSpread);
#ifdef CAUSTICA_PSR
        bool alignWedge = directGlass && crossing == 0u && (uint(worldPush.fogFeatures.w) & 1024u) != 0u
                && mediumIsAir(medium.outer) && staticWedgeExit(surfaceBiasNormal, slabIor);
        if (alignWedge && (uint(worldPush.fogFeatures.w) & 512u) == 0u) {
            // Identify the finite wedge with the original ray. The guarded
            // retry preserves the mask and minimum distance and accepts only
            // a nearby hit with the same exit plane and transmission mode.
            float3 normal = normalize(float3(payload.normal));
            float incidence = clamp(dot(-direction, normal), 0.0, 1.0);
            if (psrGlassMode(fresnelDielectric(incidence, slabIor, 1.0)) == 1u) {
                float3 queued = octDecode(unpackUnorm16x2(packUnorm16x2(octEncode(direction))));
                if (any(queued != direction)) {
                    Payload original = payload;
                    float3 originalPoint = ro + direction * payload.hitT;
                    traceCameraContinuationGuide(traceMask, ro, traceMin, queued, 10000.0,
                            rayConeWidth, rayConeSpread);
                    float3 displacement = ro + queued * payload.hitT - originalPoint;
                    alignWedge = staticWedgeExit(surfaceBiasNormal, slabIor)
                            && dot(normal, normalize(float3(payload.normal))) > 0.99999
                            && length(displacement) < 0.005 && abs(dot(displacement, normal)) < 0.0001
                            && psrGlassMode(fresnelDielectric(clamp(dot(-queued, normal),0.0,1.0),slabIor,1.0)) == 1u;
                    if (alignWedge) direction = queued;
                    else payload = original;
                }
            }
        }
#endif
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
#ifdef CAUSTICA_FG_MIRROR
        if (crossing == 0u && gv_fgDielectric && !gv_fgDielectricWater) {
            float oneMinusF = 1.0 - clamp(gv_fgDielectricF, 0.0, 1.0);
            float approxTrans = dot(guideFilter, float3(0.2126, 0.7152, 0.0722)) * oneMinusF * oneMinusF;
            gv_fgGlassReflDominant = gv_fgDielectricF >= 0.50
                    || (gv_fgDielectricF >= 0.20 && approxTrans <= 0.5 * gv_fgDielectricF);
        }
#endif
        if (payload.hitT <= 0.0) {
            float3 endpoint = ro + direction * 1.0e6;
            float3 previousEndpoint = previousRo + previousDirection * 1.0e6;
            if (!previousOpticalValid) previousEndpoint = endpoint;
#ifdef CAUSTICA_PSR
            if (wedgeClosed && crossing==1u) {
                Payload savedWedgePayload=payload;
                PsrVirtualGeometry geometry;
                uint reason=resolveWedgeGeometry(surfacePos-worldPush.camOffset,surfaceBiasNormal,
                        wedgeExit,wedgeNormal,slabIor,incidentDir,float3(0),float3(0),true,direction,
                        float2(DispatchRaysDimensions().xy),rayConeWidth,rayConeSpread,geometry);
                payload=savedWedgePayload;
                gv_psrReason=reason;
#ifdef CAUSTICA_FG_MIRROR
                gv_fgTransExplicit = true;
                if (actualPsrApplied(reason) || reason == PSR_WEDGE_VISIBILITY) {
                    captureFgVirtualProjection(geometry, true, float2(DispatchRaysDimensions().xy));
                }
#endif
                if (glassEdgePhysicalFallback(uint(worldPush.fogFeatures.w),reason)) return;
                if (actualPsrApplied(reason)) {
                    captureTransmissionProjection(endpoint-worldPush.camOffset,
                            previousEndpoint-worldPush.camOffset,float3(0));
                    setVirtualTransmissionGuide(geometry.position,geometry.previousPosition,true,
                            float3(0),1.0,guideFilter*SKY_DIFF_ALBEDO);
                    gv_directGlassApplied=true; gv_wedgeApplied=true;
                    return;
                }
            }
            if (slabClosed && crossing==1u) {
                gv_psrReason=PSR_GLASS_PROJECTION;
                float4 cur=mul(worldPush.curViewProj,float4(direction,0.0));
                float4 prev=mul(worldPush.prevViewProj,float4(direction,0.0));
                if (all(isfinite(cur)) && all(isfinite(prev)) && cur.w>0.0 && prev.w>0.0) {
                    float2 mv=(prev.xy/prev.w-cur.xy/cur.w)*0.5*float2(DispatchRaysDimensions().xy);
                    if (all(isfinite(mv)) && all(abs(mv)<=65504.0)) {
                        captureTransmissionProjection(endpoint-worldPush.camOffset,
                                previousEndpoint-worldPush.camOffset,float3(0));
                        setVirtualTransmissionGuide(direction,direction,true,float3(0),1.0,
                                guideFilter*SKY_DIFF_ALBEDO);
                        gv_directGlassApplied=true;
                        return;
                    }
                }
            }
#ifdef CAUSTICA_FG_MIRROR
            if (fgSlabClosed && crossing == 1u && !gv_fgTransExplicit) {
                PsrVirtualGeometry fgSky;
                fgSky.position = direction;
                fgSky.previousPosition = direction;
                fgSky.normal = float3(0);
                captureFgVirtualProjection(fgSky, true, float2(DispatchRaysDimensions().xy));
            } else if (gv_fgDielectric && !gv_fgDielectricWater && !gv_fgTransExplicit
                    && (wedgeClosed || dot(direction, incidentDir) < 0.9999)) {
                gv_fgTransExplicit = true;
            }
#endif
#endif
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
            if (!previousOpticalValid) previousInterfacePos = interfacePos;
#ifdef CAUSTICA_PSR
            if (directGlass && crossing==0u && material==MATERIAL_OPAQUE
                    && (payload.flags & PAYLOAD_FIRST_PERSON)==0u) {
                float embeddedDepth=dot(interfacePos-surfacePos,slabAxis);
                PsrVirtualGeometry embGeom;
                if (embeddedDepth>0.0001 && embeddedDepth<=PSR_MAX_GLASS_THICKNESS
                        && directGlassGeometryEx(worldPush.curViewProj,worldPush.prevViewProj,worldPush.camDelta,
                                surfacePos-worldPush.camOffset,interfacePos-worldPush.camOffset,
                                float3(payload.motionPrev),slabAxis,embeddedDepth,slabIor,
                                float3(payload.normal),float2(DispatchRaysDimensions().xy),
                                PSR_MAX_GLASS_THICKNESS,true,embGeom)) {
                    captureTransmissionProjection(interfacePos-worldPush.camOffset,
                            previousInterfacePos-worldPush.camOffset,payload.motionPrev);
                    setVirtualTransmissionGuide(embGeom.position,embGeom.previousPosition,false,
                            embGeom.normal,endpointRoughness,guideFilter*endpointAlbedo);
                    gv_directGlassApplied=true;
                    return;
                }
            }
            if (wedgeClosed && crossing==1u && material==MATERIAL_OPAQUE
                    && (payload.flags&PAYLOAD_FIRST_PERSON)==0u && !isDeltaAlpha(payloadRoughness())
                    && all(isfinite(float3(payload.motionPrev))) && all(abs(float3(payload.motionPrev))<=0.0001)
                    && all(isfinite(float3(payload.normal))) && dot(float3(payload.normal),float3(payload.normal))>0.25) {
                Payload savedWedgePayload=payload;
                PsrVirtualGeometry geometry;
                uint reason=resolveWedgeGeometry(surfacePos-worldPush.camOffset,surfaceBiasNormal,
                        wedgeExit,wedgeNormal,slabIor,incidentDir,interfacePos-worldPush.camOffset,
                        float3(payload.normal),false,float3(0),float2(DispatchRaysDimensions().xy),
                        rayConeWidth,rayConeSpread,geometry);
                payload=savedWedgePayload;
                gv_psrReason=reason;
#ifdef CAUSTICA_FG_MIRROR
                gv_fgTransExplicit = true;
                if (actualPsrApplied(reason) || reason == PSR_WEDGE_VISIBILITY) {
                    captureFgVirtualProjection(geometry, false, float2(DispatchRaysDimensions().xy));
                }
#endif
                if (glassEdgePhysicalFallback(uint(worldPush.fogFeatures.w),reason)) return;
                if (actualPsrApplied(reason)) {
                    captureTransmissionProjection(interfacePos-worldPush.camOffset,
                            previousInterfacePos-worldPush.camOffset,payload.motionPrev);
                    setVirtualTransmissionGuide(geometry.position,geometry.previousPosition,false,
                            geometry.normal,endpointRoughness,guideFilter*endpointAlbedo);
                    gv_directGlassApplied=true; gv_wedgeApplied=true;
                    return;
                }
            }
            if (slabClosed && crossing==1u && material==MATERIAL_OPAQUE
                    && (payload.flags & PAYLOAD_FIRST_PERSON)==0u) {
                if ((uint(worldPush.fogFeatures.w)&256u)!=0u
                        && psrActualPrimaryReason(false,true,1u)==PSR_APPLIED) {
                    gv_transmittedMirrorAttempted=true;
                    float entryF=gv_spec.albedo.x;
                    float3 filter=guideFilter*(1.0-entryF)*(1.0-slabExitF);
                    // Conservative dominant-transmission guard, as in reflected glass.
                    if (dot(filter,float3(0.2126,0.7152,0.0722))>0.01) {
                        Payload original=payload;
                        TransmittedMirrorGuide terminal;
                        uint reason=resolveTransmittedMirrorGuide(surfacePos-worldPush.camOffset,slabAxis,
                                slabThickness,slabIor,filter,ro,direction,rayConeWidth,rayConeSpread,
                                worldPush.maxBounces-(crossing+1u),float2(DispatchRaysDimensions().xy),terminal);
                        payload=original;
                        if (actualPsrApplied(reason)) {
#ifdef CAUSTICA_FG_MIRROR
                            if (gv_fgDielectric && !gv_fgDielectricWater) {
                                PsrVirtualGeometry fgMirrorSurf;
                                if (directGlassGeometryEx(worldPush.curViewProj,worldPush.prevViewProj,worldPush.camDelta,
                                        surfacePos-worldPush.camOffset,interfacePos-worldPush.camOffset,
                                        float3(payload.motionPrev),slabAxis,slabThickness,slabIor,
                                        float3(payload.normal),float2(DispatchRaysDimensions().xy),
                                        PSR_MAX_GLASS_THICKNESS,false,fgMirrorSurf)) {
                                    captureFgVirtualProjection(fgMirrorSurf,false,float2(DispatchRaysDimensions().xy));
                                    gv_fgBehindMirrorKey=fgMirrorPlaneKey(interfacePos,
                                            float3(payload.normal),float3(payload.motionPrev));
                                }
                            }
#endif
                            captureTransmissionProjection(terminal.physicalPosition,terminal.physicalPosition,
                                    terminal.physicalMotion);
                            setVirtualTransmissionGuide(terminal.geometry.position,terminal.geometry.previousPosition,
                                    terminal.sky,terminal.geometry.normal,terminal.roughness,terminal.diffuse);
                            gv_directGlassApplied=true;
                            gv_transmittedMirrorApplied=true;
                            gv_transmittedSpecAlbedo=terminal.specular;
                            return;
                        }
                        gv_psrReason=reason;
                    } else gv_psrReason=PSR_GLASS_ABSORPTION;
                }
                if (!gv_transmittedMirrorAttempted) gv_psrReason=PSR_GLASS_PROJECTION;
                PsrVirtualGeometry geometry;
                if (directGlassGeometryEx(worldPush.curViewProj,worldPush.prevViewProj,worldPush.camDelta,
                        surfacePos-worldPush.camOffset,interfacePos-worldPush.camOffset,
                        float3(payload.motionPrev),slabAxis,slabThickness,slabIor,float3(payload.normal),
                        float2(DispatchRaysDimensions().xy),PSR_MAX_GLASS_THICKNESS,false,geometry)) {
                    // previousPosition already contains endpoint motion, but not cameraDelta.
                    captureTransmissionProjection(interfacePos-worldPush.camOffset,
                            previousInterfacePos-worldPush.camOffset,payload.motionPrev);
                    setVirtualTransmissionGuide(geometry.position,geometry.previousPosition,false,
                            geometry.normal,endpointRoughness,guideFilter*endpointAlbedo);
                    gv_directGlassApplied=true;
                    return;
                }
            }
#ifdef CAUSTICA_FG_MIRROR
            if (fgSlabClosed && crossing == 1u && !gv_fgTransExplicit) {
                PsrVirtualGeometry fgGeom;
                if (directGlassGeometryEx(worldPush.curViewProj, worldPush.prevViewProj, worldPush.camDelta,
                        surfacePos - worldPush.camOffset, interfacePos - worldPush.camOffset,
                        float3(payload.motionPrev), slabAxis, fgSlabThickness, slabIor,
                        float3(payload.normal), float2(DispatchRaysDimensions().xy),
                        PSR_MAX_GLASS_THICKNESS, false, fgGeom)) {
                    captureFgVirtualProjection(fgGeom, false, float2(DispatchRaysDimensions().xy));
                }
            } else if (gv_fgDielectric && !gv_fgDielectricWater && !gv_fgTransExplicit
                    && (wedgeClosed || dot(direction, incidentDir) < 0.9999)) {
                gv_fgTransExplicit = true;
            }
#endif
#endif
            setTransmissionGuide(interfacePos - worldPush.camOffset,
                    previousInterfacePos - worldPush.camOffset, payload.motionPrev,
                    payload.normal, endpointRoughness, guideFilter * endpointAlbedo);
            return;
        }
        if (material != MATERIAL_WATER && material != MATERIAL_DIELECTRIC) {
#ifdef CAUSTICA_FG_MIRROR
            if (gv_fgDielectric && !gv_fgDielectricWater && !gv_fgTransExplicit
                    && (wedgeClosed || dot(direction, incidentDir) < 0.9999)) {
                gv_fgTransExplicit = true;
            }
#endif
            return;
        }

        bool isWater = material == MATERIAL_WATER;
        bool entering = payloadDielectricEntering();
        bool outsideWater = !isWater && !entering
                && (payload.flags & PAYLOAD_DIELECTRIC_OUTSIDE_WATER) != 0u;
        float3 geometricNormal = normalize(payload.normal);
        float3 mappedFace = mappedGlassFace(payload);
        if (dot(mappedFace,mappedFace)>0.5) {
            float3 raw = float3(payload.normal);
            geometricNormal = normalize(float3(roundOpticalNormalComponent(raw.x),
                    roundOpticalNormalComponent(raw.y), roundOpticalNormalComponent(raw.z)));
        }
        float3 interfaceNormal = geometricNormal;
#ifdef CAUSTICA_PSR
        // Looking through Glass 1 into a 2nd stained glass block (or chain of glass + mirrors):
        // hand off directly to resolveTransmittedMirrorGuide with allowStartGlass=true so
        // multi-glass slabs, TIR sides, wedges, and mirrors behind multiple glass blocks resolve cleanly.
        if (slabClosed && crossing == 1u && !isWater && entering && psrGlassEnabled()
                && (payload.flags & PAYLOAD_FIRST_PERSON) == 0u
                && worldPush.maxBounces > crossing + 1u) {
            float entryF = gv_spec.albedo.x;
            float3 multiFilter = guideFilter * (1.0 - entryF) * (1.0 - slabExitF);
            if (dot(multiFilter, float3(0.2126, 0.7152, 0.0722)) > 0.01) {
                Payload original = payload;
                TransmittedMirrorGuide terminal;
                uint reason = resolveTransmittedMirrorGuide(surfacePos - worldPush.camOffset, slabAxis,
                        slabThickness, slabIor, multiFilter, ro, direction, rayConeWidth, rayConeSpread,
                        worldPush.maxBounces - (crossing + 1u), float2(DispatchRaysDimensions().xy),
                        terminal, true);
                payload = original;
                if (actualPsrApplied(reason)) {
#ifdef CAUSTICA_FG_MIRROR
                    if (gv_fgDielectric && !gv_fgDielectricWater
                            && reason == PSR_APPLIED_GLASS_REFLECTION) {
                        PsrVirtualGeometry fgGlass2Surf;
                        if (directGlassGeometryEx(worldPush.curViewProj, worldPush.prevViewProj, worldPush.camDelta,
                                surfacePos - worldPush.camOffset, interfacePos - worldPush.camOffset,
                                float3(payload.motionPrev), slabAxis, slabThickness, slabIor,
                                geometricNormal, float2(DispatchRaysDimensions().xy),
                                PSR_MAX_GLASS_THICKNESS, false, fgGlass2Surf)) {
                            captureFgVirtualProjection(fgGlass2Surf, false, float2(DispatchRaysDimensions().xy));
                            gv_fgBehindMirrorKey = fgMirrorPlaneKey(interfacePos,
                                    geometricNormal, float3(payload.motionPrev));
                        }
                    }
#endif
                    captureTransmissionProjection(terminal.physicalPosition, terminal.physicalPosition,
                            terminal.physicalMotion);
                    setVirtualTransmissionGuide(terminal.geometry.position, terminal.geometry.previousPosition,
                            terminal.sky, terminal.geometry.normal, terminal.roughness, terminal.diffuse);
                    gv_directGlassApplied = true;
                    gv_transmittedMirrorApplied = true;
                    gv_transmittedSpecAlbedo = terminal.specular;
                    return;
                }
            }
        }
#ifdef CAUSTICA_FG_MIRROR
        // When foreground Glass 1 transmits into water (e.g. a lake visible through tall grass gaps)
        // or into a secondary glass block whose deep optical chain falls back (e.g. complex glass side
        // or water behind Glass 2), capture the refracted entry surface behind Glass 1 so DLSS-FG
        // tracks that real object instead of snapping back to Glass 1's close physical wall.
        if ((slabClosed || fgSlabClosed) && crossing == 1u && gv_fgDielectric && !gv_fgDielectricWater
                && !gv_fgTransExplicit) {
            float fgThick = slabClosed ? slabThickness : fgSlabThickness;
            PsrVirtualGeometry fgNextSurf;
            if (directGlassGeometryEx(worldPush.curViewProj, worldPush.prevViewProj, worldPush.camDelta,
                    surfacePos - worldPush.camOffset, interfacePos - worldPush.camOffset,
                    isWater ? float3(0.0, 0.0, 0.0) : float3(payload.motionPrev), slabAxis, fgThick, slabIor,
                    geometricNormal, float2(DispatchRaysDimensions().xy),
                    PSR_MAX_GLASS_THICKNESS, false, fgNextSurf)) {
                captureFgVirtualProjection(fgNextSurf, false, float2(DispatchRaysDimensions().xy));
            }
        }
#endif
        slabClosed=false;
        wedgeClosed=false;
#ifdef CAUSTICA_FG_MIRROR
        fgSlabClosed = false;
#endif
        if (slabCandidate && crossing==0u) {
            slabThickness=dot(interfacePos-surfacePos,slabAxis);
            if (!isWater && !entering && all(isfinite(float3(payload.normal)))
                    && dot(float3(payload.normal),float3(payload.normal))>0.25
                    && dot(geometricNormal,surfaceBiasNormal)<=0.9999)
                gv_psrReason=PSR_GLASS_NORMAL;
            slabCandidate=directGlassExitValidEx(!isWater,entering,float3(payload.normal),
                    float3(payload.motionPrev),surfaceBiasNormal,slabIor,payloadIor(),
                    slabThickness,PSR_MAX_GLASS_THICKNESS)
                    && !outsideWater
                    && mediumIsAir(medium.outer)
                    && (payload.flags & PAYLOAD_FIRST_PERSON)==0u;
        } else {
            if (directGlass && crossing>0u && slabCandidate) gv_psrReason=PSR_GLASS_EXIT;
            slabCandidate=false;
        }
#ifdef CAUSTICA_FG_MIRROR
        if (fgSlabCandidate && crossing == 0u) {
            fgSlabThickness = dot(interfacePos - surfacePos, slabAxis);
            fgSlabCandidate = directGlassExitValidEx(!isWater, entering, float3(payload.normal),
                    float3(payload.motionPrev), surfaceBiasNormal, slabIor, payloadIor(),
                    fgSlabThickness, PSR_MAX_GLASS_THICKNESS)
                    && !outsideWater
                    && mediumIsAir(medium.outer)
                    && (payload.flags & PAYLOAD_FIRST_PERSON) == 0u;
        } else {
            fgSlabCandidate = false;
        }
#endif
#endif
        bool waterWaves = (worldPush.flags & 16u) != 0u;
        float waterWaveStrength = waterWaves
                ? clamp(worldPush.waterTuning.x, 0.0, 2.0) : 0.0;
        float waterWaveDensity = worldWaterWaveDensity(worldPush.waterWaveShape);
        float waterFootprint = rayConeWidth
                / max(abs(dot(-direction, geometricNormal)), 0.2);
        float previousWaterFootprint = rayConeWidth
                / max(abs(dot(-previousDirection, geometricNormal)), 0.2);
        bool useHpWater = isWater && worldPush.waterRipples != 0u && hpWaterActive(worldPush.hpWaterConfigAddr);
        if (isWater) {
            if (useHpWater) {
                HpWaterConfig hpCfg = hpWaterLoadConfig(worldPush.hpWaterConfigAddr);
                float2 curGrad = hpWaterViewSurfaceGrad(hpCfg,
                        interfacePos.xz + worldPush.waterAnchor.xy, interfacePos.xz,
                        direction, geometricNormal, rayConeWidth, worldPush.waterParams.w,
                        waterWaveStrength, worldPush.weather.x, payloadRainExposure(payload.flags), false,
                        waterWaveDensity);
                interfaceNormal = waterNormalFromGrad(geometricNormal, curGrad);
            } else {
                interfaceNormal = applyWaterWaves(geometricNormal,
                        interfacePos.xz + worldPush.waterAnchor.xy,
                        worldPush.waterParams.w, waterFootprint, waterWaveStrength,
                        worldPush.weather.x, payloadRainExposure(payload.flags),
                        worldPush.waterSystem == WATER_SYSTEM_V05);
            }
            interfaceNormal = waterReflectionNormal(direction, geometricNormal, interfaceNormal);
        }

        float transmission = clamp(payloadTransmission(), 0.0, 1.0);
        Medium entered = makeDielectricMedium(isWater, max(payloadIor(), 1.0),
                                              payload.albedo, transmission);
        Medium exitMedium = dielectricOutsideMedium(medium.outer, payload.flags, float3(payload.f0), isWater);
        float etaT = entering ? entered.ior : exitMedium.ior;
        float3 refractionNormal = interfaceNormal;
        float3 previousRefractionNormal = interfaceNormal;
        if (isWater) {
            if (useHpWater) {
                HpWaterConfig hpCfg = hpWaterLoadConfig(worldPush.hpWaterConfigAddr);
                if (entering) {
                    refractionNormal = waterRefractionNormal(geometricNormal,
                            hpWaterRefractionGrad(hpCfg, interfacePos.xz + worldPush.waterAnchor.xy,
                                    interfacePos.xz, worldPush.waterParams.w,
                                    waterFootprint, waterWaveStrength, false, waterWaveDensity));
                    previousRefractionNormal = waterRefractionNormal(geometricNormal,
                            hpWaterRefractionGrad(hpCfg, previousInterfacePos.xz + worldPush.waterAnchor.xy,
                                    previousInterfacePos.xz, worldPush.waterAnchor.z,
                                    previousWaterFootprint, waterWaveStrength, true, waterWaveDensity));
                } else {
                    float2 prevGrad = hpWaterViewSurfaceGrad(hpCfg,
                            previousInterfacePos.xz + worldPush.waterAnchor.xy, previousInterfacePos.xz,
                            previousDirection, geometricNormal, rayConeWidth, worldPush.waterAnchor.z,
                            waterWaveStrength, worldPush.weather.x, payloadRainExposure(payload.flags), true,
                            waterWaveDensity);
                    previousRefractionNormal = waterReflectionNormal(previousDirection, geometricNormal,
                            waterNormalFromGrad(geometricNormal, prevGrad));
                }
            } else if (entering) {
                refractionNormal = waterRefractionNormal(
                        geometricNormal, interfacePos.xz + worldPush.waterAnchor.xy,
                        worldPush.waterParams.w, waterFootprint, waterWaveStrength);
                previousRefractionNormal = waterRefractionNormal(
                        geometricNormal, previousInterfacePos.xz + worldPush.waterAnchor.xy,
                        worldPush.waterAnchor.z, previousWaterFootprint, waterWaveStrength);
            } else {
                previousRefractionNormal = waterReflectionNormal(previousDirection, geometricNormal,
                        applyWaterWaves(geometricNormal,
                                previousInterfacePos.xz + worldPush.waterAnchor.xy,
                                worldPush.waterAnchor.z, previousWaterFootprint, waterWaveStrength,
                                worldPush.weather.x, payloadRainExposure(payload.flags),
                                worldPush.waterSystem == WATER_SYSTEM_V05));
            }
        }
        float3 nextDirection = refract(direction, refractionNormal, medium.current.ior / etaT);
        if (isWater && !entering) {
            nextDirection = waterClampExitDirection(nextDirection, geometricNormal);
        }
        if (dot(mappedFace,mappedFace)>0.5) {
            interfaceNormal = guardMappedGlass(direction,interfaceNormal,mappedFace,
                    medium.current.ior/etaT,nextDirection);
            previousRefractionNormal = interfaceNormal;
        }
#ifdef CAUSTICA_PSR
        // Independent of the slab's parallel test; only one static glass
        // exit, no TIR or nested media. Preserve foreground specular guides.
        if (directGlass && crossing==0u && (uint(worldPush.fogFeatures.w)&1024u)!=0u
                && !isWater && !entering && !outsideWater && mediumIsAir(medium.outer)
                && (payload.flags&PAYLOAD_FIRST_PERSON)==0u
                && all(isfinite(float3(payload.motionPrev))) && all(abs(float3(payload.motionPrev))<=0.0001)
                && isfinite(payloadIor()) && abs(payloadIor()-slabIor)<=0.002
                && all(isfinite(geometricNormal)) && dot(geometricNormal,surfaceBiasNormal)<0.9999
                && dot(nextDirection,nextDirection)>0.25
                && psrGlassMode(fresnelDielectric(clamp(dot(-direction,geometricNormal),0.0,1.0),slabIor,1.0))==1u) {
            wedgeClosed=true;
            wedgeExit=interfacePos-worldPush.camOffset; wedgeNormal=geometricNormal;
            if (alignWedge) {
                float3 raw = float3(payload.normal);
                float3 rounded = normalize(float3(roundOpticalNormalComponent(raw.x),
                        roundOpticalNormalComponent(raw.y), roundOpticalNormalComponent(raw.z)));
                float3 outgoing = refract(direction, rounded, medium.current.ior / etaT);
                if (dot(outgoing,outgoing)>0.25
                        && psrGlassMode(fresnelDielectric(clamp(dot(-direction,rounded),0.0,1.0),slabIor,1.0))==1u) {
                    wedgeNormal=rounded;
                    geometricNormal=rounded;
                    previousRefractionNormal=rounded;
                    nextDirection=outgoing;
                }
            }
        }
#endif
        if (dot(nextDirection, nextDirection) <= 0.0) {
#ifdef CAUSTICA_PSR
            if (directGlass) gv_psrReason=PSR_TIR_UNRESOLVED;
#ifdef CAUSTICA_FG_MIRROR
            if (gv_fgDielectric && !gv_fgDielectricWater) gv_fgTransExplicit = true;
#endif
            // Restore the radiance payload regardless of guide selection.
            if (directGlass && crossing==0u && !isWater && !entering && !outsideWater
                    && (uint(worldPush.fogFeatures.w)&512u)!=0u
                    && mediumIsAir(medium.outer) && !medium.current.water
                    && (payload.flags&PAYLOAD_FIRST_PERSON)==0u
                    && all(isfinite(float3(payload.motionPrev)))
                    && all(abs(float3(payload.motionPrev))<=0.0001)
                    && isfinite(payloadIor()) && abs(payloadIor()-slabIor)<=0.002) {
                Payload savedTirPayload=payload;
                TransmittedMirrorGuide terminal;
                uint reason=resolveSingleTirGuide(surfacePos,surfaceBiasNormal,interfacePos,geometricNormal,
                        direction,incidentDir,slabIor,medium.current.extinction,guideFilter,gv_spec.albedo.x,
                        rayConeWidth,rayConeSpread,worldPush.maxBounces-(crossing+1u),
                        float2(DispatchRaysDimensions().xy),terminal,4u);
                payload=savedTirPayload;
#ifdef CAUSTICA_FG_MIRROR
                if (actualPsrApplied(reason) || reason == PSR_TIR_PREVIOUS_PATH
                        || reason == PSR_TIR_PREVIOUS_VISIBILITY
                        || (reason == PSR_ENDPOINT_NONOPAQUE
                                && dot(terminal.geometry.position, terminal.geometry.position) > 1.0e-6)) {
                    captureFgVirtualProjection(terminal.geometry, terminal.sky,
                            float2(DispatchRaysDimensions().xy));
                }
#endif
                bool keepCurrent=keepCurrentTirGuide(uint(worldPush.fogFeatures.w),reason,terminal.sky);
                if (actualPsrApplied(reason) || keepCurrent) {
                    captureTransmissionProjection(terminal.physicalPosition,terminal.physicalPosition,
                            terminal.physicalMotion);
                    setVirtualTransmissionGuide(terminal.geometry.position,terminal.geometry.previousPosition,terminal.sky,
                            terminal.geometry.normal,terminal.roughness,terminal.diffuse);
                    gv_directGlassApplied=true;
                    gv_tirApplied=true;
                    if (keepCurrent) gv_psrReason=reason;
                    gv_transmittedSpecAlbedo=terminal.specular;
                    return;
                }
                gv_psrReason=reason;
                if (glassEdgePhysicalFallback(uint(worldPush.fogFeatures.w),reason)) return;
            }
#endif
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
            mediumExit(medium, payload.flags, float3(payload.f0), isWater);
        }
        direction = normalize(nextDirection);
#ifdef CAUSTICA_PSR
        if (slabCandidate && dot(direction,incidentDir)<=0.9999) gv_psrReason=PSR_GLASS_NORMAL;
        else if (slabCandidate && !psrDirectGlassEligible(fresnelDielectric(clamp(dot(-normalize(interfacePos-ro),geometricNormal),0.0,1.0),slabIor,1.0)))
            gv_psrReason=PSR_GLASS_MIXED;
        slabClosed=slabCandidate && !entering && mediumIsAir(medium.current)
                && dot(direction,incidentDir)>0.9999
                && psrDirectGlassEligible(fresnelDielectric(clamp(dot(-normalize(interfacePos-ro),geometricNormal),0.0,1.0),
                        slabIor,1.0));
        if (slabClosed) slabExitF=fresnelDielectric(
                clamp(dot(-normalize(interfacePos-ro),geometricNormal),0.0,1.0),slabIor,1.0);
#ifdef CAUSTICA_FG_MIRROR
        fgSlabClosed = fgSlabCandidate && !entering && mediumIsAir(medium.current)
                && dot(direction, incidentDir) > 0.9999;
#endif
#endif
        ro = dielectricOrigin(interfacePos,geometricNormal,mappedFace,direction,
                isWater ? SURF_BIAS : INSET_TRANSMIT_BIAS);
        if (previousOpticalValid) {
            previousDirection = normalize(previousNextDirection);
            previousRo = dielectricOrigin(previousInterfacePos,geometricNormal,mappedFace,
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
    if (gv_transmittedMirrorApplied || gv_tirApplied) {
        specAlbedo=gv_transmittedSpecAlbedo;
        specMotion=float2(0);
    } else {
        specMotion=resolveSpecularGuides(gv_spec,primaryDir,size,primaryConeSpread,specAlbedo);
    }

    // Hardware (non-linear, reversed-Z) depth for DLSS-RR + Frame Generation: project the camera-relative
    // primary hit through the forward view-projection and take ndc z/w — exactly the value a rasterizer
    // would write. Reversed-Z (near=1, far=0), so DLSS gets the DepthInverted flag; sky's far hit -> ~0.
    // Clear transmission uses destination depth so the entire ordinary tuple describes one layer.
    PhysicalGuideProjection projection = gv_physicalProjection;
    bool sky = false;
#ifdef CAUSTICA_PSR
    if (gv_virtualProjection.valid) {
        projection.position = gv_virtualProjection.position;
        projection.previousPosition = gv_virtualProjection.previousPosition;
        projection.objectMotion = float3(0);
        projection.reprojectEndpoint = true;
        sky = gv_virtualProjection.sky;
    }
#endif
    float opticalW=sky ? 0.0 : 1.0;
    float4 curClip = mul(worldPush.curViewProj, float4(projection.position, opticalW));
    float depth = !sky && curClip.w > 0.0 ? curClip.z / curClip.w : 0.0;

    // Motion vector: reproject this guide point through the previous frame's view-projection.
    // The primary ray was cast through the JITTERED ndc (jndc), so this hit's current screen position is
    // jndc, NOT the pixel centre. Subtract jndc so the MV is jitter-free (= 0 when static), which is
    // what DLSS expects with MVJittered unset. Scaled from NDC into render-pixel space.
    // For a dynamic surface, previous-frame position is the current point minus its world-space
    // displacement, expressed independently of camera motion.
    float3 previousMotionCamRel = projection.reprojectEndpoint
            ? projection.previousPosition : projection.position;
    float4 prevClip = mul(worldPush.prevViewProj,
            float4(previousMotionCamRel + opticalW*(worldPush.camDelta - projection.objectMotion), opticalW));
    float2 curNdc = jndc; // primary hit's current screen position is exactly the jittered ray ndc
    // Transmitted content is its own feature: compare its previous and current projections rather than
    // subtracting the primary interface's jittered NDC.
    float4 curClipMotion = projection.reprojectEndpoint
            ? curClip
            : float4(0.0, 0.0, 0.0, 1.0); // unused; keeps the guard below uniform
    // Guard both perspective divides the way the depth above does. A guide point can land behind either
    // camera — most easily a transmitted destination seen at a grazing angle, or one that leaves the
    // frustum as the camera turns — and w at or below zero turns the divide into an arbitrarily large
    // vector that DLSS-RR reprojects with. No valid previous position exists in that case, so report no
    // motion and let RR fall back instead of handing it garbage.
    float2 motion;
    if (gv_tirApplied && gv_psrReason==PSR_TIR_PREVIOUS_PATH) {
        // The disocclusion mask flags the unavailable optical history.
        // Use the current entry surface as the motion reference at the edge.
        motion=reflectionGuideMotion(worldPush.curViewProj,worldPush.prevViewProj,
                float4(gv_spec.camRel,1.0),
                float4(gv_spec.camRel+worldPush.camDelta-gv_spec.motionPrev,1.0),size);
    } else if (prevClip.w > 0.0 && (!projection.reprojectEndpoint || curClipMotion.w > 0.0)) {
        if (projection.reprojectEndpoint) curNdc = curClipMotion.xy / curClipMotion.w;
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
    gSpecMotion[pix] = (gv_transmittedMirrorApplied || gv_tirApplied) ? motion : specMotion;
#ifdef CAUSTICA_FG_MIRROR
    // Capture clean paired virtual transmission depth + motion for glass when no explicit
    // wedge/TIR/off-axis override was recorded during resolveTransmissionGuide().
    if ((worldPush.flags & FIRST_INTERFACE_GUIDES_FLAG) != 0u && gv_fgDielectric) {
        if (!gv_fgDielectricWater && !gv_fgTransExplicit && !gv_fgDielectricTir) {
            float mvCap = max(64.0, 0.5 * float(max(size.x, size.y)));
            if (isfinite(depth) && depth >= 0.0 && depth <= 1.0 && all(isfinite(motion))
                    && max(abs(motion.x), abs(motion.y)) <= mvCap) {
                gv_fgTransDepth = depth;
                gv_fgTransMotion = motion;
                gv_fgTransValid = true;
            }
        }
        // Commit FG virtual depth + motion immediately for pure-reflection surfaces
        // (underwater TIR seabed reflection, glass TIR, sharp glossy non-PSR mirrors)
        // and transmission-only dielectrics. Split glass/water pixels defer to Pass B.
        if (gv_fgDielectricTir && gv_fgReflValid) {
            gFirstInterfaceDepth[pix] = gv_fgReflDepth;
            gFgMotion[pix] = gv_fgReflMotion;
        } else if (!gv_fgDielectricTir && gv_fgDielectricF <= 0.0) {
            float mvCap = max(64.0, 0.75 * float(max(size.x, size.y)));
            if (!gv_fgDielectricWater && gv_fgTransExplicit && !gv_fgTransValid) {
                // Keep Pass A's physical first-interface depth & motion when off-axis refraction
                // has no valid virtual optical projection.
            } else {
                float d = (!gv_fgDielectricWater && gv_fgTransValid) ? gv_fgTransDepth : depth;
                float2 m = (!gv_fgDielectricWater && gv_fgTransValid) ? gv_fgTransMotion : motion;
                if (isfinite(d) && d >= 0.0 && d <= 1.0 && all(isfinite(m))
                        && max(abs(m.x), abs(m.y)) <= mvCap) {
                    gFirstInterfaceDepth[pix] = d;
                    gFgMotion[pix] = m;
                }
            }
        }
    }
#endif
    // Overwrite every render pixel, including sky and ordinary geometry,
    // so disabling the experiment or a changing path cannot leave stale bits.
    gDisocclusionMask[pix] = glassDisocclusionMask(uint(worldPush.fogFeatures.w),gv_psrReason);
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
#ifdef CAUSTICA_PSR
    } else if (pc.debugView == 10u) {
        dbg = float3(gDisocclusionMask[pix]);
    } else if (pc.debugView == 8u) {
        dbg = gv_directGlassApplied ? float3(1.0) : float3(0.0); // Pass B owns mirror coverage
    } else if (pc.debugView == 9u) {
        dbg = glassRejectColor(gv_psrReason);
        if (gv_directGlassApplied && !gv_transmittedMirrorAttempted) dbg=float3(0.15,0.85,0.75);
        if (gv_transmittedMirrorApplied) dbg=float3(0.35,0.2,0.95);
        if (gv_psrReason==PSR_TIR_UNRESOLVED) dbg=float3(1.0,0.85,0.3);
        if (gv_psrReason==PSR_TIR_NONPARALLEL) dbg=float3(0.85,0.1,0.45);
        if (gv_tirApplied) dbg=float3(0.05,0.55,1.0);
        if (gv_psrReason==PSR_WEDGE_SOLVE) dbg=float3(0.95,0.45,0.05);
        if (gv_psrReason==PSR_WEDGE_VISIBILITY) dbg=float3(0.35,0.9,0.15);
        if (gv_wedgeApplied) dbg=float3(0.1,0.8,1.0);
        if (gv_psrReason==PSR_TIR_CURRENT_PATH) dbg=float3(1.0,0.0,0.35);
        if (gv_psrReason==PSR_TIR_PREVIOUS_PATH) dbg=float3(1.0,0.55,0.0);
        if (gv_psrReason==PSR_TIR_CURRENT_SOLVE) dbg=float3(0.55,0.0,0.0);
        if (gv_psrReason==PSR_TIR_PREVIOUS_SOLVE) dbg=float3(0.7,1.0,0.0);
        if (gv_psrReason==PSR_TIR_CLIP) dbg=float3(0.7,0.7,1.0);
        if (gv_psrReason==PSR_WEDGE_PREVIOUS_SOLVE) dbg=float3(0.9,0.8,0.0);
        if (gv_psrReason==PSR_TIR_PREVIOUS_VISIBILITY) dbg=float3(0.65,0.25,1.0);
#endif
    } else {
        dbg = float3(clamp(0.5 + gMotion[pix] * 0.05, 0.0, 1.0), 0.5);
    }
    outImage[pix] = float4(dbg, 1.0);
}
