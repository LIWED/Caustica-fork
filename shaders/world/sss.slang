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

// Maximum 3D optical penetration depth (in blocks) for directional sunlight hardware thickness queries.
public float sssMaxPenetration(float sssStrengthUnit, bool isThin, uint quality) {
    float qScale = quality >= 2u ? 1.20 : (quality == 0u ? 0.85 : 1.0);
    if (isThin) {
        return clamp((0.85 + 1.55 * sssStrengthUnit) * qScale, 0.60, 2.75);
    }
    return clamp((0.45 + 0.95 * sssStrengthUnit) * qScale, 0.35, 1.65);
}

// Maximum 3D optical penetration depth (in blocks) for local emissive blocks and dynamic lights.
// Local emitters already decay by 1/d^2, so a 1-block-thick snow/ice/wool/wax wall must transmit
// smoothly across all quality tiers while tapering cleanly to exact zero before 2 full blocks.
public float sssLocalMaxPenetration(float sssStrengthUnit, bool isThin, uint quality) {
    float qScale = quality >= 2u ? 1.20 : (quality == 0u ? 0.85 : 1.0);
    if (isThin) {
        return clamp((0.85 + 1.55 * sssStrengthUnit) * qScale, 0.60, 2.75);
    }
    return clamp((1.12 + 0.82 * sssStrengthUnit) * qScale, 1.05, 1.95);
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
    // Optical floor on thick solids prevents razor-bright hairline spikes at 90-degree corners.
    float effThick = isThin ? max(thickness, 0.0) : (max(thickness, 0.0) + 0.08);
    return sssTransmitColor(effThick, sssStrengthUnit, diffAlb, isThin, tintMode) * win;
}

// Windowed chromatic Beer-Lambert transmission calibrated for local emissive blocks / dynamic lights
// (applied once after measuring real 3D thickness via hardware RayQuery; never double-attenuated).
public float3 sssLocalTransmitWindowed(float thickness, float maxPenetration, float sssStrengthUnit,
                                       float3 diffAlb, bool isThin, uint tintMode) {
    float win = sssRangeWindow(thickness, maxPenetration);
    if (win <= 0.0) return float3(0.0);
    float density = isThin ? 1.15 : (2.65 / max(0.40 + 0.60 * sssStrengthUnit, 0.40));
    float effThick = isThin ? max(thickness, 0.0) : (max(thickness, 0.0) + 0.06);
    float3 sigma = sssAbsorptionCoeff(diffAlb, tintMode);
    return exp(-effThick * density * sigma) * win;
}

// Albedo-free irradiance (radiance / diffAlb) for directional backlit / canopy-filtered SSS.
// Lets Pass B1 and Pass B2 fold SSS irradiance into SHaRC deposits with exact albedo parity.
public float3 sssSolarTranslucencyIrrad(float3 diffAlb, float sssUnit, bool isThin, uint tintMode,
                                        float globalStrength, float rawNdl, float cosT,
                                        float thickness, float maxPenetration, float3 incidentRadiance) {
    if (sssUnit <= 0.0 || globalStrength <= 0.0) return float3(0.0);
    float wrap = sssBackWrap(rawNdl, isThin);
    if (wrap <= 0.0) return float3(0.0);
    float phase = sssPhaseFunction(cosT, isThin);
    float3 transmit = sssTransmitColorWindowed(thickness, maxPenetration, sssUnit, diffAlb, isThin, tintMode);
    float baseGain = isThin ? 0.88 : 0.48;
    return (INV_PI * sssUnit * globalStrength * baseGain * wrap * phase) * transmit * incidentRadiance;
}

// Full directional backlit / canopy-filtered SSS radiance (unit-incident light radiance multiplied by
// caller's cloud + shadow transmittance).
public float3 sssSolarTranslucency(float3 diffAlb, float sssUnit, bool isThin, uint tintMode,
                                   float globalStrength, float rawNdl, float cosT,
                                   float thickness, float maxPenetration, float3 incidentRadiance) {
    return diffAlb * sssSolarTranslucencyIrrad(diffAlb, sssUnit, isThin, tintMode,
            globalStrength, rawNdl, cosT, thickness, maxPenetration, incidentRadiance);
}

// Albedo-free grazing wrap irradiance for already lit front-facing SSS surfaces.
public float3 sssFrontLitWrapIrrad(float3 diffAlb, float sssUnit, bool isThin, uint tintMode,
                                   float globalStrength, float rawNdl, float3 incidentRadiance) {
    if (sssUnit <= 0.0 || globalStrength <= 0.0 || rawNdl <= 0.0) return float3(0.0);
    float grazing = smoothstep(isThin ? 0.55 : 0.42, 0.0, rawNdl);
    if (grazing <= 0.001) return float3(0.0);
    float3 tint = sssTransmitColor(isThin ? 0.16 : 0.22, sssUnit, diffAlb, isThin, tintMode);
    float gain = isThin ? 0.24 : 0.12;
    return (INV_PI * sssUnit * globalStrength * gain * grazing) * tint * incidentRadiance;
}

// Zero-extra-ray grazing wrap boost for already sunlit front-facing SSS surfaces (smooths the
// front-to-back terminator on vertical grass, snow ridges, skin, and wax).
public float3 sssFrontLitWrap(float3 diffAlb, float sssUnit, bool isThin, uint tintMode,
                              float globalStrength, float rawNdl, float3 incidentRadiance) {
    return diffAlb * sssFrontLitWrapIrrad(diffAlb, sssUnit, isThin, tintMode,
            globalStrength, rawNdl, incidentRadiance);
}

// Two truly 2D-independent blue-noise / R2 quasi-random uniforms (corr ~ 0.002) for 1-SPP DLSS-RR
// subsurface diffusion. Replaces the prior same-slope IGN pair whose difference locked onto 2 values.
public float2 sssBlueNoise2(uint2 pixel, uint frameIndex, uint salt) {
    uint f1 = (frameIndex + salt * 37u) & 1023u;
    float2 p1 = float2(pixel) + float2(float(f1) * 5.588238, float(f1) * 5.588238);
    float u1 = frac(52.9829189 * frac(0.06711056 * p1.x + 0.00583715 * p1.y));

    uint f2x = (frameIndex * 3u + salt * 53u) & 1023u;
    uint f2y = (frameIndex * 5u + salt * 19u) & 1023u;
    float2 p2 = float2(pixel.yx) + float2(float(f2x) * 7.13191, float(f2y) * 3.71915);
    float u2 = frac(52.9829189 * frac(0.06711056 * p2.x + 0.00583715 * p2.y)
            + float(frameIndex & 1023u) * 0.7548776662);
    return float2(u1, u2);
}

public float sssIgn(uint2 pixel, uint frameIndex, uint salt) {
    return sssBlueNoise2(pixel, frameIndex, salt).x;
}

// Compute one 2D blue-noise diffused subsurface scatter direction inside a solid SSS medium.
// For directional sunlight, centers along the slab-diffusion axis normalize(-geoN + 0.50*lightDir)
// within a ~28..39 deg cone so 1-block snow/ice walls maintain 85-98% hit rate (low 1-SPP variance,
// eliminating DLSS-RR watercolor blotches) while smoothly feathering edges and shadow transitions.
// For local lights, focuses tightly toward the emitter (~16..28 deg cone) with soft edge feathering.
public float3 sssDiffusedProbeDir(float3 geoN, float3 lightDir, float sssUnit, bool isLocal,
                                  uint2 pixel, uint frameIndex, uint salt) {
    float2 u = sssBlueNoise2(pixel, frameIndex, salt);
    float3 normL = normalize(lightDir);
    // For local lights grazing thin slabs/carpets (small dot(normL, -geoN)), pull the axis inward
    // so probes dive into the emitter plane below rather than skimming out a 1-pixel rim; for steep
    // side-face angles already pointing inward, stay locked onto normL to hit floor/wall emitters.
    float inwardL = max(0.0, dot(normL, -geoN));
    float inwardBias = isLocal ? lerp(0.35, 0.05, smoothstep(0.0, 0.65, inwardL)) : 0.0;
    float3 axis = isLocal
            ? normalize(normL + (-geoN) * inwardBias)
            : normalize((-geoN) + normL * 0.50);
    float spread = isLocal
            ? lerp(0.96, 0.88, saturate(sssUnit))
            : lerp(0.88, 0.78, saturate(sssUnit));
    float cosA = lerp(1.0, spread, u.x * u.x);
    float sinA = sqrt(max(0.0, 1.0 - cosA * cosA));
    float phi = (2.0 * PI) * u.y;
    float3 up = abs(axis.y) < 0.9 ? float3(0.0, 1.0, 0.0) : float3(1.0, 0.0, 0.0);
    float3 t = normalize(cross(up, axis));
    float3 b = cross(axis, t);
    float3 dir = normalize(t * (sinA * cos(phi)) + b * (sinA * sin(phi)) + axis * cosA);
    // Keep the probe strictly inside the solid volume (-geoN hemisphere) so it never skims out immediately.
    float minInward = isLocal ? 0.22 : 0.15;
    float clampInward = isLocal ? 0.26 : 0.18;
    float inward = dot(dir, -geoN);
    if (inward < minInward) {
        dir = normalize(dir + (-geoN) * (clampInward - inward));
    }
    return dir;
}

// Compute one Burley-distributed tangent-plane diffusion offset for front-face shadow-edge bleeding.
// Returns world offset + radial distance r (blocks) and max disk radius outMaxRadius.
public float3 sssBurleySampleOffset(float3 geoN, float sssUnit, uint quality, uint2 pixel,
                                    uint frameIndex, out float outRadius, out float outMaxRadius) {
    float maxR = (quality >= 2u ? 0.40 : 0.28) * clamp(sssUnit, 0.15, 1.0);
    float2 u = sssBlueNoise2(pixel, frameIndex, 1u);
    // Quadratic radial draw concentrates samples near the shadow boundary with a smooth tail to maxR.
    float r = maxR * (0.06 + 0.94 * (u.x * u.x));
    float phi = (2.0 * PI) * u.y;
    float3 up = abs(geoN.y) < 0.9 ? float3(0.0, 1.0, 0.0) : float3(1.0, 0.0, 0.0);
    float3 t = normalize(cross(up, geoN));
    float3 b = cross(geoN, t);
    outRadius = r;
    outMaxRadius = maxR;
    return (t * cos(phi) + b * sin(phi)) * r;
}

// Albedo-free Burley shadow-edge bleed irradiance when a tangent-jittered neighbor is directly sunlit.
public float3 sssBurleyBleedIrrad(float3 diffAlb, float sssUnit, uint tintMode,
                                  float globalStrength, float rawNdl, float radius,
                                  float maxRadius, float3 incidentRadiance) {
    float win = sssRangeWindow(radius, maxRadius);
    if (win <= 0.0) return float3(0.0);
    float3 sigma = sssAbsorptionCoeff(diffAlb, tintMode);
    // Windowed exponential diffusion falloff: strongest right at the shadow edge, tapering smoothly to 0.
    float3 falloff = exp(-radius * 4.5 * sigma) * win;
    float facing = saturate(0.24 + 0.76 * rawNdl);
    return (INV_PI * 0.36 * sssUnit * globalStrength * facing) * falloff * incidentRadiance;
}

// Chromatic Burley shadow-edge bleed radiance when a tangent-jittered neighbor is directly sunlit.
public float3 sssBurleyBleedRadiance(float3 diffAlb, float sssUnit, uint tintMode,
                                     float globalStrength, float rawNdl, float radius,
                                     float maxRadius, float3 incidentRadiance) {
    return diffAlb * sssBurleyBleedIrrad(diffAlb, sssUnit, tintMode, globalStrength,
            rawNdl, radius, maxRadius, incidentRadiance);
}

// Albedo-free local-light SSS base irradiance scale (without Beer-Lambert depth exponential, which is
// applied exactly once in shadeReservoir / shadeDynamicLights after measuring 3D thickness).
public float sssLocalLightBaseIrrad(float sssEncoded, float globalStrength, float rawNdl, float cosT) {
    float sssUnit = decodeSssStrength(sssEncoded);
    if (sssUnit <= 0.0 || globalStrength <= 0.0) return 0.0;
    bool isThin = decodeSssThin(sssEncoded);
    float backNdl = max(0.0, -rawNdl);
    float wrap = isThin ? (0.26 + 0.74 * backNdl) : (0.14 + 0.86 * backNdl);
    float phase = sssPhaseFunction(cosT, isThin);
    float gain = isThin ? 1.05 : 0.88;
    return INV_PI * sssUnit * globalStrength * gain * wrap * phase;
}

// Local area-light / handheld-light / dropped-light SSS base factor (multiplied by exact
// sssLocalTransmitWindowed after hardware thickness RayQuery in the shading caller).
public float3 sssLocalLightFactor(float3 diffAlb, float sssEncoded, float globalStrength,
                                  float rawNdl, float cosT) {
    float baseIrrad = sssLocalLightBaseIrrad(sssEncoded, globalStrength, rawNdl, cosT);
    return baseIrrad > 0.0 ? (diffAlb * baseIrrad) : float3(0.0);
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
