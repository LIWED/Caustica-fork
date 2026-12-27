package dev.comfyfluffy.caustica.rt.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.comfyfluffy.caustica.rt.accel.RtAccel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.object.boat.BoatModel;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.util.Unit;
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

    @Test
    void waterMaskRoutesOnlyIntoDedicatedOpaqueMaskCaptureWithWorldOffset() throws ReflectiveOperationException {
        RtEntityCollector collector = new RtEntityCollector();
        RtEntityCapture visible = new RtEntityCapture();
        RtEntityCapture waterMask = new RtEntityCapture();
        collector.begin(visible, false);
        collector.beginWaterMask(waterMask, 10.0f, 64.0f, -5.0f);

        Model.Simple patchModel = new Model.Simple(BoatModel.createWaterPatch().bakeRoot(), id -> RenderTypes.waterMask());
        var field = RenderTypes.class.getDeclaredField("WATER_MASK");
        field.setAccessible(true);
        var maskType = (RenderType) field.get(null);

        PoseStack pose = new PoseStack();
        pose.translate(0.0f, 0.375f, 0.0f);
        pose.scale(-1.0f, -1.0f, 1.0f);
        collector.submitModel(patchModel, Unit.INSTANCE, pose, maskType, 0, 0, -1, null, 0xff123456);
        collector.endWaterMask();

        assertTrue(visible.isEmpty(), "water_patch must never pollute the visible boat mesh");
        assertEquals(0, collector.outlineColor(), "water_patch must never set entity outline color");
        assertFalse(waterMask.isEmpty(), "water_patch must populate the dedicated opaque mask capture");
        assertEquals(12, waterMask.idx.size() / 3, "water_patch cuboid has 12 triangles");
        for (int i = 0; i < waterMask.alphaBuckets.size(); i++) {
            assertEquals(RtAccel.ENTITY_BUCKET_OPAQUE, waterMask.alphaBuckets.getInt(i));
        }
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < waterMask.verts.size(); i += 3) {
            minX = Math.min(minX, waterMask.verts.getFloat(i));
            maxX = Math.max(maxX, waterMask.verts.getFloat(i));
            minY = Math.min(minY, waterMask.verts.getFloat(i + 1));
            maxY = Math.max(maxY, waterMask.verts.getFloat(i + 1));
            minZ = Math.min(minZ, waterMask.verts.getFloat(i + 2));
            maxZ = Math.max(maxZ, waterMask.verts.getFloat(i + 2));
        }
        assertTrue(minX > 9.0f && maxX < 11.0f, "shifted X bounds around offset 10: " + minX + ".." + maxX);
        assertTrue(minY > 64.3f && maxY < 64.6f, "shifted Y bounds at boat rim: " + minY + ".." + maxY);
        assertTrue(minZ > -5.6f && maxZ < -4.4f, "shifted Z bounds around offset -5: " + minZ + ".." + maxZ);
    }
}
