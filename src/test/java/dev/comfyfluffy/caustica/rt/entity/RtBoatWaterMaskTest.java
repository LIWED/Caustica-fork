package dev.comfyfluffy.caustica.rt.entity;

import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Vanilla's depth-only boat water patch must never become visible RT geometry. */
final class RtBoatWaterMaskTest {
    @Test
    void waterMaskSubmissionDoesNotResolveMaterialsOrDrawAModel() throws ReflectiveOperationException {
        RtEntityCollector collector = new RtEntityCollector();
        RtEntityCapture capture = new RtEntityCapture();
        collector.begin(capture, false);
        // A mask has no colour texture. Null model/pose also ensure capture returns before posing it.
        // Read the two vanilla masks directly. The public selector requires a client renderer.
        for (String fieldName : new String[]{"WATER_MASK", "OIT_WATER_MASK"}) {
            var field = RenderTypes.class.getDeclaredField(fieldName);
            field.setAccessible(true);
            var mask = (RenderType) field.get(null);
            collector.order(3);
            assertDoesNotThrow(() -> collector.submitModel(null, null, null, mask,
                    0, 0, 0, null, 0xffabcdef));
        }
        assertTrue(capture.verts.isEmpty());
        assertTrue(capture.idx.isEmpty());
        assertTrue(capture.prim.isEmpty());
        assertEquals(0, collector.outlineColor());
    }
}
