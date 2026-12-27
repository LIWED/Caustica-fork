package dev.comfyfluffy.caustica.rt.terrain;

import net.minecraft.world.phys.shapes.Shapes;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RtStepFacesTest {
    private static final float[] X = {0, 1, 1, 0};
    private static final float[] Y = {.5f, .5f, .5f, .5f};
    private static final float[] Z = {0, 0, 1, 1};

    @Test void joinedSlabsDropBothInternalFacesButKeepSingleTreads() {
        int full = RtStepFaces.occupancy(Shapes.block());
        assertEquals(15, RtStepFaces.hidden(full, X, Y, Z));
        assertEquals(15, RtStepFaces.hidden(full, Z, Y, X));
        assertEquals(0, RtStepFaces.hidden(full, X, new float[4], Z));
        assertEquals(0, RtStepFaces.hidden(RtStepFaces.occupancy(Shapes.box(0,0,0,1,.5,1)), X, Y, Z));
    }

    @Test void allStairFootprintsHaveOnlyTheExposedTreadInBothOrientations() {
        for (int shape = 1; shape < 15; shape++) {
            int occupied = 0;
            for (int i = 0; i < 4; i++) {
                if ((shape & (1 << i)) != 0) occupied |= 1 << ((int)X[i] + 4*(int)Z[i]);
            }
            assertEquals(shape, RtStepFaces.hidden(0x33 | (occupied << 2), X, Y, Z));
            assertEquals(shape, RtStepFaces.hidden(0xcc | occupied, X, Y, Z));
        }
    }

    @Test void interiorRisersAreClippedButCustomBevelsAreLeftAlone() {
        assertEquals(3, RtStepFaces.hidden(0x0f, Y, X, Z));
        assertEquals(0, RtStepFaces.hidden(255, X, new float[]{.5f,.5f,.4f,.4f}, Z));
        assertEquals(0, RtStepFaces.hidden(255, new float[]{0,.72f,.72f,0}, Y, Z));
    }
}
