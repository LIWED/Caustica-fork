package dev.comfyfluffy.caustica.rt.pipeline;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RtCloudTowerTest {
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
