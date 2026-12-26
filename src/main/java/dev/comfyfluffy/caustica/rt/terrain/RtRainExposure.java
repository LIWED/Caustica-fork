package dev.comfyfluffy.caustica.rt.terrain;

import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Shared-corner rain exposure for adjacent terrain faces. */
public final class RtRainExposure {
    // Probe center first (fast path for open air), then near both sides of the passage so
    // narrow porch pillars (fence posts, iron bars, stone pillars) under a roof overhang do not
    // carve an unnatural dry tile while full walls, closed doors, and connected panes still block.
    private static final double[] EDGE_OFFSETS = {0.5, 0.125, 0.875};

    private RtRainExposure() {}

    // TerrainPrim.flags in world_common.slang. Keep dry faces classified even
    // with rain disabled so toggling the preference never remeshes the world.
    private static final int RAIN = 2;
    private static final int DRY = 16;

    public static boolean dryRegionAllowed(Level level) {
        return Level.OVERWORLD.equals(level.dimension()) && level.canHaveWeather();
    }

    public static int biomeFlag(Biome.Precipitation precipitation, boolean dryRegionAllowed) {
        return switch (precipitation) {
            case RAIN -> RAIN;
            case NONE -> dryRegionAllowed ? DRY : 0;
            case SNOW -> 0;
        };
    }

    public static int biomeMask(boolean dryRain) {
        return dryRain ? RAIN | DRY : RAIN;
    }

    @FunctionalInterface interface ColumnHeights { int at(int dx, int dz); }
    @FunctionalInterface interface CollisionShapes { VoxelShape at(int dx, int y, int dz); }
    @FunctionalInterface interface RainBlockerAtY { boolean blocks(int y); }

    /**
     * Returns true iff {@code shape}'s vertical (Y-axis) projection completely covers the unit
     * XZ cell {@code [0, 1] x [0, 1]}. Narrow/partial-footprint blocks (fences, iron bars, glass
     * panes, stone walls/pillars, lanterns, chains, rods, doors, open trapdoors) leave open sky
     * around them and return false; solid cubes, slabs, stairs, closed trapdoors, leaves, and
     * glass blocks return true.
     */
    public static boolean coversHorizontal(VoxelShape shape) {
        if (shape.isEmpty()) return false;
        if (shape == Shapes.block()) return true;
        final double eps = 1.0e-4;
        if (shape.min(Direction.Axis.X) > eps || shape.max(Direction.Axis.X) < 1.0 - eps
                || shape.min(Direction.Axis.Z) > eps || shape.max(Direction.Axis.Z) < 1.0 - eps) {
            return false;
        }
        List<AABB> boxes = shape.toAabbs();
        for (int i = 0, n = boxes.size(); i < n; i++) {
            AABB b = boxes.get(i);
            if (b.minX <= eps && b.maxX >= 1.0 - eps && b.minZ <= eps && b.maxZ >= 1.0 - eps) {
                return true;
            }
        }
        return RtFogExposureField.coversProjection(boxes, 1);
    }

    /**
     * Returns true if {@code state} blocks vertical rainfall across its column. Fluids and full
     * horizontal-footprint blocks (solid blocks, leaves, glass, slabs, stairs, closed trapdoors)
     * shelter the column beneath them; narrow posts/bars/walls/lanterns do not.
     */
    public static boolean blocksRain(BlockState state, BlockGetter getter, BlockPos pos) {
        if (!state.getFluidState().isEmpty()) return true;
        if (state.isAir()) return false;
        if (!Heightmap.Types.MOTION_BLOCKING.isOpaque().test(state)) return false;
        if (state.isCollisionShapeFullBlock(getter, pos)) return true;
        VoxelShape shape = state.getCollisionShape(getter, pos);
        if (shape.isEmpty()) shape = state.getShape(getter, pos);
        return coversHorizontal(shape);
    }

    /**
     * Compute the first air Y above the highest rain-blocking block in column {@code (worldX, worldZ)}.
     * Starts at Minecraft's {@code MOTION_BLOCKING} heightmap (O(1) single-block fast path for
     * ordinary ground, water, trees, and roofs) and steps down past thin posts/fences/bars/walls
     * while skipping all-air sections.
     */
    public static int columnRainHeight(LevelChunk chunk, BlockGetter getter,
                                       int worldX, int worldZ, BlockPos.MutableBlockPos scratch) {
        int lx = worldX & 15;
        int lz = worldZ & 15;
        int minY = chunk.getMinY();
        int maxY = minY + chunk.getHeight() - 1;
        int topY = Math.min(chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, lx, lz), maxY);
        if (topY < minY) {
            return minY;
        }
        LevelChunkSection[] sections = chunk.getSections();
        int y = topY;
        while (y >= minY) {
            int secIdx = chunk.getSectionIndexFromSectionY(y >> 4);
            if (secIdx < 0 || secIdx >= sections.length) {
                y = ((y >> 4) << 4) - 1;
                continue;
            }
            LevelChunkSection section = sections[secIdx];
            if (section == null || section.hasOnlyAir()) {
                y = ((y >> 4) << 4) - 1;
                continue;
            }
            int sectionBottom = Math.max(minY, (y >> 4) << 4);
            for (; y >= sectionBottom; y--) {
                BlockState state = section.getBlockState(lx, y & 15, lz);
                if (blocksRain(state, getter, scratch.set(worldX, y, worldZ))) {
                    return y + 1;
                }
            }
        }
        return minY;
    }

    static int scanColumnRainHeight(int startY, int minY, RainBlockerAtY blocker) {
        if (startY < minY) return minY;
        for (int y = startY; y >= minY; y--) {
            if (blocker.blocks(y)) return y + 1;
        }
        return minY;
    }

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
        groundCorners(airY, false, sky, out, heights, shapes);
    }

    /**
     * Submerged faces (with water/lava directly above them) never accumulate rain puddles,
     * wetness darkening, or sky ripples even when the water surface is only one block higher.
     */
    static void groundCorners(int airY, boolean submerged, int[] sky, float[] out,
                              ColumnHeights heights, CollisionShapes shapes) {
        if (submerged) {
            Arrays.fill(out, 0.0f);
            return;
        }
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
        boolean alongX = ax != bx;
        for (double offset : EDGE_OFFSETS) {
            double fromX = ax + (alongX ? 0.5 : offset);
            double fromZ = az + (alongX ? offset : 0.5);
            double toX = bx + (alongX ? 0.5 : offset);
            double toZ = bz + (alongX ? offset : 0.5);
            Vec3 from = new Vec3(fromX, y + 0.05, fromZ);
            Vec3 to = new Vec3(toX, y + 0.05, toZ);
            if (clearCell(ax, az, y, from, to, shapes) && clearCell(bx, bz, y, from, to, shapes)) {
                return true;
            }
        }
        return false;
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
