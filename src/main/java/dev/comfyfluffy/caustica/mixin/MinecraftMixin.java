package dev.comfyfluffy.caustica.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;

import dev.comfyfluffy.caustica.rt.RtComposite;
import dev.comfyfluffy.caustica.rt.RtFramePresenter;
import dev.comfyfluffy.caustica.rt.RtPresentTrace;
import dev.comfyfluffy.caustica.rt.RtReflex;
import dev.comfyfluffy.caustica.rt.RtUiOverlay;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reflex Phase 1b: the per-frame sleep call must run at the very start of the frame, before input
 * sampling/simulation. {@link Minecraft#runTick} is Minecraft's per-loop-iteration entry point (called once
 * per {@code while (running)} iteration in {@link Minecraft#run()}, right after
 * {@code RenderSystem.pollEvents()}), so its HEAD is the earliest hookable point in this codebase for that
 * purpose — the alternative (hooking inside {@code run()}'s loop body directly) isn't a clean Mixin target
 * since it's inline in a loop, not a call to a named method.
 *
 * <p>SIMULATION_START begins the tick/extract work. The first actual renderer consumes that pending
 * identity and ends simulation; renderFrame scopes also cover synchronous loading/menu draws and
 * clean up in finally. RENDERSUBMIT/PRESENT markers are set from
 * {@code GameRendererMixin}/{@code VulkanGpuSurfaceMixin} respectively. No-ops entirely unless Reflex is
 * enabled AND {@link RtReflex#applySleepMode} has already succeeded for the current swapchain.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
	@Shadow private boolean windowSurfaceNeedsReconfiguring;
	@Unique private boolean caustica$fgUsesFifo;
	@Unique private boolean caustica$reflexActive;
	@Unique private boolean caustica$reflexBoost;
	@Unique private boolean caustica$reflexStateInit;

	@Inject(method = "close", at = @At("HEAD"))
	private void caustica$destroyUiOverlayBeforeRendererShutdown(CallbackInfo ci) {
		RtUiOverlay.destroy();
	}

	@Inject(method = "runTick", at = @At("HEAD"))
	private void caustica$reflexSleepAndSimStart(boolean advanceGameTime, CallbackInfo ci) {
		VulkanDevice device = caustica$reflexDevice();
		long swapchain = RtReflex.INSTANCE.appliedSwapchain();
		if (device == null || swapchain == 0L) {
			return;
		}
		Minecraft game = (Minecraft) (Object) this;
		boolean watchForDhStall = game.level != null && game.isWindowActive() && !game.isPaused()
				&& RtComposite.distantHorizonsEnabled();
		RtReflex.INSTANCE.sleep(device.vkDevice(), swapchain, watchForDhStall);
		RtReflex.INSTANCE.beginSimulationFrame();
		RtReflex.INSTANCE.marker(device.vkDevice(), swapchain, RtReflex.MARKER_SIMULATION_START);
	}

	@WrapMethod(method = "renderFrame")
	private void caustica$reflexRenderScope(boolean advanceGameTime, Operation<Void> original) {
		boolean fgUsesFifo = RtFramePresenter.INSTANCE.isActive();
		if (caustica$fgUsesFifo != fgUsesFifo) {
			caustica$fgUsesFifo = fgUsesFifo;
			// Reconfigure on hot toggles. Vanilla already selects FIFO with VSync enabled.
			if (!((Minecraft) (Object) this).options.enableVsync().get()) {
				windowSurfaceNeedsReconfiguring = true;
			}
		}
		boolean reflexActive = RtReflex.enabled();
		boolean reflexBoost = dev.comfyfluffy.caustica.CausticaConfig.Rt.Reflex.LOW_LATENCY_BOOST.value();
		if (!caustica$reflexStateInit) {
			caustica$reflexStateInit = true;
			caustica$reflexActive = reflexActive;
			caustica$reflexBoost = reflexBoost;
		} else if (caustica$reflexActive != reflexActive) {
			caustica$reflexActive = reflexActive;
			caustica$reflexBoost = reflexBoost;
			windowSurfaceNeedsReconfiguring = true;
		} else if (reflexActive && caustica$reflexBoost != reflexBoost) {
			caustica$reflexBoost = reflexBoost;
			VulkanDevice dev = caustica$reflexDevice();
			long swap = RtReflex.INSTANCE.appliedSwapchain();
			if (dev != null && swap != 0L) {
				RtReflex.INSTANCE.applySleepMode(dev.vkDevice(), swap);
			}
		}
		long scope = RtReflex.INSTANCE.enterRenderScope();
		RtPresentTrace.Frame trace = RtPresentTrace.beginFrame();
		try {
			original.call(advanceGameTime);
		} finally {
			RtReflex.INSTANCE.endRenderScope(scope);
			RtPresentTrace.endFrame(trace);
		}
	}

	@ModifyArg(method = "renderFrame", index = 1, at = @At(value = "INVOKE",
			target = "Lcom/mojang/renderpearl/api/device/GpuSurface$PresentMode;getSupportedVsyncMode"
					+ "(Ljava/util/Collection;Z)Lcom/mojang/renderpearl/api/device/GpuSurface$PresentMode;"))
	private boolean caustica$selectFifoForFrameGeneration(boolean vsync) {
		return vsync || caustica$fgUsesFifo;
	}

	@WrapOperation(method = "renderFrame",
			at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;submit()V"))
	private void caustica$traceFrameSubmit(CommandEncoder encoder, Operation<Void> original) {
		long start = RtPresentTrace.start();
		original.call(encoder);
		if (start != 0) {
			RtPresentTrace.record(RtPresentTrace.Step.SUBMIT, start, System.nanoTime(), 0L, 0L, -1, 0, 0);
		}
	}

	private static VulkanDevice caustica$reflexDevice() {
		if (!RtReflex.enabled()) {
			return null;
		}
		return ((GpuDeviceAccessor) RenderSystem.getDevice()).caustica$getBackend() instanceof VulkanDevice device
				? device : null;
	}
}
