package dev.comfyfluffy.caustica.rt;

import java.util.Arrays;

/** Render-thread identity ledger. Application frames, WSI IDs and sleep values are independent. */
final class RtReflexFrameIds {
    private long applicationSequence;
    private long pendingSimulation;
    private long sleepSequence;
    private long presentSequence;
    private long scopeSequence;
    private long[] scopes = new long[4];
    private long[] frames = new long[4];
    private boolean[] simulationEnds = new boolean[4];
    private boolean[] aborted = new boolean[4];
    private int depth;

    long beginSimulation() {
        pendingSimulation = ++applicationSequence;
        return pendingSimulation;
    }

    long pendingSimulationId() { return pendingSimulation; }

    /** Opening renderFrame does not prove it will render: acquire/configure can return early. */
    long enterRenderScope() {
        if (depth == scopes.length) {
            int capacity = scopes.length * 2;
            scopes = Arrays.copyOf(scopes, capacity);
            frames = Arrays.copyOf(frames, capacity);
            simulationEnds = Arrays.copyOf(simulationEnds, capacity);
            aborted = Arrays.copyOf(aborted, capacity);
        }
        long scope = ++scopeSequence;
        scopes[depth] = scope;
        frames[depth] = 0;
        simulationEnds[depth] = false;
        aborted[depth] = false;
        depth++;
        return scope;
    }

    /** Bind only when GameRenderer actually starts; a forced render may have no simulation. */
    long bindRender() {
        if (depth == 0 || aborted[depth - 1]) return 0;
        int slot = depth - 1;
        if (frames[slot] == 0) {
            simulationEnds[slot] = pendingSimulation != 0;
            frames[slot] = pendingSimulation != 0 ? pendingSimulation : ++applicationSequence;
            pendingSimulation = 0;
        }
        return frames[slot];
    }

    boolean takeSimulationEnd() {
        if (depth == 0) return false;
        int slot = depth - 1;
        boolean result = simulationEnds[slot];
        simulationEnds[slot] = false;
        return result;
    }

    long currentRenderId() { return depth == 0 ? 0 : frames[depth - 1]; }

    void endRenderScope(long scope) {
        if (scope == 0 || depth == 0) return;
        if (scopes[depth - 1] != scope) {
            // A finally from a destroyed device must not pop a newer device's live scope.
            for (int i = 0; i < depth; i++) {
                if (scopes[i] == scope) throw new IllegalStateException("Reflex render scopes closed out of order");
            }
            return;
        }
        depth--;
        scopes[depth] = 0;
        frames[depth] = 0;
        simulationEnds[depth] = false;
        aborted[depth] = false;
    }

    long nextSleepValue() { return ++sleepSequence; }
    long nextPresentId() { return ++presentSequence; }

    /** Drop attribution tied to an old swapchain, retaining scopes and all live-device sequences. */
    void invalidateFrame() {
        pendingSimulation = 0;
        for (int i = 0; i < depth; i++) {
            if (frames[i] != 0) aborted[i] = true;
            frames[i] = 0;
            simulationEnds[i] = false;
        }
    }

    /** Device/semaphore destruction permits resetting GPU-facing sequences, but never reuses scope handles. */
    void reset() {
        applicationSequence = 0;
        pendingSimulation = 0;
        sleepSequence = 0;
        presentSequence = 0;
        depth = 0;
    }
}
