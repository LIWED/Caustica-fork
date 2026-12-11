public struct FirstInterfaceGuide {
    public float depth;
    public float2 motion;
};

// Positions are relative to the current camera. Displacement is current
// minus previous in world space. Both matrices are jitter-free.
public FirstInterfaceGuide firstInterfaceGuide(float4x4 currentViewProj, float4x4 previousViewProj,
        float3 hitOrSkyDirection, bool hit, float3 cameraDelta, float3 displacement, float2 size) {
    FirstInterfaceGuide guide = {};
    float w = hit ? 1.0 : 0.0;
    float4 current = mul(currentViewProj, float4(hitOrSkyDirection, w));
    if (!all(isfinite(current)) || current.w <= 0.0) return guide;
    guide.depth = hit ? saturate(current.z / current.w) : 0.0;

    // Sky is at infinity. Its motion has no camera or object translation.
    float3 previousPosition = hit ? hitOrSkyDirection + (cameraDelta - displacement) : hitOrSkyDirection;
    float4 previous = mul(previousViewProj, float4(previousPosition, w));
    if (!all(isfinite(previous)) || previous.w <= 0.0) return guide;
    float2 pixels = (previous.xy / previous.w - current.xy / current.w) * 0.5 * size;
    if (all(isfinite(pixels)) && all(abs(pixels) <= 65504.0)) guide.motion = pixels;
    return guide;
}
