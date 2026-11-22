package dev.comfyfluffy.caustica.rt;

import java.util.concurrent.atomic.AtomicLong;
import jdk.jfr.Category;
import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

/** Opt-in JFR events at the application boundaries, with nanoTime retained for the display-trace join. */
public final class RtPresentTrace {
    public static final String EVENT_NAME = "dev.comfyfluffy.caustica.PresentStep";

    private static final EventType EVENT_TYPE = EventType.getEventType(PresentStep.class);
    private static final AtomicLong FRAME_SEQUENCE = new AtomicLong();
    private static final ThreadLocal<Frame> CURRENT_FRAME = new ThreadLocal<>();

    private RtPresentTrace() {}

    public enum Step {
        FRAME, REFLEX_SLEEP, ACQUIRE_REAL, RECORD_GENERATED, ACQUIRE_GENERATED, SUBMIT,
        PRESENT_GENERATED, PRESENT_REAL
    }

    public record Frame(long id, long startNs, Frame parent) {}

    public static Frame beginFrame() {
        if (!EVENT_TYPE.isEnabled()) return null;
        Frame frame = new Frame(FRAME_SEQUENCE.incrementAndGet(), System.nanoTime(), CURRENT_FRAME.get());
        CURRENT_FRAME.set(frame);
        return frame;
    }

    public static void endFrame(Frame frame) {
        if (frame == null) return;
        try {
            record(Step.FRAME, frame.startNs(), System.nanoTime(), 0L, 0L, -1, 0, 0);
        } finally {
            if (frame.parent() == null) {
                CURRENT_FRAME.remove();
            } else {
                CURRENT_FRAME.set(frame.parent());
            }
        }
    }

    public static long start() {
        return EVENT_TYPE.isEnabled() ? System.nanoTime() : 0L;
    }

    /** slot is zero for the real frame. presentId is zero when the existing call carries no WSI ID. */
    public static void record(Step step, long startNs, long endNs, long swapchain,
                              long presentId, int imageIndex, int slot, int result) {
        if (startNs == 0 || !EVENT_TYPE.isEnabled()) return;
        Frame frame = CURRENT_FRAME.get();
        PresentStep event = new PresentStep();
        event.frameId = frame == null ? 0 : frame.id();
        event.step = step.name();
        event.startNs = startNs;
        event.endNs = endNs;
        event.swapchain = swapchain;
        event.presentId = presentId;
        event.imageIndex = imageIndex;
        event.slot = slot;
        event.result = result;
        event.commit();
    }

    @Name(EVENT_NAME)
    @Label("Caustica present step")
    @Category({"Caustica", "Rendering"})
    @Enabled(false)
    @StackTrace(false)
    private static final class PresentStep extends Event {
        long frameId;
        String step;
        long startNs;
        long endNs;
        long swapchain;
        long presentId;
        int imageIndex;
        int slot;
        int result;
    }
}
