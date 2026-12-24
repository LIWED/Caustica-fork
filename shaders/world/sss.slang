// Physically-based optical subsurface scattering (SSS) module shared across Pass B1, Pass B2, and RIS.
// Supports four chromatic absorption spectra (chlorophyll/albedo, dermal hemoglobin, glacial snow/ice,
// warm wax/honey), normalized dual-lobe Henyey-Greenstein phase, wrap-around grazing translucency,
// Burley tangent-plane shadow-edge radial diffusion, and strictly energy-conserving thin-foliage
// indirect transmission.
module sss;

import world_common;
import world_core;
import math;

// Chromatic extinction coefficient sigma_a for Beer-Lambert subsurface transmission exp(-d * density * sigma_a).
public float3 sssAbsorptionCoeff(float3 albedo, uint tintMode) {
    float3 alb = clamp(albedo, float3(0.02), float3(0.98));
    if (tintMode == 1u) {
        // Dermal / living mob skin: red penetrates farthest (~3x deeper than blue/green).
        return float3(0.38, 0.96, 1.36) * lerp(float3(1.0), float3(1.18) - alb, 0.45);
    }
    if (tintMode == 2u) {
        // Glacial snow & solid ice: cyan-blue penetrates farthest, red absorbs fastest.
        return float3(1.22, 0.58, 0.34) * lerp(float3(1.0), float3(1.15) - alb, 0.25);
    }
    if (tintMode == 3u) {
        // Warm wax / honey / pumpkin / calcite / mineral: warm golden-ivory scatter.
        return float3(0.36, 0.68, 1.18) * lerp(float3(1.0), float3(1.18) - alb, 0.45);
    }
    // Mode 0: albedo-chromatic (chlorophyll leaves/grass, coral, slime, amethyst, moss, wool).
    return max(float3(1.18) - alb, float3(0.18));
}

// Normalized dual-lobe scattering phase (4*PI average == 1.0): thin foliage keeps a strong forward
// sunlight lobe while thick volumetric solids (snow, ice, wax, skin) scatter nearly isotropically.
public float sssPhaseFunction(float cosT, bool isThin) {
    float g = isThin ? 0.56 : 0.24;
    float forwardWeight = isThin ? 0.52 : 0.22;
    return lerp(1.0, hg(cosT, g) * (4.0 * PI), forwardWeight);
}

// Smooth grazing/back-facing wrap factor so vertical grass blades and leaf edges at noon stay bright
// across ndl == 0 without harsh Lambertian dark seams.
public float sssBackWrap(float rawNdl, bool isThin) {
    return isThin ? saturate((0.35 - rawNdl) / 1.35) : saturate((0.18 - rawNdl) / 1.18);
}

// Maximum 3D optical penetration depth (in blocks) for the hardware thickness RayQuery.
public float sssMaxPenetration(float sssStrengthUnit, bool isThin, uint quality) {
    float qScale = quality >= 2u ? 1.20 : (quality == 0u ? 0.85 : 1.0);
    if (isThin) {
        return clamp((0.85 + 1.55 * sssStrengthUnit) * qScale, 0.60, 2.75);
    }
    return clamp((0.45 + 0.95 * sssStrengthUnit) * qScale, 0.35, 1.65);
}

// C1-smooth boundary taper (1 - u^2)^2 reaching exact 0.0 with zero derivative at maxPenetration,
// preventing any hard brightness cliff where the finite thickness probe ends.
public float sssRangeWindow(float distance, float maxDistance) {
    float u = saturate(distance / max(maxDistance, 1.0e-4));
    float w = 1.0 - u * u;
    return w * w;
}

// Chromatic Beer-Lambert transmission through measured 3D thickness (blocks).
public float3 sssTransmitColor(float thickness, float sssStrengthUnit, float3 diffAlb,
                               bool isThin, uint tintMode) {
    float density = isThin ? 1.35 : (4.60 / max(0.40 + 0.60 * sssStrengthUnit, 0.40));
    float3 sigma = sssAbsorptionCoeff(diffAlb, tintMode);
    return exp(-max(thickness, 0.0) * density * sigma);
}

// Windowed Beer-Lambert transmission guaranteed to taper smoothly to zero at maxPenetration.
public float3 sssTransmitColorWindowed(float thickness, float maxPenetration, float sssStrengthUnit,
                                       float3 diffAlb, bool isThin, uint tintMode) {
    float win = sssRangeWindow(thickness, maxPenetration);
    if (win <= 0.0) return float3(0.0);
    // Small optical floor on thick solids prevents razor-bright hairline spikes at 90-degree corners.
    float effThick = isThin ? max(thickness, 0.0) : (max(thickness, 0.0) + 0.05);
    return sssTransmitColor(effThick, sssStrengthUnit, diffAlb, isThin, tintMode) * win;
}

// Full directional backlit / canopy-filtered SSS radiance (unit-incident light radiance multiplied by
// caller's cloud + shadow transmittance).
public float3 sssSolarTranslucency(float3 diffAlb, float sssUnit, bool isThin, uint tintMode,
                                   float globalStrength, float rawNdl, float cosT,
                                   float thickness, float maxPenetration, float3 incidentRadiance) {
    if (sssUnit <= 0.0 || globalStrength <= 0.0) return float3(0.0);
    float wrap = sssBackWrap(rawNdl, isThin);
    if (wrap <= 0.0) return float3(0.0);
    float phase = sssPhaseFunction(cosT, isThin);
    float3 transmit = sssTransmitColorWindowed(thickness, maxPenetration, sssUnit, diffAlb, isThin, tintMode);
    float baseGain = isThin ? 0.88 : 0.48;
    return diffAlb * (INV_PI * sssUnit * globalStrength * baseGain * wrap * phase) * transmit * incidentRadiance;
}

// Zero-extra-ray grazing wrap boost for already sunlit front-facing SSS surfaces (smooths the
// front-to-back terminator on vertical grass, snow ridges, skin, and wax).
public float3 sssFrontLitWrap(float3 diffAlb, float sssUnit, bool isThin, uint tintMode,
                              float globalStrength, float rawNdl, float3 incidentRadiance) {
    if (sssUnit <= 0.0 || globalStrength <= 0.0 || rawNdl <= 0.0) return float3(0.0);
    float grazing = smoothstep(isThin ? 0.55 : 0.42, 0.0, rawNdl);
    if (grazing <= 0.001) return float3(0.0);
    float3 tint = sssTransmitColor(isThin ? 0.16 : 0.22, sssUnit, diffAlb, isThin, tintMode);
    float gain = isThin ? 0.24 : 0.12;
    return diffAlb * (INV_PI * sssUnit * globalStrength * gain * grazing) * tint * incidentRadiance;
}

// Interleaved Gradient Noise rotated across frames for clean 1-SPP DLSS-RR subsurface diffusion.
public float sssIgn(uint2 pixel, uint frameIndex, uint salt) {
    float2 p = float2(pixel) + float2(float((frameIndex + salt * 13u) & 255u) * 5.588238,
                                      float((frameIndex * 3u + salt * 7u) & 255u) * 3.719152);
    return frac(52.9829189 * frac(0.06711056 * p.x + 0.00583715 * p.y));
}

// Compute one blue-noise diffused subsurface scatter direction inside a solid SSS medium.
// Replaces unscattered straight-line laser thickness probes so block edges, corners, and shadows
// on sunlit opposite faces diffuse organically instead of projecting hard geometric steps.
public float3 sssDiffusedProbeDir(float3 geoN, float3 lightDir, float sssUnit,
                                  uint2 pixel, uint frameIndex, uint salt) {
    float u1 = sssIgn(pixel, frameIndex, salt);
    float u2 = sssIgn(pixel, frameIndex, salt + 1u);
    float spread = lerp(0.55, 0.30, saturate(sssUnit)); // cos half-angle (~56..72 deg cone)
    float cosA = lerp(1.0, spread, u1 * u1);
    float sinA = sqrt(max(0.0, 1.0 - cosA * cosA));
    float phi = (2.0 * PI) * u2;
    float3 axis = normalize(lightDir);
    float3 up = abs(axis.y) < 0.9 ? float3(0.0, 1.0, 0.0) : float3(1.0, 0.0, 0.0);
    float3 t = normalize(cross(up, axis));
    float3 b = cross(axis, t);
    float3 dir = normalize(t * (sinA * cos(phi)) + b * (sinA * sin(phi)) + axis * cosA);
    // Keep the probe strictly inside the solid volume (-geoN hemisphere) so it never skims out immediately.
    float inward = dot(dir, -geoN);
    if (inward < 0.10) {
        dir = normalize(dir + (-geoN) * (0.14 - inward));
    }
    return dir;
}

// Compute one Burley-distributed tangent-plane diffusion offset for front-face shadow-edge bleeding.
// Returns world offset + radial distance r (blocks) and max disk radius outMaxRadius.
public float3 sssBurleySampleOffset(float3 geoN, float sssUnit, uint quality, uint2 pixel,
                                    uint frameIndex, out float outRadius, out float outMaxRadius) {
    float maxR = (quality >= 2u ? 0.40 : 0.28) * clamp(sssUnit, 0.15, 1.0);
    float u1 = sssIgn(pixel, frameIndex, 1u);
    float u2 = sssIgn(pixel, frameIndex, 2u);
    // Quadratic radial draw concentrates samples near the shadow boundary with a smooth tail to maxR.
    float r = maxR * (0.06 + 0.94 * (u1 * u1));
    float phi = (2.0 * PI) * u2;
    float3 up = abs(geoN.y) < 0.9 ? float3(0.0, 1.0, 0.0) : float3(1.0, 0.0, 0.0);
    float3 t = normalize(cross(up, geoN));
    float3 b = cross(geoN, t);
    outRadius = r;
    outMaxRadius = maxR;
    return (t * cos(phi) + b * sin(phi)) * r;
}

// Chromatic Burley shadow-edge bleed radiance when a tangent-jittered neighbor is directly sunlit.
public float3 sssBurleyBleedRadiance(float3 diffAlb, float sssUnit, uint tintMode,
                                     float globalStrength, float rawNdl, float radius,
                                     float maxRadius, float3 incidentRadiance) {
    float win = sssRangeWindow(radius, maxRadius);
    if (win <= 0.0) return float3(0.0);
    float3 sigma = sssAbsorptionCoeff(diffAlb, tintMode);
    // Windowed exponential diffusion falloff: strongest right at the shadow edge, tapering smoothly to 0.
    float3 falloff = exp(-radius * 4.5 * sigma) * win;
    float facing = saturate(0.24 + 0.76 * rawNdl);
    return diffAlb * (INV_PI * 0.36 * sssUnit * globalStrength * facing) * falloff * incidentRadiance;
}

// Local area-light / handheld-light / dropped-light chromatic SSS contribution (both thin and thick).
public float3 sssLocalLightFactor(float3 diffAlb, float sssEncoded, float globalStrength,
                                  float rawNdl, float cosT) {
    float sssUnit = decodeSssStrength(sssEncoded);
    if (sssUnit <= 0.0 || globalStrength <= 0.0) return float3(0.0);
    bool isThin = decodeSssThin(sssEncoded);
    uint tintMode = decodeSssTintMode(sssEncoded);
    float backNdl = max(0.0, -rawNdl);
    if (backNdl <= 0.0) return float3(0.0);
    float phase = sssPhaseFunction(cosT, isThin);
    float effThickness = isThin ? 0.22 : 0.26;
    float3 transmit = sssTransmitColor(effThickness, sssUnit, diffAlb, isThin, tintMode);
    float gain = isThin ? 0.82 : 0.44;
    return diffAlb * (INV_PI * sssUnit * globalStrength * gain * backNdl * phase) * transmit;
}

// Strictly energy-conserving indirect transmission probability & chromatic tint for thin foliage
// bounce continuations (sky light & local lamps filtering through tree canopies and bushes).
public float sssIndirectThinProb(float sssUnit, bool isThin, float globalStrength) {
    if (!isThin || sssUnit <= 0.0 || globalStrength <= 0.0) return 0.0;
    return clamp(0.28 * sssUnit * min(globalStrength, 1.5), 0.0, 0.44);
}

public float3 sssIndirectThinTint(float3 diffAlb, uint tintMode) {
    float3 sigma = sssAbsorptionCoeff(diffAlb, tintMode);
    // Strictly <= diffAlb in every channel so bounce continuation never injects energy or fireflies.
    return diffAlb * saturate(exp(-0.28 * sigma));
}
