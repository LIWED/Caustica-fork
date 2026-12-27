package dev.comfyfluffy.caustica.rt.terrain;

import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RainHeightPatchTest {
    @Test void negativeCornerIncludesOppositeEdgesAcrossFourChunks() {
        var edits = new DirtySectionBatch(true);
        edits.add(-16, -63, 0, -16, 319, 0);
        assertEquals(1, edits.rainPatch(RtTerrain.sectionKey(-2, 0, -1)).size());
        assertEquals(2, edits.rainPatch(RtTerrain.sectionKey(-1, 0, -1)).size());
        assertEquals(2, edits.rainPatch(RtTerrain.sectionKey(-2, 0, 0)).size());
        assertEquals(4, edits.rainPatch(RtTerrain.sectionKey(-1, 0, 0)).size());
        var corner = edits.rainPatch(RtTerrain.sectionKey(-2, 0, -1));
        assertEquals(1, corner.refresh(new int[256], (x, z) -> 1)[255]);
    }

    @Test void pendingDrainsUnionWithoutMutatingPublishedTables() {
        var edits = new DirtySectionBatch(true);
        edits.add(4, 0, 4, 4, 0, 4);
        RainHeightPatch first = edits.rainPatch(0);
        edits.clear();
        assertNull(edits.rainPatch(0));
        edits.add(10, 20, 10, 10, 20, 10);
        first.include(edits.rainPatch(0));
        first.include(edits.rainPatch(0));
        int[] old = new int[256];
        old[0] = 77;
        int[] next = first.refresh(old, (x, z) -> x - 2 * z);
        assertEquals(18, first.size());
        assertEquals(77, next[0]);
        assertEquals(-4, next[68]);
        assertEquals(-10, next[170]);
        assertEquals(0, old[68]);
        assertEquals(0, old[170]);
    }

    @Test void fullChunkEditRescansAllColumns() {
        var batch = new DirtySectionBatch(false);
        batch.add(0, 42, 0, 15, 42, 15);
        assertEquals(256, batch.rainPatch(0).size());
    }

    @Test void randomEditsMatchBruteForceWithAndWithoutGrouping() {
        var random = new Random(527);
        for (int trial = 0; trial < 100; trial++) {
            var batch = new DirtySectionBatch(trial % 2 == 0);
            int[] expected = new int[256];
            for (int i = 0; i < 10; i++) {
                int x = random.nextInt(32) - 8, z = random.nextInt(32) - 8;
                int x2 = x + random.nextInt(10), z2 = z + random.nextInt(10);
                batch.add(x, -2, z, x2, 26, z2);
                for (int j = 0; j < 256; j++) {
                    int lx = j % 16, lz = j / 16;
                    if (lx >= x - 1 && lx <= x2 + 1 && lz >= z - 1 && lz <= z2 + 1) expected[j] = j + 1;
                }
            }
            var patch = batch.rainPatch(0);
            assertArrayEquals(expected, patch == null ? new int[256] :
                    patch.refresh(new int[256], (x, z) -> x + 16 * z + 1));
        }
    }
}
