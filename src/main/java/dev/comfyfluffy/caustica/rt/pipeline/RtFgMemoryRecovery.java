package dev.comfyfluffy.caustica.rt.pipeline;

/** Limits native FG reconstruction after the allocator has reported an out-of-memory error. */
final class RtFgMemoryRecovery {
    static final int NGX_OUT_OF_GPU_MEMORY = 0xbad0000d;

    private long displayPixels;
    private long renderPixels;
    private long failedDisplayPixels;
    private long failedRenderPixels;
    private boolean retryUsed;

    void updateOutput(int width, int height, int renderWidth, int renderHeight) {
        displayPixels = (long) width * height;
        renderPixels = (long) renderWidth * renderHeight;
    }

    boolean canCreate() {
        if (failedDisplayPixels == 0) return true;
        return !retryUsed && displayPixels > 0 && renderPixels > 0
                && displayPixels <= failedDisplayPixels / 2 && renderPixels <= failedRenderPixels;
    }

    boolean beginCreate() {
        if (!canCreate()) return false;
        if (failedDisplayPixels != 0) retryUsed = true;
        return true;
    }

    boolean onSetupFailure(int result) {
        if (result != NGX_OUT_OF_GPU_MEMORY || displayPixels <= 0 || renderPixels <= 0) return false;
        if (failedDisplayPixels == 0) {
            failedDisplayPixels = displayPixels;
            failedRenderPixels = renderPixels;
        }
        return true;
    }

    boolean retryUsed() {
        return retryUsed;
    }

    void reset() {
        displayPixels = 0;
        renderPixels = 0;
        failedDisplayPixels = 0;
        failedRenderPixels = 0;
        retryUsed = false;
    }
}
