import world_common;
import cloud_nubis;
import cloud_nubis_math;
import cloud_screen;

[shader("compute")]
[numthreads(8, 8, 1)]
void main(uint3 id : SV_DispatchThreadID) {
    int2 cell = int2(id.xy);
    int2 origin = 2 * cell;
    int2 size = int2(screenPc.size);
    if (any(origin >= size)) return;
    // The integral contains clouds only. Even if the selected ray lies
    // behind a silhouette its result can safely serve an exposed neighbour.
    bool visible = false;
    [unroll] for (int j = 0; j < 4; ++j) {
        int2 q = min(origin + int2(j & 1, j >> 1), size - 1);
        visible = visible || cameraCloud[q].a >= 0.0;
    }
    if (!visible) {
        cloudBlocks[cell] = float4(0, 0, 0, -1);
        cloudDistances[cell] = 0.0;
        return;
    }
    WorldPush push = ConstPtr<WorldPush>(screenPc.worldPushAddr)[0];
    int2 pixel = min(origin + cloudOffset(push.frameIndex), size - 1);
    float3 start;
    float3 dir = cloudRay(push, pixel, start);
    float direct = clamp(1.0 - push.weather.x * 0.72 - push.weather.y * 0.18, 0.10, 1.0);
    float lightning = push.weather.y * smoothstep(0.78, 1.0, push.weather.z);
    float weatherSky = clamp(direct + lightning * (1.0 - direct) * 0.80, 0.10, 1.0);
    VolumeCloudResult cloud = integrateVolumetricCloud(push, push.camOffset + start, dir,
            CLOUD_FAR, weatherSky, volumeCloudRayPhase(id.xy, push.frameIndex, 0u));
    cloudBlocks[cell] = float4(cloud.radiance, cloud.transmittance);
    cloudDistances[cell] = cloud.moments / max(1.0 - cloud.transmittance, 0.0001);
}
