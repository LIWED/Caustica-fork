package dev.comfyfluffy.caustica.rt.terrain;

import org.junit.jupiter.api.Test;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import static org.junit.jupiter.api.Assertions.*;

final class RtRainExposureTest {
    @Test
    void unobstructedColumnIsNotDriedByHigherNeighbours() {
        int[] sky = new int[9];
        sky[4] = 1; // This face is open; neighbouring roofs or one-block steps are higher.
        float[] out = new float[4];
        RtRainExposure.corners(sky, out);
        assertEquals(1.0f, RtRainExposure.at(out, 0.5f, 0.5f));
    }

    @Test
    void neighboringFacesShareTheSameExposureAtTheirBoundary() {
        float[] coveredSide = corners(-1);
        float[] openSide = corners(0);

        assertEquals(0.0f, RtRainExposure.at(coveredSide, 0.0f, 0.5f));
        assertEquals(1.0f, RtRainExposure.at(coveredSide, 1.0f, 0.5f));
        assertEquals(RtRainExposure.at(coveredSide, 1.0f, 0.5f),
                RtRainExposure.at(openSide, 0.0f, 0.5f));
        assertEquals(1.0f, RtRainExposure.at(openSide, 1.0f, 0.5f));
    }

    @Test
    void triangleEncodingRetainsTheInterpolatedCornerLevels() {
        int packed = RtRainExposure.packTriangle(0.0f, 0.5f, 1.0f);
        assertEquals(0, packed & 255);
        assertEquals(128, (packed >>> 8) & 255);
        assertEquals(255, (packed >>> 16) & 255);
    }

    @Test
    void adjacentWallFacesShareWetnessAtTheirCommonEdge() {
        assertEquals(0.5f, RtRainExposure.edge(0, 0, 1, 1.0f));
        assertEquals(RtRainExposure.edge(0, 0, 1, 1.0f),
                RtRainExposure.edge(0, 1, 1, 0.0f));
        assertEquals(1.0f, RtRainExposure.edge(0, 1, 1, 1.0f));
    }

    @Test
    void directlyExposedGroundStaysWetBesideOneBlockStepsWithoutCheckingSidePaths() {
        float[] out = ground((x, z) -> x == 0 && z == 0 ? 1 : 2,
                (x, y, z) -> { throw new AssertionError("Open sky needs no lateral collision queries"); });
        assertArrayEquals(new float[]{1, 1, 1, 1}, out);
    }

    @Test
    void openEaveBorrowsWetnessForOneTileAndStopsBeforeTheSecond() {
        float[] first = ground((x, z) -> x < 0 ? 1 : 4, (x, y, z) -> Shapes.empty());
        assertEquals(1.0f, RtRainExposure.at(first, 0, 0.5f));
        assertEquals(0.5f, RtRainExposure.at(first, 0.5f, 0.5f));
        assertEquals(0.0f, RtRainExposure.at(first, 1, 0.5f));
        float[] second = ground((x, z) -> x < -1 ? 1 : 4, (x, y, z) -> Shapes.empty());
        assertArrayEquals(new float[4], second);
    }

    @Test
    void anOpenOneBlockStepFeedsTheEaveButAClosedLowRoofDoesNot() {
        RtRainExposure.ColumnHeights step = (x, z) -> x < 0 ? 2 : 4;
        float[] open = ground(step, (x, y, z) -> x < 0 && y == 1 ? Shapes.block() : Shapes.empty());
        assertEquals(1.0f, RtRainExposure.at(open, 0, 0.5f));
        float[] lowRoof = ground(step, (x, y, z) -> x >= 0 && y == 2 ? Shapes.block() : Shapes.empty());
        assertArrayEquals(new float[4], lowRoof);
    }

    @Test
    void solidWallsClosedDoorsAndGlassPanesBlockLateralWetness() {
        for (VoxelShape barrier : new VoxelShape[]{Shapes.block(),
                Shapes.box(0, 0, 0, 0.1875, 1, 1), Shapes.box(0.4375, 0, 0, 0.5625, 1, 1)}) {
            float[] out = ground((x, z) -> x < 0 ? 1 : 4,
                    (x, y, z) -> x == 0 && y == 1 ? barrier : Shapes.empty());
            assertArrayEquals(new float[4], out);
        }
    }

    @Test
    void anOpenDoorLeafDoesNotBlockAnActualClearPassage() {
        VoxelShape openLeaf = Shapes.box(0, 0, 0, 1, 1, 0.1875);
        float[] out = ground((x, z) -> x < 0 ? 1 : 4,
                (x, y, z) -> x == 0 && y == 1 ? openLeaf : Shapes.empty());
        assertTrue(RtRainExposure.at(out, 0.25f, 0.5f) > 0.0f);
    }

    @Test
    void enclosedGlassRoofAndUnavailableColumnsRemainDry() {
        assertArrayEquals(new float[4], ground((x, z) -> 4, (x, y, z) -> Shapes.empty()));
        assertArrayEquals(new float[4], ground((x, z) -> Integer.MAX_VALUE,
                (x, y, z) -> { throw new AssertionError("Missing columns must not expose an interior"); }));
    }

    @Test
    void wetnessCannotCutDiagonallyThroughAClosedBuildingCorner() {
        RtRainExposure.ColumnHeights corner = (x, z) -> x == 1 && z == 1 ? 1 : 4;
        float[] closed = ground(corner, (x, y, z) -> y == 1 &&
                ((x == 1 && z == 0) || (x == 0 && z == 1)) ? Shapes.block() : Shapes.empty());
        assertArrayEquals(new float[4], closed);
        float[] opening = ground(corner, (x, y, z) -> y == 1 && x == 0 && z == 1 ? Shapes.block() : Shapes.empty());
        assertTrue(RtRainExposure.at(opening, 0.75f, 0.75f) > 0.0f);
    }

    private static float[] ground(RtRainExposure.ColumnHeights heights, RtRainExposure.CollisionShapes shapes) {
        float[] out = new float[4];
        RtRainExposure.groundCorners(1, new int[9], out, heights, shapes);
        return out;
    }

    private static float[] corners(int tileX) {
        int[] sky = new int[9];
        for (int z = 0; z < 3; z++) {
            for (int x = 0; x < 3; x++) {
                sky[x + z * 3] = tileX + x - 1 >= 0 ? 1 : 0;
            }
        }
        float[] out = new float[4];
        RtRainExposure.corners(sky, out);
        return out;
    }
}
