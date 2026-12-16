package dev.comfyfluffy.caustica.rt;

/** Keeps dark outdoor scenes from being lifted back to daytime brightness by automatic exposure. */
final class RtNightLighting {
    private RtNightLighting() {}

    // Metering the bright half of a darkening sky otherwise restores nearly
    // the entire loss of daylight. Release the correction as night takes over.
    static float sunsetStops(float sunX, float height, float rain) {
        if (!Float.isFinite(sunX + height + rain)) return 0;
        float west = ramp(0.0f, 0.8f, -sunX) * (1 - Math.clamp(rain, 0f, 1f));
        float evening = 1 - ramp(0.02f, 0.54f, height);
        float setting = 1 - ramp(0.008f, 0.155f, height);
        return west * (0.85f * evening + 0.99f * setting) * ramp(-0.046f, 0.023f, height);
    }

    private static float ramp(float start, float end, float value) {
        float t = Math.clamp((value - start) / (end - start), 0f, 1f);
        return t * t * (3 - 2 * t);
    }

    static float exposureCeiling(float minEv, float maxEv, float sunHeight) {
        if (!Float.isFinite(sunHeight)) return maxEv;
        float night = Math.clamp((-sunHeight - 0.04f) / 0.18f, 0.0f, 1.0f);
        night *= night * (3.0f - 2.0f * night);
        return Math.max(minEv, maxEv - 0.5f * night);
    }
}
