import air_density;

RWStructuredBuffer<float4> results;
StructuredBuffer<float4> cases;

[shader("compute")]
[numthreads(1, 1, 1)]
void airDensitySamples(uint3 tid : SV_DispatchThreadID) {
    uint i = tid.x;
    float4 ray = cases[3u * i];
    float4 haze = cases[3u * i + 1u];
    float4 layer = cases[3u * i + 2u];
    float3 ro = float3(0.0, ray.x, 0.0);
    float3 rd = float3(sqrt(max(1.0 - ray.y * ray.y, 0.0)), ray.y, 0.0);
    float distance = ray.z;
    float farDepth = heightOpticalDepth(ro, rd, distance, haze.x, haze.y, haze.z);
    float bandDepth = airBandOpticalDepth(ro, rd, distance, layer.x, layer.y, layer.z);
    float total = airProfileOpticalDepth(ro, rd, distance, haze, layer);
    float reverse = airProfileOpticalDepth(ro + rd * distance, -rd, distance, haze, layer);
    results[3u * i] = float4(farDepth, bandDepth, total, reverse);

    float split = distance * ray.w;
    float a = airProfileOpticalDepth(ro, rd, split, haze, layer);
    float b = airProfileOpticalDepth(ro + rd * split, rd, distance - split, haze, layer);
    float offset = haze.w;
    ro.y -= offset;
    haze.z -= offset;
    layer.z -= offset;
    float rebased = airProfileOpticalDepth(ro, rd, distance, haze, layer);
    results[3u * i + 1u] = float4(min(a + b, 32.0), rebased, a, b);

    float shaftDistance = min(distance, 96.0);
    float4 depths;
    for (uint slice = 0u; slice < 4u; ++slice) {
        float t = float(slice + 1u) / 4.0;
        depths[slice] = airProfileOpticalDepth(ro, rd, t * t * shaftDistance, haze, layer);
    }
    results[3u * i + 2u] = depths;
}
