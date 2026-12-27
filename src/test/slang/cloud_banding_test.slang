// Full production cloud integral; only the reference budget bypasses the UI cap.
// The test driver exposes reference integration and density probes in a temporary module copy.
import world_common;
import cloud_nubis;
import cloud_nubis_math;

RWStructuredBuffer<float4> results;
StructuredBuffer<float4> config;

[shader("compute")]
[numthreads(1, 1, 1)]
void cloudBandingTest(uint3 tid : SV_DispatchThreadID) {
    float4 dimensions = config[0]; // width, height, vertical span, reference budget
    float3 camera = config[1].xyz;
    WorldPush push = {};
    push.flags = (1u << 9u) | (1u << 10u) | (100u << 24u);
    push.cloudAnchor = float4(0.0, 0.0, config[2].x, 1.0);
    push.cloudTuning = float4(3.0, 24.0, 0.0, 0.0);
    push.cloudShape = float4(10240, 0, 1, 1);
    push.cloudStyle = float4(1, 1, 1, 1);
    push.weatherColor = float4(0.2, 0.3, 0.5, 192.0);
    push.lightDir = float4(normalize(float3(0.7, 0.4, 0.2)), 0.0);
    push.lightRadiance = float4(20.0, 18.0, 15.0, 0.0);
    push.sunDir = push.lightDir;
    push.cloudLighting = float4(1);
    push.cloudLowLight = push.cloudMidLight = push.cloudHighLight = float4(push.lightRadiance.xyz, 1.0);
    push.camOffset = camera;
    push.frameIndex = uint(config[1].w);
    push.airVolume.z = 64.0;
    push.cloudShadow = float4(1);
    const uint edgeFlag = TEST_CLOUD_EDGES != 0 ? 8u : 0u;
    push.cloudShadow.x += float(edgeFlag);
    push.cloudTower.w = TEST_CLOUD_GROUPS != 0 ? 1.0 : 0.0;
    const uint decks = (1u << 21u) | (1u << 22u) | (1u << 23u);
    if (dimensions.w == -37 || dimensions.w == -38) {
        // Absolute game time, wind phase, translation and rain advance
        // together. Build the weather map with the same inputs as the ray.
        float time = float(push.frameIndex);
        push.camOffset.xz += float2(2.0, -0.75) * time;
        push.weather.w = 800.0 + 0.125 * time;
        push.cloudAnchor.w = 2.0;
        push.cloudAnchor.z = 0.82 + 0.013 * time;
        push.weather.x = saturate(time / 11.0);
        push.cloudClimate.x = 0.12 * (1.0 - push.weather.x);
        if (dimensions.w == -37) {
            push.cloudShadow.x += float(decks);
            results[tid.y * uint(dimensions.x) + tid.x] = cloudWeatherTexel(push, int2(tid.xy));
            return;
        }
        camera = push.camOffset;
    }
    if (dimensions.w == -36 || dimensions.w == -38) {
        float2 uv = (float2(tid.xy) + 0.5) / dimensions.xy;
        float3 dir = normalize(float3((uv.x - 0.5) * 1.8, (0.5 - uv.y) * 1.6, 1.0));
        push.cloudShadow.x += float(decks | (7u << 18u));
        push.cloudTuning.x = 1 + float(push.frameIndex % 3u);
        uint quality = (push.frameIndex / 3u) % 3u;
        push.flags = (push.flags & ~(3u << 10u)) | (quality << 10u);
        if (push.frameIndex >= 9u) {
            push.cloudTower = float4(-420, 0, 1, 1);
            push.cloudShadow.x += 32;
        }
        float phase = volumeCloudRayPhase(tid.xy, push.frameIndex, 0u);
        VolumeCloudResult ref = integrateVolumetricCloud(push,camera,dir,16384,1,phase);
        VolumeCloudResult view = integrateCloudGrid(push,camera,dir,16384,1,phase,true);
        VolumeCloudResult sky = integrateCloudGrid(push,camera,dir,16384,1,phase,false);
        float a = abs(ref.transmittance-view.transmittance) + abs(ref.transmittance-sky.transmittance);
        float b = length(ref.radiance-view.radiance) + length(ref.radiance-sky.radiance);
        float c = length(ref.moments-view.moments) + length(ref.moments-sky.moments);
        results[tid.y*uint(dimensions.x)+tid.x] = float4(a,b,c,1-ref.transmittance);
        return;
    }
    if (dimensions.w == -34) {
        push.cloudShadow.z = config[1].w;
        float2 aperture = cloudOpeningTexel(push,int2(tid.xy));
        results[tid.y * uint(dimensions.x) + tid.x] = float4(aperture,0,0);
        return;
    }
    if (dimensions.w == -35) {
        float2 xz = float2(96) + (float2(tid.xy) + 0.5 - 128.0) * 8.0;
        float3 p = float3(xz.x, camera.y, xz.y);
        float v = rainColumnSample(push,p);
        float3 shift = float3(4096, 32, -2048);
        push.cloudAnchor.xy += shift.xz;
        push.camOffset -= shift;
        push.airVolume.z -= shift.y;
        push.weatherColor.w -= shift.y;
        float rebased = rainColumnSample(push,p-shift);
        results[tid.y * uint(dimensions.x) + tid.x] = float4(v,rebased,rainColumnPhase(0.0,0.7),rainColumnPhase(1.0,0.7));
        return;
    }
    if (dimensions.w == -31) {
        float wet = float(tid.x) / (dimensions.x - 1);
        results[tid.x] = float4(cloudDeckMoisture(wet, 0.0), cloudDeckMoisture(wet, 1.0).x);
        return;
    }
    if (dimensions.w == -32 || dimensions.w == -33) {
        uint mode = push.frameIndex;
        if ((mode & 4u) != 0u) push.cloudShadow.x += float(decks);
        push.cloudShape.y = 2.0;
        if (dimensions.w == -32) {
            push.cloudClimate.x = camera.y;
            results[tid.y * uint(dimensions.x) + tid.x] = cloudWeatherTexel(push, int2(tid.xy));
        } else {
            push.cloudShadow.x += float(1u << 20u);
            if ((mode & 8u) != 0u) push.cloudClimate.x = 1.0;
            float2 xz = (float2(tid.xy) - 0.5 * dimensions.xy) * 29.0;
            results[tid.y * uint(dimensions.x) + tid.x] = probeDeck(push, xz, camera.y, int(mode & 3u));
        }
        return;
    }
    if (TEST_CLOUD_DECKS != 0 && (dimensions.w >= 0 || dimensions.w == -6 || dimensions.w == -10 || dimensions.w == -15))
        push.cloudShadow.x += float(decks);
    if (dimensions.w == -30) {
        float2 xz = (float2(tid.xy) - 0.5 * dimensions.xy) * 27.0;
        results[tid.y * uint(dimensions.x) + tid.x] = probeProfiles(push, xz, camera.y, int(push.frameIndex));
        return;
    }
    if (dimensions.w == -29) {
        push.camOffset.xz = float2(0);
        float x = float(tid.x) * 24.0;
        float z = float(tid.y) * 24.0;
        results[tid.y * uint(dimensions.x) + tid.x] = probeTopSlope(push, x, z);
        return;
    }
    if (dimensions.w == -28) {
        float3 p = float3(96,64,96);
        push.cloudClimate.z = 1;
        float openBeam = rainBreakLight(push,p);
        push.cloudClimate.z = 0;
        float ordinary = rainBreakLight(push,p);
        push.cloudClimate.z = 1;
        push.sunDir.y = -.5;
        float night = rainBreakLight(push,p);
        push.sunDir.y = .6;
        push.cloudShadow.x = 0;
        results[0] = float4(openBeam,ordinary,night,rainBreakLight(push,p));
        return;
    }
    if (dimensions.w == -27) {
        float2 uv = (float2(tid.xy)+0.5) / dimensions.xy;
        results[tid.y*uint(dimensions.x)+tid.x] = probeSchedule(push, uv, camera.y);
        return;
    }
    if (dimensions.w == -26) {
        float2 uv = (float2(tid.xy)+0.5) / dimensions.xy;
        results[tid.y*uint(dimensions.x)+tid.x] = probeSkip(push, uv, camera.y);
        return;
    }
    if (dimensions.w == -25) {
        results[0] = probeTowerRay(push, camera.y);
        return;
    }
    if (dimensions.w == -24) {
        float2 local = (float2(tid.xy) - dimensions.xy * 0.5) * 10.0;
        results[tid.y * uint(dimensions.x) + tid.x] = probeTower(push, local, camera.y);
        return;
    }
    if (dimensions.w == -23) {
        // Matched moving-frame origin. Compare actual view erosion against
        // both the coarse bound and the previous path at the same point.
        float2 xz = (float2(tid.xy) - dimensions.xy * 0.5) * 16;
        results[tid.y * uint(dimensions.x) + tid.x] = probeCloudField(push, xz, 8 + int(push.frameIndex));
        return;
    }
    if (dimensions.w == -22) {
        float y = float(push.frameIndex) * 0.01;
        push.sunDir.xyz = float3(-sqrt(1.0 - 1.333333333*y*y), y, 0.577350269*y);
        int3 cell = int3(tid.x, tid.y % 128u, tid.y / 128u);
        uint index = tid.y * uint(dimensions.x) + tid.x;
        results[index] = float4(lowCloudLightTexel(push, cell), 0, 0, 0);
        return;
    }
    if (dimensions.w == -19 || dimensions.w == -20) {
        // Rebuild a central 16x16 tile at each solar elevation. The
        // inner 6x6 receivers leave room for the lateral gap probes.
        float y = dimensions.z;
        push.weatherColor.w += 106;
        push.cloudTuning.x = 2;
        push.lightDir.xyz = float3((push.frameIndex == 0 ? -1.0 : 1.0) *
                sqrt(1.0 - 1.3333333 * y*y), y, 0.57735027 * y);
        int2 pixel = int2(tid.xy) + 128 - int(dimensions.x) / 2;
        uint index = tid.y * uint(dimensions.x) + tid.x;
        if (dimensions.w == -19) {
            results[index] = cloudShadowTexel(push, pixel);
        } else {
            float2 xz = 96 + (float2(pixel) + 0.5 - 128) * 8;
            float3 p = float3(xz.x, 64, xz.y);
            float gap = cloudShaftTransmission(push, p, 1.63);
            float surface = cloudSunTransmittance(push, p, push.lightDir.xyz);
            push.cloudShadow.x = 0;
            results[index] = float4(gap, surface, cloudShaftTransmission(push, p, 1.63),
                    cloudSunTransmittance(push, p, push.lightDir.xyz));
        }
        return;
    }
    if (dimensions.w == -18.0) {
        float2 uv = (float2(tid.xy) + 0.5) / dimensions.xy - 0.5;
        float3 dir = normalize(float3(uv.x, 0.6, uv.y));
        push.cloudShadow.z = float(push.frameIndex);
        VolumeCloudResult v = integrateVolumetricCloud(push, camera, dir, 16384, 1.0,
                volumeCloudRayPhase(tid.xy, 0u, 0u));
        results[tid.y * uint(dimensions.x) + tid.x] = float4(v.radiance, v.transmittance);
        return;
    }
    if (dimensions.w == -15.0) {
        push.camOffset.x += config[1].w;
        if (push.frameIndex == 16u) {
            push.cloudAnchor.x = -16.0;
            push.airVolume.z -= 32.0;
            push.weatherColor.w -= 32.0;
        }
        if (push.frameIndex == 1u) push.lightDir.y = 0.0;
        if (push.frameIndex == 2u) push.cloudStyle.zw = float2(0.0);
        results[tid.y * uint(dimensions.x) + tid.x] = cloudShadowTexel(push, int2(tid.xy));
        return;
    }
    if (dimensions.w == -16.0) {
        float2 xz = (float2(tid.xy) + 0.5 - dimensions.xy * 0.5) * 8.0 + 96.0;
        float3 p = float3(xz.x, 64, xz.y);
        float3 dir = push.lightDir.xyz;
        float3 fog = p + 72.0 * dir;
        if (push.frameIndex == 1u) push.cloudAnchor.z = 0;
        if (push.frameIndex == 2u) push.cloudShadow.y = 0;
        if (push.frameIndex == 3u) push.flags &= ~(1u << 9u);
        if (push.frameIndex == 4u) push.cloudShadow.x = 0;
        if (push.frameIndex == 5u) push.cloudShadow.w = 0;
        results[tid.y * uint(dimensions.x) + tid.x] = float4(
            cloudSunTransmittance(push, p, dir), cloudSunTransmittance(push, fog, dir),
            cloudShaftTransmission(push, fog, 1.0),
            cloudSunTransmittance(push, float3(xz.x, 1000, xz.y), dir));
        return;
    }
    if (dimensions.w == -17.0) {
        results[tid.y * uint(dimensions.x) + tid.x] = probeUpperTransmission(push);
        return;
    }
    if (dimensions.w == -14.0) {
        // Same rays, phase and medium for all source controls.
        float2 uv = (float2(tid.xy) + 0.5) / dimensions.xy - 0.5;
        float3 dir = normalize(push.sunDir.xyz + float3(uv.x, uv.y, 0));
        if (push.frameIndex == 4u) push.daylight.z = 1;
        if (push.frameIndex == 5u) push.cloudClimate.w = 1;
        // 10..13 repeat the HP, zero, moon and original probes with the boundary bit.
        if (push.frameIndex >= 10u) {
            push.cloudShadow.x += float(1u << 19u);
            push.frameIndex = push.frameIndex == 13u ? 0u : (push.frameIndex == 12u ? 9u : push.frameIndex - 4u);
        }
        if (push.frameIndex == 1u || push.frameIndex == 7u) push.cloudLighting.x = 0;
        if (push.frameIndex == 6u || push.frameIndex == 7u || push.frameIndex == 9u)
            push.cloudShadow.x += float(1u << 18u);
        if (push.frameIndex == 8u || push.frameIndex == 9u) {
            push.moonDir = push.sunDir;
            push.cloudLowLight.w = 0.0;
        }
        if (push.frameIndex == 2u) push.cloudLighting.y = 0;
        if (push.frameIndex == 3u) {
            push.cloudLowLight.xyz = push.cloudMidLight.xyz = push.cloudHighLight.xyz = float3(0);
            push.weatherColor.xyz = float3(0);
        }
        VolumeCloudResult v = integrateVolumetricCloud(push, camera, dir, 16384, 1.0,
                volumeCloudRayPhase(tid.xy, 0u, 0u));
        results[tid.y * uint(dimensions.x) + tid.x] = float4(v.radiance, v.transmittance);
        return;
    }
    if (dimensions.w == -13.0) {
        // Inside an opaque bank, clipping the far tail behind it should not
        // change the lighting of the already-occluded front of the path.
        float3 eye = float3((float(tid.x) - 48.0) * 27.0, 280.0, float(tid.y) * 29.0);
        float phase = volumeCloudRayPhase(tid.xy, 0u, 0u);
        float3 dir = float3(0.0, 0.0, 1.0);
        VolumeCloudResult a = integrateVolumetricCloud(push, eye, dir, 1600.0, 1.0, phase);
        VolumeCloudResult b = integrateVolumetricCloud(push, eye, dir, 8000.0, 1.0, phase);
        results[tid.y * uint(dimensions.x) + tid.x] =
            float4(abs(a.radiance - b.radiance), a.transmittance);
        return;
    }
    if (dimensions.w == -12.0 || dimensions.w == -21.0) {
        float2 xz = (float2(tid.xy) - dimensions.xy * 0.5) * 16.0;
        results[tid.y * uint(dimensions.x) + tid.x] = probeCloudField(push, xz, dimensions.w == -12.0 ? 6 : 7);
        return;
    }
    if (dimensions.w == -11.0) {
        // Leave the terrain entirely out of this test. A shallow ray first
        // reaches the lowest possible cloud after the 512-block clip.
        float2 uv = (float2(tid.xy) + 0.5) / dimensions.xy;
        float azimuth = uv.x * 6.2831853;
        float3 dir = normalize(float3(cos(azimuth), lerp(0.016, 0.055, uv.y), sin(azimuth)));
        push.cloudShape.x = dimensions.z; // driver repurposes vertical span as reach
        if (push.frameIndex >= 2u) {
            push.cloudTuning = float4(2, 36, 0, 0);
            push.weatherColor.w += 106;
            push.cloudShadow.x = float(edgeFlag + (push.frameIndex == 2u ? 1u : 5u));
        }
        float clip = (push.frameIndex == 1u || push.frameIndex == 4u) ? 512.0 : 16384.0;
        VolumeCloudResult v = integrateVolumetricCloud(push, camera, dir, clip, 1.0,
                volumeCloudRayPhase(tid.xy, 0u, 0u));
        results[tid.y * uint(dimensions.x) + tid.x] = float4(v.radiance, v.transmittance);
        return;
    }
    if (dimensions.w == -10.0) {
        push.cloudShape.y = float(push.frameIndex % 5u);
        if (push.frameIndex == 5u) push.cloudShape.z = 0.0;
        if (push.frameIndex == 6u) push.cloudStyle.y = 0.0;
        results[tid.y * uint(dimensions.x) + tid.x] = cloudWeatherTexel(push, int2(tid.xy));
        return;
    }
    if (dimensions.w == -7.0 || dimensions.w == -8.0) {
        // Same clear-weather regions and geometry as the P42 offline study.
        float2 regions[4] = {float2(-27807,36594), float2(0,0), float2(17280,-9536), float2(-4312,7304)};
        push.camOffset.xz = float2(0.0);
        push.cloudAnchor.xy = regions[push.frameIndex % 4u];
        if ((push.frameIndex & 4u) != 0u) push.cloudTower.w = 1.0;
        if ((push.frameIndex & 8u) != 0u) push.cloudShape.y = 4.0;
        float2 xz = (float2(tid.xy) - dimensions.xy * 0.5) * 12.0;
        if (dimensions.w == -7.0)
            results[tid.y * uint(dimensions.x) + tid.x] = cloudWeatherTexel(push, int2(tid.xy));
        else
            results[tid.y * uint(dimensions.x) + tid.x] = probeCloudField(push, xz, 4);
        return;
    }
    if (dimensions.w == -9.0) {
        push.camOffset.x += config[1].w;
        float2 world = (float2(tid.xy) - dimensions.xy * 0.5) * 52.0;
        results[tid.y * uint(dimensions.x) + tid.x] = probeCloudField(push, world, 5);
        return;
    }
    if (dimensions.w == -6.0) {
        push.weather.x = camera.y;
        push.camOffset.x += config[1].w;
        results[tid.y * uint(dimensions.x) + tid.x] = cloudWeatherTexel(push, int2(tid.xy));
        return;
    }
    if (dimensions.w == -5.0) {
        // A 2 cm change of the far clip must not move all the samples on
        // a grazing ray. Exercise real step-count boundaries inside low cloud.
        float3 eye = float3((float(tid.x) - 128.0) * 16.0, 255.0, float(tid.y) * 16.0);
        float limit = 125.0 * float(16u + tid.y % 24u);
        float phase = volumeCloudRayPhase(tid.xy, 0u, 0u);
        float3 dir = float3(0.0, 0.0, 1.0);
        VolumeCloudResult a = integrateVolumetricCloud(push, eye, dir, limit - 0.01, 1.0, phase);
        VolumeCloudResult b = integrateVolumetricCloud(push, eye, dir, limit + 0.01, 1.0, phase);
        results[tid.y * uint(dimensions.x) + tid.x] =
            abs(float4(a.radiance - b.radiance, a.transmittance - b.transmittance));
        return;
    }
    if (dimensions.w < 0.0) {
        float2 xz = (float2(tid.xy) - dimensions.xy * 0.5) * 16.0;
        results[tid.y * uint(dimensions.x) + tid.x] = probeCloudField(push, xz, -1 - int(dimensions.w));
        return;
    }
    float2 uv = (float2(tid.xy) + 0.5) / dimensions.xy;
    float3 direction = normalize(float3((uv.x - 0.5) * 1.8,
                                        (0.5 - uv.y) * dimensions.z, 1.0));
    if (TEST_CLOUD_PROFILES != 0)
        push.cloudShadow.x += float((1u << 20u) | (1u << 19u) | (1u << 18u));
    float phase = volumeCloudRayPhase(tid.xy, push.frameIndex, 0u);
    VolumeCloudResult cloud = dimensions.w > 0.0
            ? cloudBandingReference(push, camera, direction, int(dimensions.w), phase)
            : integrateVolumetricCloud(push, camera, direction, 16384.0, 1.0, phase);
    results[tid.y * uint(dimensions.x) + tid.x] = float4(cloud.radiance, cloud.transmittance);
}
