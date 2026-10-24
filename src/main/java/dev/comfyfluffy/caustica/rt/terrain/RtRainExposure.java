package dev.comfyfluffy.caustica.rt.terrain;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Shared-corner rain exposure for adjacent terrain faces. */
final class RtRainExposure {
    private RtRainExposure() {}

    @FunctionalInterface interface ColumnHeights { int at(int dx, int dz); }
    @FunctionalInterface interface CollisionShapes { VoxelShape at(int dx, int y, int dz); }

    /** Nine direct-sky samples, laid out in X-major rows of three Z positions. */
    static void corners(int[] sky, float[] out) {
        out[0] = Math.max(Math.max(sky[0], sky[1]), Math.max(sky[3], sky[4]));
        out[1] = Math.max(Math.max(sky[1], sky[2]), Math.max(sky[4], sky[5]));
        out[2] = Math.max(Math.max(sky[3], sky[4]), Math.max(sky[6], sky[7]));
        out[3] = Math.max(Math.max(sky[4], sky[5]), Math.max(sky[7], sky[8]));
    }

    /** Direct rain wins over neighbours; sheltered ground only borrows from one reachable tile. */
    static void groundCorners(int airY, int[] sky, float[] out,
                              ColumnHeights heights, CollisionShapes shapes) {
        if (heights.at(0, 0) <= airY) {
            Arrays.fill(out, 1.0f);
            return;
        }
        Arrays.fill(sky, 0);
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            if (dx == 0 && dz == 0) continue;
            int height = heights.at(dx, dz);
            // A one-block step may feed the edge; taller roofs/walls must not become rain sources.
            if (height > airY + 1) continue;
            int passageY = Math.max(airY, height);
            boolean clear;
            if (dx == 0 || dz == 0) {
                clear = clearEdge(0, 0, dx, dz, passageY, shapes);
            } else {
                clear = (clearEdge(0, 0, dx, 0, passageY, shapes)
                        && clearEdge(dx, 0, dx, dz, passageY, shapes))
                        || (clearEdge(0, 0, 0, dz, passageY, shapes)
                        && clearEdge(0, dz, dx, dz, passageY, shapes));
            }
            if (clear) sky[dx + 1 + (dz + 1) * 3] = 1;
        }
        corners(sky, out);
    }

    private static boolean clearEdge(int ax, int az, int bx, int bz, int y, CollisionShapes shapes) {
        Vec3 from = new Vec3(ax + 0.5, y + 0.05, az + 0.5);
        Vec3 to = new Vec3(bx + 0.5, y + 0.05, bz + 0.5);
        return clearCell(ax, az, y, from, to, shapes) && clearCell(bx, bz, y, from, to, shapes);
    }

    private static boolean clearCell(int x, int z, int y, Vec3 from, Vec3 to, CollisionShapes shapes) {
        VoxelShape shape = shapes.at(x, y, z);
        return shape.isEmpty() || shape.clip(from, to, new BlockPos(x, y, z)) == null;
    }

    static float at(float[] corners, float x, float z) {
        x = Math.max(0.0f, Math.min(1.0f, x));
        z = Math.max(0.0f, Math.min(1.0f, z));
        return (corners[0] + (corners[1] - corners[0]) * x) * (1.0f - z)
                + (corners[2] + (corners[3] - corners[2]) * x) * z;
    }

    /** Interpolate direct-sky coverage along an exposed vertical face. */
    static float edge(int before, int center, int after, float along) {
        float start = (before + center) * 0.5f;
        float end = (center + after) * 0.5f;
        along = Math.max(0.0f, Math.min(1.0f, along));
        return start + (end - start) * along;
    }

    static int packTriangle(float a, float b, float c) {
        return byteLevel(a) | (byteLevel(b) << 8) | (byteLevel(c) << 16);
    }

    private static int byteLevel(float value) {
        return Math.round(Math.max(0.0f, Math.min(1.0f, value)) * 255.0f);
    }
}
