package dev.comfyfluffy.caustica.rt.entity;

/** The raster hand is suppressed only after this frame's RT geometry was submitted. */
final class RtFirstPersonState {
    private boolean prepared, submitted;

    void beginFrame() { prepared = false; submitted = false; }
    void prepared(boolean hasGeometry) { prepared = hasGeometry; }
    void submitted() { submitted = prepared; }
    boolean rendered() { return submitted; }
}
