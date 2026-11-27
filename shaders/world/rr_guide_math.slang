// Pure reflection-guide math, shared with the CPU regression.
public float3 mirrorGuidePoint(float3 point, float3 planePoint, float3 normal) {
    return point - 2.0 * normal * dot(point - planePoint, normal);
}

// P0 only unfolds a single pure delta metal into its diffuse opaque endpoint.
// A mixed BRDF, emissive primary, or particle has no unique replacement surface.
public bool psrMirrorEligible(bool opaque, bool delta, float metalness, float emission,
                              float sss, bool cameraInAir, bool firstPerson) {
    return opaque && delta && metalness >= 1.0 && emission <= 0.0 && sss <= 0.0
            && cameraInAir && !firstPerson;
}

// Keep the actual delta threshold shared by the caller with the radiance BSDF.
// A non-delta opaque surface is a valid terminal even if glossy or metallic.
public static const uint PSR_OFF = 0u;
public static const uint PSR_APPLIED = 1u;
public static const uint PSR_PRIMARY_NOT_DELTA = 2u;
public static const uint PSR_PRIMARY_UNSUPPORTED = 3u;
public static const uint PSR_ENDPOINT_SKY = 4u;
public static const uint PSR_ENDPOINT_NONOPAQUE = 5u;
public static const uint PSR_ENDPOINT_DELTA = 6u;
public static const uint PSR_ENDPOINT_EMISSION_SSS = 7u;
public static const uint PSR_INVALID_GEOMETRY = 8u;
public static const uint PSR_PRIMARY_NONMETAL = 9u;

public uint psrEndpointReason(bool opaque, bool delta, float emission, float sss, float3 normal) {
    if (!opaque) return PSR_ENDPOINT_NONOPAQUE;
    if (delta) return PSR_ENDPOINT_DELTA;
    if (emission > 0.0 || sss > 0.0) return PSR_ENDPOINT_EMISSION_SSS;
    if (!all(isfinite(normal)) || dot(normal, normal) <= 0.25) return PSR_INVALID_GEOMETRY;
    return PSR_APPLIED;
}

public float3 psrReasonColor(uint reason) {
    switch (reason) {
        case PSR_APPLIED: return float3(0.0, 1.0, 0.0); // green
        case PSR_PRIMARY_NOT_DELTA: return float3(1.0, 1.0, 0.0); // yellow
        case PSR_PRIMARY_UNSUPPORTED: return float3(0.5, 0.5, 0.5);
        case PSR_ENDPOINT_SKY: return float3(0.0, 0.0, 1.0);
        case PSR_ENDPOINT_NONOPAQUE: return float3(1.0, 0.0, 1.0);
        case PSR_ENDPOINT_DELTA: return float3(0.0, 1.0, 1.0);
        case PSR_ENDPOINT_EMISSION_SSS: return float3(1.0, 0.25, 0.0);
        case PSR_INVALID_GEOMETRY: return float3(1.0, 0.0, 0.0);
        case PSR_PRIMARY_NONMETAL: return float3(0.08, 0.08, 0.08);
        default: return float3(0.0);
    }
}

public struct PsrVirtualGeometry {
    public float3 position;
    public float3 previousPosition; // current camera-relative coordinates, before camera delta
    public float3 normal;
};

public PsrVirtualGeometry unfoldMirrorGuide(float3 planePosition, float3 planeNormal,
        float3 previousPlaneNormal, float3 planeMotion, float3 hitPosition,
        float3 hitMotion, float3 hitNormal) {
    PsrVirtualGeometry result;
    result.position = mirrorGuidePoint(hitPosition, planePosition, planeNormal);
    result.previousPosition = mirrorGuidePoint(hitPosition - hitMotion,
            planePosition - planeMotion, previousPlaneNormal);
    result.normal = normalize(reflect(normalize(hitNormal), planeNormal));
    return result;
}

public bool psrProjectionValid(float4x4 currentVP, float4x4 previousVP,
        PsrVirtualGeometry geometry, float3 cameraDelta, float2 size) {
    float4 cur = mul(currentVP, float4(geometry.position, 1.0));
    float4 prev = mul(previousVP, float4(geometry.previousPosition + cameraDelta, 1.0));
    if (!all(isfinite(cur)) || !all(isfinite(prev)) || cur.w <= 0.0 || prev.w <= 0.0)
        return false;
    float depth = cur.z / cur.w;
    float2 mv = (prev.xy / prev.w - cur.xy / cur.w) * 0.5 * size;
    return isfinite(depth) && depth >= 0.0 && depth <= 1.0
            && all(isfinite(mv)) && all(abs(mv) <= 65504.0);
}

public float2 reflectionGuideMotion(float4x4 currentViewProj, float4x4 previousViewProj,
                                    float4 currentVirtual, float4 previousVirtual, float2 size) {
    float4 cur = mul(currentViewProj, currentVirtual);
    float4 prev = mul(previousViewProj, previousVirtual);
    if (cur.w <= 0.0 || prev.w <= 0.0 || !all(isfinite(cur)) || !all(isfinite(prev)))
        return float2(0.0);
    float2 mv = (prev.xy / prev.w - cur.xy / cur.w) * 0.5 * size;
    // The destination image is RG16F; reject values that cannot be represented.
    return all(isfinite(mv)) && all(abs(mv) <= 65504.0) ? mv : float2(0.0);
}

public float2 reflectionHitMotion(float4x4 currentViewProj, float4x4 previousViewProj,
        float3 surfaceCamRel, float3 currentN, float3 previousN, float3 surfaceMotion,
        float3 hitCamRel, float3 hitMotion, float3 cameraDelta, float2 size) {
    float3 currentVirtual = mirrorGuidePoint(hitCamRel, surfaceCamRel, currentN);
    float3 previousVirtual = mirrorGuidePoint(hitCamRel - hitMotion,
            surfaceCamRel - surfaceMotion, previousN) + cameraDelta;
    return reflectionGuideMotion(currentViewProj, previousViewProj,
            float4(currentVirtual, 1.0), float4(previousVirtual, 1.0), size);
}

public float2 reflectionSkyMotion(float4x4 currentViewProj, float4x4 previousViewProj,
        float3 specDir, float3 currentN, float3 previousN, float2 size) {
    return reflectionGuideMotion(currentViewProj, previousViewProj,
            float4(reflect(specDir, currentN), 0.0),
            float4(reflect(specDir, previousN), 0.0), size);
}
