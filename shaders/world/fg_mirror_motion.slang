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

public bool fgGlassPlaneAt(ConstPtr<PackedPrimaryHit> hits, int2 pixel, int2 size, uint plane) {
    pixel = clamp(pixel, int2(0), size - 1);
    return hits[pixel.y * size.x + pixel.x].surf1.w == plane;
}

public bool fgGlassBehindMirrorAt(ConstPtr<PackedPrimaryHit> hits, int2 pixel, int2 size,
        uint glassPlane, uint behindMirrorPlane) {
    pixel = clamp(pixel, int2(0), size - 1);
    PackedPrimaryHit h = hits[pixel.y * size.x + pixel.x];
    return h.surf1.w == glassPlane && h.surf1.y == behindMirrorPlane;
}

// Require a 2-pixel flat-mirror interior behind foreground glass before promoting reflected
// virtual depth/motion into DLSS-FG. Narrow reflective iron slats, beveled metallic ribs, and
// thin grazing secondary glass side strips stay pinned to their refracted solid surface.
public bool fgGlassBehindMirrorInterior(int2 pixel, int2 size, uint glassPlane, uint behindMirrorPlane) {
    if (worldPush.primaryHitAddr == 0 || glassPlane == 0u || behindMirrorPlane == 0u) return false;
    ConstPtr<PackedPrimaryHit> hits = ConstPtr<PackedPrimaryHit>(worldPush.primaryHitAddr);
    for (int radius = 1; radius <= 2; ++radius) {
        int2 dx = int2(radius, 0);
        int2 dy = int2(0, radius);
        if (!fgGlassBehindMirrorAt(hits, pixel + dx, size, glassPlane, behindMirrorPlane)
                || !fgGlassBehindMirrorAt(hits, pixel - dx, size, glassPlane, behindMirrorPlane)
                || !fgGlassBehindMirrorAt(hits, pixel + dy, size, glassPlane, behindMirrorPlane)
                || !fgGlassBehindMirrorAt(hits, pixel - dy, size, glassPlane, behindMirrorPlane)) return false;
    }
    return true;
}

public void writeFgGlassMotionWithDepth(int2 pixel, int2 size, float depth, float2 motion) {
    if (worldPush.primaryHitAddr == 0) return;
    if (!isfinite(depth) || depth < 0.0 || depth > 1.0) return;
    float maxMotion = max(64.0, 0.5 * float(max(size.x, size.y)));
    if (!all(isfinite(motion)) || max(abs(motion.x), abs(motion.y)) > maxMotion) return;
    ConstPtr<PackedPrimaryHit> hits = ConstPtr<PackedPrimaryHit>(worldPush.primaryHitAddr);
    uint plane = hits[pixel.y * size.x + pixel.x].surf1.w;
    if (plane != 0u) {
        // Keep a 1-pixel physical border along glass silhouettes and 90-degree front/side creases
        // so DLSS-FG treats the glass face interior like an open optical window without edge smearing.
        int2 dx = int2(1, 0);
        int2 dy = int2(0, 1);
        if (!fgGlassPlaneAt(hits, pixel + dx, size, plane)
                || !fgGlassPlaneAt(hits, pixel - dx, size, plane)
                || !fgGlassPlaneAt(hits, pixel + dy, size, plane)
                || !fgGlassPlaneAt(hits, pixel - dy, size, plane)) return;
    }
    gFirstInterfaceDepth[pixel] = depth;
    gFgMotion[pixel] = motion;
}

public void writeFgMirrorMotionWithDepth(int2 pixel, int2 size, float depth, float2 reflectedMotion) {
    if (worldPush.primaryHitAddr == 0) return;
    ConstPtr<PackedPrimaryHit> hits = ConstPtr<PackedPrimaryHit>(worldPush.primaryHitAddr);
    uint plane = hits[pixel.y * size.x + pixel.x].surf1.z;
    if (plane == 0u) return;
    if (!isfinite(depth) || depth < 0.0 || depth > 1.0) return;
    // Bound reflectedMotion itself rather than |reflectedMotion - physicalMotion|:
    // standing close to a mirror makes physical surface motion explode as 1/d while
    // the reflected virtual image still moves gently. Pairing virtual depth with
    // virtual motion lets DLSS-FG handle frame disocclusion like an open window.
    float maxMotion = max(64.0, 0.5 * float(max(size.x, size.y)));
    if (!all(isfinite(reflectedMotion))
            || max(abs(reflectedMotion.x), abs(reflectedMotion.y)) > maxMotion) return;
    // Keep a compact 2-pixel physical border so narrow reflective slats/trim stay
    // pinned to their physical geometry without collapsing close-range mirror interiors.
    for (int radius = 1; radius <= 2; ++radius) {
        int2 dx = int2(radius, 0);
        int2 dy = int2(0, radius);
        if (!fgMirrorPlaneAt(hits, pixel + dx, size, plane)
                || !fgMirrorPlaneAt(hits, pixel - dx, size, plane)
                || !fgMirrorPlaneAt(hits, pixel + dy, size, plane)
                || !fgMirrorPlaneAt(hits, pixel - dy, size, plane)) return;
    }
    gFirstInterfaceDepth[pixel] = depth;
    gFgMotion[pixel] = reflectedMotion;
}

public void writeFgMirrorMotion(int2 pixel, int2 size, float2 reflectedMotion) {
    writeFgMirrorMotionWithDepth(pixel, size, gDepth[pixel], reflectedMotion);
}
