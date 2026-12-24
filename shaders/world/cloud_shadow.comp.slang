import world_common;
import cloud_nubis;

struct ShadowPush {
    uint64_t worldPushAddr;
};
[[vk::push_constant]] ShadowPush shadowPc;
[[vk::binding(11, 0)]] [format("rgba16f")] RWTexture2D<float4> cloudShadowOut;

[shader("compute")]
[numthreads(8, 8, 1)]
void main(uint3 id : SV_DispatchThreadID) {
    if (any(id.xy >= uint(CLOUD_SHADOW_SIZE))) return;
    WorldPush push = ConstPtr<WorldPush>(shadowPc.worldPushAddr)[0];
    cloudShadowOut[id.xy] = cloudShadowTexel(push, int2(id.xy));
}
