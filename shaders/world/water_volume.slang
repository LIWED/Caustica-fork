// Water absorption applies to every segment. Direct shafts are evaluated once
// per camera ray after its guides are committed, never per bounce or per SPP.
import world_common;
import world_core;
import math;
import medium;
import trace;
import hpwater;
#ifdef CAUSTICA_VOLUME_CLOUDS
import cloud_nubis;
#else
import cloud_volume;
#endif

public static const float WATER_VOLUME_MAX_DISTANCE = 48.0;
public static const float3 WATER_TRANSPARENCY_EXTINCTION_MAX = float3(0.14, 0.14, 0.14);

public float3 waterEffectiveExtinction(float3 baseExtinction, bool water,
                                       float waterTransparency) {
    if (!water) return baseExtinction;
    float clarity = clamp(waterTransparency * 0.5, 0.0, 1.0);
    float3 extraExtinction = WATER_TRANSPARENCY_EXTINCTION_MAX * (1.0 - clarity);
    return baseExtinction + extraExtinction;
}

// The shadow any-hit shader supplies interface transmission and the nearest
// water exit. Account for the submerged part of the incident path separately.
public float3 waterSunTransmission(float3 extinction, float exitDistance, float strength) {
    if (!(exitDistance > 0.0)) return float3(1.0);
    return lerp(float3(1.0), exp(-max(extinction, 0.0) * exitDistance), saturate(strength));
}

public float waterFogGuideWeight(float greenExtinction, float distance, float strength) {
    float opticalDepth = max(0.0, greenExtinction * distance) * clamp(strength, 0.0, 2.0);
    return 1.0 - exp(-opticalDepth);
}

public float3 waterSecondaryScatter(float3 transmittance, float3 radiance, float strength) {
    float daylight = saturate(dot(max(radiance, 0.0), float3(0.2126, 0.7152, 0.0722)) / 21.0);
    float3 deep = lerp(float3(0.010, 0.21, 0.51), float3(0.010, 0.49, 0.43), worldPush.waterScatter.z);
    return saturate(1.0 - transmittance) * deep * (0.016 * strength * daylight);
}

[noinline]
public float3 integrateWaterSingleScatter(float3 rayOrigin, float3 rayDir, float segmentDistance,
                                          float3 baseExtinction, float3 effectiveExtinction,
                                          float3 segmentTransmittance,
                                          float3 lightRadiance, float3 lightDir,
                                          float waterFogStrength, float stratum = 0.5) {
    float strength = clamp(waterFogStrength, 0.0, 2.0);
    float3 light = clamp(lightRadiance / 21.0, 0.0, 4.0);
    float daylight = saturate(dot(light, float3(0.2126, 0.7152, 0.0722)));
    float reach = min(segmentDistance, WATER_VOLUME_MAX_DISTANCE);
    if (!(reach > 0.0) || strength <= 0.0 || daylight <= 0.0) return float3(0.0);

    float up = saturate(rayDir.y);
    float3 ambient = waterSecondaryScatter(segmentTransmittance, lightRadiance, strength)
            * (0.7 + 2.6 * up * up);
    float beam = worldPush.waterScatter.y;
    if (beam <= 0.0 || reach < 0.05 || lightDir.y <= 0.0) return ambient;

    // The refracted sun occupies a narrower cone when viewed from below.
    float2 horizontal = lightDir.xz / WATER_IOR;
    float3 refractedSun = float3(horizontal.x, sqrt(saturate(1.0 - dot(horizontal, horizontal))), horizontal.y);
    float3 phaseVec;
    if (worldPush.waterSystem != WATER_SYSTEM_V05 && hpWaterActive(worldPush.hpWaterConfigAddr)) {
        // HPWater Rayleigh (5%, 1/lambda^4) + Mie (95%, HG) phase with multi-scatter isotropic blend.
        float3 hpPhase = min(hpWaterScatterPhase(dot(rayDir, refractedSun), 0.78), float3(12.0));
        float3 scatterAlbedo3 = (0.03 * strength) / max(baseExtinction + 0.03 * strength, float3(1e-5));
        float scatterLum = dot(scatterAlbedo3, float3(0.2126, 0.7152, 0.0722));
        phaseVec = lerp(0.08 + 0.92 * hpPhase, float3(1.0), saturate(smoothstep(0.0, 0.5, scatterLum) * 0.45));
    } else {
        float phase = 0.06 + 0.94 * min(4.0 * PI * waterTyndallPhase(dot(rayDir, refractedSun)), 12.0);
        phaseVec = float3(phase, phase, phase);
    }
    float3 tint = lerp(float3(0.035, 0.80, 0.86), float3(0.035, 1.46, 0.46), worldPush.waterScatter.z);
    float absorption = clamp(worldPush.waterTuning.w, 0.0, 2.0);
    uint samples = 6u << uint(clamp(worldPush.waterScatter.x, 0.0, 2.0));
    float3 albedo = 0.03 * strength / max(baseExtinction + 0.03 * strength, float3(1e-5));
    float3 absExt = effectiveExtinction * absorption;
    float3 lit = float3(0.0);
    float cloud = cloudSunTransmittance(worldPush, rayOrigin, lightDir);
    if (cloud < 0.001) return ambient;
    // Gently concentrate samples toward the foreground (0.45*u + 0.55*u^2)
    // without collapsing mid/far ranges into an oversized tail interval.
    // Integrate each sub-interval's continuous Beer-Lambert attenuation analytically.
    float invSamples = 1.0 / float(samples);
    float prevT = 0.0;
    [loop] for (uint i = 0; i < samples; ++i) {
        float u1 = float(i + 1u) * invSamples;
        float nextT = (i + 1u == samples) ? reach : reach * (0.45 * u1 + 0.55 * u1 * u1);
        float dt = max(nextT - prevT, 0.0);
        // Keep one consistent stratified jitter across the ray so successive
        // samples never clump across sub-interval boundaries.
        float uSample = (float(i) + stratum) * invSamples;
        float sampleT = clamp(reach * (0.45 * uSample + 0.55 * uSample * uSample), prevT, nextT);
        float3 point = rayOrigin + rayDir * sampleT;
        VisibilityResult shadow = visibility(point, lightDir, 10000.0, true);
        float3 incident = waterSunTransmission(absExt, shadow.waterHitT, 1.0);
        float3 x = absExt * dt;
        float3 safeX = max(x, float3(1e-4));
        float3 ratio = (1.0 - exp(-safeX)) / safeX;
        float3 series = 1.0 - 0.5 * x + (1.0 / 6.0) * x * x;
        float3 phi = float3(
                x.x > 1e-4 ? ratio.x : series.x,
                x.y > 1e-4 ? ratio.y : series.y,
                x.z > 1e-4 ? ratio.z : series.z);
        float3 sliceWeight = exp(-absExt * prevT) * (effectiveExtinction * dt) * phi * albedo;
        lit += sliceWeight * saturate(shadow.transmittance) * incident;
        prevT = nextT;
    }
    return ambient + lit * tint * light * phaseVec * (cloud * beam * 0.48);
}
