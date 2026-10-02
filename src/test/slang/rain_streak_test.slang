import rain_streak;

RWStructuredBuffer<float4> results;

[shader("compute")]
[numthreads(1, 1, 1)]
void rainStreakTests(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float2 uv = float2(float(i % 2048u) / 2048.0, float(i / 2048u) / 512.0);
    float a = rainStreakAlpha(uv);
    results[i] = float4(a, rainStreakAlpha(uv + float2(0, 1)),
            rainStreakAlpha(uv + float2(128, 0)), rainStreakAlpha(uv));
}
