package dev.comfyfluffy.caustica.rt;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class RtPresentTraceTest {
    @Test
    void associatesTheTwoPresentsWithOneFrameAndRestoresTheParentScope(@TempDir Path temp) throws Exception {
        assertNull(RtPresentTrace.beginFrame());
        assertEquals(0L, RtPresentTrace.start());

        Path file = temp.resolve("present.jfr");
        long parentId;
        long childId;
        try (Recording recording = new Recording()) {
            recording.enable(RtPresentTrace.EVENT_NAME).withThreshold(Duration.ZERO).withoutStackTrace();
            recording.start();
            RtPresentTrace.Frame parent = RtPresentTrace.beginFrame();
            assertNotNull(parent);
            parentId = parent.id();
            try {
                RtPresentTrace.Frame child = RtPresentTrace.beginFrame();
                assertNotNull(child);
                childId = child.id();
                RtPresentTrace.endFrame(child);
                long generated = RtPresentTrace.start();
                RtPresentTrace.record(RtPresentTrace.Step.PRESENT_GENERATED, generated, System.nanoTime(),
                        297L, 0L, 1, 1, 0);
                long real = RtPresentTrace.start();
                RtPresentTrace.record(RtPresentTrace.Step.PRESENT_REAL, real, System.nanoTime(),
                        297L, 78L, 2, 0, 1000001003);
            } finally {
                RtPresentTrace.endFrame(parent);
            }
            recording.stop();
            recording.dump(file);
        }

        List<RecordedEvent> events = RecordingFile.readAllEvents(file).stream()
                .filter(e -> e.getEventType().getName().equals(RtPresentTrace.EVENT_NAME)).toList();
        assertEquals(4, events.size());
        assertTrue(events.stream().allMatch(e -> e.getLong("endNs") >= e.getLong("startNs")));
        assertNotEquals(parentId, childId);
        assertEquals(2, events.stream().filter(e -> e.getString("step").equals("FRAME")).count());
        RecordedEvent generated = events.stream().filter(e -> e.getString("step").equals("PRESENT_GENERATED"))
                .findFirst().orElseThrow();
        RecordedEvent real = events.stream().filter(e -> e.getString("step").equals("PRESENT_REAL"))
                .findFirst().orElseThrow();
        assertEquals(parentId, generated.getLong("frameId"));
        assertEquals(parentId, real.getLong("frameId"));
        assertEquals(297L, real.getLong("swapchain"));
        assertEquals(1, generated.getInt("slot"));
        assertEquals(78L, real.getLong("presentId"));
        assertEquals(2, real.getInt("imageIndex"));
        assertEquals(1000001003, real.getInt("result"));
        assertEquals(0L, RtPresentTrace.start());
    }
}
