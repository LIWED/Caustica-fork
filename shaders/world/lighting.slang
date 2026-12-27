// Direct lighting reservoir shading (raygen TraceRay / RayQuery visibility wrapper over lighting_ris).
module lighting;
__exported import lighting_ris;
import world_common;
import world_core;
import math;
import trace;
import sss;
#ifndef CAUSTICA_LIGHTING_PROBE
import shadow_query;
#endif


// Shade the selected candidate using its stored contribution and current visibility.
// The one ray serves whichever term fired for
// the survivor (front BRDF, twoSided billboard, or SSS backscatter) — the origin is biased toward the
// sample's side of the surface.
public float3 shadeReservoir(Reservoir s, float3 hitPos, float3 n) {
    // Collapse contribution * W before TraceRay so s.W does not stay live across visibility().
    float3 unshadowed = s.contribution * s.W;
    if (s.W <= 0.0 || s.phat <= 0.0 || max(unshadowed.r, max(unshadowed.g, unshadowed.b)) <= 0.0) {
        return float3(0.0, 0.0, 0.0);
    }
    // Pick the shadow-ray origin on the sample's side of the surface FIRST, then measure the ray from
    // that origin — measuring dist from hitPos while tracing from the biased origin shifts the ray tip
    // up to SURF_BIAS*ndl toward the emitter plane, beating the 0.001*dist stop-short margin for lights
    // closer than ~SURF_BIAS/0.001 blocks -> shadow ray hits the emitter's own face -> per-texel black.
    float side = dot(n, s.pos - hitPos) >= 0.0 ? 1.0 : -1.0;
    float3 origin = hitPos + side * n * SURF_BIAS;
    float3 toL = s.pos - origin;
    float dist = length(toL);
    // Stop just short of the sample point so the ray doesn't self-occlude on the emitter's own face.
    VisibilityResult shadow = visibility(origin, toL / dist, dist * 0.999);
    return unshadowed * shadow.transmittance;
}

public float3 shadeReservoirMisWithIrrad(Reservoir s, float3 hitPos, float3 n, float3 geoN, float3 v,
                                         float3 diffAlb, float rough, float ps, bool exactSpecular,
                                         bool enableMis, float sssEncoded, uint sssQuality, uint2 pixel,
                                         out float3 outDiffuseIrrad, out uint outShadowFlags) {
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
    outShadowFlags |= 1u; // survivor non-zero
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
    outShadowFlags |= 2u; // shadow ray cast
    VisibilityResult shadow;
    if (side < 0.0 && sssEncoded > 0.0) {
        float sssUnit = decodeSssStrength(sssEncoded);
        bool sssThin = decodeSssThin(sssEncoded);
        uint sssTintMode = decodeSssTintMode(sssEncoded);
        float maxPen = sssLocalMaxPenetration(sssUnit, sssThin, sssQuality);
#ifdef CAUSTICA_LIGHTING_PROBE
        float3 origin = hitPos - geoN * SURF_BIAS;
        float3 toL = s.pos - origin;
        float dist = length(toL);
        shadow = visibility(origin, toL / max(dist, 1.0e-5), max(dist - 0.015, dist * 0.990));
        shadow.transmittance *= sssLocalTransmitWindowed(sssThin ? 0.22 : 0.30, maxPen, sssUnit,
                diffAlb, sssThin, sssTintMode);
#else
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
#endif
    } else {
        float3 origin = hitPos + side * geoN * SURF_BIAS;
        float3 toL = s.pos - origin;
        float dist = length(toL);
        shadow = visibilityAt(origin, toL / max(dist, 1.0e-5), dist * 0.999, pixel);
    }
    if (max(shadow.transmittance.r, max(shadow.transmittance.g, shadow.transmittance.b)) <= 0.0) {
        outShadowFlags |= 4u; // fully occluded
    }
    outDiffuseIrrad = s.diffuseIrrad * (s.W * misWeight) * shadow.transmittance;
    return unshadowed * shadow.transmittance;
}

public float3 shadeReservoirMis(Reservoir s, float3 hitPos, float3 n, float3 v,
                                float rough, float ps, bool exactSpecular, bool enableMis) {
    float3 unusedIrrad;
    uint unusedFlags;
    return shadeReservoirMisWithIrrad(s, hitPos, n, n, v, float3(1.0), rough, ps, exactSpecular,
            enableMis, 0.0, 1u, uint2(0u, 0u), unusedIrrad, unusedFlags);
}
