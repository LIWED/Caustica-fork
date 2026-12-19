// Precomputes the 256x96 RGBA16F Sky-View LUT for the current frame's sun direction so
// world.rmiss samples the smooth atmospheric single-scattering integral in O(1) instead of
// running the 16x8 nested exp() raymarch per miss ray.
import world_common;
import sky_atmosphere;

struct SkyLutPush {
    float4 sunDir;
};

[[vk::push_constant]] SkyLutPush pc;
[[vk::binding(0, 0)]] [format("rgba16f")] RWTexture2D<float4> skyViewLutOut;

[shader("compute")]
[numthreads(16, 16, 1)]
void main(uint3 tid : SV_DispatchThreadID) {
    if (tid.x >= SKY_LUT_WIDTH || tid.y >= SKY_LUT_HEIGHT) return;
    float3 rawSun = pc.sunDir.xyz;
    float sl = length(rawSun);
    float3 sunDir = sl > 1.0e-6 ? (rawSun / sl) : float3(0.0, 1.0, 0.0);
    float3 dir = skyLutTexelToDir(tid.xy);
    float3 rad = atmosphere(dir, sunDir);
    skyViewLutOut[tid.xy] = float4(clamp(rad, float3(0.0, 0.0, 0.0), float3(HALF_MAX, HALF_MAX, HALF_MAX)), 1.0);
}
