package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.CausticaConfig.Rt.Composite;

/** One consistent choice for the simulation, caustic passes and optical shaders. */
record RtWaterProfile(int system, boolean ripples, int caustics) {
    // Same IDs as waterCaustics in world_common.slang.
    static final int OFF = 0, PHOTONS = 1, ANALYTIC = 2;

    static RtWaterProfile resolve(int system, boolean liteRipples, int liteCaustics) {
        return switch (system) {
            case Composite.WATER_V05 -> new RtWaterProfile(system, liteRipples, liteCaustics);
            case Composite.WATER_HP -> new RtWaterProfile(system, true, PHOTONS);
            default -> new RtWaterProfile(Composite.WATER_CLASSIC, false, ANALYTIC);
        };
    }

    boolean needsHpWater() {
        return ripples || caustics == PHOTONS;
    }
}
