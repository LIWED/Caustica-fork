package dev.comfyfluffy.caustica.rt.pipeline;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RtCloudProfilesTest {
    private final byte[] table = RtCloudProfiles.generate();

    private int at(int height, int radius, int channel) {
        return Byte.toUnsignedInt(table[4 * (radius * RtCloudProfiles.SIZE + height) + channel]);
    }

    @Test
    void boundedCrossSectionsCloseAtTheEdgesAndNeverGrowRadially() {
        assertEquals(128 * 128 * 4, table.length);
        assertArrayEquals(table, RtCloudProfiles.generate());
        for (int c = 0; c < 3; c++) {
            for (int x = 0; x < 128; x++) {
                assertEquals(0, at(0, x, c));
                assertEquals(0, at(127, x, c));
                assertEquals(0, at(x, 127, c));
                for (int r = 1; r < 128; r++) {
                    assertTrue(at(x, r, c) <= at(x, r - 1, c));
                }
            }
        }
    }

    @Test
    void concentratedTowerAndSpreadingStormHaveDistinctShoulders() {
        assertTrue(at(105, 30, 1) > at(105, 30, 0));
        assertTrue(at(105, 90, 2) > at(105, 90, 1));
        assertTrue(at(105, 90, 2) > at(65, 90, 2));
        assertTrue(at(90, 82, 3) > at(90, 10, 3));
        assertTrue(at(90, 82, 3) > at(8, 82, 3));
    }
}
