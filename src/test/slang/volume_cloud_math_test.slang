// Exercises the production pure helpers on CPU. Python supplies an independent
// double-precision geometric/Beer-Lambert oracle, including boundary cases.
import cloud_nubis_math;

RWStructuredBuffer<float4> samples;

[shader("compute")]
[numthreads(1, 1, 1)]
void volumeCloudMathTests(uint3 tid : SV_DispatchThreadID) {
    uint base = tid.x * 4u;
    float4 a = samples[base];
    float4 b = samples[base + 1u];
    float4 c = samples[base + 2u];
    float4 d = samples[base + 3u];
    float nearT, farT;
    bool intersects = volumeCloudInterval(a.x, a.y, a.z, a.w, b.x, nearT, farT);
    int count = clamp(int(b.w), 1, 64);
    float transmittance = 1.0;
    float radiance = 0.0;
    for (int i = 0; i < count; ++i) {
        float u0 = float(i) / float(count);
        float u1 = float(i + 1) / float(count);
        float opacity = volumeCloudOpacity(c.x, c.y, max(c.z, 0.0) * (u1 * u1 - u0 * u0));
        radiance += transmittance * opacity * c.w;
        transmittance *= 1.0 - opacity;
    }
    float3 direction = volumeCloudDirection(d.xy);
    float2 uv = volumeCloudUv(direction);
    float3 recovered = volumeCloudDirection(uv);
    samples[base] = float4(nearT, farT, intersects ? 1.0 : 0.0, volumeCloudProfile(d.z));
    samples[base + 1u] = float4(volumeCloudOpacity(c.x, c.y, c.z), transmittance,
                               radiance, float(volumeCloudBudget(int(b.y), b.z)));
    samples[base + 2u] = float4(direction, length(recovered - direction));
    samples[base + 3u] = float4(uv, length(direction), 0.0);
}
