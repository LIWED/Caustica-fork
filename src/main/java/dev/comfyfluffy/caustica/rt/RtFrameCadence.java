package dev.comfyfluffy.caustica.rt;

import java.util.Arrays;

/**
 * Estimates a safe, smooth inter-slot presentation spacing for DLSS-FG frame groups
 * (e.g. generated frame followed by real frame in 2× FG).
 *
 * <p>Key design invariants to prevent the 3-image starvation / sawtooth feedback loop observed
 * in earlier naive pacing attempts:
 * <ul>
 *   <li><b>Spike immunity</b>: a 5-sample sliding median rejects single-frame hitches so one slow
 *       chunk upload never inflates spacing for subsequent groups.</li>
 *   <li><b>Fast speedup tracking</b>: capping the median against the max of the last 2 intervals
 *       plus asymmetric EMA ({@code alphaDown=0.55} vs {@code alphaUp=0.30}) shrinks spacing within
 *       2 frames when FPS jumps up, preventing swapchain queue buildup.</li>
 *   <li><b>Conservative headroom</b>: requests {@code 94%} of {@code T / (generatedCount + 1)}
 *       ({@code 0.47 * T} for 2× FG) so the real frame always finishes scanout before the next group
 *       arrives, while still snapping to exact 50/50 vblank splits on FRR and staying cleanly above
 *       VRR LFC cliffs.</li>
 *   <li><b>Closed-loop acquire backpressure guard</b>: if {@code vkAcquireNextImageKHR} blocks
 *       ({@code >= 3 ms}), excludes the wait time from the render-period estimate and trims EMA; if
 *       a severe stall occurs ({@code >= 8 ms}), skips pacing for that group so the swapchain drains
 *       immediately.</li>
 *   <li><b>Refresh floor &amp; latency cap</b>: bypasses pacing ({@code 0}) whenever spacing is at or
 *       below one display refresh cycle (already minimum cadence at max Hz), and caps spacing at
 *       {@code 25 ms} to bound added display latency at low FPS.</li>
 * </ul>
 */
final class RtFrameCadence {
    static final int MEDIAN_WINDOW = 5;
    static final int MIN_WARMUP_SAMPLES = 2;
    static final long MIN_VALID_INTERVAL_NS = 1_000_000L;     // 1 ms
    static final long MAX_CONTINUOUS_FRAME_NS = 120_000_000L; // 120 ms (pause/menu/loading discontinuity)
    static final long HEADROOM_NUMERATOR = 94L;
    static final long HEADROOM_DENOMINATOR = 100L;
    static final double EMA_ALPHA_UP = 0.30;
    static final double EMA_ALPHA_DOWN = 0.55;
    static final long MIN_SPACING_NS = 2_000_000L;            // 2 ms absolute floor
    static final long MAX_SPACING_NS = 25_000_000L;           // 25 ms latency cap
    static final long ACQUIRE_BACKPRESSURE_NS = 3_000_000L;   // 3 ms acquire wait -> trim EMA
    static final long ACQUIRE_STALL_SKIP_NS = 8_000_000L;     // 8 ms acquire stall -> drain 1 group

    private final long[] window = new long[MEDIAN_WINDOW];
    private final long[] scratch = new long[MEDIAN_WINDOW];

    private long swapchain;
    private long previousFrameTimeNs;
    private long lastEffectiveIntervalNs;
    private long emaIntervalNs;
    private int cursor;
    private int sampleCount;
    private boolean lastSkippedForBackpressure;

    void reset() {
        swapchain = 0L;
        previousFrameTimeNs = 0L;
        resetSamples();
    }

    private void resetSamples() {
        lastEffectiveIntervalNs = 0L;
        emaIntervalNs = 0L;
        cursor = 0;
        sampleCount = 0;
        lastSkippedForBackpressure = false;
    }

    boolean lastSkippedForBackpressure() {
        return lastSkippedForBackpressure;
    }

    long spacing(long currentSwapchain, long frameTimeNs, int generatedCount,
                 long refreshDurationNs, long totalAcquireWaitNs, long maxAcquireWaitNs) {
        lastSkippedForBackpressure = false;
        if (currentSwapchain == 0L || generatedCount <= 0) {
            reset();
            return 0L;
        }
        if (swapchain != currentSwapchain) {
            reset();
            swapchain = currentSwapchain;
            previousFrameTimeNs = frameTimeNs;
            return 0L;
        }
        long rawInterval = frameTimeNs - previousFrameTimeNs;
        previousFrameTimeNs = frameTimeNs;
        if (rawInterval < MIN_VALID_INTERVAL_NS || rawInterval > MAX_CONTINUOUS_FRAME_NS) {
            resetSamples();
            return 0L;
        }

        boolean backpressure = maxAcquireWaitNs >= ACQUIRE_BACKPRESSURE_NS;
        long effectiveInterval = rawInterval;
        if (backpressure && totalAcquireWaitNs > 0L) {
            effectiveInterval = Math.max(MIN_VALID_INTERVAL_NS, rawInterval - totalAcquireWaitNs);
        }

        window[cursor] = effectiveInterval;
        cursor = (cursor + 1) % MEDIAN_WINDOW;
        if (sampleCount < MEDIAN_WINDOW) {
            sampleCount++;
        }

        long prevEffective = lastEffectiveIntervalNs;
        lastEffectiveIntervalNs = effectiveInterval;
        if (sampleCount < MIN_WARMUP_SAMPLES) {
            return 0L;
        }

        long median = computeMedian();
        long latest2Max = prevEffective > 0L ? Math.max(prevEffective, effectiveInterval) : effectiveInterval;
        long targetInterval = Math.min(median, latest2Max);
        if (backpressure) {
            targetInterval = Math.min(targetInterval, effectiveInterval);
        }

        if (emaIntervalNs == 0L) {
            emaIntervalNs = targetInterval;
        } else {
            double alpha = targetInterval < emaIntervalNs ? EMA_ALPHA_DOWN : EMA_ALPHA_UP;
            emaIntervalNs += Math.round((targetInterval - emaIntervalNs) * alpha);
        }
        if (backpressure) {
            emaIntervalNs = Math.min(emaIntervalNs, effectiveInterval);
        }

        if (maxAcquireWaitNs >= ACQUIRE_STALL_SKIP_NS) {
            lastSkippedForBackpressure = true;
            return 0L;
        }

        long idealSlot = emaIntervalNs / (generatedCount + 1L);
        long paced = (idealSlot * HEADROOM_NUMERATOR) / HEADROOM_DENOMINATOR;
        long floorNs = refreshDurationNs > 0L ? Math.max(MIN_SPACING_NS, refreshDurationNs) : MIN_SPACING_NS;
        if (paced <= floorNs) {
            return 0L;
        }
        return Math.min(paced, MAX_SPACING_NS);
    }

    private long computeMedian() {
        System.arraycopy(window, 0, scratch, 0, sampleCount);
        Arrays.sort(scratch, 0, sampleCount);
        if ((sampleCount & 1) == 1) {
            return scratch[sampleCount / 2];
        }
        return (scratch[sampleCount / 2 - 1] + scratch[sampleCount / 2]) >>> 1;
    }
}
