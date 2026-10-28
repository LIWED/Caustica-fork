// Tests the production cloud geometry helpers; no duplicated density shader.
import cloud_nubis_math;

RWStructuredBuffer<float4> samples;

[shader("compute")]
[numthreads(1, 1, 1)]
void cloudShapeTests(uint3 tid : SV_DispatchThreadID) {
    uint base = tid.x * 7u;
    float4 config = samples[base]; // reference, rain, thunder, profile height
    float4 shape = samples[base + 1u];
    float2 low = volumeCloudLayerBounds(config.x, 0, config.y, config.z);
    float2 high = volumeCloudLayerBounds(config.x, 1, config.y, config.z);
    float2 lowColumn = volumeCloudColumn(shape, 0);
    float2 highColumn = volumeCloudColumn(shape, 1);
    samples[base + 2u] = float4(low, lowColumn);
    samples[base + 3u] = float4(high, highColumn);
    samples[base + 4u] = float4(low.x + low.y * lowColumn.x,
            low.x + low.y * (lowColumn.x + lowColumn.y),
            high.x + high.y * highColumn.x,
            high.x + high.y * (highColumn.x + highColumn.y));
    float2 rebasedLow = volumeCloudLayerBounds(config.x - 512.0, 0, config.y, config.z);
    float2 rebasedHigh = volumeCloudLayerBounds(config.x - 512.0, 1, config.y, config.z);
    samples[base + 5u] = float4(volumeCloudProfile(config.w),
            rebasedLow.x + 512.0 - low.x, rebasedHigh.x + 512.0 - high.x,
            abs(rebasedLow.y - low.y) + abs(rebasedHigh.y - high.y));
    // Measure the substantial-density section, not just the bounding box.
    float substantial = 0.0;
    for (int i = 0; i < 256; ++i) {
        float h = (float(i) + 0.5) / 256.0;
        if (volumeCloudProfile(h) >= 0.5) substantial += low.y * lowColumn.y / 256.0;
    }
    samples[base + 6u] = float4(substantial, 0, 0, 0);
}
