package dev.comfyfluffy.caustica.rt.pipeline;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class RtCloudTowerTest {
    @Test
    void compressedRadiusNeverExceedsAnyChildOrSkipsBlendTexels() {
        byte[] atlas = RtCloudTower.load();
        byte[] distances = RtCloudTower.loadClearance();
        assertNotNull(atlas);
        assertNotNull(distances);
        int size = RtCloudTower.VOXELS;
        for (int i = 0; i < RtCloudTower.MODELS; i++) {
            checkBounds(Arrays.copyOfRange(atlas, i*size*4, (i+1)*size*4),
                        Arrays.copyOfRange(distances, i*size/8, (i+1)*size/8));
        }
    }

    private static void checkBounds(byte[] model, byte[] encoded) {
        float[] bounds = RtCloudTower.clearance(model);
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
        byte[] atlas = RtCloudTower.load();
        assertNotNull(atlas);
        int size = RtCloudTower.VOXELS * 4;
        for (int kind = 0; kind < RtCloudTower.MODELS; kind++) {
            byte[] model = Arrays.copyOfRange(atlas,kind*size,(kind+1)*size);
            assertArrayEquals(kind == 0 ? RtCloudTower.bake() : RtCloudFluid.bake(kind), model);
            checkShape(model, kind);
        }
    }

    private static void checkShape(byte[] model, int kind) {
        int middle = 0, crown = 0;
        int solid = 0;
        for (int k = 0; k < 64; k++) for (int j = 0; j < 128; j++) for (int i = 0; i < 128; i++) {
            int n = ((k*128 + j)*128 + i)*4;
            if (k == 0 || k == 63 || i == 0 || i == 127 || j == 0 || j == 127)
                assertEquals(0, model[n+3]);
            if ((kind == 0 || kind == 2) && k == 27 && j == 64 && i >= 20 && i < 108) {
                assertEquals(0, model[n]);
                assertEquals(255, model[n+3] & 255);
            }
            if ((model[n] & 255) > 128) {
                solid++;
                if (k >= 24 && k < 32) middle++;
                if (k >= 44 && k < 52) crown++;
            }
        }
        assertTrue(solid > 20000 && solid < 500000, "unexpected occupancy for model " + kind);
        if (kind == 1) assertEquals(0, crown);
        if (kind == 2) assertTrue(crown > 5000);
        if (kind == 3) assertTrue(crown > 2*middle);
    }
}
