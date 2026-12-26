package dev.comfyfluffy.caustica.rt.pipeline;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Bake the prototype in X,Z,Y order. All coordinates below are clear-weather blocks. */
public final class RtCloudTower {
    public static final int WIDTH = 128, HEIGHT = 64;
    static final int MODELS = 4;
    static final int ATLAS_DEPTH = HEIGHT * MODELS;
    static final int VOXELS = WIDTH*WIDTH*HEIGHT;
    private RtCloudTower() {}

    private record Lobe(float x, float z, float y, float rx, float rz, float ry) {
        float depth(float px, float pz, float py) {
            float dx = (px-x)/rx, dz = (pz-z)/rz, dy = (py-y)/ry;
            return (1f - (float) Math.sqrt(dx*dx + dz*dz + dy*dy)) * Math.min(ry, Math.min(rx,rz));
        }
    }

    // A connected shelf, an asymmetric updraft and a crown projecting past
    // the narrower stem. Satellite cells leave openings along the flanks.
    private static final Lobe[] LOBES = {
        new Lobe(-40, -20, 95, 395, 280, 59), new Lobe(210, 125, 112, 224, 224, 74),
        new Lobe(-239, -139, 128, 200, 265, 81), new Lobe(-102, 43, 187, 242, 199, 126),
        new Lobe(56, -83, 218, 202, 176, 109), new Lobe(89, 55, 277, 231, 195, 82),
        new Lobe(54, 138, 292, 174, 186, 75), new Lobe(156, 238, 295, 147, 132, 57),
        new Lobe(3, 72, 318, 124, 117, 74), new Lobe(77, -96, 303, 151, 156, 70),
        new Lobe(157, -197, 265, 117, 106, 71), new Lobe(-123, 12, 262, 156, 124, 74),
        new Lobe(-175, -187, 197, 133, 123, 74), new Lobe(-293, -268, 173, 94, 100, 66),
        new Lobe(247, 115, 183, 99, 83, 71), new Lobe(336, 163, 140, 106, 90, 56),
        new Lobe(-266, 210, 115, 169, 112, 53), new Lobe(-377, 120, 104, 96, 79, 44),
        new Lobe(203, -333, 108, 165, 89, 50), new Lobe(338, -259, 97, 110, 65, 40)
    };

    private static float smooth(float t) {
        t = Math.clamp(t, 0f, 1f);
        return t*t*(3-2*t);
    }

    private static byte unit(float f) {
        return (byte) Math.round(255f * Math.clamp(f, 0f, 1f));
    }

    static byte[] bake() {
        byte[] result = new byte[WIDTH*WIDTH*HEIGHT*4];
        for (int k = 0; k < HEIGHT; k++) for (int j = 0; j < WIDTH; j++) for (int i = 0; i < WIDTH; i++) {
            float x = (i + .5f)*10 - 640, z = (j + .5f)*10 - 640;
            float h = (k + .5f)/HEIGHT, y = h*408;
            float radius = (float) Math.sqrt(x*x + z*z);
            if (radius >= 620 || k == 0 || k == HEIGHT-1) continue;
            float u = x/890, v = y/590, w = z/890;
            float bend = RtCloudNoise.sample(u,v,w,0) - .5f;
            float roll = RtCloudNoise.sample(u+0.31f,v,w+0.17f,0) - .5f;
            float grain = RtCloudNoise.sample(u*1.6f,v*1.6f,w*1.6f,1) - .54f;
            float depth = -1000;
            for (Lobe lobe : LOBES) {
                float d = lobe.depth(x + 93*bend, z + 91*roll, y + 41*roll);
                float overlap = Math.max(0, 1 - Math.abs(depth-d)/32);
                depth = Math.max(depth,d) + 8*overlap*overlap;
            }
            depth += 47*grain + 34*bend;
            // Cut the passage AFTER combining lobes so no seam can seal it.
            // Distort the walls while leaving the X-axis flight path clear.
            float lateral = (z + 49*bend) / 89;
            float vertical = (y - 174 + 28*roll) / 55;
            float passage = ((float) Math.sqrt(lateral*lateral + vertical*vertical) - 1) * 55;
            depth = Math.min(depth, passage + 23*grain);
            int n = 4 * ((k*WIDTH + j)*WIDTH + i);
            result[n] = unit(smooth((depth + 12)/54) * smooth((396-y)/22) * smooth((y-12)/22));
            result[n+1] = unit(.18f + .90f*h + .5f*bend);
            result[n+2] = unit(.75f + .6f*roll + .21f*grain);
            // Include empty voxels inside the shell so the old cloud cannot
            // fill the tunnel. Fade back to the procedural sky at the edge.
            result[n+3] = unit(smooth((604 - radius + 26*bend)/139) * smooth((Math.min(y,408-y)-7)/18));
        }
        return result;
    }

    public static void main(String[] args) throws IOException {
        Path output = Path.of(args[0]).toAbsolutePath();
        Files.createDirectories(output.getParent());
        try (var models = Files.newOutputStream(output);
             var distances = Files.newOutputStream(output.resolveSibling("cloud_clearance.r8"))) {
            for (int kind = 0; kind < MODELS; kind++) {
                byte[] model = kind == 0 ? bake() : RtCloudFluid.bake(kind);
                models.write(model);
                distances.write(compress(clearance(model)));
            }
        }
    }

    // Euclidean distance to the nearest nonempty or partially replaced texel.
    // This is the exterior half of a distance field; inside the cloud use zero.
    static float[] clearance(byte[] model) {
        float[] d = new float[WIDTH*WIDTH*HEIGHT];
        for (int i = 0; i < d.length; i++) {
            if (model[4*i] == 0 && (model[4*i+3] & 255) == 255) d[i] = Float.POSITIVE_INFINITY;
        }
        for (int k = 0; k < HEIGHT; k++) for (int j = 0; j < WIDTH; j++) {
            transform(d, k*WIDTH*WIDTH + j*WIDTH, 1, WIDTH, 10);
            // Process the other axes in separate passes, after all X lines.
        }
        for (int k = 0; k < HEIGHT; k++) for (int i = 0; i < WIDTH; i++)
            transform(d, k*WIDTH*WIDTH + i, WIDTH, WIDTH, 10);
        for (int j = 0; j < WIDTH*WIDTH; j++)
            transform(d, j, WIDTH*WIDTH, HEIGHT, 408f/HEIGHT);
        // A ray point is <= half a voxel diagonal from its nearest center.
        // Trilinear sampling reaches one more diagonal. 1.5 * 15.52 < 24.
        for (int i = 0; i < d.length; i++) d[i] = Math.max(0, (float)Math.sqrt(d[i]) - 24);
        return d;
    }

    private static void transform(float[] d, int start, int stride, int count, float pitch) {
        float[] line = new float[count];
        for (int i = 0; i < count; i++) line[i] = d[start + i*stride];
        for (int i = 0; i < count; i++) {
            if (line[i] == 0) continue;
            float best = line[i];
            for (int j = 0; j < count; j++) {
                float offset = (i-j) * pitch;
                best = Math.min(best, line[j] + offset*offset);
            }
            d[start + i*stride] = best;
        }
    }

    // One conservative whole-block minimum for each 2x2x2 group. Never
    // interpolate these radii; a larger neighbor may cross a cloud wall.
    static byte[] compress(float[] d) {
        byte[] packed = new byte[d.length/8];
        java.util.Arrays.fill(packed, (byte)255);
        for (int k = 0; k < HEIGHT; k++) for (int j = 0; j < WIDTH; j++) for (int i = 0; i < WIDTH; i++) {
            int b = ((k/2 * (WIDTH/2) + j/2) * (WIDTH/2) + i/2);
            int radius = (int)d[(k*WIDTH + j)*WIDTH + i];
            packed[b] = (byte)Math.min(packed[b] & 255, radius);
        }
        return packed;
    }

    static byte[] loadClearance() {
        try (var input = RtCloudTower.class.getResourceAsStream("/caustica/rt/cloud_clearance.r8")) {
            if (input == null) return null;
            byte[] data = input.readAllBytes();
            return data.length == MODELS*VOXELS/8 ? data : null;
        } catch (IOException ignored) {
            return null;
        }
    }

    static byte[] load() {
        try (var input = RtCloudTower.class.getResourceAsStream("/caustica/rt/cloud_tower.rgba")) {
            if (input == null) return null;
            byte[] data = input.readAllBytes();
            return data.length == MODELS*VOXELS*4 ? data : null;
        } catch (IOException ignored) {
            return null;
        }
    }
}
