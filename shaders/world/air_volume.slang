// Analytic exponential-height air attenuation plus a tightly bounded camera-ray shaft estimate.
// Smooth ambient fog is analytic; drifting puffs use bounded deterministic quadrature.
// Expensive celestial visibility is reserved
// for the single Pass A camera segment, so neither SPP nor later bounces multiply its four rays.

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

float airSceneOpticalDepth(float3 ro, float3 rd, float distance, bool twoPointPuffs = false) {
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
    if (worldPush.fogExposureAddr == 0) return airMediumOpticalDepth(ro, rd, distance, medium);
    FogDeviceReader reader;
    reader.address = worldPush.fogExposureAddr;
    return airFieldOpticalDepth(reader, worldPush.fogExposureOrigin.xyz, worldPush.fogExposureDims.xyz,
            ro, rd, distance, medium);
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
    if (fogEnabled) {
        float opticalDepth = airSceneOpticalDepth(ro, rd, safeDistance, twoPointPuffs);
        float transmittance = exp(-opticalDepth);
        result.transmittance = float3(transmittance, transmittance, transmittance);
        float ambientLightningLift = 1.0 + 0.35 * clamp(worldPush.weather.z, 0.0, 1.0);
        result.radiance = fogColor * (1.0 - transmittance)
                * (AIR_VOLUME_AMBIENT * ambientLightningLift);
    }

    float3 rawLightDir = worldPush.lightDir.xyz;
    float lightLengthSq = dot(rawLightDir, rawLightDir);
    float3 rawLightRadiance = max(worldPush.lightRadiance.xyz, 0.0);
    float lightEnergy = dot(rawLightRadiance, float3(0.2126, 0.7152, 0.0722));
    bool activeCelestial = lightLengthSq > 1.0e-8 && lightEnergy > 1.0e-6;
    if (!shaftsEnabled || !activeCelestial || safeDistance <= 0.05) {
        return result;
    }

    float3 lightDir = rawLightDir * rsqrt(lightLengthSq);
    // Cloud has to shade the shafts exactly as it shades the sun. Without this an overcast sky still
    // scatters the full celestial radiance: the direct light under cloud drops to a few percent while
    // the shafts do not, so they stand out *more* under a cloud shadow than in clear weather. That is
    // the glowing haze that survives turning ambient fog off, because that switch only gates the
    // analytic fog term above and leaves these shafts running.
    float cloudShade = cloudSunTransmittance(worldPush, ro, lightDir);
    if (cloudShade <= 0.001) {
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
    float shaftDistance = min(safeDistance, AIR_VOLUME_SHAFT_DISTANCE);
    float opticalBefore = 0.0;
    for (uint slice = 0u; slice < AIR_VOLUME_SLICE_COUNT; ++slice) {
        uint jitterSeed = seed ^ worldPush.frameIndex * 747796405u ^ slice * 2891336453u;
        // Quadratic strata spend the same four visibility rays near the camera, where trees
        // and windows create the visible contrast; analytic fog still covers the full ray.
        float t0 = float(slice) / float(AIR_VOLUME_SLICE_COUNT);
        float t1 = float(slice + 1u) / float(AIR_VOLUME_SLICE_COUNT);
        float sliceBegin = t0 * t0 * shaftDistance;
        float sliceEnd = t1 * t1 * shaftDistance;
        float sampleDistance = lerp(sliceBegin, sliceEnd, rndf(jitterSeed));
        float opticalAfter = airSceneOpticalDepth(ro, rd, sliceEnd);
        float sliceOpticalDepth = max(opticalAfter - opticalBefore, 0.0);
        float sliceScattered = 1.0 - exp(-sliceOpticalDepth);
        float cameraTransmittance = exp(-opticalBefore * absorption);
        opticalBefore = opticalAfter;
        if (sliceOpticalDepth <= 0.0) continue;
        float3 samplePosition = ro + rd * sampleDistance;
        VisibilityResult shadow = visibility(samplePosition, lightDir, 10000.0);
        result.radiance += cameraTransmittance * sliceScattered * fogColor
                * normalizedLight * (AIR_VOLUME_DIRECTIONAL * phase * scatterShare)
                * clamp(shadow.transmittance, 0.0, 1.0);
    }
    return result;
}
