import world_common;
import world_core;

// Keys identify a static, nearly axis-aligned mirror plane in the current terrain basis.
// Zero means this camera pixel did not hit an eligible mirror.
public uint fgMirrorPlaneKey(float3 position, float3 normal, float3 displacement) {
    if (!all(isfinite(position)) || !all(isfinite(normal)) || any(displacement != 0.0)) return 0u;
    float3 magnitude = abs(normal);
    uint axis = magnitude.x > 0.9998 ? 0u : magnitude.y > 0.9998 ? 1u : 2u;
    if (magnitude[axis] <= 0.9998 || abs(position[axis]) > 32768.0) return 0u;
    int plane = int(round(position[axis] * 1024.0));
    uint face = 1u + 2u * axis + (normal[axis] < 0.0 ? 1u : 0u);
    return (asuint(plane) << 3u) | face;
}

public bool fgMirrorPlaneAt(ConstPtr<PackedPrimaryHit> hits, int2 pixel, int2 size, uint plane) {
    // The viewport can cut through an otherwise continuous mirror. Check the
    // last visible texel instead of introducing a physical-motion strip there.
    pixel = clamp(pixel, int2(0), size - 1);
    return hits[pixel.y * size.x + pixel.x].surf1.z == plane;
}

public void writeFgMirrorMotion(int2 pixel, int2 size, float2 reflectedMotion) {
    if (worldPush.primaryHitAddr == 0) return;
    ConstPtr<PackedPrimaryHit> hits = ConstPtr<PackedPrimaryHit>(worldPush.primaryHitAddr);
    uint plane = hits[pixel.y * size.x + pixel.x].surf1.z;
    if (plane == 0u) return;
    float2 difference = reflectedMotion - gFirstInterfaceMotion[pixel];
    float magnitude = max(abs(difference.x), abs(difference.y));
    // Keep virtual depth even when both motions are zero. Switching to plane
    // depth at rest makes the first moving frame look like a disocclusion.
    // Allow the measured fast strafe and scale the guard for taller render targets.
    float maxParallax = max(64.0, 0.08 * float(size.y));
    if (!all(isfinite(difference)) || magnitude > maxParallax) return;
    int2 offset = int2(round(difference));
    // Keep a physical-motion border and reject footprints that approach discontinuities
    // along the current-frame parallax direction. This is a current-frame aperture guard.
    if (!fgMirrorPlaneAt(hits, pixel + int2(1, 0), size, plane)
            || !fgMirrorPlaneAt(hits, pixel - int2(1, 0), size, plane)
            || !fgMirrorPlaneAt(hits, pixel + int2(0, 1), size, plane)
            || !fgMirrorPlaneAt(hits, pixel - int2(0, 1), size, plane)
            || !fgMirrorPlaneAt(hits, pixel + offset, size, plane)
            || !fgMirrorPlaneAt(hits, pixel - offset, size, plane)
            || !fgMirrorPlaneAt(hits, pixel + offset / 2, size, plane)
            || !fgMirrorPlaneAt(hits, pixel - offset / 2, size, plane)) return;
    // Sample the longer spans at quarter intervals as well as the midpoint.
    if (magnitude > 24.0) {
        int2 quarter = offset / 4;
        if (!fgMirrorPlaneAt(hits, pixel + quarter, size, plane)
                || !fgMirrorPlaneAt(hits, pixel - quarter, size, plane)
                || !fgMirrorPlaneAt(hits, pixel + offset - quarter, size, plane)
                || !fgMirrorPlaneAt(hits, pixel - offset + quarter, size, plane)) return;
    }
    // Reject narrow reflective strips (e.g. metal slats) before replacing FG depth.
    // A single adjacent tap can still land on the same strip on both sides.
    for (int radius = 2; radius <= 3; ++radius) {
        int2 dx = int2(radius, 0);
        int2 dy = int2(0, radius);
        if (!fgMirrorPlaneAt(hits, pixel + dx, size, plane)
                || !fgMirrorPlaneAt(hits, pixel - dx, size, plane)
                || !fgMirrorPlaneAt(hits, pixel + dy, size, plane)
                || !fgMirrorPlaneAt(hits, pixel - dy, size, plane)) return;
    }
    // The primary pass seeded this FG-only image with physical depth. Use the
    // validated PSR depth for exactly the pixels that switch to virtual motion.
    float depth = gDepth[pixel];
    if (!isfinite(depth) || depth < 0.0 || depth > 1.0) return;
    gFirstInterfaceDepth[pixel] = depth;
    gFgMotion[pixel] = reflectedMotion;
}
