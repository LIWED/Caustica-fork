package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtGpuTimingStateTest {
    @Test void convertsTicksAndWrapsAtTheQueuesValidBitWidth() {
        assertEquals(0.005, RtGpuTimingState.elapsedMillis(250, 4, 8, 500), 1e-12);
        assertEquals(0.000007, RtGpuTimingState.elapsedMillis(-4, 3, 64, 1), 1e-12);
        assertEquals(0.000007, RtGpuTimingState.elapsedMillis(Long.MAX_VALUE - 3,
                Long.MIN_VALUE + 3, 64, 1), 1e-12);
        assertEquals(0, RtGpuTimingState.elapsedMillis(12, 12, 36, 1));
        assertEquals(Math.scalb(1.0, 64) / 1_000_000.0,
                RtGpuTimingState.elapsedMillis(0, -1, 64, 1), 0.01);
        assertEquals(0.000001, RtGpuTimingState.elapsedMillis(Long.MAX_VALUE,
                Long.MIN_VALUE, 64, 1), 1e-12);
    }

    @Test void rejectsUnsupportedOrNonfiniteTimestampParameters() {
        for (int bits : new int[] {0, -1, 65}) {
            assertTrue(Double.isNaN(RtGpuTimingState.elapsedMillis(1, 2, bits, 1)));
        }
        for (double period : new double[] {0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertTrue(Double.isNaN(RtGpuTimingState.elapsedMillis(1, 2, 64, period)));
        }
        assertTrue(Double.isNaN(RtGpuTimingState.elapsedMillis(0, -1, 64, Double.MAX_VALUE)));
    }

    @Test void busySlotsAreSkippedUntilBothQueriesAndTheirSubmitHaveCompleted() {
        var state = new RtGpuTimingState(2);
        int first = state.reserve(), second = state.reserve();
        assertNotEquals(first, second);
        assertEquals(-1, state.reserve());
        state.end(first);
        assertFalse(state.complete(first, true, true, true)); // not accepted by the encoder yet
        assertTrue(state.submitted(first));
        // A GPU reset is only recorded: old query availability alone is unsafe.
        assertFalse(state.complete(first, false, true, true));
        assertFalse(state.complete(first, true, true, false));
        assertEquals(-1, state.reserve());
        assertTrue(state.complete(first, true, true, true));
        assertEquals(first, state.reserve());
        assertFalse(state.submitted(first)); // reused slot requires a fresh end timestamp
        assertFalse(state.complete(second, true, true, true)); // end was never recorded
    }

    @Test void teardownResetReleasesAbortedRecordingsWithoutInventingResults() {
        var state = new RtGpuTimingState(1);
        assertEquals(0, state.reserve());
        assertEquals(-1, state.reserve());
        state.reset();
        assertEquals(0, state.reserve());
        assertFalse(state.submitted(0));
        assertFalse(state.end(-1));
        assertFalse(state.end(1));
    }

    @Test void cancellationOnlyReleasesWorkThatHasNotBeenSubmitted() {
        var state = new RtGpuTimingState(1);
        int token = state.reserve();
        assertTrue(state.cancel(token));
        token = state.reserve();
        assertFalse(state.submitted(token)); // missing the end timestamp
        assertTrue(state.end(token));
        assertTrue(state.submitted(token));
        assertFalse(state.cancel(token));
        assertEquals(-1, state.reserve());
    }

    @Test void encoderSubmitFailureReleasesEndedWorkWithoutInventingACompletedSample() {
        var state = new RtGpuTimingState(1);
        int token = state.reserve();
        assertTrue(state.end(token));
        assertTrue(state.cancel(token));
        assertFalse(state.complete(token, true, true, true));
        assertFalse(state.submitted(token));
        assertEquals(token, state.reserve());
        assertFalse(state.cancel(Integer.MIN_VALUE));
        assertFalse(state.end(Integer.MAX_VALUE));
        assertFalse(state.submitted(Integer.MIN_VALUE));
        assertFalse(state.complete(Integer.MAX_VALUE, true, true, true));
    }

    @Test void emptyOrNegativePoolsAreRejectedBeforeReservation() {
        assertThrows(IllegalArgumentException.class, () -> new RtGpuTimingState(0));
        assertThrows(IllegalArgumentException.class, () -> new RtGpuTimingState(-1));
    }

    @Test void windowsExcludeInvalidSamplesFromCountsAndAggregates() {
        var window = new RtGpuTimingState.Window();
        window.add(Double.NaN);
        window.add(Double.POSITIVE_INFINITY);
        window.add(-1);
        assertEquals(0, window.count());
        assertTrue(Double.isNaN(window.mean()));
        assertEquals(0, window.max());
        window.add(0);
        window.add(2);
        window.add(4);
        assertEquals(3, window.count());
        assertEquals(2, window.mean());
        assertEquals(4, window.max());
    }
}
