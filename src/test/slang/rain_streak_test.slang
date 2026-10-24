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

[shader("compute")]
[numthreads(1, 1, 1)]
void rainLayerBlendTests(uint3 tid : SV_DispatchThreadID) {
    float coverage = float(tid.x % 4096u) / 4095.0;
    float4 layer = rainLayerResolve(rainLayerAccumulate(float4(0.0), float3(0.7, 0.6, 0.5), coverage));
    float3 background = float3(0.2, 0.4, 0.8);
    results[tid.x] = float4(layer.xyz + layer.w * background, layer.w);
}

[shader("compute")]
[numthreads(1, 1, 1)]
void rainLayerOrderTests(uint3 tid : SV_DispatchThreadID) {
    float4 forward = float4(0.0), backward = float4(0.0);
    for (uint j = 0u; j < 16u; j++) {
        uint k = (tid.x + j * 97u) % 256u;
        uint reverseK = (tid.x + (15u - j) * 97u) % 256u;
        float coverage = float(k) / 255.0;
        float reverseCoverage = float(reverseK) / 255.0;
        forward = rainLayerAccumulate(forward, float3(coverage, 0.4, 0.8), coverage);
        backward = rainLayerAccumulate(backward, float3(reverseCoverage, 0.4, 0.8), reverseCoverage);
    }
    float4 a = rainLayerResolve(forward), b = rainLayerResolve(backward);
    float4 empty = rainLayerResolve(float4(0.0));
    float3 day = rainLayerColor(float3(0.2, 0.3, 0.5), float3(10, 9, 8), float3(1));
    float3 night = rainLayerColor(float3(0.001, 0.002, 0.004), float3(0.01, 0.02, 0.03), float3(1));
    results[tid.x] = float4(length(a - b), a.w, length(empty - float4(0, 0, 0, 1)), length(day) - length(night));
}
