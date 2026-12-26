package dev.comfyfluffy.caustica.rt.pipeline;

/** Periodic RGBA8 field shared by both cloud decks. R is broad gradient noise,
 * G is a Worley octave pair and BA is the XZ curl of a scalar potential. */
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
        float d = 1f / SIZE;
        float n = switch (channel) {
            case 0 -> 0.5f + 0.62f * perlin(u, v, w, 4, 113) + 0.27f * perlin(u, v, w, 8, 719);
            case 1 -> 0.72f * cellular(u, v, w, 8) + 0.28f * cellular(u, v, w, 16);
            // Central differences commute across tile boundaries. The cubic potential
            // has slope <= 1.5 per cell, so the signed channels fit without clipping.
            case 2 -> 0.5f + 1.25f * (potential(u, v, w + d) - potential(u, v, w - d));
            case 3 -> 0.5f + 1.25f * (potential(u - d, v, w) - potential(u + d, v, w));
            default -> throw new IllegalArgumentException("Cloud noise channel must be 0..3");
        };
        return Math.clamp(n, 0, 1);
    }

    // Build-time RGBA8 detail volume. RG are rounded lobes, BA are curled
    // filaments. Each pair has a broad and a fine octave in one filtered tap.
    public static void main(String[] args) throws java.io.IOException {
        var target = java.nio.file.Path.of(args[0]).toAbsolutePath();
        java.nio.file.Files.createDirectories(target.getParent());
        java.nio.file.Files.write(target, generateDetail());
    }

    static byte[] generateDetail() {
        byte[] volume = new byte[SIZE * SIZE * SIZE * 4];
        int i = 0;
        for (int z = 0; z < SIZE; z++) for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            float u = (x + .5f) / SIZE, v = (y + .5f) / SIZE, w = (z + .5f) / SIZE;
            for (int c = 0; c < 4; c++) volume[i++] = (byte) Math.round(detail(u, v, w, c) * 255);
        }
        return volume;
    }

    static float detail(float u, float v, float w, int channel) {
        boolean filament = channel >= 2;
        int period = (channel & 1) == 0 ? 5 : 13;
        if (filament) {
            // A curl in the vertical plane turns inverted seams into wisps.
            float d = 1f / SIZE;
            float du = potential(u, v + d, w) - potential(u, v - d, w);
            float dv = potential(u - d, v, w) - potential(u + d, v, w);
            u += du * 0.21f;
            v += dv * 0.14f;
        }
        float x = u * period, y = v * period, z = w * period;
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
        float peak = 0, runner = 0;
        // Compact kernels vanish before leaving the 3x3x3 neighborhood.
        // Subtract the competing peak to cut a crease where lobes meet.
        int seed = 16001 + 101 * channel;
        for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
            int a = ix + dx, b = iy + dy, c = iz + dz;
            float rx = a + hash(a, b, c, period, seed) - x;
            float ry = b + hash(a, b, c, period, seed + 1) - y;
            float rz = c + hash(a, b, c, period, seed + 2) - z;
            float r = 1 - (rx*rx + ry*ry + rz*rz);
            if (r <= 0) continue;
            float strength = r*r * (0.65f + 0.35f * hash(a, b, c, period, seed + 3));
            runner = Math.max(runner, Math.min(peak, strength));
            peak = Math.max(peak, strength);
        }
        float lobe = (float) Math.sqrt(peak - 0.82f * runner);
        return filament ? 1 - lobe : lobe;
    }

    private static float perlin(float u, float v, float w, int period, int seed) {
        float x = u * period, y = v * period, z = w * period;
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
        x -= ix;
        y -= iy;
        z -= iz;
        float fx = fade(x), fy = fade(y), fz = fade(z);
        float result = 0;
        for (int dz = 0; dz <= 1; dz++) for (int dy = 0; dy <= 1; dy++) for (int dx = 0; dx <= 1; dx++) {
            int g = (int) (hash(ix + dx, iy + dy, iz + dz, period, seed) * 12) % 12;
            float a = g < 8 ? x - dx : y - dy;
            float b = g < 4 ? y - dy : z - dz;
            float dot = ((g & 1) == 0 ? a : -a) + ((g & 2) == 0 ? b : -b);
            result += dot * (dx == 0 ? 1 - fx : fx) * (dy == 0 ? 1 - fy : fy) * (dz == 0 ? 1 - fz : fz);
        }
        return result;
    }

    private static float fade(float x) { return x * x * x * (x * (6 * x - 15) + 10); }

    private static float potential(float u, float v, float w) {
        int period = 8, seed = 2857;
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
