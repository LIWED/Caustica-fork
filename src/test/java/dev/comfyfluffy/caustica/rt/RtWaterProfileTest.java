package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RtWaterProfileTest {
    @Test void liteOnlyRunsTheRequestedHpWaterPasses() {
        for (boolean waves : new boolean[]{false, true}) {
            for (int caustics = 0; caustics <= 2; caustics++) {
                var lite = RtWaterProfile.resolve(2, waves, caustics);
                assertEquals(waves, lite.ripples());
                assertEquals(caustics, lite.caustics());
                assertEquals(waves || caustics == 1, lite.needsHpWater());
                assertEquals(new RtWaterProfile(0, false, 2), RtWaterProfile.resolve(0, waves, caustics));
                assertEquals(new RtWaterProfile(1, true, 1), RtWaterProfile.resolve(1, waves, caustics));
            }
        }
    }
}
