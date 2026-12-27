import world_common;
import cloud_screen;
import cloud_nubis_math;
[[vk::binding(5, 0)]] Sampler2D previousCloud;

[shader("compute")]
[numthreads(8, 8, 1)]
void main(uint3 id : SV_DispatchThreadID) {
    int2 p = int2(id.xy);
    int2 size = int2(screenPc.size);
    if (any(p >= size)) return;
    if (cameraCloud[p].a < 0.0) return;
    WorldPush push = ConstPtr<WorldPush>(screenPc.worldPushAddr)[0];
    float bias = cloudSoftnessBias(uint(push.cloudShadow.x));
    int2 offset = cloudOffset(push.frameIndex);
    int2 block = p / 2;
    int2 last = (size - 1) / 2;
    float4 center = cloudBlocks[block];
    bool exact = all(p == min(2 * block + offset, size - 1));
    float4 lo = center, hi = center;
    float4 sum = 0.0;
    float total = 0.0;
    float4 neighbourhood = 0.0;
    float4 squared = 0.0;
    float validCount = 0.0;
    // Reuse the strongest actual opacity contributor if the center ray
    // missed. Averaging depths across separate decks puts the history tap
    // between them and can even cancel the opposing wind vectors.
    int2 donor = block;
    float bestSupport = 0.0;
    // A compact reconstruction filter. Never mix in an invalid (opaque)
    // tile, including around a one-pixel opening and the last odd row.
    [unroll] for (int y = -1; y <= 1; ++y) {
        [unroll] for (int x = -1; x <= 1; ++x) {
            int2 q = block + int2(x, y);
            if (any(q < 0) || any(q > last)) continue;
            float4 v = cloudBlocks[q];
            if (v.a < 0.0) continue;
            float2 d = float2(min(2 * q + offset, size - 1) - p);
            float w = exp2(-(0.84 - bias * 0.43) * dot(d, d));
            sum += w * v;
            total += w;
            float support = w * (1.0 - v.a);
            if (support > bestSupport) {
                donor = q;
                bestSupport = support;
            }
            lo = min(lo, v);
            hi = max(hi, v);
            neighbourhood += v;
            squared += v * v;
            validCount += 1.0;
        }
    }
    float4 value = sum / max(total, 1e-5);
    // A lone bright sample in a 3x3 footprint has a deviation of sqrt(8)
    // sigmas. Bound it before temporal rejection, without widening the
    // reconstruction filter across genuine, well-supported silhouettes.
    float4 mean = neighbourhood / max(validCount, 1.0);
    float4 sigma = sqrt(max(squared / max(validCount, 1.0) - mean * mean, 0.0));
    if (validCount >= 6.0) {
        float4 radius = 1.5 * sigma + 0.001;
        value = clamp(value, mean - radius, mean + radius);
        lo = max(lo, mean - radius);
        hi = min(hi, mean + radius);
    }
    // Isolated blue pinholes and bright hits on distant broken clouds have
    // high opacity variance. Mix toward the bounded local estimate only on
    // those cells, including full-sky misses with no distance moment.
    float2 moments = cloudDistances[block];
    float distant = smoothstep(920.0, 2300.0, moments.x);
    if (center.a >= 0.9999) distant = 1.0;
    float sparse = distant * smoothstep(0.055, 0.24, sigma.a);
    if (validCount >= 6.0) {
        float outlier = smoothstep(0.45, 1.45, abs(value.a - mean.a) / max(0.02, sigma.a));
        value = lerp(value, clamp(mean,lo,hi), sparse * (0.23 + 0.49*outlier));
    }
    if (screenPc.valid != 0u && lo.a < 0.9999) {
        // Keep the true sky at infinity. Only reconstruct motion for a
        // visible cloud edge, after the sparse/outlier filter has run.
        if (center.a >= 0.9999 && moments.x <= 0.01 && value.a < 0.99 && bestSupport > 0.0)
            moments = cloudDistances[donor];
        float3 nearPoint;
        float3 dir = cloudRay(push, p, nearPoint);
        // Wind is added to the noise coordinates, so the earlier position
        // of the same feature is downwind in the positive sampling direction.
        float2 wind = cloudWind(moments.y);
        float3 prev = dir;
        if (moments.x > 0.01) {
            prev = nearPoint + dir * moments.x + push.camDelta;
            prev.xz += wind * screenPc.elapsed * push.cloudAnchor.w;
        }
        float4 clip = mul(push.prevViewProj, float4(prev, 0.0));
        if (clip.w > 1e-6) {
            float2 previousPixel = (clip.xy / clip.w * 0.5 + 0.5) * float2(size) - screenPc.previousJitter;
            if (all(previousPixel >= 0.5) && all(previousPixel <= float2(size) - 0.5)) {
                float4 history = previousCloud.SampleLevel(previousPixel / float2(size), 0.0);
                // Opaque history has a large negative sentinel. Reject it
                // after filtering to avoid streaks along moving silhouettes.
                if (history.a >= 0.0 && all(isfinite(history))) {
                    // Jitter changes which half of a thin cloud is visible.
                    // Account for local scatter before discarding history.
                    float delta = max(0.0, abs(history.a - value.a) - min(0.19, sigma.a));
                    float motion = length(previousPixel - (float2(p) + 0.5));
                    float trust = (1.0 - smoothstep(0.10, 0.43, delta))
                                * (1.0 - smoothstep(3.0, 44.0, motion));
                    // Preserve history at a static speckled edge. Moving
                    // silhouettes still use the original rejection window.
                    float stable = sparse * (1.0 - smoothstep(0.5, 3.0, motion));
                    trust = lerp(trust, 1.0, 0.63 * stable);
                    float4 pad = (hi - lo) * 0.06;
                    value = lerp(value, clamp(history, lo - pad, hi + pad), (exact ? 0.78 : 0.88) * trust);
                }
            }
        }
    }
    cameraCloud[p] = float4(max(value.rgb, 0.0), saturate(value.a));
}
