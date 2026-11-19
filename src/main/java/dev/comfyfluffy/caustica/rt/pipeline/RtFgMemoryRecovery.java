package dev.comfyfluffy.caustica.rt.pipeline;

/** Suppresses repeated NGX allocation attempts while the output is still as expensive as the failed one. */
final class RtFgMemoryRecovery {
    static final int NGX_OUT_OF_GPU_MEMORY = 0xbad0000d;

    private long displayPixels;
    private long renderPixels;
    private boolean blocked;

    void updateOutput(int width, int height, int renderWidth, int renderHeight) {
        long nextDisplayPixels = (long) width * height;
        long nextRenderPixels = (long) renderWidth * renderHeight;
        if (blocked && (nextDisplayPixels > displayPixels || nextRenderPixels > renderPixels
                || (nextDisplayPixels == displayPixels && nextRenderPixels == renderPixels))) {
            return;
        }
        displayPixels = nextDisplayPixels;
        renderPixels = nextRenderPixels;
        blocked = false;
    }

    boolean onSetupFailure(int result) {
        if (result != NGX_OUT_OF_GPU_MEMORY || displayPixels <= 0 || renderPixels <= 0) return false;
        blocked = true;
        return true;
    }

    boolean blocked() {
        return blocked;
    }

    void reset() {
        displayPixels = 0;
        renderPixels = 0;
        blocked = false;
    }
}
