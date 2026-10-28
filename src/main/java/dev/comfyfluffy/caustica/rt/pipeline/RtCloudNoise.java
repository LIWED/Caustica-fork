package dev.comfyfluffy.caustica.rt.pipeline;

/** Original, periodic RGBA cloud field. No external noise textures or generator code are used. */
final class RtCloudNoise {
    static final int SIZE = 64;

    private RtCloudNoise() { }

    static byte[] generate() {
        byte[] result = new byte[SIZE * SIZE * SIZE * 4];
        int i = 0;
        for (int z = 0; z < SIZE; z++) {
            for (int y = 0; y < SIZE; y++) {
                for (int x = 0; x < SIZE; x++) {
                    float u = (x + 0.5f) / SIZE;
                    float v = (y + 0.5f) / SIZE;
                    float w = (z + 0.5f) / SIZE;
                    for (int c = 0; c < 4; c++) result[i++] = (byte) Math.round(sample(u, v, w, c) * 255);
                }
            }
        }
        return result;
    }

    static float sample(float u, float v, float w, int channel) {
        float n = switch (channel) {
            case 0 -> 0.60f * value(u, v, w, 4, 113) + 0.28f * value(u, v, w, 8, 719)
                    + 0.12f * value(u, v, w, 16, 1619);
            case 1 -> cellular(u, v, w, 8);
            case 2 -> 0.7f * value(u, v, w, 16, 2857) + 0.3f * value(u, v, w, 32, 2999);
            case 3 -> value(u, v, w, 32, 4093);
            default -> throw new IllegalArgumentException("Cloud noise channel must be 0..3");
        };
        return Math.clamp(n, 0, 1);
    }

    private static float value(float u, float v, float w, int period, int seed) {
        float x = u * period, y = v * period, z = w * period;
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
        float fx = smooth(x - ix), fy = smooth(y - iy), fz = smooth(z - iz);
        float a = lerp(hash(ix, iy, iz, period, seed), hash(ix + 1, iy, iz, period, seed), fx);
        float b = lerp(hash(ix, iy + 1, iz, period, seed), hash(ix + 1, iy + 1, iz, period, seed), fx);
        float c = lerp(hash(ix, iy, iz + 1, period, seed), hash(ix + 1, iy, iz + 1, period, seed), fx);
        float d = lerp(hash(ix, iy + 1, iz + 1, period, seed), hash(ix + 1, iy + 1, iz + 1, period, seed), fx);
        return lerp(lerp(a, b, fy), lerp(c, d, fy), fz);
    }

    private static float cellular(float u, float v, float w, int period) {
        float x = u * period, y = v * period, z = w * period;
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
        float nearest = 3;
        for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
            int cx = ix + dx, cy = iy + dy, cz = iz + dz;
            float ex = cx + 0.15f + 0.7f * hash(cx, cy, cz, period, 8191) - x;
            float ey = cy + 0.15f + 0.7f * hash(cx, cy, cz, period, 8209) - y;
            float ez = cz + 0.15f + 0.7f * hash(cx, cy, cz, period, 8231) - z;
            nearest = Math.min(nearest, ex * ex + ey * ey + ez * ez);
        }
        return 1 - Math.min(1, (float) Math.sqrt(nearest) / 1.15f);
    }

    private static float hash(int x, int y, int z, int period, int seed) {
        int h = Math.floorMod(x, period) * 0x1f123bb5 ^ Math.floorMod(y, period) * 0x5f356495
                ^ Math.floorMod(z, period) * 0x6c8e9cf5 ^ seed;
        h = (h ^ (h >>> 16)) * 0x7feb352d;
        h = (h ^ (h >>> 15)) * 0x846ca68b;
        return ((h ^ (h >>> 16)) >>> 8) * (1.0f / 16777215.0f);
    }

    private static float smooth(float x) { return x * x * (3 - 2 * x); }
    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
}
