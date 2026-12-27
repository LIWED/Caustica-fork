// Layered air extinction and terrain/cloud-filtered single scattering.
// Only camera segments request celestial shadow rays. Secondary rays use
// a bounded quadrature independent of path length and exposure brick count.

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
import air_layers;
import twilight;
import air_field;

struct FogDeviceReader : IAirFieldReader {
    uint64_t address;
    uint load(uint index) { return ConstPtr<uint>(address)[index]; }
};

AirLayers airSceneLayers() {
    AirLayers layers;
    layers.eyeXZ = worldPush.camOffset.xz;
    layers.radius = worldPush.skyTuning.x;
    layers.haze = worldPush.airVolume;
    layers.ground = worldPush.airLayer;
    layers.wave0 = worldPush.fogWave0;
    layers.wave1 = worldPush.fogWave1;
    layers.wave2 = worldPush.fogWave2;
    layers.bankStrength = worldPush.airLayer.w * worldPush.fogFeatures.x;
    return layers;
}

public struct AirVolumeResult {
    public float3 transmittance;
    public float3 radiance;
};

// Only the low sun gains an extra warm bias. The light already includes
// atmospheric absorption, so preserve its luminance and never tint moonlight.
float3 airBeamLight(float3 radiance, float elevation, float day, float warmth, float rain) {
    float lowSun = (1.0 - smoothstep(0.08, 0.38, elevation)) * saturate(day) * (1.0 - saturate(rain));
    float3 luma = float3(0.2126, 0.7152, 0.0722);
    float energy = dot(radiance, luma);
    float3 neutral = lerp(radiance, float3(energy), saturate(day) * smoothstep(0.30, 0.62, elevation) * 0.85);
    float3 warm = neutral * float3(1.25, 0.96, 0.56);
    warm *= energy / max(dot(warm, luma), 1e-7);
    return lerp(neutral, warm, saturate(warmth) * lowSun);
}

// Keep indirect fog outside the B2 bounce loop. airLayerSpan integrates
// smooth air analytically, sampling only when banks or shelter require it.
[noinline]
AirVolumeResult integrateIndirectAirFogSlow(float3 ro, float3 rd, float distance) {
    AirVolumeResult result;
    result.transmittance = float3(1.0, 1.0, 1.0);
    result.radiance = float3(0.0, 0.0, 0.0);
    float maxDistance = worldPush.airVolume.w;
    if (!(maxDistance > 0.0)) {
        return result;
    }
    AirLayers layers = airSceneLayers();
    if (layers.haze.x + layers.ground.x + layers.bankStrength <= 0.0) return result;
    if (distance >= 9999.0 && rd.y < 0.0) layers.bankStrength *= smoothstep(-0.06, 0.0, rd.y);
    float safeDistance = min(distance, maxDistance);
    FogDeviceReader reader;
    reader.address = worldPush.fogExposureAddr;
    int3 dims = reader.address == 0 ? int3(0) : worldPush.fogExposureDims.xyz;
    float2 depth = airLayerSpan(reader, worldPush.fogExposureOrigin.xyz, dims, layers, ro, rd,
            safeDistance, worldPush.fogFeatures.z > 0.5 ? 2u : 4u);
    float opticalDepth = depth.x + depth.y;
    if (opticalDepth <= 0.0) {
        return result;
    }
    float transmittance = exp(-opticalDepth);
    result.transmittance = float3(transmittance, transmittance, transmittance);
    float dusk = twilightWeights(worldPush.sunDir.xyz, worldPush.weather.x, worldPush.fogFeatures.y).y;
    float3 fogColor = duskAmbient(max(worldPush.weatherColor.xyz, 0.0), dusk)
            * eveningSkyTransmission(worldPush.sunDir.xyz, worldPush.weather.x);
    float ambientLightningLift = 1.0 + 0.35 * clamp(worldPush.weather.z, 0.0, 1.0);
    result.radiance = airSkyScatter(fogColor, depth)
            * (0.55 * worldPush.airTuning.z * ambientLightningLift);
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
    result.transmittance = float3(1.0);
    result.radiance = float3(0.0);
    bool fogEnabled = (worldPush.flags & (1u << 6u)) != 0u;
    bool shaftsEnabled = sampleShafts && (worldPush.flags & (1u << 7u)) != 0u && worldPush.shaftTuning.x > 0.0;
    if ((!fogEnabled && !shaftsEnabled) || !(distance > 0.0) || !(worldPush.airVolume.w > 0.0)) return result;
    float safeDistance = min(distance, worldPush.airVolume.w);
    if (worldPush.airVolume.x + worldPush.airLayer.x + worldPush.airLayer.w * worldPush.fogFeatures.x <= 0.0)
        return result;

    float3 rawLightDir = worldPush.lightDir.xyz;
    float lightLengthSq = dot(rawLightDir, rawLightDir);
    float3 rawLightRadiance = max(worldPush.lightRadiance.xyz, 0.0);
    float lightEnergy = dot(rawLightRadiance, float3(0.2126, 0.7152, 0.0722));
    bool runShafts = shaftsEnabled && lightLengthSq > 1.0e-8 && lightEnergy > 1.0e-6 && safeDistance > 0.05;
    if (!fogEnabled && !runShafts) return result;

    uint quality = uint(clamp(worldPush.airTuning.x, 0.0, 2.0));
    uint slices = 1u << quality;
    float shaftDistance = min(safeDistance, worldPush.shaftTuning.w);
    // Near-biased strata resolve tree and window shadows before the far haze.
    float4 ends = float4(0.0625, 0.25, 0.5625, 1.0) * shaftDistance;
    float4 depths = float4(0.0);
    float4 droplets = float4(0.0);
    AirLayers layers = airSceneLayers();
    FogDeviceReader reader;
    reader.address = worldPush.fogExposureAddr;
    int3 dims = reader.address == 0 ? int3(0) : worldPush.fogExposureDims.xyz;
    // A descending miss has no loaded receiver. Do not project banks onto
    // the empty plane behind the final terrain chunk.
    if (distance >= 9999.0 && rd.y < 0.0)
        layers.bankStrength *= smoothstep(-0.06, 0.0, rd.y);
    float2 twilight = twilightWeights(worldPush.sunDir.xyz, worldPush.weather.x, worldPush.fogFeatures.y);
    float3 sky = duskAmbient(max(worldPush.weatherColor.xyz, 0.0), twilight.y)
            * eveningSkyTransmission(worldPush.sunDir.xyz, worldPush.weather.x);
    float skyScale = 0.55 * worldPush.airTuning.z * (1.0 + 0.35 * saturate(worldPush.weather.z));
    float opticalDepth = 0.0;
    // Integrate sky light front to back. Secondary rays take a single bounded
    // interval and never launch shadow rays, regardless of the path length.
    float previous = 0.0;
    uint intervals = sampleShafts ? 5u : 1u;
    uint taps = sampleShafts ? slices : (twoPointPuffs ? 2u : 4u);
    [loop] for (uint j = 0u; j < intervals; ++j) {
        float end = (sampleShafts && j < 4u) ? ends[min(j, 3u)] : safeDistance;
        float2 depth = airLayerSpan(reader, worldPush.fogExposureOrigin.xyz, dims, layers,
                ro + rd * previous, rd, end - previous, taps);
        if (fogEnabled)
            result.radiance += exp(-opticalDepth) * skyScale * airSkyScatter(sky, depth);
        opticalDepth += depth.x + depth.y;
        if (j < 4u) {
            depths[j] = min(opticalDepth, 32.0);
            droplets[j] = depth.y / max(depth.x + depth.y, 1e-7);
        }
        previous = end;
    }
    if (fogEnabled) result.transmittance = float3(exp(-opticalDepth));
    // A low western horizon is still a secondary light source after the
    // direct solar disc has set. Weight by the air actually on this path.
    if (sampleShafts && fogEnabled && twilight.y > 0.0) {
        float3 glow = sunsetScatter(rd, worldPush.sunDir.xyz, worldPush.airTuning.w);
        result.radiance += glow * (0.38 * twilight.y * (1.0 - exp(-opticalDepth)) * worldPush.airTuning.z);
    }
    if (!runShafts) return result;

    float3 lightDir = rawLightDir * rsqrt(lightLengthSq);
    float3 sunlight = airBeamLight(rawLightRadiance / 21.0, worldPush.sunDir.y, worldPush.sunDir.w,
            worldPush.shaftTuning.y, worldPush.weather.x);
    // Surface lighting uses a neutral fill near sunset. Model the extra
    // optical path for the direct beam alone, keeping diffuse fog separate.
    float west = smoothstep(0.0, 0.8, -worldPush.sunDir.x) * (1.0 - saturate(worldPush.weather.x))
            * smoothstep(-0.045, 0.02, worldPush.sunDir.y)
            * (1.0 - smoothstep(0.05, 0.39, worldPush.sunDir.y));
    float path = west * saturate(worldPush.shaftTuning.y);
    float3 amber = sunlight * exp2(-path * float3(0.0, 1.32, 3.85));
    float3 luma = float3(0.2126, 0.7152, 0.0722);
    if (path > 0.0) sunlight = amber * (dot(sunlight, luma) / max(dot(amber, luma), 1e-7));
    float g = clamp(worldPush.shaftTuning.z, 0.0, 0.9);
    float mu = clamp(dot(rd, lightDir), -1.0, 1.0);
    // A broad lobe lights side-on dust, while the forward lobe catches the sun.
    float mistPhase = 0.24 + 0.76 * min(4.0 * PI * hg(mu, g), 5.0);
    // A wider scattering lobe keeps backlit banks legible from above.
    mistPhase += 0.36 * (1.0 - smoothstep(0.65, 1.0, mu)) * max(mu, 0.0);
    float airPhase = 0.23 * (1.0 + mu * mu);
    float absorption = clamp(worldPush.waterTuning.w, 0.0, 2.0);
    float3 shaftScale = sunlight * (0.62 * worldPush.shaftTuning.x * 2.0 / (1.0 + absorption));
    // Suppress the grazing solar beam as its disc sets. This term is
    // independent of cloud coverage and does not dim the moon.
    if (worldPush.sunDir.y > -0.05)
        shaftScale *= smoothstep(-0.012, 0.078, worldPush.sunDir.y)
                    * (1.0 - 0.46 * west);
    float contrast = worldPush.airTuning.y;
    // Finish sampling the medium before tracing any visibility rays. Keep
    // only the distances and scalar weights live across the trace boundary.
    float4 positions = float4(0.0);
    float4 weights = float4(0.0);
    float begin = 0.0;
    float before = 0.0;
    [loop] for (uint i = 0u; i < slices; ++i) {
        uint index = (i + 1u) * (4u / slices) - 1u;
        float end = ends[index];
        float after = depths[index];
        float segmentMass = 1.0 - exp(-max(after - before, 0.0));
        float scattered = exp(-before * absorption) * segmentMass;
        float depthStart = before;
        float start = begin;
        begin = end;
        before = after;
        if (scattered * max(shaftScale.x, max(shaftScale.y, shaftScale.z)) < 1.0e-4) continue;
        uint jitterSeed = seed ^ worldPush.frameIndex * 747796405u ^ i * 2891336453u;
        // Invert the cumulative scattered energy inside a group of intervals.
        // A long empty tail must not draw the illumination sample away from a
        // thin low-lying bank or from an opening in the shelter field.
        float target = depthStart - log(max(1.0 - rndf(jitterSeed) * segmentMass, 1e-7));
        uint cell = min(index, uint(target >= depths.x) + uint(target >= depths.y) + uint(target >= depths.z));
        float low = cell == 0u ? 0.0 : depths[max(cell, 1u) - 1u];
        float t0 = cell == 0u ? 0.0 : ends[max(cell, 1u) - 1u];
        float fraction = saturate((target - low) / max(depths[cell] - low, 1e-7));
        float sampleDistance = clamp(lerp(t0, ends[cell], fraction), start, end);
        float3 samplePosition = ro + rd * sampleDistance;
        // The ground and every lit volume slice see the same moving cloud field.
#ifdef CAUSTICA_VOLUME_CLOUDS
        float cloud = cloudShaftTransmission(worldPush, samplePosition, contrast);
#else
        float cloud = contrast > 0.0 ? pow(saturate(cloudSunTransmittance(worldPush, samplePosition, lightDir)), contrast) : 1.0;
#endif
        if (cloud < 0.001) continue;
        // A short optical path toward the light darkens the interior of a
        // dense bank while its exposed upper rim still catches the sun.
        float2 sunDepth = layerDepth(layers, samplePosition, lightDir, 18.0);
        float lightTransmission = exp(-absorption * (sunDepth.x + sunDepth.y));
        float phase = lerp(airPhase, mistPhase, droplets[cell]);
        positions[i] = sampleDistance;
        weights[i] = phase * scattered * cloud * lightTransmission;
    }

    float3 lit = float3(0.0);
    [loop] for (uint i = 0u; i < slices; ++i) {
        if (!(weights[i] > 0.0)) continue;
        VisibilityResult shadow = visibility(ro + rd * positions[i], lightDir, 10000.0);
        lit += weights[i] * saturate(shadow.transmittance);
    }
    // Strong forward scattering is confined to the low eastern sun. Retain
    // actual shadow visibility to resolve shafts between trees and buildings.
    if (twilight.x > 0.0) {
        float alignment = exp2(-6.0 * (1.0 - mu));
        float boost = twilight.x * alignment * worldPush.shaftTuning.y;
        shaftScale *= 1.0 + float3(7.0, 10.5, 1.75) * boost;
    }
    // Keep contrast in forward shafts without flooding the entire landscape.
    float forward = smoothstep(0.72, 1.0, mu);
    float nearHorizon = 1.0 - smoothstep(0.025, 0.28, rd.y);
    shaftScale *= 1.0 - (0.68 - 0.22 * west * forward) * saturate(twilight.y);
    shaftScale *= 1.0 - 0.80 * west * (1.0 - nearHorizon * (0.4 + 0.6 * forward));
#ifdef CAUSTICA_VOLUME_CLOUDS
    // Negative gain selects the prefiltered world-space openings. The
    // ordinary fog limit must not truncate the columns before the cloud base.
    if (worldPush.cloudClimate.z < 0.0 && worldPush.sunDir.y > 0.10 &&
        (uint(worldPush.cloudShadow.x) & 1u) != 0u && safeDistance > 40.0) {
        float phase = rainColumnPhase(mu, worldPush.sunDir.y);
        float ceiling = rainColumnCeiling(worldPush);
        float reach = min(distance, min(960.0, 3.0 * shaftDistance));
        phase *= 1.0 - smoothstep(ceiling - 120.0, ceiling, ro.y);
        if (rd.y > 0.001) reach = min(reach, max(0.0, (ceiling - ro.y) / rd.y));
        // Sample the entire path, retaining one terrain visibility query
        // per occupied quarter. Clip at the first visible surface.
        float width = reach / 64.0;
        float3 energy = float3(0.0);
        [loop] for (int group = 0; group < 4 && width > 0.0; group++) {
            float sum = 0.0, moment = 0.0;
            [loop] for (int j = 0; j < 16; j++) {
                float d = (float(16 * group + j) + 0.5) * width;
                float source = rainColumnSample(worldPush, ro + rd * d);
                float envelope = smoothstep(38.0, 156.0, d) * (1.0 - smoothstep(0.78, 1.0, d / reach))
                               * exp(-0.00086 * d - opticalDepth * d / max(safeDistance, 1.0));
                float power = source * envelope;
                sum += power;
                moment += d * power;
            }
            if (sum > 0.002) {
                VisibilityResult clear = visibility(ro + rd * (moment / sum), lightDir, 10000.0);
                energy += saturate(clear.transmittance) * sum;
            }
        }
        // Share the lower deck's dawn/dusk hue without the solar-disc boost.
        float3 tint = max(worldPush.cloudLowLight.xyz, 0.0);
        tint /= max(0.02, dot(tint, luma));
        float3 sourceColor = lerp(sunlight, tint * dot(sunlight, luma), 0.62);
        float gain = -worldPush.cloudClimate.z * phase * saturate(worldPush.cloudShadow.y);
        float3 column = 2.2 * (1.0 - exp(-energy * (width * 0.024 * gain)));
        result.radiance += sourceColor * (worldPush.shaftTuning.x / (1.0 + absorption)) * column;
    }
    // Transient mist beams extend to the cloud base. Integrate the moving
    // aperture along the view ray, then trace terrain visibility at the
    // weighted center of each occupied span. Keep the near camera clear.
    if (worldPush.cloudClimate.z > 0.0 && worldPush.sunDir.y > 0.10 && mu > 0.12 &&
        (uint(worldPush.cloudShadow.x) & 1u) != 0u && safeDistance > 40.0) {
        float reach = min(safeDistance, min(960.0, 3.0*shaftDistance));
        // Limit the integration interval to the mist beneath the cloud.
        // Keep samples closer than the narrow projected aperture to avoid
        // transverse bands at low view angles.
        float ceiling = rainBreakCeiling(worldPush);
        if (rd.y > .001) reach = min(reach, max(0.0,(ceiling-ro.y)/rd.y));
        const int steps = 16;
        float width = reach / float(3*steps);
        float phaseGain = smoothstep(0.12,0.83,mu) * (1.0 - 0.55*smoothstep(.92,1.0,mu));
        float3 transmitted = float3(0.0);
        [loop] for (int group=0; group<3 && width>0.0; group++) {
            float sum = 0.0, moment = 0.0;
            [loop] for (int j=0; j<steps; j++) {
                float d = (float(group*steps+j)+0.5) * width;
                float3 p = ro + d*rd;
                float light = rainBreakLight(worldPush,p);
                float envelope = smoothstep(20.0,120.0,d) * smoothstep(-.16,.04,rd.y)
                               * exp(-d*.0012 - opticalDepth*d/max(1.0,safeDistance));
                float value = light * envelope;
                sum += value;
                moment += d * value;
            }
            if (sum > .002) {
                float3 pos = ro + rd * (moment/sum);
                VisibilityResult clear = visibility(pos,lightDir,10000.0);
                transmitted += saturate(clear.transmittance) * sum;
            }
        }
        result.radiance += shaftScale * float3(1.0,.99,.90) * (0.039 * width * phaseGain) * transmitted;
    }
#endif
    result.radiance += shaftScale * lit;
    return result;
}
