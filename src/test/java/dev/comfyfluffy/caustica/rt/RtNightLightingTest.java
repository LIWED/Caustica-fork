package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtNightLightingTest {
    @Test
    void sunsetCompensationFadesBeforeNightAndLeavesDawnAndRainAlone() {
        for (float height : new float[]{-0.2f, -0.06f, 0.55f, 1f})
            assertEquals(0f, RtNightLighting.sunsetStops(-1, height, 0));
        assertEquals(0f, RtNightLighting.sunsetStops(1, 0.07f, 0));
        assertEquals(0f, RtNightLighting.sunsetStops(-1, 0.07f, 1));
        assertEquals(0f, RtNightLighting.sunsetStops(-1, Float.NaN, 0));
        float previous = 0;
        for (int i = 0; i <= 700; i++) {
            float current = RtNightLighting.sunsetStops(-1, 0.6f - i * 0.001f, 0);
            // The sun moves by at most 0.0003 per tick through this interval.
            assertTrue(current >= 0 && current < 2 && Math.abs(current - previous) < 0.041f);
            previous = current;
        }
        assertTrue(RtNightLighting.sunsetStops(-1, 0.067f, 0) > 1.4f);
    }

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
