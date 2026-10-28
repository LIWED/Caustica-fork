package dev.comfyfluffy.caustica.rt.pipeline;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RtCloudHistoryTest {
    private final Object world = new Object();

    private RtCloudHistory.State state(Object level, int settings, double x, float flash, float time) {
        return new RtCloudHistory.State(level, settings, x, 80, 0, 0, 1, 0, 0, 0, flash, time);
    }

    @Test void accumulatesConsecutiveFramesButNotAfterPauseOrDisable() {
        RtCloudHistory history = new RtCloudHistory();
        assertTrue(history.update(state(world, 1, 0, 0, 0), 1, 1_000_000_000).reset());
        var frame = history.update(state(world, 1, 0.1, 0, .016f), 2, 1_016_000_000);
        assertFalse(frame.reset());
        assertEquals(.016f, frame.seconds(), 1e-6);
        assertTrue(history.update(state(world, 1, 0, 0, 1), 3, 2_000_000_000).reset());
        history.clear();
        assertTrue(history.update(state(world, 1, 0, 0, 1), 4, 2_016_000_000).reset());
    }

    @Test void worldSettingsTeleportLightningAndClockWrapDiscardHistory() {
        var changed = new RtCloudHistory.State[]{state(new Object(), 1, 0, 0, .016f),
                state(world, 2, 0, 0, .016f), state(world, 1, 5, 0, .016f),
                state(world, 1, 0, 1, .016f), state(world, 1, 0, 0, 0)};
        for (var state : changed) {
            RtCloudHistory history = new RtCloudHistory();
            history.update(state(world, 1, 0, 0, .01f), 1, 1_000_000_000);
            assertTrue(history.update(state, 2, 1_016_000_000).reset());
        }
    }

    @Test void lowFpsUsesSecondsInsteadOfFixedFrameHistory() {
        RtCloudHistory history = new RtCloudHistory();
        history.update(state(world, 1, 0, 0, 0), 1, 1_000_000_000);
        var frame = history.update(state(world, 1, 0, 0, .1f), 2, 1_100_000_000);
        assertFalse(frame.reset());
        assertEquals(.1f, frame.seconds(), 1e-6);
        double weight = Math.exp(-frame.seconds() / .16);
        assertTrue(weight < .54 && weight > .53);
    }
}
