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
    push.cloudTuning = float4(2.0, 24.0, 0.0, 0.0);
    push.weatherColor = float4(0.2, 0.3, 0.5, 192.0);
    push.lightDir = float4(normalize(float3(0.7, 0.4, 0.2)), 0.0);
    push.lightRadiance = float4(20.0, 18.0, 15.0, 0.0);
    push.camOffset = camera;
    push.frameIndex = uint(config[1].w);
    if (dimensions.w < 0.0) {
        float2 xz = (float2(tid.xy) - dimensions.xy * 0.5) * 16.0;
        results[tid.y * uint(dimensions.x) + tid.x] = probeCloudField(push, xz, -1 - int(dimensions.w));
        return;
    }
    float2 uv = (float2(tid.xy) + 0.5) / dimensions.xy;
    float3 direction = normalize(float3((uv.x - 0.5) * 1.8,
                                        (0.5 - uv.y) * dimensions.z, 1.0));
    float phase = volumeCloudRayPhase(tid.xy, push.frameIndex, 0u);
    VolumeCloudResult cloud = dimensions.w > 0.0
            ? cloudBandingReference(push, camera, direction, int(dimensions.w), phase)
            : integrateVolumetricCloud(push, camera, direction, 16384.0, 1.0, phase);
    results[tid.y * uint(dimensions.x) + tid.x] = float4(cloud.radiance, cloud.transmittance);
}
