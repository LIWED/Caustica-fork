// Pass B owns replacement guides. The terminal payload is the same
// payload the lighting loop will shade; no independent reflection hit is used.
import world_common;
import world_core;
import math;
import rr_guide_math;

// Thin SSS is local backlighting at the accepted hit, not another optical
// interface. It does not invalidate the virtual surface or its motion.
public static const uint PSR_APPLIED_THIN_SSS = 10u;
public static const uint PSR_APPLIED_SKY = 11u;
public static const uint PSR_APPLIED_CHAIN = 12u;
public static const uint PSR_MAX_MIRRORS = 8u;
public static const uint PSR_APPLIED_EMISSIVE = 13u;
public static const uint PSR_APPLIED_GLASS_TRANSMISSION = 14u;
public static const uint PSR_APPLIED_GLASS_REFLECTION = 15u;
public static const float PSR_MAX_GLASS_THICKNESS = 16.0;

// WorldPush.fogFeatures.w was reserved. Integer bits are exact in float32.
public uint psrMirrorLimit() {
    return clamp(uint(worldPush.fogFeatures.w) & 15u, 1u, PSR_MAX_MIRRORS);
}

public bool psrEmissiveEnabled() {
    return (uint(worldPush.fogFeatures.w) & 16u) != 0u;
}

public bool psrGlassEnabled() {
    return (uint(worldPush.fogFeatures.w) & 32u) != 0u;
}

public bool actualPsrApplied(uint reason) {
    return reason == PSR_APPLIED || reason == PSR_APPLIED_THIN_SSS || reason == PSR_APPLIED_SKY
            || reason == PSR_APPLIED_CHAIN || reason == PSR_APPLIED_EMISSIVE
            || reason == PSR_APPLIED_GLASS_TRANSMISSION || reason == PSR_APPLIED_GLASS_REFLECTION;
}

// Choose a stable, strongly dominant lobe, never the randomly sampled BSDF lobe.
// 0 = ambiguous/fallback, 1 = transmission, 2 = reflection.
public uint psrGlassMode(float fresnel) {
    if (!isfinite(fresnel) || fresnel < 0.0 || fresnel > 1.0) return 0u;
    if (fresnel <= 0.25) return 1u;
    if (fresnel >= 0.75) return 2u;
    return 0u;
}

// Energy-dominant lobe selection for mirror/secondary glass without an angle dead zone:
// 1 = evaluate transmission first (fall back to reflection if absorption beats Fresnel),
// 2 = grazing reflection strictly dominates (F >= 0.50), 0 = invalid input.
public uint psrGlassDominantMode(float fresnel) {
    if (!isfinite(fresnel) || fresnel < 0.0 || fresnel > 1.0) return 0u;
    return fresnel < 0.50 ? 1u : 2u;
}

// Direct camera glass splits reflection (gSpecMotion) and transmission (gMotion) into separate
// DLSS-RR channels, so transmission guides stay valid across oblique angles up to F < 0.70 (~86 deg).
public bool psrDirectGlassEligible(float fresnel) {
    return isfinite(fresnel) && fresnel >= 0.0 && fresnel < 0.70;
}

// Air -> parallel slab -> air (or single-interface embedded opaque endpoint when allowEmbedded=true).
// In a normal/tangent basis the lateral displacement is A*tan(i) + d*tan(t); Snell gives
// tan(t) = tan(i)/sqrt(ior^2 + (ior^2-1)*tan(i)^2).
// Solve the monotone scalar equation from each frame's camera and endpoint.
// The apparent endpoint lies closer by d*(1-tan(t)/tan(i)).
public bool psrGlassSlabShiftEx(float3 camera, float3 entry, float3 endpoint,
        float3 axis, float thickness, float ior, float maxThickness, bool allowEmbedded, out float shift) {
    shift = 0.0;
    if (!all(isfinite(camera)) || !all(isfinite(entry)) || !all(isfinite(endpoint))
            || !all(isfinite(axis)) || abs(dot(axis,axis)-1.0) > 0.002
            || !isfinite(thickness) || thickness <= 0.0001 || thickness > maxThickness
            || !isfinite(ior) || ior < 1.0 || ior > 3.0) return false;
    float eyeToEntry = dot(entry - camera, axis);
    float entryToEnd = dot(endpoint - entry, axis);
    if (eyeToEntry <= 0.0001) return false;
    if (allowEmbedded ? (entryToEnd < thickness - 0.001) : (entryToEnd <= thickness)) return false;
    float3 delta = endpoint-camera;
    float axial = dot(delta,axis);
    float air = allowEmbedded ? max(axial - thickness, eyeToEntry) : (axial - thickness);
    float lateral = length(delta-axis*axial);
    if (air <= 0.0001 || !isfinite(lateral)) return false;
    float low = lateral/axial, high = lateral/air;
    if (high > 16.0 || !isfinite(high)) return false;
    float ior2 = ior*ior;
    [loop] for (uint i=0u;i<18u;i++) {
        float s = (low+high)*0.5;
        float ratio = rsqrt(ior2+(ior2-1.0)*s*s);
        if (s*(air+thickness*ratio) < lateral) low=s; else high=s;
    }
    float s = (low+high)*0.5;
    shift = thickness*(1.0-rsqrt(ior2+(ior2-1.0)*s*s));
    return isfinite(shift) && shift >= 0.0 && shift < thickness;
}

public bool psrGlassSlabShift(float3 camera, float3 entry, float3 endpoint,
        float3 axis, float thickness, float ior, out float shift) {
    return psrGlassSlabShiftEx(camera, entry, endpoint, axis, thickness, ior, 4.0, false, shift);
}

public uint psrActualEndpointReason(bool opaque, bool delta, float emission, float sss, float3 normal) {
    if (!isfinite(sss) || sss < 0.0 || !isfinite(emission) || emission < 0.0) return PSR_INVALID_GEOMETRY;
    // An opaque non-delta emitter has a real surface with a well-defined motion.
    // HDR emission stays in radiance, never in demodulation albedo.
    uint reason = psrEndpointReason(opaque, delta, psrEmissiveEnabled() ? 0.0 : emission, 0.0, normal);
    if (reason == PSR_APPLIED && emission > 0.0) return PSR_APPLIED_EMISSIVE;
    if (reason == PSR_APPLIED && sss > 0.0) return PSR_APPLIED_THIN_SSS;
    return reason;
}

public struct PsrActualMirror {
    public float3 position;
    public float3 normal;
    public float3 motion;
    public float3 weight;
};

public uint psrActualPrimaryReason(bool firstPerson, bool cameraInAir, uint maxBounces) {
    if (payload.hitT < 0.0 || payloadMaterial() != MATERIAL_OPAQUE)
        return PSR_PRIMARY_UNSUPPORTED;
    float metal = clamp(payloadMetalness(), 0.0, 1.0);
    if (metal < 1.0) return PSR_PRIMARY_NONMETAL;
    bool delta = isDeltaAlpha(clamp(payloadRoughness(), 0.0, 1.0));
    if (!delta) return PSR_PRIMARY_NOT_DELTA;
    if (maxBounces == 0u || !psrMirrorEligible(true, delta, metal, payloadEmission(),
            payloadSss(), cameraInAir, firstPerson)) return PSR_PRIMARY_UNSUPPORTED;
    if (!all(isfinite(float3(payload.normal))) || dot(float3(payload.normal), float3(payload.normal)) <= 0.25)
        return PSR_INVALID_GEOMETRY;
    return PSR_APPLIED;
}

public PsrActualMirror captureActualMirror(float3 hitPosition, float3 incoming) {
    PsrActualMirror mirror;
    mirror.position = hitPosition - worldPush.camOffset;
    mirror.normal = normalize(float3(payload.normal));
    mirror.motion = float3(payload.motionPrev);
    mirror.weight = fresnelSchlick(clamp(dot(mirror.normal, -incoming), 0.0, 1.0), payload.f0);
    return mirror;
}

// Affine transform from the last real segment into virtual camera space.
// For planes encountered A then B, the virtual endpoint is A(B(endpoint)).
// Current and previous planes share orientation in P1; translations differ.
public struct PsrMirrorChain {
    public float3x3 linear;
    public float3 offset;
    public float3 previousOffset;
    public float3 weight;
    public uint count;
};

public PsrMirrorChain emptyPsrChain() {
    PsrMirrorChain chain;
    chain.linear = float3x3(1,0,0, 0,1,0, 0,0,1);
    chain.offset = float3(0);
    chain.previousOffset = float3(0);
    chain.weight = float3(1);
    chain.count = 0u;
    return chain;
}

public void appendPsrMirror(inout PsrMirrorChain chain, PsrActualMirror mirror) {
    float3 n = mirror.normal;
    if (chain.count >= psrMirrorLimit() || !all(isfinite(n)) || dot(n,n) <= 0.25
            || !all(isfinite(mirror.position)) || !all(isfinite(mirror.motion))
            || !all(isfinite(mirror.weight))) {
        chain.count = PSR_MAX_MIRRORS + 1u;
        return;
    }
    // Apply the old transform to the new plane's translation before updating its linear part.
    float3 axis = mul(chain.linear, n);
    chain.offset += axis * (2.0 * dot(mirror.position, n));
    chain.previousOffset += axis * (2.0 * dot(mirror.position - mirror.motion, n));
    float3x3 reflection = float3x3(
        float3(1,0,0) - 2.0*n.x*n,
        float3(0,1,0) - 2.0*n.y*n,
        float3(0,0,1) - 2.0*n.z*n);
    chain.linear = mul(chain.linear, reflection);
    chain.weight *= mirror.weight;
    chain.count++;
}

// Compose an internal glass TIR plane into the affine reflection chain without consuming the
// user-configured external mirror limit (psrMirrorLimit).
public void appendPsrTirPlane(inout PsrMirrorChain chain, float3 planePosition, float3 planeNormal) {
    float3 n = planeNormal;
    if (!all(isfinite(n)) || dot(n, n) <= 0.25 || !all(isfinite(planePosition))) {
        chain.count = PSR_MAX_MIRRORS + 1u;
        return;
    }
    float3 axis = mul(chain.linear, n);
    float twoD = 2.0 * dot(planePosition, n);
    chain.offset += axis * twoD;
    chain.previousOffset += axis * twoD;
    float3x3 reflection = float3x3(
        float3(1,0,0) - 2.0*n.x*n,
        float3(0,1,0) - 2.0*n.y*n,
        float3(0,0,1) - 2.0*n.z*n);
    chain.linear = mul(chain.linear, reflection);
}

// Compose an inner reflection chain (e.g. multi-bounce internal TIR) onto an outer chain:
// dst'(X) = dst(inner(X)). Preserves dst.count and dst.weight.
public void composePsrChain(inout PsrMirrorChain dst, PsrMirrorChain inner) {
    dst.offset += mul(dst.linear, inner.offset);
    dst.previousOffset += mul(dst.linear, inner.previousOffset);
    dst.linear = mul(dst.linear, inner.linear);
}

// Fixed-capacity stack of up to 4 parallel dielectric slabs unfolded into virtual camera space.
// Uses named fields (not dynamically indexed arrays) so Slang keeps it in registers without spill.
public struct PsrGlassSlab {
    public float3 curEntry;
    public float3 prevEntry;
    public float3 axis;
    public float thickness;
    public float ior;
};

public struct PsrSlabStack {
    public PsrGlassSlab s0;
    public PsrGlassSlab s1;
    public PsrGlassSlab s2;
    public PsrGlassSlab s3;
    public uint count;
};

public PsrSlabStack emptyPsrSlabStack() {
    PsrSlabStack s = {};
    return s;
}

public bool pushPsrSlab(inout PsrSlabStack stack, float3 curEntry, float3 prevEntry,
        float3 axis, float thickness, float ior) {
    if (!all(isfinite(curEntry)) || !all(isfinite(prevEntry)) || !all(isfinite(axis))
            || !isfinite(thickness) || thickness <= 0.0001 || thickness > PSR_MAX_GLASS_THICKNESS
            || !isfinite(ior) || ior < 1.0 || ior > 3.0) return false;
    // Merge adjacent slabs sharing the same virtual axis and IOR when their combined thickness
    // fits within psrGlassSlabShiftEx's domain (optically exact for parallel slabs in series).
    if (stack.count > 0u) {
        if (stack.count == 1u && dot(stack.s0.axis, axis) > 0.9995
                && abs(stack.s0.ior - ior) <= 0.002 && stack.s0.thickness + thickness <= PSR_MAX_GLASS_THICKNESS) {
            stack.s0.thickness += thickness;
            return true;
        }
        if (stack.count == 2u && dot(stack.s1.axis, axis) > 0.9995
                && abs(stack.s1.ior - ior) <= 0.002 && stack.s1.thickness + thickness <= PSR_MAX_GLASS_THICKNESS) {
            stack.s1.thickness += thickness;
            return true;
        }
        if (stack.count == 3u && dot(stack.s2.axis, axis) > 0.9995
                && abs(stack.s2.ior - ior) <= 0.002 && stack.s2.thickness + thickness <= PSR_MAX_GLASS_THICKNESS) {
            stack.s2.thickness += thickness;
            return true;
        }
        if (stack.count == 4u && dot(stack.s3.axis, axis) > 0.9995
                && abs(stack.s3.ior - ior) <= 0.002 && stack.s3.thickness + thickness <= PSR_MAX_GLASS_THICKNESS) {
            stack.s3.thickness += thickness;
            return true;
        }
    }
    PsrGlassSlab slab;
    slab.curEntry = curEntry;
    slab.prevEntry = prevEntry;
    slab.axis = axis;
    slab.thickness = thickness;
    slab.ior = ior;
    if (stack.count == 0u) { stack.s0 = slab; stack.count = 1u; return true; }
    if (stack.count == 1u) { stack.s1 = slab; stack.count = 2u; return true; }
    if (stack.count == 2u) { stack.s2 = slab; stack.count = 3u; return true; }
    if (stack.count == 3u) { stack.s3 = slab; stack.count = 4u; return true; }
    return false;
}

public bool applyOnePsrSlab(PsrGlassSlab slab, float3 curEye, float3 prevEye,
        inout PsrVirtualGeometry geometry) {
    float shift, prevShift;
    if (!psrGlassSlabShiftEx(curEye, slab.curEntry, geometry.position, slab.axis, slab.thickness,
                slab.ior, PSR_MAX_GLASS_THICKNESS, true, shift)
            || !psrGlassSlabShiftEx(prevEye, slab.prevEntry, geometry.previousPosition, slab.axis, slab.thickness,
                slab.ior, PSR_MAX_GLASS_THICKNESS, true, prevShift))
        return false;
    geometry.position -= slab.axis * shift;
    geometry.previousPosition -= slab.axis * prevShift;
    return true;
}

// Apply recorded parallel slab shifts from innermost (closest to endpoint) to outermost (closest to eye).
public bool applyPsrSlabStack(PsrSlabStack stack, float3 curEye, float3 prevEye,
        inout PsrVirtualGeometry geometry) {
    if (stack.count >= 4u && !applyOnePsrSlab(stack.s3, curEye, prevEye, geometry)) return false;
    if (stack.count >= 3u && !applyOnePsrSlab(stack.s2, curEye, prevEye, geometry)) return false;
    if (stack.count >= 2u && !applyOnePsrSlab(stack.s1, curEye, prevEye, geometry)) return false;
    if (stack.count >= 1u && !applyOnePsrSlab(stack.s0, curEye, prevEye, geometry)) return false;
    return true;
}

public PsrVirtualGeometry unfoldPsrChain(PsrMirrorChain chain, float3 hit,
        float3 hitMotion, float3 hitNormal) {
    PsrVirtualGeometry geometry;
    geometry.position = mul(chain.linear, hit) + chain.offset;
    geometry.previousPosition = mul(chain.linear, hit - hitMotion) + chain.previousOffset;
    geometry.normal = normalize(mul(chain.linear, normalize(hitNormal)));
    return geometry;
}

#ifdef CAUSTICA_FG_MIRROR
public static float2 fgReflectionMotion = float2(0.0);
#endif

// A miss has no surface position. Unfold the actual outgoing sky direction
// into the virtual camera hemisphere. Homogeneous w=0 excludes translations.
// P0 assumes a static mirror orientation, just like the finite endpoint path.
public uint writeActualPsrSky(int2 pix, float2 size, PsrMirrorChain chain, float3 rayDirection) {
    if (!all(isfinite(rayDirection)) || dot(rayDirection, rayDirection) <= 0.25
            || !all(isfinite(chain.weight))) return PSR_INVALID_GEOMETRY;
    float3 direction = mul(chain.linear, normalize(rayDirection));
    if (!all(isfinite(direction)) || dot(direction,direction) <= 0.25) return PSR_INVALID_GEOMETRY;
    float4 virtualDirection = float4(direction, 0.0);
    float4 cur = mul(worldPush.curViewProj, virtualDirection);
    float4 prev = mul(worldPush.prevViewProj, virtualDirection);
    if (!all(isfinite(cur)) || !all(isfinite(prev)) || cur.w <= 0.0 || prev.w <= 0.0)
        return PSR_INVALID_GEOMETRY;
    float2 mv = (prev.xy / prev.w - cur.xy / cur.w) * 0.5 * size;
    if (!all(isfinite(mv)) || any(abs(mv) > 65504.0)) return PSR_INVALID_GEOMETRY;

    // Match the renderer's direct-sky convention: no normal, roughness 1,
    // reversed-Z far depth, constant (not HDR radiance) demodulation guides.
    // As for finite PSR terminals, fold in the mirror Fresnel throughput.
    gDepth[pix] = 0.0;
    gNormal[pix] = float4(0.0, 0.0, 0.0, 1.0);
    gMotion[pix] = mv;
    gAlbedo[pix] = float4(chain.weight * SKY_DIFF_ALBEDO, 1.0);
    gSpecAlbedo[pix] = float4(chain.weight * SKY_SPEC_ALBEDO, 1.0);
    gSpecMotion[pix] = mv;
#ifdef CAUSTICA_FG_MIRROR
    // A sky gap between leaves must not inherit the translating mirror plane.
    fgReflectionMotion = mv;
#endif
    return PSR_APPLIED_SKY;
}

public uint writeActualPsrGuides(int2 pix, float2 size, PsrMirrorChain chain,
        float3 rayOrigin, float3 rayDirection) {
    if (chain.count == 0u || chain.count > psrMirrorLimit() || !all(isfinite(chain.weight)))
        return PSR_INVALID_GEOMETRY;
    if (payload.hitT < 0.0) return writeActualPsrSky(pix, size, chain, rayDirection);
    uint reason = psrActualEndpointReason(payloadMaterial() == MATERIAL_OPAQUE,
            isDeltaAlpha(payloadRoughness()), payloadEmission(), payloadSss(), float3(payload.normal));
    if (!actualPsrApplied(reason)) return reason;
    float3 hit = (rayOrigin - worldPush.camOffset) + rayDirection * payload.hitT;
    PsrVirtualGeometry geometry = unfoldPsrChain(chain, hit, float3(payload.motionPrev), float3(payload.normal));
    if (!all(isfinite(geometry.normal))
            || !psrProjectionValid(worldPush.curViewProj, worldPush.prevViewProj, geometry, worldPush.camDelta, size))
        return PSR_INVALID_GEOMETRY;
    float4 cur = mul(worldPush.curViewProj, float4(geometry.position, 1.0));
    float2 mv = reflectionGuideMotion(worldPush.curViewProj, worldPush.prevViewProj,
            float4(geometry.position, 1.0), float4(geometry.previousPosition + worldPush.camDelta, 1.0), size);
    float rough = clamp(payloadRoughness(), 0.0, 1.0);
    // Thin SSS uses this same diffuse color in the lighting loop. Do not multiply
    // albedo by SSS strength: directional backlighting is already in the radiance.
    float3 diffuse = chain.weight * float3(payload.albedo) * (1.0 - clamp(payloadMetalness(), 0.0, 1.0));
    float3 specular = chain.weight * rrSpecularAlbedo(payload.f0, rough,
            dot(normalize(float3(payload.normal)), -rayDirection));
    // Commit all six attributes together, and only after all validation succeeds.
    gDepth[pix] = cur.z / cur.w;
    gNormal[pix] = float4(geometry.normal, rough);
    gMotion[pix] = mv;
    gAlbedo[pix] = float4(diffuse, 1.0);
    gSpecAlbedo[pix] = float4(specular, 1.0);
    gSpecMotion[pix] = mv; // endpoint approximation for its own non-delta lobe
#ifdef CAUSTICA_FG_MIRROR
    fgReflectionMotion = mv;
#endif
    return chain.count > 1u && reason == PSR_APPLIED ? PSR_APPLIED_CHAIN : reason;
}

public float3 actualPsrDebugColor(int2 pix, uint reason) {
    if (pc.debugView == 8u) return actualPsrApplied(reason) ? float3(1.0) : float3(0.0);
    // Bright lime distinguishes an accepted thin-SSS terminal from ordinary green.
    if (pc.debugView == 9u) {
        if (reason == PSR_APPLIED_THIN_SSS) return float3(0.55, 1.0, 0.0);
        if (reason == PSR_APPLIED_SKY) return float3(0.35, 0.65, 1.0);
        if (reason == PSR_APPLIED_CHAIN) return float3(0.65, 0.25, 1.0);
        if (reason == PSR_APPLIED_EMISSIVE) return float3(1.0, 0.65, 0.15);
        if (reason == PSR_APPLIED_GLASS_TRANSMISSION) return float3(0.15, 0.85, 0.75);
        if (reason == PSR_APPLIED_GLASS_REFLECTION) return float3(0.9, 0.55, 0.9);
        if (reason >= 16u && reason <= 22u) return glassRejectColor(reason);
        return psrReasonColor(reason);
    }
    if (!actualPsrApplied(reason)) return outImage[pix].xyz;
    if (pc.debugView == 1u) return gNormal[pix].xyz * 0.5 + 0.5;
    if (pc.debugView == 2u) return gAlbedo[pix].xyz;
    if (pc.debugView == 3u) return float3(gDepth[pix]);
    if (pc.debugView == 4u) return float3(gNormal[pix].w);
    if (pc.debugView == 6u) return gSpecAlbedo[pix].xyz;
    if (pc.debugView == 7u) return float3(clamp(0.5 + gSpecMotion[pix] * 0.05, 0.0, 1.0), 0.5);
    return float3(clamp(0.5 + gMotion[pix] * 0.05, 0.0, 1.0), 0.5);
}

// Solve x_clip=y_clip=w_clip=0 for the perspective eye. Unlike assuming the
// eye is (0,0,0), this also accounts for a view-bobbing translation in VP.
public bool glassProjectionEye(float4x4 vp, out float3 eye) {
    float4 a = vp[0], b = vp[1], c = vp[3];
    float3 bc = cross(b.xyz, c.xyz), ca = cross(c.xyz, a.xyz), ab = cross(a.xyz, b.xyz);
    float det = dot(a.xyz, bc);
    eye = float3(0);
    if (!isfinite(det) || abs(det) < 1e-8) return false;
    eye = (-a.w * bc - b.w * ca - c.w * ab) / det;
    return all(isfinite(eye));
}

// Two stationary planes, with normals facing each incident segment.
// The inverse solve uses the current optical path as the initial guess.
public struct WedgePath {
    public float3 entry;
    public float3 exit;
    public float3 inside;
    public float3 outgoing;
};

public bool wedgeForward(float3 eye, float3 incoming, float3 p0, float3 n0,
        float3 p1, float3 n1, float ior, out WedgePath path) {
    path = {};
    if (!all(isfinite(eye)) || !all(isfinite(incoming)) || !isfinite(ior)
            || ior < 1.0 || ior > 3.0 || dot(incoming, incoming) < 0.25) return false;
    incoming = normalize(incoming);
    float c0 = dot(-incoming, n0);
    if (c0 <= 0.0001 || psrGlassMode(fresnelDielectric(c0, 1.0, ior)) != 1u) return false;
    float t0 = dot(eye - p0, n0) / c0;
    if (!isfinite(t0) || t0 <= 0.0001 || t0 > 10000.0) return false;
    path.entry = eye + incoming * t0;
    path.inside = refract(incoming, n0, 1.0 / ior);
    float c1 = dot(-path.inside, n1);
    if (c1 <= 0.0001) return false;
    float t1 = dot(path.entry - p1, n1) / c1;
    if (!isfinite(t1) || t1 <= 0.0001 || t1 > 4.0) return false;
    path.exit = path.entry + path.inside * t1;
    path.outgoing = refract(path.inside, n1, ior);
    if (dot(path.outgoing, path.outgoing) < 0.25
            || psrGlassMode(fresnelDielectric(c1, ior, 1.0)) != 1u) return false;
    path.outgoing = normalize(path.outgoing);
    return all(isfinite(path.exit)) && all(isfinite(path.outgoing));
}

public bool wedgeResidual(float3 eye, float3 incoming, float3 endpoint, float3 p0, float3 n0,
        float3 p1, float3 n1, float ior, float3 u, float3 v, out float2 residual,
        out WedgePath path, out float error) {
    residual = float2(0); error = 1.0;
    if (!wedgeForward(eye, incoming, p0, n0, p1, n1, ior, path)) return false;
    float3 delta = endpoint - path.exit;
    if (!all(isfinite(delta)) || dot(delta, delta) < 1e-8 || dot(delta, path.outgoing) <= 0.0)
        return false;
    float3 d = normalize(delta) - path.outgoing;
    residual = float2(dot(d, u), dot(d, v));
    error = length(d);
    return all(isfinite(residual)) && isfinite(error);
}

// Bounded two-dimensional Newton iteration in a tangent chart. Reject
// singular Jacobians, invalid refraction lobes and unconverged solutions.
public bool wedgeInverse(float3 eye, float3 endpoint, float3 seed, float3 p0, float3 n0,
        float3 p1, float3 n1, float ior, out float3 incoming, out WedgePath path) {
    incoming = normalize(seed); path = {};
    WedgePath start;
    if (!wedgeForward(eye, incoming, p0, n0, p1, n1, ior, start)) return false;
    float3 a = abs(incoming.y) < 0.9 ? float3(0, 1, 0) : float3(1, 0, 0);
    float3 u = normalize(cross(a, incoming)), v = cross(incoming, u);
    float3 b = abs(start.outgoing.y) < 0.9 ? float3(0, 1, 0) : float3(1, 0, 0);
    float3 ru = normalize(cross(b, start.outgoing)), rv = cross(start.outgoing, ru);
    float2 x = float2(0);
    [loop] for (uint i = 0u; i < 7u; i++) {
        incoming = normalize(seed + u * x.x + v * x.y);
        float2 r; float error;
        if (!wedgeResidual(eye, incoming, endpoint, p0, n0, p1, n1, ior, ru, rv, r, path, error)) return false;
        if (error < 0.00003) return true;
        float2 rx, ry; WedgePath scratch; float ignored;
        const float h = 0.0005;
        if (!wedgeResidual(eye, normalize(seed + u * (x.x + h) + v * x.y), endpoint,
                p0, n0, p1, n1, ior, ru, rv, rx, scratch, ignored)
                || !wedgeResidual(eye, normalize(seed + u * x.x + v * (x.y + h)), endpoint,
                p0, n0, p1, n1, ior, ru, rv, ry, scratch, ignored)) return false;
        float2 jx = (rx - r) / h, jy = (ry - r) / h;
        float det = jx.x * jy.y - jy.x * jx.y;
        if (!isfinite(det) || abs(det) < 0.00001) return false;
        float2 step = float2(jy.y * r.x - jy.x * r.y, jx.x * r.y - jx.y * r.x) / det;
        if (!all(isfinite(step))) return false;
        x -= step * min(1.0, 0.15 / max(length(step), 1e-8));
        if (length(x) > 0.5) return false;
    }
    return false;
}

public bool wedgeSkyInverse(float3 eye, float3 outgoing, float3 p0, float3 n0,
        float3 p1, float3 n1, float ior, out float3 incoming, out WedgePath path) {
    incoming = float3(0); path = {};
    float3 backInside = refract(-normalize(outgoing), -n1, 1.0 / ior);
    if (dot(backInside, backInside) < 0.25) return false;
    incoming = -refract(backInside, -n0, ior);
    if (dot(incoming, incoming) < 0.25) return false;
    incoming = normalize(incoming);
    return wedgeForward(eye, incoming, p0, n0, p1, n1, ior, path)
            && dot(path.outgoing, normalize(outgoing)) > 0.999999;
}

public uint writeVirtualPsrGuides(int2 pix, float2 size, PsrVirtualGeometry geometry, bool sky,
        float rough, float3 diffuse, float3 specular, uint appliedReason) {
    if (!all(isfinite(diffuse)) || !all(isfinite(specular))) return PSR_INVALID_GEOMETRY;
    if (sky) {
        float4 cur = mul(worldPush.curViewProj, float4(geometry.position, 0.0));
        float4 prev = mul(worldPush.prevViewProj, float4(geometry.previousPosition, 0.0));
        if (!all(isfinite(cur)) || !all(isfinite(prev)) || cur.w <= 0.0 || prev.w <= 0.0)
            return PSR_GLASS_PROJECTION;
        float2 mv = (prev.xy / prev.w - cur.xy / cur.w) * 0.5 * size;
        if (!all(isfinite(mv)) || any(abs(mv) > 65504.0)) return PSR_GLASS_PROJECTION;
        gDepth[pix] = 0.0;
        gNormal[pix] = float4(0.0, 0.0, 0.0, 1.0);
        gMotion[pix] = mv;
        gAlbedo[pix] = float4(diffuse, 1.0);
        gSpecAlbedo[pix] = float4(specular, 1.0);
        gSpecMotion[pix] = mv;
#ifdef CAUSTICA_FG_MIRROR
        fgReflectionMotion = mv;
#endif
        return appliedReason;
    }
    if (!all(isfinite(geometry.normal))
            || !psrProjectionValid(worldPush.curViewProj, worldPush.prevViewProj, geometry, worldPush.camDelta, size))
        return PSR_GLASS_PROJECTION;
    float4 cur = mul(worldPush.curViewProj, float4(geometry.position, 1.0));
    float2 mv = reflectionGuideMotion(worldPush.curViewProj, worldPush.prevViewProj,
            float4(geometry.position, 1.0), float4(geometry.previousPosition + worldPush.camDelta, 1.0), size);
    gDepth[pix] = cur.z / cur.w;
    gNormal[pix] = float4(geometry.normal, rough);
    gMotion[pix] = mv;
    gAlbedo[pix] = float4(diffuse, 1.0);
    gSpecAlbedo[pix] = float4(specular, 1.0);
    gSpecMotion[pix] = mv;
#ifdef CAUSTICA_FG_MIRROR
    fgReflectionMotion = mv;
#endif
    return appliedReason;
}

// Diagnostic codes deliberately remain distinct from the success codes (0-15).
public static const uint PSR_GLASS_ENTRY = 16u;
public static const uint PSR_GLASS_BUDGET = 17u;
public static const uint PSR_GLASS_MIXED = 18u;
public static const uint PSR_GLASS_EXIT = 19u;
public static const uint PSR_GLASS_NORMAL = 20u;
public static const uint PSR_GLASS_ABSORPTION = 21u;
public static const uint PSR_GLASS_PROJECTION = 22u;

public float3 glassRejectColor(uint reason) {
    switch(reason) {
        case PSR_GLASS_ENTRY: return float3(0.48,0.20,0.08); // brown
        case PSR_GLASS_BUDGET: return float3(0.28,0.28,0.85); // indigo
        case PSR_GLASS_MIXED: return float3(1.0,0.40,0.65); // rose
        case PSR_GLASS_EXIT: return float3(0.80,0.72,0.50); // beige
        case PSR_GLASS_NORMAL: return float3(1.0,0.08,0.08); // red
        case PSR_GLASS_ABSORPTION: return float3(0.65,0.30,0.0); // amber-brown
        case PSR_GLASS_PROJECTION: return float3(0.65,0.65,1.0); // periwinkle
        default: return psrReasonColor(reason);
    }
}
