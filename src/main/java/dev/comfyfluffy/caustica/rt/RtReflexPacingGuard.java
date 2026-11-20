package dev.comfyfluffy.caustica.rt;

/** Detect sustained, frame-dominating waits while the driver is pacing without a configured cap. */
final class RtReflexPacingGuard {
    private static final long LONG_WAIT_NS = 40_000_000L;
    private static final int REQUIRED_CONSECUTIVE_WAITS = 6;

    private long previousFinish;
    private int consecutiveWaits;

    boolean observe(long start, long finish, boolean eligible) {
        if (!eligible) {
            reset();
            return false;
        }
        long wait = finish - start;
        long otherWork = previousFinish == 0L ? Long.MAX_VALUE : start - previousFinish;
        previousFinish = finish;
        if (wait >= LONG_WAIT_NS && otherWork >= 0 && otherWork <= wait + wait / 2) {
            consecutiveWaits++;
        } else {
            consecutiveWaits = 0;
        }
        return consecutiveWaits >= REQUIRED_CONSECUTIVE_WAITS;
    }

    void reset() {
        previousFinish = 0L;
        consecutiveWaits = 0;
    }
}
