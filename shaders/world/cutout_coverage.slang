// Experimental footprint coverage estimated from the *binary* mip-zero mask.
// No assumptions about Minecraft's alpha mip generation or neighbouring sprites.
public float cutoutEdgeDensity(float3 a, float3 b, float2 ua, float2 ub, float2 atlasSize) {
    float edge = length(b - a);
    return edge > 1e-7 ? length((ub - ua) * atlasSize) / edge : 0.0;
}

public float cutoutFootprint(float2 cone, float hitT, float2 atlasSize,
        float3 p0, float3 p1, float3 p2, float2 uv0, float2 uv1, float2 uv2) {
    float density = max(cutoutEdgeDensity(p0,p1,uv0,uv1,atlasSize),
            max(cutoutEdgeDensity(p1,p2,uv1,uv2,atlasSize),
                cutoutEdgeDensity(p2,p0,uv2,uv0,atlasSize)));
    return max(cone.x + cone.y * max(hitT, 0.0), 1e-5) * density;
}

public bool cutoutSpriteBounds(float4 rect, float2 atlasSize, float2 uv,
        out float2 lower, out float2 upper) {
    lower = float2(0.0); upper = float2(0.0);
    if (!all(isfinite(rect)) || !all(isfinite(atlasSize))
            // The registry's missing-sprite fallback is (0,0,1,1), i.e. the
            // entire atlas. Never filter across that untrusted rectangle.
            || any(rect.zw <= float2(1.0)) || any(atlasSize <= float2(0.0))) return false;
    float2 extent = 1.0 / rect.zw;
    float2 inset = 0.5 / atlasSize;
    lower = rect.xy + inset;
    upper = rect.xy + extent - inset;
    return all(rect.xy >= 0.0) && all(rect.xy + extent <= 1.000001)
            && all(lower <= upper)
            && all(uv >= rect.xy - 1e-6) && all(uv <= rect.xy + extent + 1e-6);
}

// Four stratified taps sample the binary mask, never outside the sprite.
// Limit the experiment to a small footprint; huge distant footprints need a
// proper coverage pyramid rather than ever more expensive any-hit sampling.
public float2 cutoutTapUv(float2 uv, float footprint, float2 atlasSize,
        float2 lower, float2 upper, uint tap, float2 jitter) {
    float2 quadrant = float2(float(tap & 1u), float((tap >> 1u) & 1u));
    float2 offset = ((quadrant + clamp(jitter, 0.0, 0.999999)) * 0.5 - 0.5)
            * clamp(footprint, 1.0, 8.0) / atlasSize;
    return clamp(uv + offset, lower, upper);
}

public float cutoutBinaryAlpha(float alpha) { return alpha >= 0.5 ? 1.0 : 0.0; }

public float cutoutCoverage(float centerAlpha, float4 taps, float footprint) {
    float coverage = (cutoutBinaryAlpha(taps.x) + cutoutBinaryAlpha(taps.y)
            + cutoutBinaryAlpha(taps.z) + cutoutBinaryAlpha(taps.w)) * 0.25;
    return lerp(cutoutBinaryAlpha(centerAlpha), coverage, smoothstep(1.0, 2.0, footprint));
}

public bool cutoutCoverageAccept(float coverage, float threshold) {
    return coverage >= 1.0 || (coverage > 0.0 && threshold < coverage);
}
