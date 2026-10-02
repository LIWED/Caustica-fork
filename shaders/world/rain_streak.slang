module rain_streak;

// Original soft-ended silhouette for a single 3D ribbon. The CPU projects its length into
// the viewing plane, so looking along a falling streak naturally shows a small drop.
public float rainStreakAlpha(float2 uv) {
    float2 p = frac(uv) * 2.0 - 1.0;
    float width = 0.82 * sqrt(max(0.0, 1.0 - p.y * p.y));
    if (width <= 1.0e-6) return 0.0;
    return 1.0 - smoothstep(width * 0.55, width, abs(p.x));
}
