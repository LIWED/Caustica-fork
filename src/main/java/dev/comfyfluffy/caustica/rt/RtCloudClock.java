package dev.comfyfluffy.caustica.rt;

/** Keep absolute world ticks out of float arithmetic. The fractional part
 * of a long-lived world would otherwise only change every several ticks. */
final class RtCloudClock {
    private Object world;
    private long previousTick;
    private float previousPartial;
    private double phaseTicks;

    void clear() { world = null; }

    float seconds(Object level, long tick, float partial, float frameTicks) {
        if (level == null) {
            clear();
            return 0;
        }
        if (level != world) {
            // Only choose an epoch at entry, never snap back on hour boundaries.
            world = level;
            phaseTicks = Math.floorMod(tick, 72000L) + (double)partial;
        } else {
            double dt = (tick - previousTick) + ((double)partial - previousPartial);
            // A server time correction can repeat or drop whole ticks. The
            // renderer's interval still contains the actual sub-tick motion.
            // Identical samples during pause or /tick freeze must stay still.
            if (dt != 0 && partial != 1f && frameTicks > 0 && Math.abs(dt - frameTicks) > 0.5)
                dt = frameTicks;
            phaseTicks += Math.max(0, dt);
        }
        previousTick = tick;
        previousPartial = partial;
        return (float)(phaseTicks / 20.0);
    }
}
