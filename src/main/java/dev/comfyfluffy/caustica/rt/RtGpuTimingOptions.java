package dev.comfyfluffy.caustica.rt;

import java.util.Properties;

/** Independent diagnostic gates: neither gate changes rendering or the frame budget. */
record RtGpuTimingOptions(boolean raw, boolean stages) {
    static final int STAGE_COUNT = RtGpuFrameTimings.CLOUD_RESOLVE_STAGE + 1;

    static RtGpuTimingOptions from(Properties marker, String rawOverride, String stageOverride) {
        return new RtGpuTimingOptions(
                Boolean.parseBoolean(rawOverride != null ? rawOverride : marker.getProperty("gpuRawTiming", "false")),
                Boolean.parseBoolean(stageOverride != null ? stageOverride : marker.getProperty("gpuStageTiming", "false")));
    }

    boolean enabled() { return raw || stages; }

    boolean records(int stage) {
        return stage >= 0 && stage < STAGE_COUNT && (stage < 2 ? raw : stages);
    }
}
