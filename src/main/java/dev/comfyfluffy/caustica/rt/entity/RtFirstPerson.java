package dev.comfyfluffy.caustica.rt.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.mixin.GameRendererInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

/** First-person geometry shares physical materials and guides, while remaining camera-only. */
public final class RtFirstPerson {
    public static final RtFirstPerson INSTANCE = new RtFirstPerson();
    static final int ENTITY_ID = Integer.MIN_VALUE;
    public static final int MASK = 0x04;
    static final int PRIM_FLAG = 1 << 31;

    private final RtFirstPersonState state = new RtFirstPersonState();
    private final Vector4f bounds = new Vector4f(1, 1, 0, 0);
    private final Vector4f clipScratch = new Vector4f();
    private Matrix4f transform;
    private RtEntityCollector collector;
    private Throwable submissionFailure;
    private boolean warned;

    private RtFirstPerson() {}

    public void beginFrame() {
        state.beginFrame();
        bounds.set(1, 1, 0, 0);
    }

    public boolean capturing() { return collector != null; }
    public boolean renderedThisFrame() { return state.rendered(); }
    public void submitted() { state.submitted(); }
    public Vector4f bounds() { return bounds; }

    /** Use the original hand method for visibility, bob/hurt, equip, swing and both hands. */
    boolean capture(Minecraft mc, RtEntityCapture output, RtEntityCollector sink,
                    Matrix4fc worldProjection, Matrix4fc view) {
        if (mc.player == null || mc.gameRenderer == null) return false;
        var level = mc.gameRenderer.gameRenderState().levelRenderState;
        CameraRenderState camera = level.cameraRenderState;
        output.reset();
        try {
            float aspect = (float) mc.getWindow().getWidth() / Math.max(mc.getWindow().getHeight(), 1);
            transform = RtFirstPersonProjection.captureTransform(worldProjection,
                    camera.projectionMatrix, view, camera.hudFov, aspect);
            sink.begin(output, false);
            submissionFailure = null;
            collector = sink;
            ((GameRendererInvoker) mc.gameRenderer).caustica$submitFirstPerson(camera, level.playerRenderState,
                    mc.gameRenderer.mainRenderTarget().getDepthTextureView());
            if (submissionFailure != null) throw submissionFailure;
            output.requireCompleteQuads("first-person hand");
            if (output.isEmpty()) return false;
            // Keep vanilla's glint and unsupported custom effects intact rather than showing a partial hand.
            if (sink.hasUnsupportedGeometry()) return false;
            for (int i = 9; i < output.prim.size(); i += 12) {
                output.prim.set(i, Float.intBitsToFloat(Float.floatToRawIntBits(output.prim.getFloat(i)) | PRIM_FLAG));
            }
            if (!computeBounds(output, new Matrix4f(worldProjection).mul(view))) return false;
            state.prepared(true);
            return true;
        } catch (Throwable failure) {
            output.reset();
            bounds.set(1, 1, 0, 0);
            state.prepared(false);
            if (!warned) {
                warned = true;
                CausticaMod.LOGGER.warn("First-person RT capture unavailable; keeping vanilla hand", failure);
            }
            return false;
        } finally {
            collector = null;
            transform = null;
            sink.begin(null, false);
        }
    }

    public SubmitNodeCollector collector() { return collector; }
    public void submissionFailed(Throwable failure) { submissionFailure = failure; }

    /** Prepend compensation; the original submit method retains ownership of its mutable PoseStack. */
    public PoseStack pose(PoseStack original) {
        PoseStack mapped = new PoseStack();
        mapped.mulPose(new Matrix4f(transform).mul(original.last().pose()));
        return mapped;
    }

    private boolean computeBounds(RtEntityCapture output, Matrix4fc projectionView) {
        bounds.set(1, 1, 0, 0);
        boolean front = false, crossesEye = false;
        for (int i = 0; i < output.verts.size(); i += 3) {
            clipScratch.set(output.verts.getFloat(i), output.verts.getFloat(i + 1), output.verts.getFloat(i + 2), 1);
            projectionView.transform(clipScratch);
            if (!clipScratch.isFinite()) throw new IllegalArgumentException("Nonfinite first-person geometry");
            if (clipScratch.w <= .00001f) {
                crossesEye = true;
                continue;
            }
            front = true;
            float x = clipScratch.x / clipScratch.w * .5f + .5f;
            float y = clipScratch.y / clipScratch.w * .5f + .5f;
            bounds.x = Math.min(bounds.x, x); bounds.y = Math.min(bounds.y, y);
            bounds.z = Math.max(bounds.z, x); bounds.w = Math.max(bounds.w, y);
        }
        if (front && crossesEye) bounds.set(0, 0, 1, 1);
        return front;
    }
}
