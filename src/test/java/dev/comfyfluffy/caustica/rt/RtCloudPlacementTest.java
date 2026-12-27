package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RtCloudPlacementTest {
    @Test
    void windClockWrapCameraMotionRebaseAndToggle() {
        var state = new RtCloudPlacement();
        var world = new Object();
        var start = state.update(world, true, true, 100, 200, 0, 0, 3599, 1);
        assertEquals(-860, start.x());
        assertEquals(200, start.y());
        var next = state.update(world, true, false, 380, 270, 256, -256, 1, 1);
        assertEquals(-1117.44f, next.x(), .001);
        assertEquals(456.84f, next.y(), .001);
        assertEquals(0, next.w());
        assertEquals(0, state.update(world, false, true, 400, 0, 0, 0, 2, 1).z());
        assertEquals(-560, state.update(world, true, true, 400, 0, 0, 0, 3, 1).x());
        assertEquals(-960, state.update(new Object(), true, true, 0, 0, 0, 0, 4, 0).x());
    }
}
