package dev.comfyfluffy.caustica.rt.terrain;

import java.util.IdentityHashMap;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Removes buried half-block faces before they can terminate a solid SSS probe.
 * A stair tread can be partly visible, so test each quarter independently.
 * All coordinates below are local to the block, before coplanar offsets. */
final class RtStepFaces {
    private final IdentityHashMap<VoxelShape, Integer> cache = new IdentityHashMap<>();
    private final float[] x = new float[4], y = new float[4], z = new float[4];

    int hidden(VoxelShape shape, MutableQuadView quad) {
        for (int i = 0; i < 4; i++) {
            x[i] = quad.x(i);
            y[i] = quad.y(i);
            z[i] = quad.z(i);
        }
        Integer mask = cache.get(shape);
        if (mask == null) {
            mask = occupancy(shape);
            if (cache.size() >= 64) cache.clear();
            cache.put(shape, mask);
        }
        return hidden(mask, x, y, z);
    }

    // One bit per half-block cell, indexed by x + 2*y + 4*z.
    static int occupancy(VoxelShape shape) {
        int mask = 0;
        for (var box : shape.toAabbs()) {
            if (!grid(box.minX) || !grid(box.maxX) || !grid(box.minY) || !grid(box.maxY)
                    || !grid(box.minZ) || !grid(box.maxZ)) return 0;
            for (int i = 0; i < 8; i++) {
                if (box.contains(.25 + .5 * (i & 1), .25 + .5 * ((i >> 1) & 1),
                        .25 + .5 * (i >> 2))) mask |= 1 << i;
            }
        }
        return mask;
    }

    private static boolean grid(double v) {
        return v == 0 || v == .5 || v == 1;
    }

    private static boolean mid(float[] a) {
        return a[0] == .5f && a[1] == .5f && a[2] == .5f && a[3] == .5f;
    }

    // Only axis-aligned rectangles on the half grid. Leave custom geometry intact.
    private static boolean edge(float[] a) {
        return a[0] != a[2] && grid(a[0]) && grid(a[2])
                && ((a[0] == a[1] && a[2] == a[3]) || (a[0] == a[3] && a[1] == a[2]));
    }

    static int hidden(int mask, float[] x, float[] y, float[] z) {
        int axis = mid(y) ? 2 : mid(x) ? 1 : mid(z) ? 4 : 0;
        if (axis == 0) return 0;
        float[] u = axis == 1 ? y : x;
        float[] v = axis == 4 ? y : z;
        if (!edge(u) || !edge(v) || (u[0] == u[1]) == (v[0] == v[1])) return 0;
        int buried = 0;
        for (int i = 0; i < 4; i++) {
            // A corner at 0.5 belongs to the same cell as the opposite
            // endpoint for a half-width rectangle.
            int cell = (3 * u[i] + u[i ^ 2] > 2 ? (axis == 1 ? 2 : 1) : 0)
                    | (3 * v[i] + v[i ^ 2] > 2 ? (axis == 4 ? 2 : 4) : 0);
            if ((mask & (1 << cell)) != 0 && (mask & (1 << (cell | axis))) != 0) buried |= 1 << i;
        }
        return buried;
    }
}
