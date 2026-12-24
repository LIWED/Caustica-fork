// Participating media: the tint-to-extinction mappings and the depth-2 medium stack the dielectric
// interface pushes and pops. Depends on core only.

// Per-channel Beer–Lambert extinction from a water body's biome tint (carried in payload.albedo for
// water hits, or worldPush.waterParams.xyz for the camera's own biome when starting submerged). A blue ocean
// tint (low red) absorbs red fastest → bluer with depth; swamp green-brown shifts the hue. The floor
// keeps even a white-tinted body very slightly absorbing so deep water never reads as clear vacuum.

import world_common;
import world_core;

public static const float3 WATER_ABSORPTION_BASE = float3(0.225, 0.042, 0.016);
public static const float WATER_BIOME_ABSORPTION = 0.035;
public float3 waterExtinction(float3 tint) {
    return WATER_ABSORPTION_BASE + WATER_BIOME_ABSORPTION
            * (float3(1.0, 1.0, 1.0) - clamp(tint, 0.0, 1.0));
}

// Normalized Henyey-Greenstein phase for suspended particles in water. A moderate forward bias makes
// rays viewed toward the active sun/moon brighter without the singular beam produced by a near-unity g.
public float waterTyndallPhase(float cosTheta) {
    const float g = 0.72;
    float denominator = pow(max(1.0 + g * g - 2.0 * g * clamp(cosTheta, -1.0, 1.0), 0.04), 1.5);
    return (1.0 - g * g) / (4.0 * PI * denominator);
}

// A non-water dielectric's tint is a filter over one block of travel rather than a biome water colour, so
// it maps to extinction by inverting Beer-Lambert over that reference distance: transmittance t after one
// block means sigma = -ln(t). `transmission` scales that transmittance, so it keeps the sense the
// material's authored factor has everywhere else — 1 passes the tint through unchanged, 0 is opaque.
// Clamped away from zero so a fully saturated texel stays finite instead of producing an infinite sigma.
public static const float VOLUME_TINT_REFERENCE_DISTANCE = 1.0; // blocks
public float3 volumeExtinction(float3 tint, float transmission) {
    float3 blockTransmittance = clamp(clamp(tint, 0.0, 1.0) * clamp(transmission, 0.0, 1.0),
            1.0e-3, 1.0);
    return -log(blockTransmittance) / VOLUME_TINT_REFERENCE_DISTANCE;
}

// ---- Participating medium the path is currently inside.
//
// Refraction needs the RELATIVE index across an interface, so the renderer has to know what it is
// travelling through, not just what it is hitting. `ior` drives Snell/Fresnel; `extinction` drives the
// per-segment Beer-Lambert attenuation.
//
// The stack is depth 2 (current + the one it will return to) held in named fields, NOT an array. A
// dynamically indexed local array lands in scratch memory, and this raygen is already register-bound —
// paying an occupancy hit for nesting that Minecraft does not produce would be a bad trade. Depth 2
// covers air->water->glass and air->glass->water, which is the realistic worst case; anything deeper
// degrades to air on the way out, and because `entering` is re-derived per face from geometry rather
// than toggled, the path re-synchronises at the next crossing instead of staying corrupted.
public struct Medium {
    public float ior;
    public float3 extinction;
    public bool water; // gates water caustics and the bounded per-segment water scattering term
};

public struct MediumStack {
    public Medium current;
    public Medium outer;
};

public Medium airMedium() {
    Medium m;
    m.ior = 1.0;
    m.extinction = float3(0.0, 0.0, 0.0);
    m.water = false;
    return m;
}

// Atmospheric fog belongs only to actual air segments. A non-water dielectric is still a solid
// participating medium, so treating every `!water` segment as air would add atmospheric scattering
// inside glass and double-count its own Beer-Lambert extinction.
public bool mediumIsAir(Medium medium) {
    return !medium.water
            && abs(medium.ior - 1.0) < 1.0e-4
            && max(medium.extinction.x, max(medium.extinction.y, medium.extinction.z)) < 1.0e-6;
}

public MediumStack makeMediumStack(Medium start) {
    MediumStack s;
    s.current = start;
    s.outer = airMedium();
    return s;
}

public void mediumPush(inout MediumStack stack, Medium entered) {
    stack.outer = stack.current;
    stack.current = entered;
}

public void mediumPop(inout MediumStack stack) {
    stack.current = stack.outer;
    stack.outer = airMedium();
}

// Water's tint is a biome colour whose absorption is calibrated per block of depth; any other volume
// dielectric's tint is a filter over a reference block of travel. Both end up as per-channel extinction.
public Medium makeDielectricMedium(bool isWater, float ior, float3 tint, float transmission) {
    Medium m;
    m.ior = ior;
    m.extinction = isWater ? waterExtinction(tint) : volumeExtinction(tint, transmission);
    m.water = isWater;
    return m;
}

// Resolve the medium on the outward side of an exiting dielectric face. When RtFluidMesher culled
// the water face touching a translucent block (glass/ice), world.rchit tags the hit with the true
// neighbor medium (water + biome tint in payloadF0, or air), preventing air->glass->water rays from
// popping back to air and water->glass->air rays from leaking water into dry air.
public Medium dielectricOutsideMedium(Medium fallbackOuter, uint payloadFlags, float3 payloadF0, bool isWater) {
    if (!isWater) {
        if ((payloadFlags & PAYLOAD_DIELECTRIC_OUTSIDE_WATER) != 0u) {
            return makeDielectricMedium(true, WATER_IOR, payloadF0, 1.0);
        }
        if ((payloadFlags & PAYLOAD_DIELECTRIC_OUTSIDE_AIR) != 0u) {
            return airMedium();
        }
    }
    return fallbackOuter;
}

public void mediumExit(inout MediumStack stack, uint payloadFlags, float3 payloadF0, bool isWater) {
    if (!isWater) {
        if ((payloadFlags & PAYLOAD_DIELECTRIC_OUTSIDE_WATER) != 0u) {
            stack.current = makeDielectricMedium(true, WATER_IOR, payloadF0, 1.0);
            stack.outer = airMedium();
            return;
        }
        if ((payloadFlags & PAYLOAD_DIELECTRIC_OUTSIDE_AIR) != 0u) {
            stack.current = airMedium();
            stack.outer = airMedium();
            return;
        }
    }
    mediumPop(stack);
}
