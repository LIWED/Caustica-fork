package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class RtReflexPacingGuardTest {
    private static final long MS = 1_000_000L;

    @Test void repeatedLongWaitsAfterResizeFallBackToOrdinarySubmission() {
        var guard = new RtReflexPacingGuard();
        long start = MS;
        for (int frame = 0; frame < 6; frame++) {
            assertFalse(guard.observe(start, start + 61 * MS, true));
            start += 96 * MS;
        }
        assertTrue(guard.observe(start, start + 61 * MS, true));
    }

    @Test void occasionalLongWaitsAndFramesBoundElsewhereKeepPacing() {
        var guard = new RtReflexPacingGuard();
        for (int frame = 0; frame < 24; frame++) {
            long start = (1 + frame * 200) * MS;
            assertFalse(guard.observe(start, start + (frame % 2 == 0 ? 60 : 12) * MS, true));
        }
    }

    @Test void explicitCapOrInactiveWorldDoesNotAccumulateStalls() {
        var guard = new RtReflexPacingGuard();
        for (int frame = 0; frame < 12; frame++) {
            long start = (1 + frame * 96) * MS;
            assertFalse(guard.observe(start, start + 61 * MS, false));
        }
        assertFalse(guard.observe(1200 * MS, 1261 * MS, true));
    }
}
