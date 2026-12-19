// Analytic exponential-height air attenuation plus a tightly bounded camera-ray shaft estimate.
// Smooth ambient fog is analytic; drifting puffs use bounded deterministic quadrature.
// Expensive celestial visibility is reserved for the single Pass A camera segment and uses a
// single importance-sampled slice (unbiased 1-ray Monte Carlo estimator over the 4 quadratic
// optical-depth strata), so neither SPP nor later bounces multiply shaft shadow rays.

import world_common;
import world_core;
import math;
import trace;
#ifdef CAUSTICA_VOLUME_CLOUDS
import cloud_nubis;
#else
import cloud_volume;
#endif
import air_density;
import air_field;

struct FogDeviceReader : IAirFieldReader {
    uint64_t address;
    uint load(uint index) { return ConstPtr<uint>(address)[index]; }
};

AirFogMedium airSceneMedium(bool twoPointPuffs = false) {
    AirFogMedium medium;
    medium.haze = worldPush.airVolume;
    medium.layer = worldPush.airLayer;
    // Reserved airLayer.w now carries an independent patch peak. Sharing the
    // centre setting keeps placement predictable; the flowing layer is thinner.
    medium.patchLayer = float4(worldPush.airLayer.w, worldPush.airLayer.y * 4.0,
                                worldPush.airLayer.z, 0.0);
    medium.wave0 = worldPush.fogWave0;
    medium.wave1 = worldPush.fogWave1;
    medium.wave2 = worldPush.fogWave2;
    medium.patchAmount = worldPush.fogFeatures.x;
    medium.twoPointPuffs = twoPointPuffs;
    return medium;
}

float airSceneOpticalDepthBreakpoints(float3 ro, float3 rd, float distance,
        float4 breakpoints, uint breakpointCount, out float4 breakpointDepths, bool twoPointPuffs = false) {
    AirFogMedium medium = airSceneMedium(twoPointPuffs);
    FogDeviceReader reader;
    reader.address = worldPush.fogExposureAddr;
    int3 dims = worldPush.fogExposureAddr == 0 ? int3(0) : worldPush.fogExposureDims.xyz;
    return airFieldOpticalDepthBreakpoints(reader, worldPush.fogExposureOrigin.xyz,
            dims, ro, rd, distance, medium,
            breakpoints, breakpointDepths, breakpointCount);
}

public struct AirVolumeResult {
    public float3 transmittance;
    public float3 radiance;
};

public static const uint AIR_VOLUME_SLICE_COUNT = 4u;
public static const float AIR_VOLUME_MIE_G = 0.68;
public static const float AIR_VOLUME_AMBIENT = 0.55;
public static const float AIR_VOLUME_DIRECTIONAL = 0.80;
public static const float AIR_VOLUME_SHAFT_DISTANCE = 96.0;

// Fast purely-analytic ambient fog for indirect bounces in Pass B2. Avoids dragging the sparse
// 3D brick DDA (air_field), 3D drifting puff noise (air_noise), and shaft visibility TraceRay
// into the indirect bounce mega-kernel (~2,100 SPIR-V ops eliminated from world.rgen).
// Camera rays in Pass A retain full integrateAirVolume (sparse exposure + puffs + 1-ray shafts).
[noinline]
AirVolumeResult integrateIndirectAirFogSlow(float3 ro, float3 rd, float distance) {
    AirVolumeResult result;
    result.transmittance = float3(1.0, 1.0, 1.0);
    result.radiance = float3(0.0, 0.0, 0.0);
    float maxDistance = worldPush.airVolume.w;
    if (!(maxDistance > 0.0)) {
        return result;
    }
    float baseDensity = max(worldPush.airVolume.x, 0.0);
    float layerDensity = max(worldPush.airLayer.x, 0.0);
    if (baseDensity + layerDensity <= 0.0) {
        return result;
    }
    float safeDistance = min(distance, maxDistance);
    float opticalDepth = airProfileOpticalDepth(ro, rd, safeDistance,
            worldPush.airVolume, worldPush.airLayer);
    if (opticalDepth <= 0.0) {
        return result;
    }
    float transmittance = exp(-opticalDepth);
    result.transmittance = float3(transmittance, transmittance, transmittance);
    float3 fogColor = max(worldPush.weatherColor.xyz, 0.0);
    float ambientLightningLift = 1.0 + 0.35 * clamp(worldPush.weather.z, 0.0, 1.0);
    result.radiance = fogColor * (1.0 - transmittance)
            * (AIR_VOLUME_AMBIENT * ambientLightningLift);
    return result;
}

public AirVolumeResult integrateIndirectAirFog(float3 ro, float3 rd, float distance) {
    AirVolumeResult result;
    result.transmittance = float3(1.0, 1.0, 1.0);
    result.radiance = float3(0.0, 0.0, 0.0);
    if ((worldPush.flags & (1u << 6u)) == 0u || !(distance > 0.0)) {
        return result;
    }
    return integrateIndirectAirFogSlow(ro, rd, distance);
}

public AirVolumeResult integrateAirVolume(float3 ro, float3 rd, float distance, bool sampleShafts, uint seed,
                                           bool twoPointPuffs = false) {
    AirVolumeResult result;
    result.transmittance = float3(1.0, 1.0, 1.0);
    result.radiance = float3(0.0, 0.0, 0.0);
    bool fogEnabled = (worldPush.flags & (1u << 6u)) != 0u;
    bool shaftsEnabled = sampleShafts && (worldPush.flags & (1u << 7u)) != 0u;
    if (!fogEnabled && !shaftsEnabled) {
        return result;
    }
    if (!(distance > 0.0)) {
        return result;
    }

    float maxDistance = worldPush.airVolume.w;
    if (!(maxDistance > 0.0)) {
        return result;
    }
    float safeDistance = min(distance, worldPush.airVolume.w);
    // Both effects integrate exactly the same CPU-assembled medium, including the low layer.
    float densityScale = max(worldPush.cloudTuning.z, 0.0);
    float baseDensity = max(worldPush.airVolume.x, 0.0);
    float layerDensity = max(worldPush.airLayer.x, 0.0);
    float patchDensity = max(worldPush.airLayer.w, 0.0) * max(worldPush.fogFeatures.x, 0.0);
    if (baseDensity + layerDensity + patchDensity <= 0.0) return result;
    float3 fogColor = max(worldPush.weatherColor.xyz, 0.0);

    float3 rawLightDir = worldPush.lightDir.xyz;
    float lightLengthSq = dot(rawLightDir, rawLightDir);
    float3 rawLightRadiance = max(worldPush.lightRadiance.xyz, 0.0);
    float lightEnergy = dot(rawLightRadiance, float3(0.2126, 0.7152, 0.0722));
    bool activeCelestial = lightLengthSq > 1.0e-8 && lightEnergy > 1.0e-6;
    bool runShafts = shaftsEnabled && activeCelestial && safeDistance > 0.05;
    float3 lightDir = float3(0.0);
    float cloudShade = 0.0;
    if (runShafts) {
        lightDir = rawLightDir * rsqrt(lightLengthSq);
        // Cloud has to shade the shafts exactly as it shades the sun. Without this an overcast sky still
        // scatters the full celestial radiance: the direct light under cloud drops to a few percent while
        // the shafts do not, so they stand out *more* under a cloud shadow than in clear weather. That is
        // the glowing haze that survives turning ambient fog off, because that switch only gates the
        // analytic fog term above and leaves these shafts running.
        cloudShade = cloudSunTransmittance(worldPush, ro, lightDir);
        if (cloudShade <= 0.001) {
            runShafts = false;
        }
    }
    if (!fogEnabled && !runShafts) {
        return result;
    }

    float shaftDistance = min(safeDistance, AIR_VOLUME_SHAFT_DISTANCE);
    float4 sliceEnds = float4(0.0625, 0.25, 0.5625, 1.0) * shaftDistance;
    float4 sliceDepths = float4(0.0);
    // Walk the sparse air exposure field at most once per ray via a single inlined call site.
    float queryDistance = (!fogEnabled && runShafts) ? shaftDistance : safeDistance;
    float opticalDepth = airSceneOpticalDepthBreakpoints(ro, rd, queryDistance, sliceEnds,
            runShafts ? 4u : 0u, sliceDepths, twoPointPuffs && !runShafts);

    if (fogEnabled) {
        float transmittance = exp(-opticalDepth);
        result.transmittance = float3(transmittance, transmittance, transmittance);
        float ambientLightningLift = 1.0 + 0.35 * clamp(worldPush.weather.z, 0.0, 1.0);
        result.radiance = fogColor * (1.0 - transmittance)
                * (AIR_VOLUME_AMBIENT * ambientLightningLift);
    }
    if (!runShafts) {
        return result;
    }

    float3 normalizedLight = clamp(rawLightRadiance / 21.0, 0.0, 4.0) * cloudShade;
    float phase = clamp(4.0 * PI * hg(dot(rd, lightDir), AIR_VOLUME_MIE_G), 0.05, 5.0);
    float absorption = clamp(worldPush.waterTuning.w, 0.0, 2.0);
    // One medium, two effects: the shafts share the fog's density rather than carrying their own, so
    // wherever the air is thick enough to see haze it also catches a beam. Denser air scatters more of
    // the intercepted light toward the eye, so thicker fog makes a shaft *brighter* rather than
    // dimmer — that is what puts visible columns in morning and rain while noon has almost none.
    float fogGain = clamp(densityScale, 0.0, 3.0);
    float scatterShare = 2.0 / (1.0 + absorption) * (0.35 + 0.65 * fogGain);
    float3 shaftScale = fogColor * normalizedLight * (AIR_VOLUME_DIRECTIONAL * phase * scatterShare);
    float shaftScaleMax = max(shaftScale.x, max(shaftScale.y, shaftScale.z));
    if (shaftScaleMax <= 0.0) {
        return result;
    }
    // Pre-compute the exact analytical scattering weight of all 4 quadratic strata, then
    // importance-sample a single visibility ray proportionally to each stratum's weight.
    // Unbiased (expected value matches the 4-ray sum exactly) while cutting Pass A volumetric
    // shadow rays by 4x (and 0 rays when sheltered indoors or optical depth is negligible).
    float4 sliceScalarWeights = float4(0.0);
    float opticalBefore = 0.0;
    for (uint slice = 0u; slice < AIR_VOLUME_SLICE_COUNT; ++slice) {
        float opticalAfter = slice == 0u ? sliceDepths.x
                : (slice == 1u ? sliceDepths.y : (slice == 2u ? sliceDepths.z : sliceDepths.w));
        float sliceOpticalDepth = max(opticalAfter - opticalBefore, 0.0);
        float cameraTransmittance = slice == 0u ? 1.0 : exp(-opticalBefore * absorption);
        opticalBefore = opticalAfter;
        if (sliceOpticalDepth <= 0.0) continue;
        float sliceScattered = 1.0 - exp(-sliceOpticalDepth);
        float scalarW = cameraTransmittance * sliceScattered;
        if (scalarW * shaftScaleMax < 1.0e-4) continue;
        if (slice == 0u) sliceScalarWeights.x = scalarW;
        else if (slice == 1u) sliceScalarWeights.y = scalarW;
        else if (slice == 2u) sliceScalarWeights.z = scalarW;
        else sliceScalarWeights.w = scalarW;
    }
    float totalScalarW = sliceScalarWeights.x + sliceScalarWeights.y
            + sliceScalarWeights.z + sliceScalarWeights.w;
    if (totalScalarW <= 0.0) {
        return result;
    }
    uint sliceSeed = seed ^ worldPush.frameIndex * 747796405u;
    float pick = rndf(sliceSeed) * totalScalarW;
    uint chosen = 0u;
    float cdf = 0.0;
    for (uint s = 0u; s < AIR_VOLUME_SLICE_COUNT; ++s) {
        float ws = s == 0u ? sliceScalarWeights.x
                : (s == 1u ? sliceScalarWeights.y : (s == 2u ? sliceScalarWeights.z : sliceScalarWeights.w));
        if (ws <= 0.0) continue;
        chosen = s;
        cdf += ws;
        if (pick < cdf) break;
    }
    float sliceBegin = chosen == 0u ? 0.0
            : (chosen == 1u ? sliceEnds.x : (chosen == 2u ? sliceEnds.y : sliceEnds.z));
    float sliceEnd = chosen == 0u ? sliceEnds.x
            : (chosen == 1u ? sliceEnds.y : (chosen == 2u ? sliceEnds.z : sliceEnds.w));
    float sampleDistance = lerp(sliceBegin, sliceEnd, rndf(sliceSeed));
    float3 samplePosition = ro + rd * sampleDistance;
    VisibilityResult shadow = visibility(samplePosition, lightDir, 10000.0);
    result.radiance += (totalScalarW * shaftScale) * clamp(shadow.transmittance, 0.0, 1.0);
    return result;
}
