import world_common;
import cloud_nubis;

struct OpeningPush {
    uint64_t worldPushAddr;
};
[[vk::push_constant]] OpeningPush openingPc;
[[vk::binding(19, 0)]] [format("rg16f")] RWTexture2D<float2> openingOut;

[shader("compute")]
[numthreads(8, 8, 1)]
void main(uint3 id : SV_DispatchThreadID) {
    if (any(id.xy >= uint(CLOUD_SHADOW_SIZE))) return;
    WorldPush push = ConstPtr<WorldPush>(openingPc.worldPushAddr)[0];
    openingOut[id.xy] = cloudOpeningTexel(push, int2(id.xy));
}
