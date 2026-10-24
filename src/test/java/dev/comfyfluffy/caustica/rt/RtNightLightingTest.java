package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtNightLightingTest {
    @Test
    void daytimeKeepsTheConfiguredCeilingAndNightHasHalfAStopLessGain() {
        assertEquals(4.0f, RtNightLighting.exposureCeiling(-1.5f, 4.0f, 1.0f));
        assertEquals(4.0f, RtNightLighting.exposureCeiling(-1.5f, 4.0f, 0.0f));
        assertEquals(3.5f, RtNightLighting.exposureCeiling(-1.5f, 4.0f, -1.0f));
        assertEquals(Math.sqrt(0.5), Math.pow(2.0, 3.5) / Math.pow(2.0, 4.0), 1e-6);
    }

    @Test
    void twilightChangesContinuouslyAndNeverRaisesTheConfiguredCeiling() {
        float previous = 4.0f;
        for (int i = 0; i <= 1000; i++) {
            float height = 0.1f - i * 0.0004f;
            float current = RtNightLighting.exposureCeiling(-1.5f, 4.0f, height);
            assertTrue(current >= 3.5f && current <= previous);
            assertTrue(previous - current < 0.002f);
            previous = current;
        }
    }

    @Test
    void respectsNarrowExposureRangesAndMissingCelestialData() {
        assertEquals(3.8f, RtNightLighting.exposureCeiling(3.8f, 4.0f, -1.0f));
        assertEquals(4.0f, RtNightLighting.exposureCeiling(4.0f, 4.0f, -1.0f));
        assertEquals(-2.5f, RtNightLighting.exposureCeiling(-4.0f, -2.0f, -1.0f));
        assertEquals(4.0f, RtNightLighting.exposureCeiling(-1.5f, 4.0f, Float.NaN));
        assertEquals(4.0f, RtNightLighting.exposureCeiling(-1.5f, 4.0f, Float.NEGATIVE_INFINITY));
    }
}
