package dev.comfyfluffy.caustica.rt;

/** Keeps dark outdoor scenes from being lifted back to daytime brightness by automatic exposure. */
final class RtNightLighting {
    private RtNightLighting() {}

    static float exposureCeiling(float minEv, float maxEv, float sunHeight) {
        if (!Float.isFinite(sunHeight)) return maxEv;
        float night = Math.clamp((-sunHeight - 0.04f) / 0.18f, 0.0f, 1.0f);
        night *= night * (3.0f - 2.0f * night);
        return Math.max(minEv, maxEv - 0.5f * night);
    }
}
