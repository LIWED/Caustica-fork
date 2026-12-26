package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RtCloudClockTest {
    @Test
    void oldWorldAdvancesOnEveryRenderedFrameIncludingAcrossTheHour() {
        Object world;
        RtCloudClock clock = new RtCloudClock();
        for (long first : new long[]{121056298L, 72000L * 2000 - 2, 1L << 36}) {
            world = new Object();
            float previous = clock.seconds(world, first, 0, 0);
            for (int frame = 1; frame <= 120; frame++) {
                long tick = first + frame/3;
                float t = clock.seconds(world, tick, (frame%3)/3f, 1f/3);
                assertEquals(1f/60f, t-previous, .0003f);
                previous = t;
            }
            assertEquals(previous, clock.seconds(world, first+40, 0, 0));
        }
        assertEquals(0, clock.seconds(null, 0, 0, 0));
    }

    @Test
    void correctsObservedClockSyncWithoutAnimatingFrozenFrames() {
        var world = new Object();
        var clock = new RtCloudClock();
        float t = clock.seconds(world, 121057457, .82f, .40f);
        float next = clock.seconds(world, 121057459, .24f, .42f);
        assertEquals(.021f, next - t, .0003f);
        t = clock.seconds(world, 121057519, .20f, .42f);
        next = clock.seconds(world, 121057518, .62f, .42f);
        assertEquals(.021f, next - t, .0003f);
        assertEquals(next, clock.seconds(world, 121057518, .62f, .42f));
        float freeze = clock.seconds(world, 121057519, 1f, .42f);
        assertEquals(freeze, clock.seconds(world, 121057519, 1f, .4f));
    }
}
