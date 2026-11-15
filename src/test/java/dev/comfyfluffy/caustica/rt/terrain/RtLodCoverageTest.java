package dev.comfyfluffy.caustica.rt.terrain;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtLodCoverageTest {
    private static long key(int x, int y, int z) {
        return (x & 0x3FFFFFFL) | ((z & 0x3FFFFFFL) << 26) | ((y & 0xFFFL) << 52);
    }

    @Test void emptyReadySetIsAValidEmptyGrid() {
        var grid = RtLodCoverage.build(new long[0]);
        assertTrue(grid.valid());
        assertEquals(0, grid.sizeX());
        assertEquals(0, grid.sizeY());
        assertEquals(0, grid.sizeZ());
        assertArrayEquals(new int[0], grid.words());
    }

    @Test void signedCoordinatesUseWorldSectionCoordinatesWithoutRebaseLoss() {
        var grid = RtLodCoverage.build(new long[]{key(-4, -3, -6), key(-2, -2, -5)});
        assertTrue(grid.valid());
        assertEquals(-4, grid.minSectionX());
        assertEquals(-3, grid.minSectionY());
        assertEquals(-6, grid.minSectionZ());
        assertEquals(3, grid.sizeX());
        assertEquals(2, grid.sizeY());
        assertEquals(2, grid.sizeZ());
        assertArrayEquals(new int[]{1 | (1 << 11)}, grid.words());
    }

    @Test void xThenZThenYMatchesShaderLinearAddressing() {
        var grid = RtLodCoverage.build(new long[]{key(0, 0, 0), key(3, 1, 2), key(1, 0, 1)});
        assertEquals(4, grid.sizeX());
        assertEquals(2, grid.sizeY());
        assertEquals(3, grid.sizeZ());
        assertArrayEquals(new int[]{1 | (1 << 23) | (1 << 5)}, grid.words());
    }

    @Test void signedHighWordBitAndWordBoundariesDoNotLoseCoverage() {
        var grid = RtLodCoverage.build(new long[]{key(0, 0, 0), key(31, 0, 0),
                key(32, 0, 0), key(63, 0, 0), key(64, 0, 0)});
        assertArrayEquals(new int[]{0x80000001, 0x80000001, 1}, grid.words());
    }

    @Test void extremeEncodableCoordinatesRoundTripWithoutPackingAliases() {
        var lowest = RtLodCoverage.build(new long[]{key(-33554432, -2048, -33554432)});
        assertTrue(lowest.valid());
        assertEquals(-33554432, lowest.minSectionX());
        assertEquals(-2048, lowest.minSectionY());
        assertEquals(-33554432, lowest.minSectionZ());
        var highest = RtLodCoverage.build(new long[]{key(33554431, 2047, 33554431)});
        assertTrue(highest.valid());
        assertEquals(33554431, highest.minSectionX());
        assertEquals(2047, highest.minSectionY());
        assertEquals(33554431, highest.minSectionZ());
    }

    @Test void exactOneMillionBitBudgetSucceedsAndOneExtraColumnIsRejected() {
        var full = RtLodCoverage.build(new long[]{key(0, 0, 0), key(1023, 0, 1023)});
        assertTrue(full.valid());
        assertEquals(32768, full.words().length);
        assertEquals(1, full.words()[0]);
        assertEquals(0x80000000, full.words()[32767]);
        assertEquals(2, Arrays.stream(full.words()).map(Integer::bitCount).sum());
        var oversized = RtLodCoverage.build(new long[]{key(0, 0, 0), key(1024, 0, 1023)});
        assertFalse(oversized.valid());
        assertEquals(0, oversized.words().length);
    }

    @Test void teleportTransitionFailsClosedInsteadOfAllocatingABigGrid() {
        var grid = RtLodCoverage.build(new long[]{key(-33554432, -2048, -33554432),
                key(33554431, 2047, 33554431)});
        assertFalse(grid.valid());
        assertEquals(0, grid.words().length);
    }

    @Test void duplicatesAndInputMutationCannotChangePublishedBits() {
        long[] keys = {key(-1, 2, 3), key(-1, 2, 3), key(0, 2, 3)};
        var grid = RtLodCoverage.build(keys);
        Arrays.fill(keys, key(50, 50, 50));
        assertEquals(-1, grid.minSectionX());
        assertArrayEquals(new int[]{3}, grid.words());
    }
}
