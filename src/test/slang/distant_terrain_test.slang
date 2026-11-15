import distant_terrain_math;
import air_density;

RWStructuredBuffer<float4> results;
StructuredBuffer<float4> cases;

float4x4 matrixAt(uint base) {
    return float4x4(cases[base], cases[base + 1u], cases[base + 2u], cases[base + 3u]);
}

[shader("compute")]
[numthreads(1, 1, 1)]
void distantTerrainTests(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x, b = i * 26u;
    float3 point = cases[b].xyz;
    float3 cameraDelta = cases[b + 1u].xyz;
    float4 options = cases[b + 2u];
    float4x4 current = matrixAt(b + 3u);
    float4x4 inverseCurrent = matrixAt(b + 7u);
    float4x4 distant = matrixAt(b + 11u);
    float4x4 inverseDistant = matrixAt(b + 15u);
    float4x4 previous = matrixAt(b + 19u);
    float2 uv; float depth;
    bool projected = distantProject(distant, point, uv, depth);
    float3 restored;
    bool unprojected = distantUnproject(inverseDistant, uv, depth, restored);
    results[i * 5u] = float4(uv, depth, projected && unprojected ? 1.0 : 0.0);
    results[i * 5u + 1u] = float4(restored, length(restored - point));
    float2 rtUv; float rtProjectedDepth;
    bool rtValid = distantProject(current, point * options.x, rtUv, rtProjectedDepth);
    if (options.x == 0.0) rtProjectedDepth = 0.0;
    float3 rtRestored;
    bool nearValid = distantUnproject(inverseCurrent, rtUv, rtProjectedDepth, rtRestored);
    bool visible = distantVisible(rtProjectedDepth, nearValid ? length(rtRestored) : -1.0,
            depth, length(restored), options.y, options.z);
    float2 motion = distantMotion(current, previous, point, cameraDelta, cases[b + 23u].xy);
    results[i * 5u + 2u] = float4(visible ? 1.0 : 0.0, motion, rtProjectedDepth);
    float3 linear = distantSrgbToLinear(cases[b + 24u].xyz);
    results[i * 5u + 3u] = float4(linear * (21.0 / 3.141592653589793), 1.0);
    float4 fog = cases[b + 25u];
    AirFogMedium medium = {};
    medium.haze = float4(fog.x, 0.0, 0.0, 0.0);
    float opticalDepth = airMediumOpticalDepth(float3(0.0), float3(0, 0, -1), fog.y, medium);
    float transmittance = exp(-opticalDepth);
    results[i * 5u + 4u] = float4(transmittance, opticalDepth, rtValid ? 1.0 : 0.0, 0.0);
}
