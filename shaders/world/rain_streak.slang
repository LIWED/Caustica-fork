module rain_streak;

// Original soft-ended silhouette for a single 3D ribbon. The CPU projects its length into
// the viewing plane, so looking along a falling streak naturally shows a small drop.
public float rainStreakAlpha(float2 uv) {
    float2 p = frac(uv) * 2.0 - 1.0;
    float width = 0.82 * sqrt(max(0.0, 1.0 - p.y * p.y));
    if (width <= 1.0e-6) return 0.0;
    return 1.0 - smoothstep(width * 0.55, width, abs(p.x));
}

// Original thin-rain compositing: traversal order must not turn ribbons into opaque surfaces.
// xyz stores optical-depth-weighted colour; w stores the total optical depth.
public float4 rainLayerAccumulate(float4 layer, float3 color, float coverage) {
    float depth = -log(max(1.0 - saturate(coverage), 1.0e-4));
    return layer + float4(max(color, float3(0.0)) * depth, depth);
}

// Return premultiplied light and background transmittance. Even many overlapping ribbons
// retain at least85% of the scene; density changes coverage, not the maximum opacity.
public float4 rainLayerResolve(float4 layer) {
    if (layer.w <= 0.0) return float4(0.0, 0.0, 0.0, 1.0);
    float alpha = 0.15 * (1.0 - exp(-layer.w));
    return float4((layer.xyz / layer.w) * alpha, 1.0 - alpha);
}

public float3 rainLayerColor(float3 skyColor, float3 celestialLight, float3 localTint) {
    float3 ambient = max(skyColor, float3(0.0)) * 0.25;
    float3 direct = max(celestialLight, float3(0.0)) * 0.02;
    return max(ambient + direct, float3(0.0005)) * saturate(localTint);
}
