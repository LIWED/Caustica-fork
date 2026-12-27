// P44 offline study. The driver adds one candidate source to a temporary copy
// of the integrator. Mode 0 retains the original source, 1 adds diffuse fill,
// 2 separates cloud sunlight from the westward terrain tint and boosts blue.
// 3 varies the strength of local diffuse and direct light with cloud depth.
import cloud_nubis;
import cloud_nubis_math;
import world_common;
import sky_atmosphere;
import twilight;
import sunset_halo;

RWStructuredBuffer<float4> results;
StructuredBuffer<float4> config;

[shader("compute")]
[numthreads(1, 1, 1)]
void cloudBandingTest(uint3 tid : SV_DispatchThreadID) {
    uint index = tid.y * uint(config[0].x) + tid.x;
    int mode = int(config[0].w);
    float y = abs(config[0].z);
    float3 sun = float3(-sign(config[0].z)*sqrt(max(0.0, 1.0 - y*y*4.0/3.0)), y, y*0.57735027);
    float west = smoothstep(0.0, 0.8, -sun.x) * (1.0 - smoothstep(0.0, 0.16, y));
    float warm = 1.0 - smoothstep(0.02, 0.30, y);
    float3 luma = float3(0.2126, 0.7152, 0.0722);
    float3 solar = 21.0 * transmittanceToSpace(sun) * smoothstep(-0.05, 0.005, y)
                * (1.0 + float3(0.35, 0.08, -0.20) * warm);
    float3 surface = lerp(solar, dot(solar, luma) * float3(1.28, 0.96, 0.76), west);
    WorldPush push = {};
    push.flags = (1u << 9u) | (1u << 10u) | (100u << 24u);
    push.cloudAnchor = float4(-27327, 36834, config[2].x, 1.0);
    push.cloudTuning = float4(2.0, 36.0, 0.0, 0.0);
    push.cloudShape = float4(5495, 0, 1, 1);
    push.cloudStyle = float4(1, 1, 1, 1);
    push.camOffset = float3(0, 88, 0);
    push.frameIndex = uint(config[1].w);
    if (mode < 0) {
        results[index] = cloudWeatherTexel(push, int2(tid.xy));
        return;
    }

    // A fixed linear fog-colour proxy, scaled with elevation, isolates direct light.
    push.weatherColor = float4(float3(0.47, 0.62, 0.86) * lerp(0.045, 1.0, smoothstep(-0.04, 0.30, y)), 192);
    push.lightDir = float4(sun, 0);
    push.lightRadiance = float4(mode >= 2 ? solar : surface, 0);
    push.cloudTuning.z = float(mode); // scratch in this CPU test only
    float2 uv = (float2(tid.xy) + 0.5) / config[0].xy;
    float3 dir = normalize(float3((0.5 - uv.x) * 1.85, 0.98 - uv.y * 0.965, -1.0));
    float phase = volumeCloudRayPhase(tid.xy, push.frameIndex, 0u);
    VolumeCloudResult cloud = integrateVolumetricCloud(push, push.camOffset, dir, 16384, 1.0, phase);
    float3 sky = atmosphere(dir, sun);
    float gain = mode >= 2 ? smoothstep(0.02, 0.55, y) * smoothstep(0.03, 0.40, dir.y) : 0.0;
    sky = max(lerp(float3(dot(sky,luma)), sky, 1.2), float3(0));
    float3 blue = sky * float3(0.48, 0.88, 1.62);
    sky = lerp(sky, blue * dot(sky,luma) / max(dot(blue,luma), 1e-6), gain);
    sky = sunsetHaloTint(sky, dir, sun, 1.0);
    float sunset = twilightWeights(sun, 0.0, 1.0).y;
    float3 col = duskAmbient(sky * cloud.transmittance + cloud.radiance, sunset);
    if (mode >= 2) {
        // Keep the P44 luminance at this stage. Only restore cloud chroma.
        float3 dim = duskAmbient(cloud.radiance, sunset);
        float3 tinted = cloud.radiance * dot(dim, luma) / max(1e-7, dot(cloud.radiance, luma));
        col += tinted - dim;
    }
    results[index] = float4(col * eveningSkyTransmission(sun, 0.0), cloud.transmittance);
}
