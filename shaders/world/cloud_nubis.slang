// Original volumetric cloud implementation. Inspired by the public Nubis/ITRP
// organization (3D density, short light probes, secondary environment cache),
// with no copied shader code or noise assets. The planar module stays separate.
module cloud_nubis;
import world_common;
import cloud_nubis_math;

#ifndef CLOUD_DESCRIPTOR_SET
#define CLOUD_DESCRIPTOR_SET 2
#endif
[[vk::binding(0, CLOUD_DESCRIPTOR_SET)]] Sampler3D volumeCloudNoise;
[[vk::binding(1, CLOUD_DESCRIPTOR_SET)]] Sampler2D volumeCloudEnvironment;

public static const float CLOUD_FAR = 16384.0;
public struct VolumeCloudResult {
    public float transmittance;
    public float3 radiance;
};

float cloudBase(WorldPush push, int layer) {
    return volumeCloudLayerBounds(push.weatherColor.w, layer, push.weather.x, push.weather.y).x;
}
float cloudHeight(WorldPush push, int layer) {
    return volumeCloudLayerBounds(push.weatherColor.w, layer, push.weather.x, push.weather.y).y;
}
float cloudExtinction(WorldPush push, int layer) {
    float strength = float((push.flags >> 24u) & 255u) * 0.01;
    // More geometric depth should not turn every clear-weather cloud black.
    return strength * (layer == 0 ? 0.030 : 0.024);
}
float3 cloudDomain(WorldPush push, float3 p, int layer) {
    float2 wind = layer == 0 ? float2(0.72, -0.42) : float2(-0.53, -0.77);
    float2 xz = p.xz + push.cloudAnchor.xy + wind * push.weather.w * push.cloudAnchor.w;
    float h = (p.y - cloudBase(push, layer)) / cloudHeight(push, layer);
    // Texture contains several periodic cells, so an entire 64^3 tile spans km.
    return float3(xz.x, h * (layer == 0 ? 900.0 : 260.0), xz.y)
         * (layer == 0 ? 1.0 / 4096.0 : 1.0 / 6200.0);
}

float4 cloudShapeNoise(float3 domain) {
    return volumeCloudNoise.SampleLevel(float3(domain.x * 0.37, 0.31, domain.z * 0.37), 0.0);
}

float2 cloudColumnBounds(WorldPush push, float3 p, int layer) {
    float2 column = volumeCloudColumn(cloudShapeNoise(cloudDomain(push, p, layer)), layer);
    float height = cloudHeight(push, layer);
    return float2(cloudBase(push, layer) + column.x * height, column.y * height);
}

float cloudDensity(WorldPush push, float3 p, int layer, bool detail, out float localHeight) {
    localHeight = 0.0;
    float h = (p.y - cloudBase(push, layer)) / cloudHeight(push, layer);
    if (h <= 0.0 || h >= 1.0) return 0.0;
    float cover = saturate((layer == 0 ? 0.57 : 0.37)
                    + push.weather.x * 0.36 + push.weather.y * 0.16);
    cover = saturate(cover * push.cloudAnchor.z);
    if (cover <= 0.0) return 0.0;
    float3 domain = cloudDomain(push, p, layer);
    float4 shape = cloudShapeNoise(domain);
    float2 column = volumeCloudColumn(shape, layer);
    localHeight = (h - column.x) / column.y;
    float profile = volumeCloudProfile(localHeight);
    if (profile <= 0.0) return 0.0;
    float4 bodyNoise = volumeCloudNoise.SampleLevel(domain, 0.0);
    float body = lerp(bodyNoise.r, bodyNoise.g, 0.30);
    float mask = saturate((body + (shape.r - 0.5) * 0.30 - (1.0 - cover) * 0.90) * 2.4);
    float density = mask * profile;
    // Reject empty base shape BEFORE erosion lookup. Fine texture only removes
    // density, so the skip does not clip positive density at a coarse boundary.
    if (density <= 0.0 || !detail) return density;
    float erosion = volumeCloudNoise.SampleLevel(domain * 3.1 + float3(0.27, 0.13, 0.53), 0.0).b;
    return max(0.0, density - (1.0 - erosion) * 0.18 * (1.0 - mask) * profile);
}

float cloudDensity(WorldPush push, float3 p, int layer, bool detail) {
    float unusedHeight;
    return cloudDensity(push, p, layer, detail, unusedHeight);
}

float cloudHg(float mu, float g) {
    float d = max(1.0 + g * g - 2.0 * g * mu, 0.03);
    return (1.0 - g * g) / (d * sqrt(d));
}

float cloudLightDepth(WorldPush push, float3 p, int layer, int probes) {
    float3 direction = push.lightDir.xyz;
    float opticalDepth = 0.0;
    float previous = 0.0;
    for (int i = 0; i < probes; ++i) {
        float distance = (layer == 0 ? 32.0 : 20.0) * exp2(float(i));
        float density = cloudDensity(push, p + direction * distance, layer, i < 2);
        opticalDepth += density * cloudExtinction(push, layer) * (distance - previous);
        previous = distance;
    }
    return opticalDepth;
}

#ifdef CAUSTICA_OUTLINE_RAYGEN
[noinline]
#endif
float cloudSunTransmittanceSlow(WorldPush push, float3 worldPos) {
    int layers = clamp(int(push.cloudTuning.x), 1, 2);
    float depth = 0.0;
    for (int layer = 0; layer < layers; ++layer) {
        float height = cloudHeight(push, layer);
        float enterT, exitT;
        if (!volumeCloudInterval(worldPos.y, push.lightDir.y, cloudBase(push, layer),
                                  height, CLOUD_FAR, enterT, exitT)) continue;
        // Stable canonical sun/moon direction. Three coarse taps per layer;
        // never a full cloud lighting march for every surface/NEE vertex.
        float span = min(exitT - enterT, height / 0.20);
        for (int i = 0; i < 3; ++i) {
            float t = enterT + (float(i) + 0.5) * (exitT - enterT) / 3.0;
            depth += cloudDensity(push, worldPos + push.lightDir.xyz * t, layer, false)
                   * cloudExtinction(push, layer) * span / 3.0;
        }
    }
    return exp(-depth);
}

public float cloudSunTransmittance(WorldPush push, float3 worldPos, float3 unusedDirection) {
    if ((push.flags & (1u << 9u)) == 0u || push.lightDir.y <= 0.0) return 1.0;
    return cloudSunTransmittanceSlow(push, worldPos);
}

VolumeCloudResult integrateCloudSteps(WorldPush push, float3 origin, float3 dir,
                                      float limit, float weatherSky, int quality, int budget, float rayPhase) {
    VolumeCloudResult result;
    result.transmittance = 1.0;
    result.radiance = float3(0.0);
    if ((push.flags & (1u << 9u)) == 0u || push.cloudAnchor.z <= 0.0) return result;
    int layers = clamp(int(push.cloudTuning.x), 1, 2);
    int probes = quality == 0 ? 2 : (quality == 1 ? 3 : 5);
    float phase = 0.82 * cloudHg(dot(dir, push.lightDir.xyz), 0.60)
                + 0.18 * cloudHg(dot(dir, push.lightDir.xyz), -0.22);
    for (int order = 0; order < layers; ++order) {
        int layer = dir.y < 0.0 ? layers - 1 - order : order;
        float enterT, exitT;
        if (!volumeCloudInterval(origin.y, dir.y, cloudBase(push, layer), cloudHeight(push, layer),
                                  limit, enterT, exitT)) continue;
        // Preserve the total budget and each stratum's physical integral length.
        // Ray jitter alone cannot change midpoint sample heights in a flat slab:
        // those heights cancel dir.y and become shared horizontal sampling planes.
        int count = layers == 1 ? budget : (layer == 0 ? (budget * 3) / 4 : budget / 4);
        float span = exitT - enterT;
        for (int i = 0; i < count && result.transmittance > 0.005; ++i) {
            float u0 = float(i) / float(count);
            float u1 = float(i + 1) / float(count);
            float a = enterT + span * u0 * u0;
            float b = enterT + span * u1 * u1;
            float t = lerp(a, b, volumeCloudStratumPhase(rayPhase, i, layer));
            float3 p = origin + dir * t;
            float fade = 1.0 - smoothstep(CLOUD_FAR * 0.78, CLOUD_FAR, t);
            float localHeight;
            float firstDensity = cloudDensity(push, p, layer, quality > 0 && t < 8000.0, localHeight) * fade;
            float oppositeT = a + b - t;
            float oppositeHeight;
            float oppositeFade = 1.0 - smoothstep(CLOUD_FAR * 0.78, CLOUD_FAR, oppositeT);
            float oppositeDensity = cloudDensity(push, origin + dir * oppositeT, layer,
                    quality > 0 && oppositeT < 8000.0, oppositeHeight) * oppositeFade;
            // Average the paired density estimates BEFORE the nonlinear Beer
            // attenuation. Averaging single-sample transmittance over frames
            // leaves a systematic bright bias in long, grazing-view strata.
            float density = (firstDensity + oppositeDensity) * 0.5;
            if (density <= 0.001) continue;
            float opacity = volumeCloudOpacity(density, cloudExtinction(push, layer), b - a);
            // Estimate the two half-strata's source using ONE lighting chain at
            // an actual contributing sample. An interpolated centre can lie in
            // empty air; always shading the first point fails when only its
            // opposite sample contains cloud. Near opacity includes occlusion
            // of the farther half, so opaque front cloud retains priority.
            bool firstIsNear = t <= oppositeT;
            float nearDensity = firstIsNear ? firstDensity : oppositeDensity;
            float nearOpacity = volumeCloudOpacity(nearDensity, cloudExtinction(push, layer), (b - a) * 0.5);
            float nearWeight = saturate(nearOpacity / max(opacity, 1.0e-6));
            float lightChoice = volumeCloudRayPhase(uint2(asuint(rayPhase), uint(i)), 0u, uint(layer) ^ 0xa63b29d1u);
            bool chooseNear = lightChoice < nearWeight;
            bool chooseFirst = firstIsNear ? chooseNear : !chooseNear;
            p = origin + dir * (chooseFirst ? t : oppositeT);
            localHeight = chooseFirst ? localHeight : oppositeHeight;
            float depth = cloudLightDepth(push, p, layer, probes);
            // A second broad scattering lobe supplies a bounded multiple-scatter
            // approximation; it cannot emit light in an unlit/night cloud.
            float sunlight = exp(-depth) + 0.22 * exp(-depth * 0.25);
            float h = saturate(localHeight);
            float gloom = 1.0 - 0.35 * push.weather.x - 0.30 * push.weather.y;
            float3 ambient = max(push.weatherColor.xyz, float3(0.0))
                           * (0.28 + 0.45 * h) * weatherSky * gloom;
            float3 direct = max(push.lightRadiance.xyz, float3(0.0)) * (0.032 * phase * sunlight);
            result.radiance += result.transmittance * opacity * (ambient + direct);
            result.transmittance *= 1.0 - opacity;
        }
        if (result.transmittance <= 0.005) break;
    }
    return result;
}

public VolumeCloudResult integrateVolumetricCloud(WorldPush push, float3 origin,
                                                   float3 dir, float limit, float weatherSky, float rayPhase) {
    int quality = min(int((push.flags >> 10u) & 3u), 2);
    return integrateCloudSteps(push, origin, dir, limit, weatherSky, quality,
                               volumeCloudBudget(quality, push.cloudTuning.y), rayPhase);
}

float cloudDirectionPhase(WorldPush push, float3 direction) {
    uint2 cell = uint2(volumeCloudUv(direction) * float2(4096.0, 2048.0));
    return volumeCloudRayPhase(cell, push.frameIndex, 0x923cf4b5u);
}

// Retain the public interface for callers without a launch-pixel context. Main
// camera and environment passes supply an explicit pixel phase through the overload.
public VolumeCloudResult integrateVolumetricCloud(WorldPush push, float3 origin,
                                                   float3 dir, float limit, float weatherSky) {
    return integrateVolumetricCloud(push, origin, dir, limit, weatherSky, cloudDirectionPhase(push, dir));
}

// Conservative altitude check: finite segments staying strictly below the lowest cloud deck
// never intersect clouds, avoiding per-bounce cloud phase/march work indoors.
public bool segmentMayCrossClouds(WorldPush push, float3 origin, float3 dir, float limit) {
    if (((push.flags >> 24u) & 255u) == 0u || limit <= 0.0) return false;
    float minBase = cloudBase(push, 0);
    return max(origin.y, origin.y + dir.y * min(limit, CLOUD_FAR)) >= minBase;
}

// A strict eight-step fallback for finite secondary segments or a secondary
// origin on the opposite side of a cloud deck from the camera sky probe.
public VolumeCloudResult integrateCloudCoarse(WorldPush push, float3 origin, float3 dir, float limit) {
    float direct = clamp(1.0 - push.weather.x * 0.72 - push.weather.y * 0.18, 0.10, 1.0);
    float lightning = push.weather.y * smoothstep(0.78, 1.0, push.weather.z);
    float weatherSky = clamp(direct + lightning * (1.0 - direct) * 0.80, 0.10, 1.0);
    return integrateCloudSteps(push, origin, dir, limit, weatherSky, 0, 8, cloudDirectionPhase(push, dir));
}

// Directional lighting approximation, like a small sky probe. Ordinary reflection/
// GI misses have no density/light marcher; parallax uses the nearest deck midpoint.
public VolumeCloudResult sampleCloudEnvironment(WorldPush push, float3 origin, float3 dir) {
    VolumeCloudResult result;
    result.radiance = float3(0.0);
    result.transmittance = 1.0;
    float3 lookup = dir;
    float nearest = CLOUD_FAR + 1.0;
    float midpoint = 0.0;
    for (int layer = 0; layer < clamp(int(push.cloudTuning.x), 1, 2); ++layer) {
        float nearT, farT;
        if (volumeCloudInterval(origin.y, dir.y, cloudBase(push, layer), cloudHeight(push, layer),
                                CLOUD_FAR, nearT, farT) && nearT < nearest) {
            float base = cloudBase(push, layer);
            float top = base + cloudHeight(push, layer);
            // The envelope includes empty air between different cloud bases.
            // Only classify against local column bounds when inside that envelope,
            // avoiding expensive in-cloud fallbacks throughout the widened box.
            float2 originBounds = float2(base, top - base);
            float2 cameraBounds = originBounds;
            if (origin.y >= base && origin.y <= top) originBounds = cloudColumnBounds(push, origin, layer);
            if (push.camOffset.y >= base && push.camOffset.y <= top) cameraBounds = cloudColumnBounds(push, push.camOffset, layer);
            int originSide = origin.y < originBounds.x ? -1
                    : (origin.y > originBounds.x + originBounds.y ? 1 : 0);
            int cameraSide = push.camOffset.y < cameraBounds.x ? -1
                    : (push.camOffset.y > cameraBounds.x + cameraBounds.y ? 1 : 0);
            if (originSide != cameraSide || originSide == 0)
                return integrateCloudCoarse(push, origin, dir, CLOUD_FAR);
            nearest = nearT;
            midpoint = (nearT + farT) * 0.5;
        }
    }
    if (nearest > CLOUD_FAR) return result;
    float3 delta = origin + dir * midpoint - push.camOffset;
    if (dot(delta, delta) > 1.0) lookup = normalize(delta);
    float4 cached = volumeCloudEnvironment.SampleLevel(volumeCloudUv(lookup), 0.0);
    result.radiance = max(cached.rgb, float3(0.0));
    result.transmittance = saturate(cached.a);
    return result;
}
