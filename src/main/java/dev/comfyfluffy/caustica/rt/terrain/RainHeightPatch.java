package dev.comfyfluffy.caustica.rt.terrain;

import java.util.BitSet;
import java.util.function.IntBinaryOperator;

/** Local XZ columns to rescan across all heights. Never published to worker threads. */
final class RainHeightPatch {
    private final BitSet columns = new BitSet(256);

    void add(int minX, int minZ, int maxX, int maxZ) {
        for (int z = minZ; z <= maxZ; z++) {
            columns.set((z << 4) + minX, (z << 4) + maxX + 1);
        }
    }

    void include(RainHeightPatch later) {
        if (this != later) columns.or(later.columns);
    }

    int size() {
        return columns.cardinality();
    }

    /** Old regions can still be in flight. Only the render thread fills the new array. */
    int[] refresh(int[] previous, IntBinaryOperator height) {
        int[] next = previous.clone();
        for (int i = columns.nextSetBit(0); i >= 0; i = columns.nextSetBit(i + 1)) {
            next[i] = height.applyAsInt(i & 15, i >> 4);
        }
        return next;
    }
}
