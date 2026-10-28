package dev.comfyfluffy.caustica.rt.pipeline;

/** Directional cloud history belongs to a world/location/light state, not a view rotation. */
public final class RtCloudHistory {
    public record Frame(boolean reset, float seconds) {}
    public record State(Object world, int settings, double x, double y, double z,
                        float sunX, float sunY, float sunZ, float rain, float thunder,
                        float flash, float cloudTime) {}

    private State previous;
    private long previousNanos;
    private long previousFrame;

    public Frame update(State state, long frame, long nowNanos) {
        double elapsed = previous == null ? 1.0 / 60.0 : (nowNanos - previousNanos) * 1.0e-9;
        boolean reset = previous == null || frame != previousFrame + 1 || elapsed <= 0.0 || elapsed > 0.5;
        if (previous != null) {
            double dx = state.x - previous.x, dy = state.y - previous.y, dz = state.z - previous.z;
            float dot = state.sunX * previous.sunX + state.sunY * previous.sunY + state.sunZ * previous.sunZ;
            reset |= state.world != previous.world || state.settings != previous.settings
                    || dx * dx + dy * dy + dz * dz > 16.0 || dot < 0.9998f
                    || Math.abs(state.rain - previous.rain) > 0.05f
                    || Math.abs(state.thunder - previous.thunder) > 0.05f
                    || Math.abs(state.flash - previous.flash) > 0.01f
                    || state.cloudTime < previous.cloudTime
                    || state.cloudTime - previous.cloudTime > 0.5f;
        }
        previous = state;
        previousFrame = frame;
        previousNanos = nowNanos;
        return new Frame(reset, (float) Math.clamp(elapsed, 0.001, 0.1));
    }

    public void clear() {
        previous = null;
    }
}
