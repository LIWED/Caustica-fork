// Only the external scene queries are substituted. integrateAirVolume is inserted verbatim below.
import air_density;
import air_field;

struct AirTestWorld {
    uint flags;
    uint frameIndex;
    float4 cloudTuning;
    float4 airVolume;
    float4 airLayer;
    float4 weatherColor;
    float4 weather;
    float4 lightDir;
    float4 lightRadiance;
    float4 waterTuning;
    float4 fogWave0;
    float4 fogWave1;
    float4 fogWave2;
    float4 fogFeatures;
    uint64_t fogExposureAddr;
    float4 fogExposureOrigin;
    int4 fogExposureDims;
};
static AirTestWorld worldPush;
static uint airTestVisibilityCalls;
static float airTestCloudShade;
static const float PI = 3.14159265358979323846;

struct VisibilityResult { float3 transmittance; };
VisibilityResult visibility(float3 origin, float3 direction, float distance) {
    airTestVisibilityCalls++;
    VisibilityResult result;
    result.transmittance = float3(1.0);
    return result;
}
float cloudSunTransmittance(AirTestWorld world, float3 origin, float3 direction) {
    return airTestCloudShade;
}

// PRODUCTION_MATH
// PRODUCTION_AIR_VOLUME

RWStructuredBuffer<float4> results;

[shader("compute")]
[numthreads(1, 1, 1)]
void airVolumeGates(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    worldPush.flags = 192u;
    worldPush.fogFeatures = float4(0.0);
    worldPush.fogExposureAddr = 0;
    worldPush.frameIndex = 100u;
    worldPush.cloudTuning = float4(2, 24, 1, 0);
    worldPush.airVolume = float4(0.004, 0.004, 64, 512);
    worldPush.airLayer = float4(0.004, 0.0625, 64, 0);
    worldPush.weatherColor = float4(0.5, 0.6, 0.7, 0);
    worldPush.weather = float4(0.0);
    worldPush.lightDir = float4(0, 1, 0, 0);
    worldPush.lightRadiance = float4(21, 21, 21, 0);
    worldPush.waterTuning = float4(0, 0, 0, 1);
    airTestVisibilityCalls = 0u;
    airTestCloudShade = 1.0;
    float distance = 100.0;
    bool sampleShafts = true;
    if (i == 0u) worldPush.flags = 0u;
    if (i == 1u) worldPush.flags = 64u;
    if (i == 2u) worldPush.flags = 128u;
    if (i == 4u) { worldPush.flags = 128u; sampleShafts = false; }
    if (i == 5u) { worldPush.airVolume.x = 0.0; worldPush.airLayer.x = 0.0; }
    if (i == 6u) worldPush.airVolume.x = 0.0;
    if (i == 7u) worldPush.airLayer.x = 0.0;
    if (i == 8u) distance = -1.0;
    if (i == 9u) worldPush.airVolume.w = 0.0;
    if (i == 10u) worldPush.lightRadiance = float4(0.0);
    if (i == 11u) airTestCloudShade = 0.0;
    if (i == 12u) distance = 10000.0;
    if (i == 13u) distance = 512.0;
    if (i >= 14u) {
        worldPush.fogExposureAddr = 1; // CPU scene stub returns a uniform clear local field.
        worldPush.fogExposureOrigin = float4(-32, 0, -32, 0);
        worldPush.fogExposureDims = int4(64, 128, 64, 0);
        if (i == 15u) distance = 20.0;
    }
    AirVolumeResult value = integrateAirVolume(float3(0, 64, 0), float3(1, 0, 0),
            distance, sampleShafts, 7u);
    results[2u * i] = float4(value.radiance, value.transmittance.x);
    results[2u * i + 1u] = float4(float(airTestVisibilityCalls), value.transmittance);
}

[shader("compute")]
[numthreads(1, 1, 1)]
void airVolumeSinglePassVariants(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    worldPush.flags = 192u;
    worldPush.fogWave0 = float4(0.02, 0.003, 0.01, 0.4);
    worldPush.fogWave1 = float4(-0.015, 0.002, 0.02, 2.1);
    worldPush.fogWave2 = float4(-0.002, 0.02, -0.003, 4.7);
    worldPush.fogFeatures = float4(0.85, 0, 0, 0);
    worldPush.fogExposureAddr = 0;
    worldPush.frameIndex = 100u;
    worldPush.cloudTuning = float4(2, 24, 1, 0);
    worldPush.airVolume = float4(0.004, 0.004, 64, 512);
    worldPush.airLayer = float4(0.004, 0.0625, 64, 0.006);
    worldPush.weatherColor = float4(0.5, 0.6, 0.7, 0);
    worldPush.weather = float4(0.0);
    worldPush.lightDir = float4(0, 1, 0, 0);
    worldPush.lightRadiance = float4(21, 21, 21, 0);
    worldPush.waterTuning = float4(0, 0, 0, 1);
    airTestVisibilityCalls = 0u;
    airTestCloudShade = 1.0;
    if (i == 0u) worldPush.flags = 64u;
    if (i == 1u) worldPush.flags = 128u;
    if (i == 2u) worldPush.flags = 192u;
    if (i == 3u) airTestCloudShade = 0.0;
    AirVolumeResult value = integrateAirVolume(float3(0, 64, 0), float3(0.8, 0.1, 0.59),
            250.0, true, 13u, false);
    results[2u * i] = float4(value.radiance, value.transmittance.x);
    results[2u * i + 1u] = float4(float(airTestVisibilityCalls), value.transmittance);
}
