package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float4;

/** World-anchored noise coordinates, rebased in double precision before conversion to shader floats. */
final class RtFogNoise {
    // The shader hash repeats every 256 cells; coarse 1/2 and detail 2x share this period.
    private static final double DOMAIN_PERIOD = 512.0;
    private RtFogNoise() {}

    static Float4[] waves(double seconds, float scale, float speed, int originX, int originY, int originZ) {
        double k = 1.0 / scale;
        return new Float4[]{
            wave(k, 0.8, 0.0, 0.6, seconds, speed, originX, originY, originZ, 0.4),
            wave(k, -0.12, 0.979795897, 0.16, seconds, speed, originX, originY, originZ, 2.1),
            wave(k, -0.587877538, -0.2, 0.783836718, seconds, speed, originX, originY, originZ, 4.7),
        };
    }

    /** Peak extinction for a nominal column optical depth of 3 at unit climate/patch strength.
     * The flowing layer is one quarter of the low-layer thickness. Far visibility only controls haze.
     */
    static float patchPeak(float effectiveScale, float lowLayerThickness) {
        if (!(effectiveScale > 0.0f) || !Float.isFinite(effectiveScale)
                || !(lowLayerThickness > 0.0f) || !Float.isFinite(lowLayerThickness)) return 0.0f;
        return 6.0f * effectiveScale / lowLayerThickness;
    }

    private static Float4 wave(double k, double x, double y, double z, double seconds, float speed,
                               int ox, int oy, int oz, double offset) {
        double phase = k * (x * ox + y * oy + z * oz - seconds * speed * (x * 0.18 - z * 0.12)) + offset;
        return new Float4((float) (k * x), (float) (k * y), (float) (k * z),
                (float) Math.IEEEremainder(phase, DOMAIN_PERIOD));
    }
}
