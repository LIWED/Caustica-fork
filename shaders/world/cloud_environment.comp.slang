import world_common;
import cloud_nubis;
import cloud_nubis_math;

struct CloudEnvironmentPush {
    uint64_t worldPushAddr;
    uint frameIndex;
    uint historyValid;
};
[[vk::push_constant]] CloudEnvironmentPush cloudPc;
[[vk::binding(2, 0)]] RWTexture2D<float4> cloudEnvironmentOut;
[[vk::binding(3, 0)]] Sampler2D cloudEnvironmentHistory;

[shader("compute")]
[numthreads(8, 8, 1)]
void main(uint3 index : SV_DispatchThreadID) {
    if (index.x >= 192u || index.y >= 128u) return;
    WorldPush push = ConstPtr<WorldPush>(cloudPc.worldPushAddr)[0];
    float2 uv = (float2(index.xy) + 0.5) / float2(192.0, 128.0);
    float3 direction = volumeCloudDirection(uv);
    float direct = clamp(1.0 - push.weather.x * 0.72 - push.weather.y * 0.18, 0.10, 1.0);
    float lightning = push.weather.y * smoothstep(0.78, 1.0, push.weather.z);
    float weatherSky = clamp(direct + lightning * (1.0 - direct) * 0.80, 0.10, 1.0);
    VolumeCloudResult cloud = integrateCloudGrid(push, push.camOffset, direction, CLOUD_FAR, weatherSky,
            volumeCloudRayPhase(index.xy, cloudPc.frameIndex, 0x3ba52d17u), false);
    float4 current = float4(cloud.radiance, cloud.transmittance);
    if (cloudPc.historyValid != 0u) {
        // cloudTuning.w = bounded real frame duration. Time-based 0.16 s response
        // avoids the multi-second low-FPS ghosting of a fixed 97% history weight.
        float historyWeight = exp(-clamp(push.cloudTuning.w, 0.001, 0.10) / 0.16);
        current = lerp(current, cloudEnvironmentHistory.SampleLevel(uv, 0.0), historyWeight);
    }
    cloudEnvironmentOut[index.xy] = current;
}
