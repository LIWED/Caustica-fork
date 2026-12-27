package dev.comfyfluffy.caustica.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import dev.comfyfluffy.caustica.client.VanillaRenderController;
import dev.comfyfluffy.caustica.client.WorldRenderScaler;
import dev.comfyfluffy.caustica.rt.RtComposite;
import dev.comfyfluffy.caustica.rt.RtReflex;
import dev.comfyfluffy.caustica.rt.RtUiOverlay;
import dev.comfyfluffy.caustica.rt.entity.RtFirstPerson;
import dev.comfyfluffy.caustica.rt.overlay.RtWorldOverlay;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import org.joml.Matrix4f;
import org.joml.Vector4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Supplier;

@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Shadow @Final private RenderTarget mainRenderTarget;
    @Shadow public abstract GameRenderState gameRenderState();

    @Inject(method = "render()V", at = @At("HEAD"))
    private void caustica$beginOverlayFrame(CallbackInfo ci) {
        RtUiOverlay.beginFrame();
        RtFirstPerson.INSTANCE.beginFrame();
        RtComposite.INSTANCE.beginFrame();
        if (RtReflex.enabled()) {
            long swapchain = RtReflex.INSTANCE.appliedSwapchain();
            if (swapchain != 0L
                    && ((GpuDeviceAccessor) RenderSystem.getDevice()).caustica$getBackend() instanceof VulkanDevice device) {
                RtReflex.INSTANCE.beginRenderFrame(device.vkDevice(), swapchain);
                RtReflex.INSTANCE.marker(device.vkDevice(), swapchain, RtReflex.MARKER_RENDERSUBMIT_START);
            }
        }
    }

    @Inject(method = "render()V", at = @At("TAIL"))
    private void caustica$endRtFrameStats(CallbackInfo ci) {
        WorldRenderScaler.INSTANCE.endSafetyNet(this.mainRenderTarget);
        RtComposite.INSTANCE.endFrame();
    }

    @Inject(method = "render()V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel()V"))
    private void caustica$beginWorldScale(CallbackInfo ci) {
        WorldRenderScaler.INSTANCE.begin(this.mainRenderTarget);
    }

    @ModifyArg(method = "renderLevel()V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)"
                    + "Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"))
    private Matrix4f caustica$captureLevelProjection(Matrix4f projection) {
        if (VanillaRenderController.rtRuntimeWorkRequested()) {
            var camera = this.gameRenderState().levelRenderState.cameraRenderState;
            RtComposite.INSTANCE.captureFrame(projection, camera.viewRotationMatrix,
                    camera.pos.x, camera.pos.y, camera.pos.z);
            VanillaRenderController.INSTANCE.markProjectionCaptured();
        }
        return projection;
    }

    // The world is done before 26.3 builds the full-resolution 3D HUD projection and clears its depth.
    @Inject(method = "renderLevel()V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;render3dHud("
                    + "Lnet/minecraft/client/renderer/state/level/CameraRenderState;"
                    + "Lnet/minecraft/client/renderer/state/level/PlayerRenderState;"
                    + "Lnet/minecraft/client/renderer/state/OptionsRenderState;Z)V"))
    private void caustica$endWorldScaleBeforeHand(CallbackInfo ci) {
        WorldRenderScaler.INSTANCE.end(this.mainRenderTarget);
        try {
            RtWorldOverlay.INSTANCE.compositeIntoUiOverlay(this.mainRenderTarget, RtComposite.INSTANCE.currentGraphicsUse());
        } finally {
            RtComposite.INSTANCE.finishGraphicsUse();
        }
    }

    @WrapOperation(method = "render3dHud", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;renderItemInHand("
                    + "Lnet/minecraft/client/renderer/state/level/CameraRenderState;"
                    + "Lnet/minecraft/client/renderer/state/level/PlayerRenderState;"
                    + "Lcom/mojang/renderpearl/api/textures/GpuTextureView;)V"))
    private void caustica$skipRenderedHand(GameRenderer renderer, CameraRenderState camera,
            PlayerRenderState player, GpuTextureView depth, Operation<Void> original) {
        if (!RtFirstPerson.INSTANCE.renderedThisFrame()) original.call(renderer, camera, player, depth);
    }

    @WrapOperation(method = "renderItemInHand", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/FirstPersonHandsAndItemsRenderer;submitHandsWithItems("
                    + "FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;"
                    + "Lnet/minecraft/client/renderer/state/level/PlayerRenderState;"
                    + "Lnet/minecraft/client/renderer/state/level/FirstPersonHandsAndItemsRenderState;)V"))
    private void caustica$captureFirstPerson(FirstPersonHandsAndItemsRenderer renderer, float partial, PoseStack pose,
            SubmitNodeCollector nodes, PlayerRenderState player, FirstPersonHandsAndItemsRenderState items,
            Operation<Void> original) {
        RtFirstPerson hand = RtFirstPerson.INSTANCE;
        if (!hand.capturing()) {
            original.call(renderer, partial, pose, nodes, player, items);
            return;
        }
        try {
            original.call(renderer, partial, hand.pose(pose), hand.collector(), player, items);
        } catch (Throwable failure) {
            hand.submissionFailed(failure);
        }
    }

    @WrapOperation(method = "renderItemInHand", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;renderAllFeatures("
                    + "Lcom/mojang/renderpearl/api/commands/RenderPass;"
                    + "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;)V"))
    private void caustica$skipCapturedHandDraw(RenderPass pass, FeatureRenderDispatcher.PreparedFrame frame,
            Operation<Void> original) {
        if (!RtFirstPerson.INSTANCE.capturing()) original.call(pass, frame);
    }

    @WrapOperation(method = {"renderItemInHand", "render3dHud"}, at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;createRenderPass("
                    + "Ljava/util/function/Supplier;Lcom/mojang/renderpearl/api/textures/GpuTextureView;"
                    + "Ljava/util/Optional;Lcom/mojang/renderpearl/api/textures/GpuTextureView;"
                    + "Ljava/util/OptionalDouble;)Lcom/mojang/renderpearl/api/commands/RenderPass;"))
    private RenderPass caustica$redirectForeground(CommandEncoder encoder, Supplier<String> name,
            GpuTextureView color, Optional<Vector4fc> clearColor, GpuTextureView depth, OptionalDouble clearDepth,
            Operation<RenderPass> original) {
        if (!RtUiOverlay.enabled() || RtFirstPerson.INSTANCE.capturing()) {
            return original.call(encoder, name, color, clearColor, depth, clearDepth);
        }
        RenderTarget overlay = RtUiOverlay.beginCompositeLayer(this.mainRenderTarget);
        return original.call(encoder, name, overlay.getColorTextureView(), clearColor,
                depth == null ? null : overlay.getDepthTextureView(), clearDepth);
    }

    @Inject(method = "render()V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/render/GuiRenderer;render()V", shift = At.Shift.AFTER))
    private void caustica$compositeUiOverlay(CallbackInfo ci) {
        RtComposite.INSTANCE.captureFgHudless(this.mainRenderTarget);
        RtUiOverlay.compositeIfUsed();
    }
}
