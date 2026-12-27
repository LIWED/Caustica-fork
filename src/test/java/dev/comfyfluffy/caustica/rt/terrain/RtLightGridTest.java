package dev.comfyfluffy.caustica.rt.terrain;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

final class RtLightGridTest {
    @Test
    void materializesTheFullFiveCubedNeighborhoodWithoutUnlitResidencyInput() {
        List<RtLightGrid.SectionLights> sections = List.of(
                new RtLightGrid.SectionLights(7, 2, 0, 0, 0, 3.0));

        RtLightGrid.Data data = RtLightGrid.build(sections, 0, 0, 0, () -> false);

        assertEquals(125, data.populatedCells());
        assertEquals(-32, data.originX());
        assertEquals(5, data.dimX());
        assertEquals(125, data.cellCounts().length);
        assertEquals(125, Arrays.stream(data.cellCounts()).sum());
        assertEquals(125, data.spanFirstLights().length);
        for (int firstLight : data.spanFirstLights()) assertEquals(7, firstLight);
        for (int count : data.spanLightCounts()) assertEquals(2, count);
        for (float accept : data.spanAccept()) assertEquals(1f, accept, 0f);
        assertEquals(125L * 8L, data.cellBytes());
        assertEquals(125L * 16L, data.spanBytes());

        RtLightGridManager.PooledCells pooled = RtLightGridManager.selectPooledCells(
                data, RtLightGridManager.MAX_POOLED_CELLS);
        assertEquals(125, pooled.poolSpans().length);
        for (int i = 0; i < data.cellCounts().length; i++) {
            int packed = pooled.packedCells()[i];
            assertEquals(RtLightGridManager.LIGHT_CELL_POOLED_BIT | i, packed);
            assertEquals((data.cellOffsets()[i] & 0x00ff_ffff) | (data.cellCounts()[i] << 24),
                    pooled.poolSpans()[i]);
        }
    }

    @Test
    void encodesSingleLightCellsDirectlyWithoutAllocatingPoolSlots() {
        List<RtLightGrid.SectionLights> sections = List.of(
                new RtLightGrid.SectionLights(7, 1, 0, 0, 0, 3.0));
        RtLightGrid.Data data = RtLightGrid.build(sections, 0, 0, 0, () -> false);

        RtLightGridManager.PooledCells pooled = RtLightGridManager.selectPooledCells(
                data, RtLightGridManager.MAX_POOLED_CELLS);
        assertEquals(0, pooled.poolSpans().length);
        int expected = RtLightGridManager.LIGHT_CELL_POOLED_BIT
                | RtLightGridManager.LIGHT_CELL_SINGLE_BIT | 7;
        for (int i = 0; i < data.cellCounts().length; i++) {
            assertEquals(expected, pooled.packedCells()[i]);
        }
    }

    @Test
    void pooledCellSelectionPrioritizesHighestWeightCellsWhenCapped() {
        List<RtLightGrid.SectionLights> sections = List.of(
                new RtLightGrid.SectionLights(0, 2, 0, 0, 0, 100.0),
                new RtLightGrid.SectionLights(2, 2, 2, 0, 0, 1.0));
        RtLightGrid.Data data = RtLightGrid.build(sections, 0, 0, 0, () -> false);

        RtLightGridManager.PooledCells pooled = RtLightGridManager.selectPooledCells(data, 4);
        assertEquals(4, pooled.poolSpans().length);
        int selected = 0;
        double maxSelectedInvWeight = 0.0;
        double minUnselectedInvWeight = Double.POSITIVE_INFINITY;
        int modeMask = RtLightGridManager.LIGHT_CELL_POOLED_BIT
                | RtLightGridManager.LIGHT_CELL_SINGLE_BIT;
        for (int i = 0; i < data.cellCounts().length; i++) {
            if (data.cellCounts()[i] == 0) continue;
            if ((pooled.packedCells()[i] & modeMask) == RtLightGridManager.LIGHT_CELL_POOLED_BIT) {
                selected++;
                maxSelectedInvWeight = Math.max(maxSelectedInvWeight, data.cellInvWeightSums()[i]);
            } else {
                minUnselectedInvWeight = Math.min(minUnselectedInvWeight, data.cellInvWeightSums()[i]);
            }
        }
        assertEquals(4, selected);
        assertEquals(true, maxSelectedInvWeight <= minUnselectedInvWeight);
    }

    @Test
    void retainsEveryCandidateBeyondTheOldLimit() {
        RtLightGrid.Data data = RtLightGrid.build(
                List.of(new RtLightGrid.SectionLights(7, 1, 0, 0, 0, 96.0)), 0, 0, 0, () -> false);

        assertEquals(1, data.cellCounts()[0]);
        assertEquals(125, data.spanFirstLights().length);
        assertEquals(7, data.spanFirstLights()[0]);
        assertEquals(125, data.representedSections());
    }

    @Test
    void aliasColumnsReconstructExactSectionAndGlobalProbabilities() {
        RtLightGrid.Data data = RtLightGrid.build(List.of(
                new RtLightGrid.SectionLights(4, 1, 0, 0, 0, 1.0),
                new RtLightGrid.SectionLights(8, 1, 1, 0, 0, 3.0)), 0, 0, 0, () -> false);
        int x = -data.originX() / 16;
        int y = -data.originY() / 16;
        int z = -data.originZ() / 16;
        int cell = (z * data.dimY() + y) * data.dimX() + x;
        int first = data.cellOffsets()[cell];
        int count = data.cellCounts()[cell];

        assertEquals(2, count);
        // Same-section (0,0,0) has weight 1.0 / 0.0625 = 16.0; neighbor (1,0,0) has weight 3.0 / 1.0 = 3.0.
        assertEquals(1.0f / 19.0f, data.cellInvWeightSums()[cell], 1.0e-6f);
        assertEquals(16.0 / 19.0, aliasProbability(data, first, count, 4), 1.0e-6);
        assertEquals(3.0 / 19.0, aliasProbability(data, first, count, 8), 1.0e-6);
    }

    @Test
    void skipsGridWhenThereAreNoLights() {
        assertNull(RtLightGrid.build(List.of(new RtLightGrid.SectionLights(0, 1, 0, 0, 0, 0.0)),
                0, 0, 0, () -> false));
    }

    private static double aliasProbability(RtLightGrid.Data data, int first, int count,
                                           int targetFirstLight) {
        double probability = 0.0;
        for (int column = 0; column < count; column++) {
            int span = first + column;
            if (data.spanFirstLights()[span] == targetFirstLight) {
                probability += data.spanAccept()[span] / count;
            }
            if (data.spanAliasFirstLights()[span] == targetFirstLight) {
                probability += (1.0 - data.spanAccept()[span]) / count;
            }
        }
        return probability;
    }
}
