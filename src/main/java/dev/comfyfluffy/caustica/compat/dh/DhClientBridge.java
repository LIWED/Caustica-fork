package dev.comfyfluffy.caustica.compat.dh;

import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.comfyfluffy.caustica.CausticaConfig;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.config.EDhApiRenderingApi;
import com.seibel.distanthorizons.api.enums.config.EDhApiRenderingEngine;
import com.seibel.distanthorizons.api.interfaces.render.IDhApiBlazeTextureWrapper;
import com.seibel.distanthorizons.api.methods.events.DhApiEventRegister;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeApplyShaderRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeFogRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeGenericObjectRenderEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiCancelableEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.DhApiResult;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;
import com.seibel.distanthorizons.core.api.internal.ClientApi;
import com.seibel.distanthorizons.core.dependencyInjection.SingletonInjector;
import com.seibel.distanthorizons.core.render.RenderThreadTaskHandler;
import com.seibel.distanthorizons.core.util.math.DhMat4f;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IMinecraftRenderWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IMinecraftSharedWrapper;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Version-pinned adapter. This class is loaded only after the optional-mod/version gate. */
public final class DhClientBridge implements FarTerrainSource {
    private final DhMat4f captureModelView = new DhMat4f();
    private Matrix4f projection;
    private Matrix4f modelView;
    private Matrix4f inverseModelViewProjection;
    private float nearClip;
    private float farClip;
    private int worldYOffset;
    private boolean applySeen;
    private long sequence;

    public DhClientBridge() {
        if (DhApi.getApiMajorVersion() != 7 || DhApi.getApiMinorVersion() != 2) {
            throw new IllegalStateException("Expected Distant Horizons API 7.2");
        }
        requireRegistration(DhApiEventRegister.on(DhApiBeforeApplyShaderRenderEvent.class,
                new DhApiBeforeApplyShaderRenderEvent() {
                    @Override public void beforeRender(DhApiCancelableEventParam<DhApiRenderParam> event) {
                        if (!DistantHorizonsCompat.isCapturing()) return;
                        event.cancelEvent();
                        copyRenderParameters(event.value);
                    }
                }));
        requireRegistration(DhApiEventRegister.on(DhApiBeforeFogRenderEvent.class,
                new DhApiBeforeFogRenderEvent() {
                    @Override public void beforeRender(DhApiCancelableEventParam<EventParam> event) {
                        if (DistantHorizonsCompat.isCapturing()) event.cancelEvent();
                    }
                }));
        requireRegistration(DhApiEventRegister.on(DhApiBeforeGenericObjectRenderEvent.class,
                new DhApiBeforeGenericObjectRenderEvent() {
                    @Override public void beforeRender(DhApiCancelableEventParam<EventParam> event) {
                        if (DistantHorizonsCompat.isCapturing()) event.cancelEvent();
                    }
                }));
    }

    @Override
    public void maintenance() {
        if (!RenderSystem.isOnRenderThread() || DhApi.Delayed.renderProxy == null
                || DhApi.Delayed.configs == null
                || SingletonInjector.INSTANCE.get(IMinecraftRenderWrapper.class) == null
                || SingletonInjector.INSTANCE.get(IMinecraftSharedWrapper.class) == null) return;
        // Vanilla's LOD hook is skipped by full RT, even while the compatibility toggle is off.
        RenderThreadTaskHandler.INSTANCE.runRenderThreadTasks();
    }

    @Override
    public Frame capture(Matrix4fc viewRotation) {
        applySeen = false;
        sequence++;
        var proxy = DhApi.Delayed.renderProxy;
        var renderState = ClientApi.RENDER_STATE;
        if (proxy == null || DhApi.Delayed.configs == null
                || renderState.clientLevelWrapper == null || renderState.partialTickTime < 0) return null;
        try {
            if (proxy.getRenderingEngine() != EDhApiRenderingEngine.BLAZE_3D
                    || proxy.getRenderingApi() != EDhApiRenderingApi.VULKAN) return null;
        } catch (IllegalStateException notInitializedYet) {
            return null;
        }

        // Full RT skips the vanilla translucent stage where DH normally captures the view matrix.
        captureModelView.set(viewRotation);
        var previousModelView = renderState.mcModelViewMatrix;
        renderState.mcModelViewMatrix = captureModelView;
        try {
            // DH's terrain and TAA hooks suppress jitter while capturing the surface.
            DhSurfaceCapture.begin(sequence, CausticaConfig.Rt.Composite.DISTANT_RAY_TRACING.value(),
                    DistantHorizonsCompat.dedicatedRtRequested(), DistantHorizonsCompat.fastMaterialRequested());
            ClientApi.INSTANCE.renderLods();
            if (proxy.getDeferTransparentRendering()) ClientApi.INSTANCE.renderDeferredLodsForShaders();
        } catch (RuntimeException | Error failure) {
            DhSurfaceCapture.abort();
            throw failure;
        } finally {
            renderState.mcModelViewMatrix = previousModelView;
        }
        var surface=DhSurfaceCapture.finish();
        // The pinned Vulkan renderer uses reverse-Z with depth in [0, 1].
        if (!applySeen || !DistantHorizonsCompat.wasPostProcessGuardSeen()) return null;

        var colorResult = proxy.getDhColorTextureBlazeWrapper();
        var depthResult = proxy.getDhDepthTextureBlazeWrapper();
        Texture color = unwrap(colorResult);
        Texture depth = unwrap(depthResult);
        if (color == null || depth == null || color.width != depth.width || color.height != depth.height) return null;
        Matrix4f inverseProjection = new Matrix4f(projection).invert();
        if (!projection.isFinite() || !inverseProjection.isFinite() || !modelView.isFinite()
                || !inverseModelViewProjection.isFinite() || !Float.isFinite(nearClip)
                || !Float.isFinite(farClip) || nearClip < 0 || farClip <= nearClip) return null;
        return new Frame(color.texture, depth.texture, color.view, depth.view,
                projection, inverseProjection, modelView, inverseModelViewProjection,
                nearClip, farClip, worldYOffset, color.width, color.height, sequence,surface);
    }

    @Override public void release(){DhSurfaceCapture.releaseAll();}

    private void copyRenderParameters(DhApiRenderParam parameters) {
        // DH reuses the parameter and matrix instances after firing this event.
        projection = copyMatrix(parameters.dhProjectionMatrix);
        modelView = copyMatrix(parameters.dhModelViewMatrix);
        inverseModelViewProjection = copyMatrix(parameters.dhInverseMvmProjectionMatrix);
        nearClip = parameters.nearClipPlane;
        farClip = parameters.farClipPlane;
        worldYOffset = parameters.worldYOffset;
        applySeen = true;
    }

    private static Matrix4f copyMatrix(DhApiMat4f matrix) {
        // DH fields use row-major naming; JOML constructor arguments are column-major.
        return new Matrix4f(
                matrix.m00, matrix.m10, matrix.m20, matrix.m30,
                matrix.m01, matrix.m11, matrix.m21, matrix.m31,
                matrix.m02, matrix.m12, matrix.m22, matrix.m32,
                matrix.m03, matrix.m13, matrix.m23, matrix.m33);
    }

    private static Texture unwrap(DhApiResult<IDhApiBlazeTextureWrapper> result) {
        if (result == null || !result.success || result.payload == null) return null;
        var wrapper = result.payload;
        if (wrapper.getWidth() <= 0 || wrapper.getHeight() <= 0) return null;
        if (!(wrapper.getWrappedMcObject() instanceof Object[] objects) || objects.length < 2
                || !(objects[0] instanceof GpuTexture texture)
                || !(objects[1] instanceof GpuTextureView view)) return null;
        return new Texture(texture, view, wrapper.getWidth(), wrapper.getHeight());
    }

    private static void requireRegistration(DhApiResult<Void> result) {
        if (!result.success) throw new IllegalStateException("DH event registration failed: " + result.message);
    }

    private record Texture(GpuTexture texture, GpuTextureView view, int width, int height) {}
}
