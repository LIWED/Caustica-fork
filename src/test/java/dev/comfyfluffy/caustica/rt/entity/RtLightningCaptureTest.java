package dev.comfyfluffy.caustica.rt.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LightningBoltRenderer;
import net.minecraft.client.renderer.entity.state.LightningBoltRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Method;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

final class RtLightningCaptureTest {
    private static final int LIGHTNING = 1 << 26;

    @Test
    void vanillaLightningHasNoColorTexture() throws Exception {
        var state = RenderType.class.getDeclaredField("state");
        state.setAccessible(true);
        Object setup = state.get(RenderTypes.lightning());
        var textures = setup.getClass().getDeclaredField("textures");
        textures.setAccessible(true);
        assertFalse(((Map<?, ?>) textures.get(setup)).containsKey("Sampler0"));
    }

    @Test
    void realVanillaGeometryCarriesVertexEmissionWithoutTextureResolutionOrStateLeak() throws Exception {
        RtEntityCollector collector = new RtEntityCollector();
        RtEntityCapture capture = new RtEntityCapture();
        capture.currentFlags = 0x10;
        capture.currentAux0 = 0.42f;
        collector.begin(capture, false);
        assertDoesNotThrow(() -> collector.submitCustomGeometry(new PoseStack(), RenderTypes.lightning(), vanillaGeometry()));
        assertFalse(capture.prim.isEmpty());
        for (int p = 0; p < capture.prim.size(); p += 12) {
            assertEquals(LIGHTNING, Float.floatToRawIntBits(capture.prim.getFloat(p + 9)) & LIGHTNING);
            assertEquals(0f, capture.prim.getFloat(p + 7));
            assertTrue(capture.prim.getFloat(p + 3) > 0f, "Lightning must emit its vertex colour without sampled emission maps");
            assertEquals(capture.prim.getFloat(p + 4), capture.prim.getFloat(p + 5));
            assertTrue(capture.prim.getFloat(p + 6) >= capture.prim.getFloat(p + 4));
            assertEquals(0.3f, capture.prim.getFloat(p + 10), 1f / 255f);
        }
        assertEquals(0x10, capture.currentFlags);
        assertEquals(0.42f, capture.currentAux0);
        int next = capture.prim.size();
        capture.addDirectQuad(new float[]{0,0,1,1},new float[]{0,1,1,0},new float[4],
                new float[4],new float[4],0,0,1,-1);
        assertEquals(0, Float.floatToRawIntBits(capture.prim.getFloat(next + 9)) & LIGHTNING);
        assertEquals(0.42f, capture.prim.getFloat(next + 10));
    }

    @Test
    void failedLightningSubmissionRestoresTheFollowingSubmissionState() {
        RtEntityCollector collector = new RtEntityCollector();
        RtEntityCapture capture = new RtEntityCapture();
        capture.currentFlags = 0x20;
        capture.currentAux0 = 0.25f;
        collector.begin(capture, false);
        RuntimeException sentinel = new RuntimeException("test lightning callback");
        RuntimeException thrown = assertThrows(RuntimeException.class, () -> collector.submitCustomGeometry(
                new PoseStack(), RenderTypes.lightning(), (pose, vertices) -> { throw sentinel; }));
        assertSame(sentinel, thrown);
        assertEquals(0x20, capture.currentFlags);
        assertEquals(0.25f, capture.currentAux0);
    }

    private static SubmitNodeCollector.CustomGeometryRenderer vanillaGeometry() throws Exception {
        Method draw = LightningBoltRenderer.class.getDeclaredMethod("lambda$submit$0", LightningBoltRenderState.class,
                float[].class, float.class, float[].class, float.class, PoseStack.Pose.class, VertexConsumer.class);
        draw.setAccessible(true);
        LightningBoltRenderState state = new LightningBoltRenderState();
        state.seed = 42L;
        return (pose, vertices) -> {
            try {
                draw.invoke(null, state, new float[8], 0f, new float[8], 0f, pose, vertices);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("Vanilla lightning callback failed", e);
            }
        };
    }
}
