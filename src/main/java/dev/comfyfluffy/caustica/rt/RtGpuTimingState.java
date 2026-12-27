package dev.comfyfluffy.caustica.rt;

import java.util.Arrays;

/** Pure timestamp conversion, bounded slot ownership and aggregation. */
final class RtGpuTimingState {
    private final byte[] states; // 0 free, 1 recording, 2 ended, 3 accepted by the encoder
    private int cursor;

    RtGpuTimingState(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("Positive timing capacity required");
        states = new byte[capacity];
    }

    int reserve() {
        for (int checked = 0; checked < states.length; checked++) {
            int slot = cursor;
            cursor = (cursor + 1) % states.length;
            if (states[slot] == 0) {
                states[slot] = 1;
                return slot;
            }
        }
        return -1;
    }

    boolean end(int slot) {
        if (!valid(slot) || states[slot] != 1) return false;
        states[slot] = 2;
        return true;
    }

    boolean submitted(int slot) {
        if (!valid(slot) || states[slot] != 2) return false;
        states[slot] = 3;
        return true;
    }

    boolean cancel(int slot) {
        if (!valid(slot) || states[slot] == 0 || states[slot] == 3) return false;
        states[slot] = 0;
        return true;
    }

    boolean isSubmitted(int slot) { return valid(slot) && states[slot] == 3; }

    boolean complete(int slot, boolean submitComplete, boolean startAvailable, boolean endAvailable) {
        if (!isSubmitted(slot) || !submitComplete || !startAvailable || !endAvailable) return false;
        states[slot] = 0;
        return true;
    }

    void reset() { Arrays.fill(states, (byte) 0); cursor = 0; }
    private boolean valid(int slot) { return slot >= 0 && slot < states.length; }

    static double elapsedMillis(long start, long end, int bits, double period) {
        if (bits < 1 || bits > 64 || !Double.isFinite(period) || period <= 0) return Double.NaN;
        long delta = end - start;
        if (bits < 64) delta &= -1L >>> (64 - bits);
        double ticks = delta >= 0 ? (double) delta : (double) (delta & Long.MAX_VALUE) + 0x1.0p63;
        double milliseconds = ticks * period / 1_000_000.0;
        return Double.isFinite(milliseconds) ? milliseconds : Double.NaN;
    }

    record FrameSize(int rw, int rh, int dw, int dh, boolean hdr) {
        static final FrameSize EMPTY = new FrameSize(0, 0, 0, 0, false);
        static FrameSize update(boolean enabled, FrameSize previous,
                int rw, int rh, int dw, int dh, boolean hdr) {
            if (!enabled || (previous.rw == rw && previous.rh == rh
                    && previous.dw == dw && previous.dh == dh && previous.hdr == hdr)) return previous;
            return new FrameSize(rw, rh, dw, dh, hdr);
        }
    }

    record FrameContext(int lights, int candidates, int spp, int bounces, int fogMask) {
        static final FrameContext EMPTY = new FrameContext(0, 0, 0, 0, 0);
        static FrameContext update(boolean enabled, FrameContext previous,
                int lights, int candidates, int spp, int bounces, int fogMask) {
            if (!enabled || (previous.lights == lights && previous.candidates == candidates
                    && previous.spp == spp && previous.bounces == bounces && previous.fogMask == fogMask)) return previous;
            return new FrameContext(lights, candidates, spp, bounces, fogMask);
        }
    }

    record Key(int stage, int quality, boolean rr, boolean presenterActive, boolean fgRequested,
               FrameSize size, FrameContext context, boolean distantRays, boolean packedOpaqueTerrain) {
        Key withPackedOpaqueTerrain() {
            return new Key(stage, quality, rr, presenterActive, fgRequested, size, context, distantRays, true);
        }
    }

    static final class Window {
        private long count;
        private double mean;
        private double max;
        void add(double milliseconds) {
            if (!Double.isFinite(milliseconds) || milliseconds < 0) return;
            mean += (milliseconds - mean) / ++count;
            max = Math.max(max, milliseconds);
        }
        long count() { return count; }
        double mean() { return count == 0 ? Double.NaN : mean; }
        double max() { return max; }
    }
}
