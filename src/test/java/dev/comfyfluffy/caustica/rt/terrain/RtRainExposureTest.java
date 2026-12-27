package dev.comfyfluffy.caustica.rt.terrain;

import org.junit.jupiter.api.Test;
import net.minecraft.world.level.biome.Biome.Precipitation;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import static org.junit.jupiter.api.Assertions.*;

final class RtRainExposureTest {
    @Test
    void cachedExposureRespondsToTheLiveRainMaskWithoutRemeshing() {
        int dry = RtRainExposure.biomeFlag(Precipitation.NONE, true);
        int normal = RtRainExposure.biomeFlag(Precipitation.RAIN, true);
        assertEquals(16, dry);
        assertEquals(2, normal);
        assertEquals(0, RtRainExposure.biomeFlag(Precipitation.SNOW, true));
        assertEquals(0, RtRainExposure.biomeFlag(Precipitation.NONE, false));
        for (boolean enabled : new boolean[]{false, true, false}) {
            int mask = RtRainExposure.biomeMask(enabled);
            assertEquals(enabled, (dry & mask) != 0);
            assertEquals(normal, normal & mask);
            assertEquals(0, mask & (1 | 4 | 8)); // light membership and outside medium
        }
    }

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

    @Test
    void submergedOneBlockDeepSeabedGetsZeroRainExposure() {
        // Seabed at y=61 under y=62 water: MOTION_BLOCKING rainHeightAt is 63 (airY + 1) everywhere,
        // and air above the water has empty collision shapes. Without the submerged guard, lateral
        // one-block-step borrowing previously gave the entire 1-block-deep seabed 1.0 rain puddles.
        float[] out = new float[4];
        RtRainExposure.groundCorners(62, true, new int[9], out,
                (x, z) -> 63,
                (x, y, z) -> Shapes.empty());
        assertArrayEquals(new float[4], out);
    }

    @Test
    void openWaterSurfaceStillGetsFullRainExposure() {
        // Water surface block at y=62 has air at y=63 (not submerged) and rainHeightAt == 63,
        // so rain ripples on the water surface remain active.
        float[] out = new float[4];
        RtRainExposure.groundCorners(63, false, new int[9], out,
                (x, z) -> 63,
                (x, y, z) -> Shapes.empty());
        assertArrayEquals(new float[]{1, 1, 1, 1}, out);
    }

    @Test
    void narrowPostsFencesBarsStoneWallsAndLanternsDoNotCoverHorizontalFootprint() {
        VoxelShape fencePost = Shapes.box(0.375, 0, 0.375, 0.625, 1.5, 0.625);
        VoxelShape fenceCross = Shapes.or(fencePost,
                Shapes.box(0.375, 0, 0, 0.625, 1.5, 1),
                Shapes.box(0, 0, 0.375, 1, 1.5, 0.625));
        VoxelShape ironBarPost = Shapes.box(0.4375, 0, 0.4375, 0.5625, 1, 0.5625);
        VoxelShape ironBarCross = Shapes.or(
                Shapes.box(0.4375, 0, 0, 0.5625, 1, 1),
                Shapes.box(0, 0, 0.4375, 1, 1, 0.5625));
        VoxelShape stoneWallPillar = Shapes.box(0.25, 0, 0.25, 0.75, 1.5, 0.75);
        VoxelShape stoneWallCross = Shapes.or(stoneWallPillar,
                Shapes.box(0.3125, 0, 0, 0.6875, 1.5, 1),
                Shapes.box(0, 0, 0.3125, 1, 1.5, 0.6875));
        VoxelShape lantern = Shapes.box(0.3125, 0, 0.3125, 0.6875, 0.5625, 0.6875);
        VoxelShape closedDoor = Shapes.box(0, 0, 0, 0.1875, 1, 1);
        VoxelShape openTrapdoor = Shapes.box(0, 0, 0.8125, 1, 1, 1);

        for (VoxelShape thin : new VoxelShape[]{
                Shapes.empty(), fencePost, fenceCross, ironBarPost, ironBarCross,
                stoneWallPillar, stoneWallCross, lantern, closedDoor, openTrapdoor}) {
            assertFalse(RtRainExposure.coversHorizontal(thin));
        }
    }

    @Test
    void fullFootprintRoofsSlabsStairsClosedTrapdoorsAndSplitRoofsBlockVerticalRain() {
        VoxelShape bottomSlab = Shapes.box(0, 0, 0, 1, 0.5, 1);
        VoxelShape topSlab = Shapes.box(0, 0.5, 0, 1, 1, 1);
        VoxelShape stairs = Shapes.or(bottomSlab, Shapes.box(0, 0.5, 0, 1, 1, 0.5));
        VoxelShape closedTrapdoor = Shapes.box(0, 0.8125, 0, 1, 1, 1);
        VoxelShape multiBoxRoof = Shapes.or(
                Shapes.box(0, 0.5, 0, 0.5, 1, 1),
                Shapes.box(0.5, 0.5, 0, 1, 1, 1));

        for (VoxelShape roof : new VoxelShape[]{
                Shapes.block(), bottomSlab, topSlab, stairs, closedTrapdoor, multiBoxRoof}) {
            assertTrue(RtRainExposure.coversHorizontal(roof));
        }
    }

    @Test
    void columnScanPassesThroughFenceLanternAndIronBarsToGroundButStopsAtSolidRoof() {
        // Sand at y=62, fence at y=63, lantern at y=64 (MOTION_BLOCKING starts at 64).
        int outdoorUnderFenceLantern = RtRainExposure.scanColumnRainHeight(64, -64, y -> y <= 62);
        assertEquals(63, outdoorUnderFenceLantern);

        // Same sand/fence, but with a slab roof overhead at y=68 -> floor stays sheltered.
        int indoorUnderRoof = RtRainExposure.scanColumnRainHeight(68, -64, y -> y == 68 || y <= 62);
        assertEquals(69, indoorUnderRoof);

        // Empty column returns minY.
        assertEquals(-64, RtRainExposure.scanColumnRainHeight(-65, -64, y -> false));
    }

    @Test
    void isolatedPorchPillarsUnderAnEaveDoNotCarveADryTileWhileConnectedWallsStillBlock() {
        VoxelShape fencePost = Shapes.box(0.375, 0, 0.375, 0.625, 1.5, 0.625);
        VoxelShape ironBarPost = Shapes.box(0.4375, 0, 0.4375, 0.5625, 1, 0.5625);
        VoxelShape stoneWallPillar = Shapes.box(0.25, 0, 0.25, 0.75, 1.5, 0.75);
        for (VoxelShape pillar : new VoxelShape[]{fencePost, ironBarPost, stoneWallPillar}) {
            float[] out = ground((x, z) -> x < 0 ? 1 : 4,
                    (x, y, z) -> x == 0 && y == 1 ? pillar : Shapes.empty());
            assertEquals(1.0f, RtRainExposure.at(out, 0.0f, 0.5f));
            assertEquals(0.5f, RtRainExposure.at(out, 0.5f, 0.5f));
            assertEquals(0.0f, RtRainExposure.at(out, 1.0f, 0.5f));
        }

        // A connected stone wall spanning the entire Z edge under a roof still blocks lateral rain.
        VoxelShape connectedStoneWall = Shapes.box(0.3125, 0, 0, 0.6875, 1.5, 1);
        float[] blocked = ground((x, z) -> x < 0 ? 1 : 4,
                (x, y, z) -> x == 0 && y == 1 ? connectedStoneWall : Shapes.empty());
        assertArrayEquals(new float[4], blocked);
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
