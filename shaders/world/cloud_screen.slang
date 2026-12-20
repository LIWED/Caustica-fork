// Shared screen-space layout. The primary pass seeds cameraCloud with an
// invalid alpha at geometry pixels. Resolve only writes the visible sky.
module cloud_screen;
import world_common;

public struct CloudScreenPush {
    public uint64_t worldPushAddr;
    public uint2 size;
    public float2 previousJitter;
    public float elapsed;
    public uint valid;
};
[[vk::push_constant]] public CloudScreenPush screenPc;
[[vk::binding(4, 0)]] [format("rgba16f")] public RWTexture2D<float4> cameraCloud;
[[vk::binding(6, 0)]] [format("rgba16f")] public RWTexture2D<float4> cloudBlocks;
[[vk::binding(7, 0)]] [format("rg16f")] public RWTexture2D<float2> cloudDistances;

public int2 cloudOffset(uint frame) {
    int a = int(frame & 1u);
    return int2(a, a ^ int((frame >> 1u) & 1u));
}

public float3 cloudRay(WorldPush push, int2 pixel, out float3 nearPoint) {
    float2 ndc = (float2(pixel) + 0.5 + push.jitter) / float2(screenPc.size) * 2.0 - 1.0;
    float4 start = mul(push.invViewProj, float4(ndc, 1.0, 1.0));
    float4 end = mul(push.invViewProj, float4(ndc, 0.0, 1.0));
    nearPoint = start.xyz / start.w;
    return normalize(end.xyz / end.w - nearPoint);
}
