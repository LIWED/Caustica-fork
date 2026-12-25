import world_common;
import cloud_nubis;

struct LightPush {
    uint64_t worldPushAddr;
};
[[vk::push_constant]] LightPush lightPc;
[[vk::binding(13, 0)]] [format("r16f")] RWTexture3D<float> cloudLightOut;

[shader("compute")]
[numthreads(8, 8, 1)]
void main(uint3 id : SV_DispatchThreadID) {
    if (any(id.xy >= uint(LIGHT_WIDTH)) || id.z >= uint(LIGHT_DEPTH)) return;
    WorldPush push = ConstPtr<WorldPush>(lightPc.worldPushAddr)[0];
    cloudLightOut[id] = lowCloudLightTexel(push, int3(id));
}
