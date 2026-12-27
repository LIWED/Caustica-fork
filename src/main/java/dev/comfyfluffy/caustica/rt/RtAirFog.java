package dev.comfyfluffy.caustica.rt;

/** Shared air extinction coefficients; weather memory advances in game ticks, never render frames. */
final class RtAirFog {
    private static final float VISIBILITY_OPTICAL_DEPTH = (float) -Math.log(0.05);
    private static final double BUILDUP_TICKS = 4.0 * 20.0;
    private static final double CLEARING_TICKS = 45.0 * 20.0;

    record Settings(float strength, float base, int visibility, float morning, float noon,
                    float evening, float night, float rain, float thunder,
                    boolean layerEnabled, float layerStrength) {}

    record Profile(float baseDensity, float layerDensity, float effectiveScale) {}

    private Object level;
    private long lastTick;
    private float rainHaze;
    private float thunderHaze;

    Profile update(Object currentLevel, long tick, float sunX, float sunY,
                   float rain, float thunder, Settings settings) {
        rain = unit(rain);
        thunder = unit(thunder);
        if (currentLevel == null || currentLevel != level) {
            level = currentLevel;
            lastTick = tick;
            // Joining a rainy world starts at its current weather rather than a false clear frame.
            rainHaze = currentLevel != null ? rain : 0.0f;
            thunderHaze = currentLevel != null ? thunder : 0.0f;
        } else if (tick > lastTick) {
            double elapsed = (double) tick - lastTick;
            lastTick = tick;
            rainHaze = approach(rainHaze, rain, elapsed);
            thunderHaze = approach(thunderHaze, thunder, elapsed);
        }
        // Keep the high-water clock on a backwards correction, so catching up cannot double-count it.
        return evaluate(settings, sunX, sunY, rainHaze, thunderHaze);
    }

    static Profile evaluate(Settings settings, float sunX, float sunY, float rain, float thunder) {
        float day = smoothstep(-0.12f, 0.08f, sunY);
        float noon = day * smoothstep(0.08f, 0.55f, sunY);
        float horizon = day - noon;
        // Minecraft's rising sun has +X, its setting sun -X; at noon/midnight horizon has zero weight.
        float morning = horizon * smoothstep(-0.25f, 0.25f, sunX);
        float evening = horizon - morning;
        float night = 1.0f - day;
        float time = morning * settings.morning + noon * settings.noon
                + evening * settings.evening + night * settings.night;
        float wet = unit(rain) * settings.rain;
        float storm = unit(thunder) * settings.thunder;
        float common = settings.strength * settings.base;
        float scale = common * time * (1.0f + wet + storm);
        float referenceDensity = VISIBILITY_OPTICAL_DEPTH / settings.visibility;
        // The low layer dissipates under a high clear sun, but rain can form a layer even at noon.
        // Add precipitation once here instead of multiplying the entire dawn layer a second time.
        float layerTime = morning * settings.morning + noon * settings.noon * 0.1f
                + evening * settings.evening + night * settings.night;
        float layerScale = settings.layerEnabled
                ? common * settings.layerStrength * (layerTime + 0.20f * wet + 0.15f * storm)
                : 0.0f;
        return new Profile(referenceDensity * scale, referenceDensity * layerScale, scale);
    }

    private static float approach(float value, float target, double ticks) {
        double timeConstant = target > value ? BUILDUP_TICKS : CLEARING_TICKS;
        return (float) (target + (value - target) * Math.exp(-ticks / timeConstant));
    }

    private static float unit(float value) {
        return Float.isFinite(value) ? Math.clamp(value, 0.0f, 1.0f) : 0.0f;
    }

    private static float smoothstep(float low, float high, float value) {
        float t = unit((value - low) / (high - low));
        return t * t * (3.0f - 2.0f * t);
    }
}
