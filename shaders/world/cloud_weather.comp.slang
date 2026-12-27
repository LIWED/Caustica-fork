import world_common;
import cloud_nubis;

struct WeatherPush {
    uint64_t worldPushAddr;
};
[[vk::push_constant]] WeatherPush weatherPc;
[[vk::binding(9, 0)]] [format("rgba16f")] RWTexture2D<float4> weatherOut;

[shader("compute")]
[numthreads(8, 8, 1)]
void main(uint3 id : SV_DispatchThreadID) {
    if (any(id.xy >= uint(WEATHER_SIZE))) return;
    WorldPush push = ConstPtr<WorldPush>(weatherPc.worldPushAddr)[0];
    weatherOut[id.xy] = cloudWeatherTexel(push, int2(id.xy));
}
