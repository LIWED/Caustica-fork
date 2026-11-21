package dev.comfyfluffy.caustica.rt;

/** Estimates the interval between distinct frames before dividing it into generation slots. */
final class RtFrameCadence {
    private static final long MAX_CONTINUOUS_FRAME_NS = 200_000_000L;

    private long swapchain;
    private long previousFrameTime;
    private long previousInterval;

    long spacing(long currentSwapchain, long frameTime, int generatedCount) {
        if (generatedCount == 0) {
            swapchain = 0L;
            previousInterval = 0L;
            return 0L;
        }
        if (swapchain != currentSwapchain) {
            swapchain = currentSwapchain;
            previousFrameTime = frameTime;
            previousInterval = 0L;
            return 0L;
        }
        long interval = frameTime - previousFrameTime;
        previousFrameTime = frameTime;
        if (interval <= 0L || interval > MAX_CONTINUOUS_FRAME_NS) {
            previousInterval = 0L;
            return 0L;
        }
        // A single long frame should not impose its delay on the next group.
        long recentInterval = previousInterval == 0L ? interval : Math.min(interval, previousInterval);
        previousInterval = interval;
        return recentInterval / (generatedCount + 1L);
    }
}
