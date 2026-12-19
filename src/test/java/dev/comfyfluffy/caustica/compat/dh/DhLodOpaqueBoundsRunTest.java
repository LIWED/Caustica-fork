package dev.comfyfluffy.caustica.compat.dh;

import static org.junit.jupiter.api.Assertions.*;

import dev.comfyfluffy.caustica.compat.dh.DhLodOpaqueBounds.BufferBounds;
import dev.comfyfluffy.caustica.compat.dh.DhLodOpaqueBounds.CullMode;
import dev.comfyfluffy.caustica.compat.dh.DhLodOpaqueBounds.Segment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.BitSet;
import java.util.Random;
import org.junit.jupiter.api.Test;

final class DhLodOpaqueBoundsRunTest {
    private static final int[][] FACE_NORMALS = {
            {0, -1, 0}, // 0 DOWN
            {0, 1, 0},  // 1 UP
            {0, 0, -1}, // 2 NORTH
            {0, 0, 1},  // 3 SOUTH
            {-1, 0, 0}, // 4 WEST
            {1, 0, 0}   // 5 EAST
    };

    private static void putQuad(ByteBuffer buf, int dir, int x, int y, int z, int uSize, int vSize) {
        int[][] c;
        switch (dir) {
            case 0 -> c = new int[][]{{x, y, z}, {x + uSize, y, z}, {x + uSize, y, z + vSize}, {x, y, z + vSize}};
            case 1 -> c = new int[][]{{x, y, z}, {x, y, z + vSize}, {x + uSize, y, z + vSize}, {x + uSize, y, z}};
            case 2 -> c = new int[][]{{x, y, z}, {x, y + vSize, z}, {x + uSize, y + vSize, z}, {x + uSize, y, z}};
            case 3 -> c = new int[][]{{x, y, z}, {x + uSize, y, z}, {x + uSize, y + vSize, z}, {x, y + vSize, z}};
            case 4 -> c = new int[][]{{x, y, z}, {x, y, z + vSize}, {x, y + uSize, z + vSize}, {x, y + uSize, z}};
            case 5 -> c = new int[][]{{x, y, z}, {x, y + uSize, z}, {x, y + uSize, z + vSize}, {x, y, z + vSize}};
            default -> throw new IllegalArgumentException("dir=" + dir);
        }
        for (int v = 0; v < 4; v++) {
            buf.putShort((short) c[v][0]);
            buf.putShort((short) c[v][1]);
            buf.putShort((short) c[v][2]);
            buf.putShort((short) 0xFF);
            buf.putInt(0xFFFFFFFF);
            buf.put((byte) 0);
            buf.put((byte) dir);
            buf.putShort((short) 0);
        }
    }

    @Test
    void parseModeVariantsAndDefaults() {
        assertEquals(CullMode.MULTI, DhLodOpaqueBounds.parseCullMode(null));
        assertEquals(CullMode.MULTI, DhLodOpaqueBounds.parseCullMode("auto"));
        assertEquals(CullMode.MULTI, DhLodOpaqueBounds.parseCullMode("multi"));
        assertEquals(CullMode.TRIM1, DhLodOpaqueBounds.parseCullMode("trim1"));
        assertEquals(CullMode.TRIM1, DhLodOpaqueBounds.parseCullMode("single"));
        assertEquals(CullMode.MULTI_SPLIT, DhLodOpaqueBounds.parseCullMode("multi_split"));
        assertEquals(CullMode.OFF, DhLodOpaqueBounds.parseCullMode("off"));
        assertEquals(CullMode.MULTI, DhLodOpaqueBounds.parseCullMode("unknown_value"));
        // Default test config uses CULL_MODE=MULTI -> bounds tracking must be active even without g1aStats.
        assertEquals(CullMode.MULTI, DhLodOpaqueBounds.cullMode());
    }

    @Test
    void worstCaseAlternatingRunsCapAtThreeAndMergeCleanly() {
        ByteBuffer raw = ByteBuffer.allocate(6 * 2 * DhLodOpaqueBounds.BYTES_PER_QUAD).order(ByteOrder.nativeOrder());
        // 2 quads per direction 0..5 placed on distinct well-separated planes around local [0..64].
        putQuad(raw, 0, 10, 10, 10, 4, 4);
        putQuad(raw, 0, 14, 12, 10, 4, 4);
        putQuad(raw, 1, 10, 20, 10, 4, 4);
        putQuad(raw, 1, 14, 24, 10, 4, 4);
        putQuad(raw, 2, 10, 10, 30, 4, 4);
        putQuad(raw, 2, 14, 10, 32, 4, 4);
        putQuad(raw, 3, 10, 10, 40, 4, 4);
        putQuad(raw, 3, 14, 10, 42, 4, 4);
        putQuad(raw, 4, 50, 10, 10, 4, 4);
        putQuad(raw, 4, 52, 10, 14, 4, 4);
        putQuad(raw, 5, 60, 10, 10, 4, 4);
        putQuad(raw, 5, 62, 10, 14, 4, 4);
        raw.flip();

        BufferBounds bounds = DhLodOpaqueBounds.analyzeOpaqueBuffer(raw);
        assertTrue(bounds.safe());
        assertEquals(12, bounds.quadCount());
        int totalIndices = bounds.quadCount() * 6;
        int[] first = new int[DhLodOpaqueBounds.DIR_COUNT];
        int[] count = new int[DhLodOpaqueBounds.DIR_COUNT];

        // Camera below Y=10 (<10-eps -> 0 DOWN visible, 1 UP back), Z<30 (2 NORTH visible, 3 SOUTH back), X<50 (4 WEST visible, 5 EAST back).
        int runsEven = DhLodOpaqueBounds.computeVisibleRuns(
                bounds, totalIndices, 0, 0, 0, 0.0, 0.0, 0.0,
                CullMode.MULTI, DhLodOpaqueBounds.MAX_VISIBLE_RUNS, first, count);
        assertEquals(3, runsEven);
        assertArrayEquals(new int[]{0, 24, 48}, java.util.Arrays.copyOf(first, 3));
        assertArrayEquals(new int[]{12, 12, 12}, java.util.Arrays.copyOf(count, 3));

        // Inverted alternation: 0(back), 1(vis), 2(back), 3(vis), 4(back), 5(vis) -> cam at (100, 100, 100).
        int runsOdd = DhLodOpaqueBounds.computeVisibleRuns(
                bounds, totalIndices, 0, 0, 0, 100.0, 100.0, 100.0,
                CullMode.MULTI, DhLodOpaqueBounds.MAX_VISIBLE_RUNS, first, count);
        assertEquals(3, runsOdd);
        assertArrayEquals(new int[]{12, 36, 60}, java.util.Arrays.copyOf(first, 3));
        assertArrayEquals(new int[]{12, 12, 12}, java.util.Arrays.copyOf(count, 3));

        // When hardware multiDraw limit < 3, MULTI safely collapses to single TRIM1 range.
        int runsCollapsed = DhLodOpaqueBounds.computeVisibleRuns(
                bounds, totalIndices, 0, 0, 0, 100.0, 100.0, 100.0,
                CullMode.MULTI, 1, first, count);
        assertEquals(1, runsCollapsed);
        assertEquals(12, first[0]);
        assertEquals(60, count[0]); // [12..72)

        // Valley pattern: camY = 16 -> DOWN(0, max=12 < 16 -> back), wait camY = 16 is BETWEEN DOWN(10..12) and UP(20..24)
        // Wait: at Y=16, DOWN(-Y) at y=12 faces away, UP(+Y) at y=20 faces away; at Y=16 if UP was y=5 and DOWN was y=25 BOTH face Y=16!
        // With UP at 20..24 and DOWN at 10..12 viewed from Y=16, BOTH DOWN and UP are back-facing (wait from outside!).
        // Check Y=16 (with Z<30 and X<50): visible are 2 NORTH and 4 WEST -> 2 runs cleanly!
        int runsTwo = DhLodOpaqueBounds.computeVisibleRuns(
                bounds, totalIndices, 0, 0, 0, 0.0, 16.0, 0.0,
                CullMode.MULTI, DhLodOpaqueBounds.MAX_VISIBLE_RUNS, first, count);
        assertEquals(2, runsTwo);
        assertEquals(24, first[0]);
        assertEquals(12, count[0]);
        assertEquals(48, first[1]);
        assertEquals(12, count[1]);
    }

    @Test
    void valleyAdjacentVisibleSegmentsMergeAndBruteForceParityHoldsAtWorldScale() {
        // Test valley geometry: DOWN at y=30, UP at y=10 (so camY=20 sees BOTH DOWN(0) and UP(1)!), plus N/S/W/E slabs.
        ByteBuffer raw = ByteBuffer.allocate(8 * DhLodOpaqueBounds.BYTES_PER_QUAD).order(ByteOrder.nativeOrder());
        putQuad(raw, 0, 10, 30, 10, 8, 8); // quad 0: DOWN (-Y) at y=30
        putQuad(raw, 1, 10, 10, 10, 8, 8); // quad 1: UP (+Y) at y=10
        putQuad(raw, 2, 10, 10, 40, 8, 8); // quad 2: NORTH (-Z) at z=40
        putQuad(raw, 2, 12, 12, 42, 4, 4); // quad 3: NORTH (-Z) at z=42
        putQuad(raw, 3, 10, 10, 20, 8, 8); // quad 4: SOUTH (+Z) at z=20 (with z=40/42 -> camZ=30 sees BOTH N and S!)
        putQuad(raw, 4, 50, 10, 10, 8, 8); // quad 5: WEST (-X) at x=50
        putQuad(raw, 5, 5, 10, 10, 8, 8);  // quad 6: EAST (+X) at x=5
        putQuad(raw, 5, 8, 12, 12, 4, 4);  // quad 7: EAST (+X) at x=8
        raw.flip();

        BufferBounds bounds = DhLodOpaqueBounds.analyzeOpaqueBuffer(raw);
        assertTrue(bounds.safe());
        int minX = -27000;
        int minY = 0;
        int minZ = 36000;
        int totalQuads = bounds.quadCount();
        int totalIndices = totalQuads * 6;
        int[] first = new int[DhLodOpaqueBounds.DIR_COUNT];
        int[] count = new int[DhLodOpaqueBounds.DIR_COUNT];

        // Camera in the middle (seen UP and DOWN and NORTH and SOUTH and WEST and EAST -> merged into 1 single run!).
        int valleyAllRuns = DhLodOpaqueBounds.computeVisibleRuns(
                bounds, totalIndices, minX, minY, minZ,
                minX + 20.0, 20.0, minZ + 30.0, CullMode.MULTI, 3, first, count);
        assertEquals(1, valleyAllRuns);
        assertEquals(0, first[0]);
        assertEquals(totalIndices, count[0]);

        // Grid of world-scale camera positions checking brute-force front-facing parity on every single quad.
        Random rng = new Random(1337L);
        for (int iter = 0; iter < 500; iter++) {
            double camX = minX - 200.0 + rng.nextDouble() * 450.0;
            double camY = minY - 200.0 + rng.nextDouble() * 450.0;
            double camZ = minZ - 200.0 + rng.nextDouble() * 450.0;

            for (CullMode mode : new CullMode[]{CullMode.TRIM1, CullMode.MULTI, CullMode.MULTI_SPLIT}) {
                int runs = DhLodOpaqueBounds.computeVisibleRuns(
                        bounds, totalIndices, minX, minY, minZ,
                        camX, camY, camZ, mode, 3, first, count);
                assertTrue(runs >= 0 && runs <= DhLodOpaqueBounds.MAX_VISIBLE_RUNS,
                        "Expected 0..3 runs for mode=" + mode + ", got " + runs);

                BitSet covered = new BitSet(totalIndices);
                int prevEnd = -1;
                for (int r = 0; r < runs; r++) {
                    assertEquals(0, first[r] % 6);
                    assertEquals(0, count[r] % 6);
                    assertTrue(count[r] > 0);
                    assertTrue(first[r] >= prevEnd);
                    assertTrue(first[r] + count[r] <= totalIndices);
                    covered.set(first[r], first[r] + count[r]);
                    prevEnd = first[r] + count[r];
                }

                // Every quad whose front side could face the camera within conservative micro-offset must be covered!
                for (Segment seg : bounds.segments()) {
                    int[] n = FACE_NORMALS[seg.dir()];
                    double base = n[0] != 0 ? minX : (n[1] != 0 ? minY : minZ);
                    double cam = n[0] != 0 ? camX : (n[1] != 0 ? camY : camZ);
                    double sign = n[0] + n[1] + n[2];
                    double eps = DhLodOpaqueBounds.positionMargin(cam);
                    for (int q = seg.startQuad(); q < seg.endQuad(); q++) {
                        // A vertex on minPlane..maxPlane could face C iff signed distance (C - P)·n >= -0.01 (conservative <= +eps).
                        boolean possiblyFront = sign > 0
                                ? cam >= base + seg.minPlane() - 0.02
                                : cam <= base + seg.maxPlane() + 0.02;
                        if (possiblyFront) {
                            for (int idx = q * 6; idx < (q + 1) * 6; idx++) {
                                assertTrue(covered.get(idx), "Missing potentially front-facing quad " + q
                                        + " dir=" + seg.dir() + " eps=" + eps + " mode=" + mode);
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    void allBackFacingAndDefensiveFallbacks() {
        // Only EAST(+X) quads at x=50..60.
        ByteBuffer raw = ByteBuffer.allocate(2 * DhLodOpaqueBounds.BYTES_PER_QUAD).order(ByteOrder.nativeOrder());
        putQuad(raw, 5, 50, 10, 10, 4, 4);
        putQuad(raw, 5, 60, 10, 10, 4, 4);
        raw.flip();

        BufferBounds bounds = DhLodOpaqueBounds.analyzeOpaqueBuffer(raw);
        assertTrue(bounds.safe());
        int[] first = new int[DhLodOpaqueBounds.DIR_COUNT];
        int[] count = new int[DhLodOpaqueBounds.DIR_COUNT];

        // Camera strictly west of x=50 -> all EAST faces back-facing -> 0 runs (skip draw!).
        assertEquals(0, DhLodOpaqueBounds.computeVisibleRuns(
                bounds, 12, 0, 0, 0, 10.0, 20.0, 20.0, CullMode.MULTI, 3, first, count));
        assertEquals(0, DhLodOpaqueBounds.computeVisibleRuns(
                bounds, 12, 0, 0, 0, 10.0, 20.0, 20.0, CullMode.TRIM1, 1, first, count));

        // OFF mode or expectedIndexCount mismatch or unsafe bounds -> -1 fallback to original draw.
        assertEquals(-1, DhLodOpaqueBounds.computeVisibleRuns(
                bounds, 12, 0, 0, 0, 10.0, 20.0, 20.0, CullMode.OFF, 3, first, count));
        assertEquals(-1, DhLodOpaqueBounds.computeVisibleRuns(
                bounds, 18, 0, 0, 0, 10.0, 20.0, 20.0, CullMode.MULTI, 3, first, count));
        assertEquals(-1, DhLodOpaqueBounds.computeVisibleRuns(
                new BufferBounds(2, false, null), 12, 0, 0, 0, 10.0, 20.0, 20.0, CullMode.MULTI, 3, first, count));
        assertEquals(-1, DhLodOpaqueBounds.computeVisibleRuns(
                null, 12, 0, 0, 0, 10.0, 20.0, 20.0, CullMode.MULTI, 3, first, count));
    }
}
