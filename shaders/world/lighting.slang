// Direct lighting reservoir shading (raygen TraceRay visibility wrapper over lighting_ris).
module lighting;
__exported import lighting_ris;
import world_common;
import world_core;
import math;
import trace;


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
                                         float rough, float ps, bool exactSpecular, bool enableMis,
                                         out float3 outDiffuseIrrad, out uint outShadowFlags) {
    outDiffuseIrrad = float3(0.0, 0.0, 0.0);
    outShadowFlags = 0u;
    float3 unshadowed = s.contribution * s.W;
    if (s.W <= 0.0 || s.phat <= 0.0 || max(unshadowed.r, max(unshadowed.g, unshadowed.b)) <= 0.0) {
        return float3(0.0, 0.0, 0.0);
    }
    float3 toSurf = s.pos - hitPos;
    float side = dot(n, toSurf) >= 0.0 ? 1.0 : -1.0;
    // Reject front-hemisphere POM/normal-map candidates that actually lie behind the geometric wall plane.
    if (side > 0.0 && dot(geoN, toSurf) <= 0.0) {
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
    float3 origin = hitPos + side * geoN * SURF_BIAS;
    float3 toL = s.pos - origin;
    float dist = length(toL);
    outShadowFlags |= 2u; // shadow ray cast
    VisibilityResult shadow = visibility(origin, toL / max(dist, 1.0e-5), dist * 0.999);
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
    return shadeReservoirMisWithIrrad(s, hitPos, n, n, v, rough, ps, exactSpecular, enableMis,
            unusedIrrad, unusedFlags);
}
