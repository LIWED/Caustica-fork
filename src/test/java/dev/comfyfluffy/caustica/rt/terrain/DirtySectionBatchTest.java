package dev.comfyfluffy.caustica.rt.terrain;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class DirtySectionBatchTest {
    private final DirtySectionBatch batch = new DirtySectionBatch(true);

    @Test
    void repeatedInteriorEditsTouchOneSectionUntilDrained() {
        for (int i = 0; i < 4096; i++) batch.add(2, 3, 4, 2, 3, 4);
        assertEquals(4096, batch.signals());
        assertEquals(4096, batch.visits());
        assertEquals(1, batch.sections());
        assertEquals(Set.of(Set.of(RtTerrain.sectionKey(0, 0, 0))), groups());
        batch.clear();
        assertTrue(groups().isEmpty());
        assertEquals(0, batch.signals());
        assertEquals(0, batch.visits());
        batch.add(2, 3, 4, 2, 3, 4);
        assertEquals(1, groups().size());
    }

    @Test
    void negativeCornerPreservesAllEightNeighbours() {
        batch.add(-16, -16, -16, -16, -16, -16);
        var expected = new HashSet<Long>();
        for (int x = -2; x <= -1; x++)
            for (int y = -2; y <= -1; y++)
                for (int z = -2; z <= -1; z++) expected.add(RtTerrain.sectionKey(x, y, z));
        assertEquals(Set.of(expected), groups());
    }

    @Test
    void lateBoundaryJoinsEarlierGroupsWithoutJoiningDistantEdits() {
        batch.add(0, 5, 5, 0, 5, 5);
        batch.add(32, 5, 5, 32, 5, 5);
        batch.add(161, 5, 5, 161, 5, 5);
        assertEquals(3, groups().size());
        batch.add(15, 5, 5, 15, 5, 5);
        assertEquals(Set.of(Set.of(RtTerrain.sectionKey(-1, 0, 0), 0L, 1L, 2L), Set.of(10L)), groups());
    }

    @Test
    void groupingMatchesIndependentFloodFillAcrossRandomRanges() {
        Random random = new Random(5004);
        for (int trial = 0; trial < 40; trial++) {
            batch.clear();
            Set<Set<Long>> reference = new HashSet<>();
            for (int i = 0; i < 80; i++) {
                int x = random.nextInt(160) - 80, z = random.nextInt(160) - 80;
                int end = x + random.nextInt(26);
                batch.add(x, 8, z, end, 8, z);
                var keys = new HashSet<Long>();
                for (int bx = x - 1; bx <= end + 1; bx++)
                    for (int bz = z - 1; bz <= z + 1; bz++)
                        keys.add(RtTerrain.sectionKey(Math.floorDiv(bx, 16), 0, Math.floorDiv(bz, 16)));
                reference.removeIf(group -> {
                    if (java.util.Collections.disjoint(group, keys)) return false;
                    keys.addAll(group);
                    return true;
                });
                reference.add(keys);
            }
            assertEquals(reference, groups());
        }
    }

    private Set<Set<Long>> groups() {
        Set<Set<Long>> result = new HashSet<>();
        Set<Long> visited = new HashSet<>();
        batch.forEachGroup(keys -> {
            assertFalse(keys.isEmpty());
            for (long key : keys) assertTrue(visited.add(key));
            result.add(new HashSet<>(keys));
        });
        assertEquals(batch.sections(), visited.size());
        return result;
    }
}
