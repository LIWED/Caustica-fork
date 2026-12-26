package dev.comfyfluffy.caustica.rt.pipeline;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RtCloudTowerTest {
    @Test
    void compressedRadiusNeverExceedsAnyChildOrSkipsBlendTexels() {
        byte[] model = RtCloudTower.load();
        float[] bounds = RtCloudTower.clearance(model);
        byte[] encoded = RtCloudTower.loadClearance();
        assertArrayEquals(RtCloudTower.compress(bounds), encoded);
        int positive = 0;
        for (int k = 0; k < 64; k++) for (int j = 0; j < 128; j++) for (int i = 0; i < 128; i++) {
            int n = (k*128 + j)*128 + i;
            int r = encoded[((k/2)*64 + j/2)*64 + i/2] & 255;
            assertTrue(r <= bounds[n]);
            if (model[n*4] != 0 || (model[n*4+3] & 255) != 255) assertEquals(0,r);
            if (r > 0) positive++;
        }
        assertTrue(positive > 1000);
    }

    @Test
    void packedModelHasASealedGuardAndAnOpenFlightPath() {
        byte[] model = RtCloudTower.load();
        assertNotNull(model);
        assertArrayEquals(RtCloudTower.bake(), model);
        int solid = 0;
        for (int k = 0; k < 64; k++) for (int j = 0; j < 128; j++) for (int i = 0; i < 128; i++) {
            int n = ((k*128 + j)*128 + i)*4;
            if (k == 0 || k == 63 || i == 0 || i == 127 || j == 0 || j == 127)
                assertEquals(0, model[n+3]);
            if (k == 27 && j == 64 && i >= 20 && i < 108) {
                assertEquals(0, model[n]);
                assertEquals(255, model[n+3] & 255);
            }
            if ((model[n] & 255) > 128) solid++;
        }
        assertTrue(solid > 50000 && solid < 500000);
    }
}
