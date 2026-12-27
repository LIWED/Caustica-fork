package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RtFgPresentGuardTest {
    private static final long MS = 1_000_000L;

    @Test void sustainedIhouWaitsRestoreSleepUntilSwapchainReset() {
        var guard = new RtFgPresentGuard();
        long end = 0;
        for (int i = 0; i < 4; i++) {
            assertFalse(guard.observe(end += 78 * MS, 38 * MS, true));
        }
        assertTrue(guard.observe(end += 78 * MS, 38 * MS, true));
        assertTrue(guard.restoreSleep());
        // A successful recovery must not immediately switch back and start oscillating.
        for (int i = 0; i < 30; i++) {
            assertFalse(guard.observe(end += 44 * MS, 220_000L, true));
            assertTrue(guard.restoreSleep());
        }
        guard.reset();
        assertFalse(guard.restoreSleep());
        assertFalse(guard.observe(end + 78 * MS, 38 * MS, true));
    }

    @Test void healthyPacingAndIsolatedHitchesKeepTheExistingPath() {
        var guard = new RtFgPresentGuard();
        long end = 0;
        for (int i = 0; i < 60; i++) {
            long wait = i % 4 == 0 ? 38 * MS : 200_000L;
            assertFalse(guard.observe(end += 40 * MS + wait, wait, true));
        }
        for (int i = 0; i < 20; i++) {
            assertFalse(guard.observe(end += 100 * MS, 12 * MS, true));
        }
        assertFalse(guard.restoreSleep());
    }

    @Test void unpacedPresentsAndLongGapsDoNotJoinTwoShortBursts() {
        var guard = new RtFgPresentGuard();
        long end = 0;
        for (int burst = 0; burst < 6; burst++) {
            for (int i = 0; i < 4; i++) {
                assertFalse(guard.observe(end += 60 * MS, 30 * MS, true));
            }
            if (burst % 2 == 0) {
                assertFalse(guard.observe(end += 60 * MS, 30 * MS, false));
            } else {
                end += 500 * MS;
            }
        }
        assertFalse(guard.restoreSleep());
    }
}
