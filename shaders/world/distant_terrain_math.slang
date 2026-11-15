// Camera-LOD composition mathematics. Independent of DH classes and GPU bindings.
module distant_terrain_math;

public bool distantUnproject(float4x4 inverseViewProjection, float2 uv, float depth, out float3 point) {
    float4 h = mul(inverseViewProjection, float4(uv * 2.0 - 1.0, depth, 1.0));
    bool valid = all(isfinite(h)) && abs(h.w) > 1.0e-8;
    point = valid ? h.xyz / h.w : float3(0.0);
    return valid && all(isfinite(point));
}

public bool distantProject(float4x4 viewProjection, float3 point, out float2 uv, out float depth) {
    float4 clip = mul(viewProjection, float4(point, 1.0));
    bool valid = all(isfinite(clip)) && clip.w > 1.0e-6;
    uv = valid ? clip.xy / clip.w * 0.5 + 0.5 : float2(-1.0);
    depth = valid ? clip.z / clip.w : 0.0;
    return valid && all(isfinite(uv)) && isfinite(depth);
}

public float3 distantSrgbToLinear(float3 color) {
    color = clamp(color, 0.0, 1.0);
    return select(color <= 0.04045, color / 12.92, pow((color + 0.055) / 1.055, float3(2.4)));
}

// The protection guide belongs to the FIRST interface even when RR's ordinary
// depth describes a transmitted destination. Keep that whole RT pixel: a camera-only
// LOD pass cannot correctly shade a ray refracted through water, glass or the hand.
public bool distantVisible(float rtDepth, float rtDistance, float farDepth, float farDistance,
                           float sourceAlpha, float protectedSurface) {
    if (!(farDepth > 0.0) || farDepth > 1.0 || !isfinite(farDepth)
            || !(farDistance > 0.0) || !isfinite(farDistance)
            || !(sourceAlpha > 0.001) || !isfinite(protectedSurface) || protectedSurface > 0.5) return false;
    if (!(rtDepth > 0.0)) return isfinite(rtDepth);
    if (!isfinite(rtDepth) || !(rtDistance > 0.0) || !isfinite(rtDistance)) return false;
    // A small world-distance guard makes the near renderer own coincident surfaces.
    return farDistance + max(0.05, rtDistance * 1.0e-5) < rtDistance;
}

// LOD water may be behind native-only terrain in the partial RT scene. The
// camera-relative first plane keeps water in front protected, including when the
// ordinary Guide is a refracted destination. Evaluating the native point against
// the plane also avoids comparing distances from different sampled camera rays.
// Near terrain, glass and the hand retain their unconditional scalar protection.
public bool distantVisibleWithInterface(float rtDepth, float rtDistance, float farDepth,
                                        float3 farPoint, float sourceAlpha, float4 interfaceGuide) {
    if (!all(isfinite(interfaceGuide)) || !all(isfinite(farPoint))
            || !(farDepth > 0.0) || farDepth > 1.0 || !isfinite(farDepth)
            || !(sourceAlpha > 0.001) || !isfinite(sourceAlpha)) return false;
    float farDistance = length(farPoint);
    if (!(farDistance > 0.0) || !isfinite(farDistance)) return false;
    float normalLengthSq = dot(interfaceGuide.xyz, interfaceGuide.xyz);
    if (!isfinite(normalLengthSq)) return false;
    if (normalLengthSq > 0.25) {
        float planeOffset = interfaceGuide.w;
        if (!(abs(planeOffset) > 1.0e-6)) return false;
        float cameraSide = planeOffset < 0.0 ? 1.0 : -1.0;
        float nativeSide = (dot(interfaceGuide.xyz, farPoint) - planeOffset) * cameraSide;
        float guard = max(0.05 * sqrt(normalLengthSq), abs(planeOffset) * 1.0e-5);
        return nativeSide > guard;
    }
    if (normalLengthSq != 0.0) return false;
    return distantVisible(rtDepth, rtDistance, farDepth, farDistance, sourceAlpha, interfaceGuide.w);
}

public float2 distantMotion(float4x4 currentViewProjection, float4x4 previousViewProjection,
                            float3 point, float3 cameraDelta, float2 renderSize) {
    float2 currentUv, previousUv;
    float unused;
    if (!distantProject(currentViewProjection, point, currentUv, unused)
            || !distantProject(previousViewProjection, point + cameraDelta, previousUv, unused)) return float2(0.0);
    // Subtract the point's actual projected position, not the selected DH texel's
    // requested UV. This keeps a static scene exactly still across resampling.
    return (previousUv - currentUv) * renderSize;
}
