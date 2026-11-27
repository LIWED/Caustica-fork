// Pass B owns replacement guides. The terminal payload is the same
// payload the lighting loop will shade; no independent reflection hit is used.
import world_common;
import world_core;
import math;
import rr_guide_math;

// Thin SSS is local backlighting at the accepted hit, not another optical
// interface. It does not invalidate the virtual surface or its motion.
public static const uint PSR_APPLIED_THIN_SSS = 10u;

public bool actualPsrApplied(uint reason) {
    return reason == PSR_APPLIED || reason == PSR_APPLIED_THIN_SSS;
}

public uint psrActualEndpointReason(bool opaque, bool delta, float emission, float sss, float3 normal) {
    if (!isfinite(sss) || sss < 0.0 || !isfinite(emission)) return PSR_INVALID_GEOMETRY;
    // Retain all existing endpoint exclusions except finite thin-surface SSS.
    // Emissive terminals and real transmission interfaces still fall back.
    uint reason = psrEndpointReason(opaque, delta, emission, 0.0, normal);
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

public uint writeActualPsrGuides(int2 pix, float2 size, PsrActualMirror mirror,
        float3 rayOrigin, float3 rayDirection) {
    if (payload.hitT < 0.0) return PSR_ENDPOINT_SKY;
    uint reason = psrActualEndpointReason(payloadMaterial() == MATERIAL_OPAQUE,
            isDeltaAlpha(payloadRoughness()), payloadEmission(), payloadSss(), float3(payload.normal));
    if (!actualPsrApplied(reason)) return reason;
    float3 hit = (rayOrigin - worldPush.camOffset) + rayDirection * payload.hitT;
    // P0 uses the same plane normal in both frames (rotating mirrors are not yet supported).
    PsrVirtualGeometry geometry = unfoldMirrorGuide(mirror.position, mirror.normal, mirror.normal,
            mirror.motion, hit, float3(payload.motionPrev), float3(payload.normal));
    if (!psrProjectionValid(worldPush.curViewProj, worldPush.prevViewProj, geometry, worldPush.camDelta, size))
        return PSR_INVALID_GEOMETRY;
    float4 cur = mul(worldPush.curViewProj, float4(geometry.position, 1.0));
    float2 mv = reflectionGuideMotion(worldPush.curViewProj, worldPush.prevViewProj,
            float4(geometry.position, 1.0), float4(geometry.previousPosition + worldPush.camDelta, 1.0), size);
    float rough = clamp(payloadRoughness(), 0.0, 1.0);
    // Thin SSS uses this same diffuse color in the lighting loop. Do not multiply
    // albedo by SSS strength: directional backlighting is already in the radiance.
    float3 diffuse = mirror.weight * float3(payload.albedo) * (1.0 - clamp(payloadMetalness(), 0.0, 1.0));
    float3 specular = mirror.weight * rrSpecularAlbedo(payload.f0, rough,
            dot(normalize(float3(payload.normal)), -rayDirection));
    // Commit all six attributes together, and only after all validation succeeds.
    gDepth[pix] = cur.z / cur.w;
    gNormal[pix] = float4(geometry.normal, rough);
    gMotion[pix] = mv;
    gAlbedo[pix] = float4(diffuse, 1.0);
    gSpecAlbedo[pix] = float4(specular, 1.0);
    gSpecMotion[pix] = mv; // endpoint approximation for its own non-delta lobe
    return reason;
}

public float3 actualPsrDebugColor(int2 pix, uint reason) {
    if (pc.debugView == 8u) return actualPsrApplied(reason) ? float3(1.0) : float3(0.0);
    // Bright lime distinguishes an accepted thin-SSS terminal from ordinary green.
    if (pc.debugView == 9u) return reason == PSR_APPLIED_THIN_SSS
            ? float3(0.55, 1.0, 0.0) : psrReasonColor(reason);
    if (!actualPsrApplied(reason)) return outImage[pix].xyz;
    if (pc.debugView == 1u) return gNormal[pix].xyz * 0.5 + 0.5;
    if (pc.debugView == 2u) return gAlbedo[pix].xyz;
    if (pc.debugView == 3u) return float3(gDepth[pix]);
    if (pc.debugView == 4u) return float3(gNormal[pix].w);
    if (pc.debugView == 6u) return gSpecAlbedo[pix].xyz;
    if (pc.debugView == 7u) return float3(clamp(0.5 + gSpecMotion[pix] * 0.05, 0.0, 1.0), 0.5);
    return float3(clamp(0.5 + gMotion[pix] * 0.05, 0.0, 1.0), 0.5);
}
