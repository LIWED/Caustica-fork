module sunset_halo;

// A dusk-only, sunward horizon tint. Preserve atmospheric luminance; discs and night ambient are separate.
public float3 sunsetHaloTint(float3 color, float3 viewDir, float3 sunDir, float strength) {
    if (strength <= 0.0) return color;
    float dusk = 1.0 - smoothstep(-0.4, -0.05, sunDir.x);
    float time = smoothstep(-0.18, -0.04, sunDir.y) * (1.0 - smoothstep(0.10, 0.35, sunDir.y));
    float horizon = 1.0 - smoothstep(0.02, 0.40, max(viewDir.y, 0.0));
    float sunLength = dot(sunDir.xz, sunDir.xz), viewLength = dot(viewDir.xz, viewDir.xz);
    if (sunLength <= 1.0e-8 || viewLength <= 1.0e-8 || dusk * time * horizon <= 0.0) return color;
    float azimuth = saturate(0.5 + 0.5 * dot(sunDir.xz, viewDir.xz) * rsqrt(sunLength * viewLength));
    float weight = min(strength * 0.42 * dusk * time * horizon * azimuth * azimuth * azimuth, 0.85);
    float luminance = dot(color, float3(0.2126, 0.7152, 0.0722));
    float3 warm = float3(1.0, 0.22, 0.075);
    warm *= luminance / dot(warm, float3(0.2126, 0.7152, 0.0722));
    return lerp(color, warm, weight);
}
