package dev.comfyfluffy.caustica.rt;

/** Keeps dark outdoor scenes from being lifted back to daytime brightness by automatic exposure. */
final class RtNightLighting {
    private RtNightLighting() {}

    // Crossfade sunset metering and the night ceiling on exactly the same
    // curve. Releasing one before the other would briefly uncap exposure.
    private static final float NIGHT_STOPS = 1.25f;

    private static float nightWeight(float height) {
        return ramp(0f, 0.205f, -height);
    }

    static float sunsetStops(float sunX, float height, float rain) {
        if (!Float.isFinite(sunX + height + rain)) return 0;
        float west = ramp(0.0f, 0.8f, -sunX) * (1 - Math.clamp(rain, 0f, 1f));
        float evening = 1 - ramp(0.02f, 0.54f, height);
        // Keep adapting over the disc crossing itself: metering still sees
        // the bright upper atmosphere while ground radiance is falling.
        float setting = 1 - ramp(-0.032f, 0.082f, height);
        return west * (0.66f * evening + 0.54f * setting) * (1 - nightWeight(height));
    }

    // Meter the disappearing disc more conservatively. Once the scene is
    // dark the night ceiling already limits gain, so leave that limit alone.
    static float meterStops(float sunsetStops, float height) {
        if (!(sunsetStops > 0f) || !Float.isFinite(height)) return 0f;
        float crossing = ramp(-0.075f, -0.020f, height) * (1f - ramp(-0.018f, 0.012f, height));
        return sunsetStops * (1f + 0.48f * crossing);
    }

    private static float ramp(float start, float end, float value) {
        float t = Math.clamp((value - start) / (end - start), 0f, 1f);
        return t * t * (3 - 2 * t);
    }

    static float exposureCeiling(float minEv, float maxEv, float sunHeight) {
        if (!Float.isFinite(sunHeight)) return maxEv;
        return Math.max(minEv, maxEv - NIGHT_STOPS * nightWeight(sunHeight));
    }
}
