package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float4;

/** Low-frequency world-space phases, calculated in double precision before rebasing to shader floats. */
final class RtFogNoise {
    private static final double TWO_PI = Math.PI * 2.0;
    private RtFogNoise() {}

    static Float4[] waves(double seconds, float scale, float speed, int originX, int originY, int originZ) {
        double k = TWO_PI / scale;
        return new Float4[]{
            wave(k, 1.0, 0.12, 0.61, seconds, speed, originX, originY, originZ, 0.4),
            wave(k * 0.67, -0.73, 0.06, 1.12, seconds, speed, originX, originY, originZ, 2.1),
            wave(k * 1.39, 0.37, -0.09, -0.93, seconds, speed, originX, originY, originZ, 4.7),
        };
    }

    private static Float4 wave(double k, double x, double y, double z, double seconds, float speed,
                               int ox, int oy, int oz, double offset) {
        double phase = k * (x * ox + y * oy + z * oz - seconds * speed * (x * 0.18 - z * 0.12)) + offset;
        return new Float4((float) (k * x), (float) (k * y), (float) (k * z),
                (float) Math.IEEEremainder(phase, TWO_PI));
    }
}
