package dev.comfyfluffy.caustica.rt;

/** Render-thread feedback for drivers that block present when FG skips the Reflex frame-start wait. */
final class RtFgPresentGuard {
    private static final long MIN_WAIT_NS = 8_000_000L;
    private static final long GAP_NS = 250_000_000L;
    private static final int REQUIRED_WAITS = 4;

    private long lastEnd;
    private int consecutive;
    private boolean restoreSleep;

    /** Returns true only on the transition. Keep the recovery until Reflex is reconfigured. */
    boolean observe(long end, long wait, boolean paced) {
        if (restoreSleep) return false;
        long interval = end - lastEnd;
        boolean continuous = lastEnd != 0 && interval > 0 && interval <= GAP_NS;
        lastEnd = paced ? end : 0;
        if (!paced || !continuous || wait < MIN_WAIT_NS || wait < interval / 4) {
            consecutive = 0;
            return false;
        }
        restoreSleep = ++consecutive >= REQUIRED_WAITS;
        return restoreSleep;
    }

    boolean restoreSleep() {
        return restoreSleep;
    }

    void reset() {
        lastEnd = 0;
        consecutive = 0;
        restoreSleep = false;
    }
}
