package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.*;

final class RtGpuTimingOptionsTest {
    @Test void disabledDiagnosticsRecordNothingAndNeedNoQueryPool() {
        var off = new RtGpuTimingOptions(false, false);
        assertFalse(off.enabled());
        for (int stage = -1; stage <= RtGpuTimingOptions.STAGE_COUNT; stage++) assertFalse(off.records(stage));
    }

    @Test void rawAndStageMeasurementsCanBeIsolatedInEitherDirection() {
        var raw = new RtGpuTimingOptions(true, false);
        var stages = new RtGpuTimingOptions(false, true);
        assertTrue(raw.enabled());
        assertTrue(stages.enabled());
        for (int stage = 0; stage < RtGpuTimingOptions.STAGE_COUNT; stage++) {
            assertEquals(stage < 2, raw.records(stage));
            assertEquals(stage >= 2, stages.records(stage));
        }
        for (var options : new RtGpuTimingOptions[] {raw, stages, new RtGpuTimingOptions(true, true)}) {
            assertFalse(options.records(-1));
            assertFalse(options.records(RtGpuTimingOptions.STAGE_COUNT));
            assertFalse(options.records(Integer.MIN_VALUE));
            assertFalse(options.records(Integer.MAX_VALUE));
        }
    }

    @Test void missingOrMalformedMarkerDefaultsOffAndOverridesRemainIndependent() {
        var marker = new Properties();
        assertEquals(new RtGpuTimingOptions(false, false), RtGpuTimingOptions.from(marker, null, null));
        marker.setProperty("gpuRawTiming", "${gpuRawTiming}");
        marker.setProperty("gpuStageTiming", "${gpuStageTiming}");
        assertFalse(RtGpuTimingOptions.from(marker, null, null).enabled());
        marker.setProperty("gpuRawTiming", "true");
        marker.setProperty("gpuStageTiming", "true");
        assertEquals(new RtGpuTimingOptions(false, true), RtGpuTimingOptions.from(marker, "false", null));
        assertEquals(new RtGpuTimingOptions(true, false), RtGpuTimingOptions.from(marker, null, "false"));
        assertEquals(new RtGpuTimingOptions(false, true), RtGpuTimingOptions.from(new Properties(), null, "true"));
    }
}
