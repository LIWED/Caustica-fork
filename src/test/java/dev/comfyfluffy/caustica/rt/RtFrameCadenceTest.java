package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class RtFrameCadenceTest {
    private static final long MS = 1_000_000L;

    @Test
    void spacesGeneratedAndRealFramesAcrossTheMeasuredFramePeriod() {
        var cadence = new RtFrameCadence();
        assertEquals(0L, cadence.spacing(1L, 0L, 1));
        assertEquals(41 * MS, cadence.spacing(1L, 82 * MS, 1));
        assertEquals(41 * MS, cadence.spacing(1L, 164 * MS, 1));

        var multiFrame = new RtFrameCadence();
        assertEquals(0L, multiFrame.spacing(1L, 0L, 3));
        assertEquals(5 * MS, multiFrame.spacing(1L, 20 * MS, 3));
    }

    @Test
    void keepsOneLateFrameFromStretchingAdjacentGroups() {
        var cadence = new RtFrameCadence();
        cadence.spacing(1L, 0L, 1);
        assertEquals(6 * MS, cadence.spacing(1L, 12 * MS, 1));
        assertEquals(6 * MS, cadence.spacing(1L, 84 * MS, 1));
        assertEquals(6 * MS, cadence.spacing(1L, 96 * MS, 1));
    }

    @Test
    void startsFreshAfterSwapchainChangesNoGeneratedFramesAndPauses() {
        var cadence = new RtFrameCadence();
        cadence.spacing(1L, 0L, 1);
        assertEquals(6 * MS, cadence.spacing(1L, 12 * MS, 1));
        assertEquals(0L, cadence.spacing(2L, 24 * MS, 1));
        assertEquals(6 * MS, cadence.spacing(2L, 36 * MS, 1));
        assertEquals(0L, cadence.spacing(2L, 48 * MS, 0));
        assertEquals(0L, cadence.spacing(2L, 60 * MS, 1));
        assertEquals(0L, cadence.spacing(2L, 1000 * MS, 1));
        assertEquals(6 * MS, cadence.spacing(2L, 1012 * MS, 1));
    }
}
