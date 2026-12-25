package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtNightLightingTest {
    @Test
    void sunsetCompensationFadesBeforeNightAndLeavesDawnAndRainAlone() {
        for (float height : new float[]{-0.30f, -0.205f, 0.55f, 1f})
            assertEquals(0f, RtNightLighting.sunsetStops(-1, height, 0));
        assertEquals(0f, RtNightLighting.sunsetStops(1, 0.07f, 0));
        assertEquals(0f, RtNightLighting.sunsetStops(-1, 0.07f, 1));
        assertEquals(0f, RtNightLighting.sunsetStops(-1, Float.NaN, 0));
        float previous = 0;
        for (int i = 0; i <= 900; i++) {
            float current = RtNightLighting.sunsetStops(-1, 0.6f - i * 0.001f, 0);
            // The sun moves by at most 0.0003 per tick through this interval.
            assertTrue(current >= 0 && current < 2 && Math.abs(current - previous) < 0.041f);
            previous = current;
        }
        assertTrue(RtNightLighting.sunsetStops(-1, 0.067f, 0) > 0.6f);
        assertTrue(RtNightLighting.sunsetStops(-1, -0.01f, 0)
                > RtNightLighting.sunsetStops(-1, 0.01f, 0) + 0.08f);
        assertTrue(RtNightLighting.sunsetStops(-1, -0.045f, 0) > 1.0f);
    }

    @Test
    void daytimeKeepsConfiguredCeilingAndNightGainIsReduced() {
        assertEquals(4.0f, RtNightLighting.exposureCeiling(-1.5f, 4.0f, 1.0f));
        assertEquals(4.0f, RtNightLighting.exposureCeiling(-1.5f, 4.0f, 0.0f));
        assertEquals(2.75f, RtNightLighting.exposureCeiling(-1.5f, 4.0f, -1.0f));
        assertEquals(Math.pow(2, -0.75), Math.pow(2, RtNightLighting.exposureCeiling(-1.5f,4f,-1f) - 3.5f), 1e-6);
    }

    @Test
    void twilightChangesContinuouslyAndNeverRaisesTheConfiguredCeiling() {
        float previous = 4.0f;
        for (int i = 0; i <= 1000; i++) {
            float height = 0.1f - i * 0.0004f;
            float current = RtNightLighting.exposureCeiling(-1.5f, 4.0f, height);
            assertTrue(current >= 2.75f && current <= previous);
            assertTrue(previous - current < 0.004f);
            previous = current;
        }
    }

    @Test
    void combinedAutoCeilingNeverReboundsAfterSunset() {
        for (float rain : new float[]{0, .5f, 1}) {
            for (float access : new float[]{0, .5f, 1}) {
                float previous = 4;
                for (int tick = 0; tick <= 1200; tick++) {
                    float height = -tick * .00025f;
                    float ceiling = RtNightLighting.exposureCeiling(-1.5f,4f,height)
                            - access * RtNightLighting.sunsetStops(-1,height,rain);
                    assertTrue(ceiling <= previous + 1e-6f);
                    if (tick > 0) assertTrue(previous - ceiling < .003f);
                    previous = ceiling;
                }
            }
        }
    }

    @Test
    void discCrossingDampsMeterOnlyAndLeavesDarkInteriorsAlone() {
        assertEquals(0f, RtNightLighting.meterStops(0, -.015f));
        assertEquals(1f, RtNightLighting.meterStops(1, .05f));
        assertEquals(1f, RtNightLighting.meterStops(1, -.10f));
        assertTrue(RtNightLighting.meterStops(1, -.019f) > 1.4f);
        float previous = 0;
        for (int tick = 0; tick <= 3200; tick++) {
            float y = .55f - tick * .00025f;
            float limit = RtNightLighting.sunsetStops(-1, y, 0);
            float meter = RtNightLighting.meterStops(limit, y);
            assertTrue(meter >= limit && meter < 1.8f && Math.abs(meter - previous) < .01f);
            previous = meter;
        }
    }

    @Test
    void respectsNarrowExposureRangesAndMissingCelestialData() {
        assertEquals(3.8f, RtNightLighting.exposureCeiling(3.8f, 4.0f, -1.0f));
        assertEquals(4.0f, RtNightLighting.exposureCeiling(4.0f, 4.0f, -1.0f));
        assertEquals(-3.25f, RtNightLighting.exposureCeiling(-4.0f, -2.0f, -1.0f));
        assertEquals(4.0f, RtNightLighting.exposureCeiling(-1.5f, 4.0f, Float.NaN));
        assertEquals(4.0f, RtNightLighting.exposureCeiling(-1.5f, 4.0f, Float.NEGATIVE_INFINITY));
    }
}
