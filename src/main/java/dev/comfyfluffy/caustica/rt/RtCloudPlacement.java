package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float4;

/** Place once per activation. Integrating wind keeps the center continuous
 * across the 3600-second shader clock wrap and speed changes. */
final class RtCloudPlacement {
    private Object world;
    private double x, z;
    private float previous;

    void clear() { world = null; }

    Float4 update(Object level, boolean enabled, boolean groups, double cameraX, double cameraZ,
                  int originX, int originZ, float time, float speed) {
        if (!enabled || level == null) {
            clear();
            return new Float4(0, 0, 0, groups ? 1 : 0);
        }
        if (level != world) {
            world = level;
            x = cameraX - 960;
            z = cameraZ;
        } else {
            float elapsed = time - previous;
            if (elapsed < -1800) elapsed += 3600;
            // Same advection as cloudWind(1) in cloud_nubis_math.slang.
            x -= Math.max(0, elapsed) * speed * 0.72;
            z += Math.max(0, elapsed) * speed * 0.42;
        }
        previous = time;
        return new Float4((float)(x-originX), (float)(z-originZ), 1, groups ? 1 : 0);
    }
}
