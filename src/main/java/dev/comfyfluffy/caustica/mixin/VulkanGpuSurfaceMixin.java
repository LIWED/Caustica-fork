package dev.comfyfluffy.caustica.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.Window;
import com.mojang.renderpearl.backend.api.CommandEncoderBackend;
import com.mojang.renderpearl.api.device.GpuSurface;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuSurface;
import dev.comfyfluffy.caustica.CausticaConfig;
import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.rt.RtComposite;
import dev.comfyfluffy.caustica.rt.RtDeviceBringup;
import dev.comfyfluffy.caustica.rt.RtFramePresenter;
import dev.comfyfluffy.caustica.rt.RtHdr;
import dev.comfyfluffy.caustica.rt.RtPresentPacer;
import dev.comfyfluffy.caustica.rt.RtPresentTrace;
import dev.comfyfluffy.caustica.rt.RtReflex;
import it.unimi.dsi.fastutil.longs.LongList;
import net.minecraft.client.Minecraft;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRSurface;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkAllocationCallbacks;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPresentIdKHR;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSurfaceCapabilitiesKHR;
import org.lwjgl.vulkan.VkSurfaceFormatKHR;
import org.lwjgl.vulkan.VkSwapchainCreateInfoKHR;
import org.lwjgl.vulkan.VkSwapchainLatencyCreateInfoNV;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.IntBuffer;
import java.nio.LongBuffer;

/**
 * HDR Phase 0 capability logging + PQ swapchain selection.
 *
 * <p>The {@link VulkanGpuSurface} constructor holds both the live {@code VkSurfaceKHR} and the physical
 * device, so we enumerate the surface's formats/color spaces there (once) for diagnostics.
 *
 * <p>When {@code caustica.rt.hdr.pqSwapchain} is on and the surface advertises HDR10_ST2084 (ST.2084/PQ,
 * paired with whatever pixel format the surface offers for it — commonly a 10-bit UNORM, but this is
 * discovered by scanning the surface's advertised formats rather than assumed), we steer Minecraft's
 * swapchain to it: vanilla {@code pickSwapchainSurfaceFormat} only accepts SDR (color space 0, format 37/44)
 * and {@code configure} hardcodes {@code imageColorSpace(0)}. We override the picked format and the
 * color-space arg. Falls back to the vanilla SDR path when the flag is off or PQ is unavailable; default off.
 */
@Mixin(VulkanGpuSurface.class)
public abstract class VulkanGpuSurfaceMixin {
	private static final int VK_COLOR_SPACE_HDR10_ST2084_EXT = 1000104008;

	@Shadow
	@Final
	private VulkanDevice device;

	@Shadow
	@Final
	private long surface;

	@Shadow
	@Final
	private org.lwjgl.vulkan.VkQueue presentQueue;

	@Shadow
	private long swapchain;

	@Shadow
	@Final
	private int swapchainImageFormat;

	@Shadow
	@Final
	private LongList swapchainImages;

	@Shadow
	private int currentImageIndex;

	@Shadow
	private int swapchainWidth;

	@Shadow
	private int swapchainHeight;

	@Shadow
	@Final
	private long[] acquireSemaphores;

	@Shadow
	private int currentAcquireSemaphore;

	@Shadow
	private long[] presentSemaphores;

	@Unique
	private int caustica$colorSpace = 0;
	@Unique
	private long caustica$pacedRealWaitSem;
	@Unique
	private long caustica$lastRealAcquireNs;
	@Unique
	private long caustica$refreshDurationNs;

	@Inject(method = "<init>(Lcom/mojang/renderpearl/backend/vulkan/VulkanDevice;J)V", at = @At("TAIL"))
	private void caustica$logHdrCapabilities(VulkanDevice device, long windowHandle, CallbackInfo ci) {
		try {
			RtHdr.logSurfaceCapabilities(this.device.vkDevice().getPhysicalDevice(), this.surface, this.swapchainImageFormat);
		} catch (Throwable t) {
			// Diagnostics only — never let HDR logging break surface creation.
		}
	}

	/**
	 * Pick a PQ (HDR10_ST2084) surface format when requested + available, before vanilla's SDR-only selection
	 * runs. Scans for any format the surface pairs with that color space rather than assuming a specific one
	 * (IHVs commonly pair it with a 10-bit UNORM like A2R10G10B10, but this must not be hardcoded). Sets
	 * {@link #caustica$colorSpace} so {@code configure} can pass the matching color space.
	 */
	@Inject(method = "pickSwapchainSurfaceFormat", at = @At("HEAD"), cancellable = true)
	private void caustica$pickPqFormat(VkSurfaceFormatKHR.Buffer formats, CallbackInfoReturnable<VkSurfaceFormatKHR> cir) {
		if (!CausticaConfig.Rt.Hdr.enabled()) {
			return;
		}
		for (int i = 0; i < formats.capacity(); i++) {
			VkSurfaceFormatKHR f = formats.get(i);
			if (f.colorSpace() == VK_COLOR_SPACE_HDR10_ST2084_EXT) {
				this.caustica$colorSpace = VK_COLOR_SPACE_HDR10_ST2084_EXT;
				CausticaMod.LOGGER.info("HDR: selecting PQ swapchain (format={}, colorSpace=HDR10_ST2084)", f.format());
				cir.setReturnValue(f);
				return;
			}
		}
		CausticaMod.LOGGER.warn("HDR: PQ swapchain requested but HDR10_ST2084 was not advertised by the surface; "
				+ "using SDR (enable OS/display HDR; on Linux use a native Wayland session with HDR enabled in the compositor)");
	}

	/** Replace the hardcoded {@code imageColorSpace(0)} with the PQ color space when one was selected. */
	@ModifyArg(method = "configure",
			at = @At(value = "INVOKE",
					target = "Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;imageColorSpace(I)Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;"),
			index = 0)
	private int caustica$overrideColorSpace(int original) {
		return this.caustica$colorSpace != 0 ? this.caustica$colorSpace : original;
	}

	/**
	 * Reflex Phase 1a: chain {@code VkSwapchainLatencyCreateInfoNV{latencyModeEnable=true}} into the
	 * swapchain's pNext at creation. Per spec {@code vkSetLatencySleepModeNV} (not called yet — lands with
	 * the sleep loop) only takes effect on a swapchain created with this flag, so it has to be set here,
	 * before there's any other reason to touch swapchain creation. Preserves whatever pNext was already
	 * there (currently nothing else chains one). The extra struct is stack-allocated and only needs to
	 * survive this call — Vulkan reads pNext chains synchronously during {@code vkCreateSwapchainKHR}, it
	 * doesn't retain the pointer afterward, so freeing it when this method's stack frame pops is safe even
	 * though {@code pCreateInfo} isn't touched again after this point in {@code configure()}. No-op (calls
	 * through unchanged) when Reflex isn't enabled + device-supported.
	 */
	@Inject(method = "destroySwapchain", at = @At("HEAD"))
	private void caustica$releasePacerBeforeDestroySwapchain(CallbackInfo ci) {
		this.caustica$pacedRealWaitSem = 0L;
		RtPresentPacer.INSTANCE.releaseAndWaitPacerQueue();
	}

	@Inject(method = "destroySwapchain", at = @At("TAIL"))
	private void caustica$resetPacerSemaphoresAfterDestroySwapchain(CallbackInfo ci) {
		RtPresentPacer.INSTANCE.destroySwapchainSemaphores();
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void caustica$releasePacerBeforeClose(CallbackInfo ci) {
		this.caustica$pacedRealWaitSem = 0L;
		RtPresentPacer.INSTANCE.releaseAndWaitPacerQueue();
	}

	@Redirect(method = "configure",
			at = @At(value = "INVOKE",
					target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkCreateSwapchainKHR(Lorg/lwjgl/vulkan/VkDevice;Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Ljava/nio/LongBuffer;)I"))
	private int caustica$createSwapchainWithReflex(VkDevice device, VkSwapchainCreateInfoKHR pCreateInfo,
			VkAllocationCallbacks pAllocator, LongBuffer pSwapchain) {
		long originalChain = pCreateInfo.pNext();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			// With 2x+ DLSS-FG (and present pacing), each frame group holds generated + real images in flight
			// alongside the next frame's acquired images (plus 1 DWM/compositor-owned image on Windows).
			// Request at least 5 images (clamped to surface maxImageCount) whenever RT is active and FG or
			// FG Frame Pacing is enabled so graphicsQueue never stalls waiting on acquireSem during overlap.
			boolean wantsExtraImages = RtDeviceBringup.rtRequested()
					&& (dev.comfyfluffy.caustica.rt.pipeline.RtDlssFg.enabled()
							|| CausticaConfig.Rt.Fg.FRAME_PACING.value());
			if (wantsExtraImages && pCreateInfo.minImageCount() < 5) {
				VkSurfaceCapabilitiesKHR caps = VkSurfaceCapabilitiesKHR.calloc(stack);
				if (KHRSurface.vkGetPhysicalDeviceSurfaceCapabilitiesKHR(
						device.getPhysicalDevice(), this.surface, caps) == VK10.VK_SUCCESS) {
					int desired = Math.max(pCreateInfo.minImageCount(), 5);
					int maxImages = caps.maxImageCount();
					if (maxImages > 0) {
						desired = Math.min(desired, maxImages);
					}
					if (desired > pCreateInfo.minImageCount()) {
						pCreateInfo.minImageCount(desired);
					}
				}
			}
			boolean reflex = RtReflex.enabled();
			if (reflex) {
				VkSwapchainLatencyCreateInfoNV latency = VkSwapchainLatencyCreateInfoNV.calloc(stack).sType$Default();
				latency.pNext(originalChain);
				latency.latencyModeEnable(RtReflex.INSTANCE.useSwapchainLatencyMode());
				pCreateInfo.pNext(latency.address());
			}
			int result;
			try {
				result = KHRSwapchain.vkCreateSwapchainKHR(device, pCreateInfo, pAllocator, pSwapchain);
			} finally {
				pCreateInfo.pNext(originalChain);
			}
			if (result == VK10.VK_SUCCESS) {
				if (reflex) {
					RtReflex.INSTANCE.swapchainRecreated();
				}
				this.caustica$pacedRealWaitSem = 0L;
				this.caustica$lastRealAcquireNs = 0L;
				this.caustica$refreshDurationNs = caustica$queryDisplayRefreshDurationNs();
			}
			return result;
		}
	}

	@Unique
	private static long caustica$queryDisplayRefreshDurationNs() {
		try {
			Minecraft mc = Minecraft.getInstance();
			Window window = mc != null ? mc.getWindow() : null;
			Monitor monitor = window != null ? window.findBestMonitor() : null;
			if (monitor != null && monitor.currentMode() != null) {
				float hz = monitor.currentMode().getRefreshRate();
				if (hz >= 24.0f && hz <= 1000.0f) {
					return Math.round(1_000_000_000.0 / hz);
				}
			}
		} catch (Throwable ignored) {
			// Early startup before Window is ready — safe to leave 0 (falls back to 2 ms floor).
		}
		return 0L;
	}

	/**
	 * Reflex Phase 1b: (re)apply the sleep-mode config for the just-(re)configured swapchain. Per spec this
	 * is scoped to a specific swapchain object, so it must be re-called whenever {@code configure()} builds a
	 * new one (e.g. resize) — {@link RtReflex#applySleepMode} is idempotent (no-op if unchanged), so calling
	 * it unconditionally here is cheap. No-op when Reflex isn't enabled + device-supported.
	 */
	@Inject(method = "configure", at = @At("TAIL"))
	private void caustica$applyReflexSleepMode(GpuSurface.Configuration config, CallbackInfo ci) {
		if (RtDeviceBringup.reflexEnabled()) {
			RtReflex.INSTANCE.applySleepMode(this.device.vkDevice(), this.swapchain);
		}
		// DLSS-FG diagnostic: MAILBOX/IMMEDIATE present modes let a later present silently replace/skip an
		// earlier queued-but-not-yet-scanned-out one, which would drop FG's generated frame before the
		// display ever shows it — even though our vkQueuePresentKHR call itself reports success. FIFO is the
		// only mode that guarantees every queued present gets its own vblank. Log once per (re)configure so
		// this is checkable without guessing at the in-game V-Sync setting.
		if (dev.comfyfluffy.caustica.rt.pipeline.RtDlssFg.enabled()) {
			double refreshHz = this.caustica$refreshDurationNs > 0L ? 1.0e9 / this.caustica$refreshDurationNs : 0.0;
			CausticaMod.LOGGER.info("DLSS-FG: swapchain present mode = {}, images = {}, pacerQueue = {}, "
					+ "pacingConfig = {}, refreshHz = {} (FIFO required for generated frames "
					+ "to actually display; MAILBOX/IMMEDIATE will silently drop them — enable V-Sync if not FIFO)",
					config.presentMode(), this.swapchainImages.size(),
					RtPresentPacer.INSTANCE.isAvailable(), CausticaConfig.Rt.Fg.FRAME_PACING.value(),
					String.format("%.1f", refreshHz));
		}
	}

	/**
	 * Marker IDs belong to the current application-rendered frame. The independent VkPresentIdKHR
	 * sequence identifies this actual WSI present and must not be used for those markers.
	 * Generated-frame presents retain their existing mechanism in RtFramePresenter; complete FG/OOB
	 * attribution is a separate change. No-op passthrough until Reflex is applied to this swapchain.
	 */
	@Redirect(method = "present",
			at = @At(value = "INVOKE",
					target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkQueuePresentKHR(Lorg/lwjgl/vulkan/VkQueue;Lorg/lwjgl/vulkan/VkPresentInfoKHR;)I"))
	private int caustica$presentWithReflex(VkQueue queue, VkPresentInfoKHR presentInfo) {
		long pacedWaitSem = this.caustica$pacedRealWaitSem;
		this.caustica$pacedRealWaitSem = 0L;
		boolean reflexActive = RtReflex.enabled() && this.swapchain == RtReflex.INSTANCE.appliedSwapchain();
		if (!reflexActive) {
			return caustica$traceRealPresent(queue, presentInfo, 0L, pacedWaitSem);
		}
		VkDevice vkDevice = this.device.vkDevice();
		// Own counter (not currentSimFrameId()): Minecraft can present outside the normal tick loop (e.g.
		// Minecraft.setScreenAndShow's synchronous redraw when opening a world), so presentID must advance on
		// every actual vkQueuePresentKHR call, not just once per sleep()/runTick — otherwise a stale, already-
		// used id gets resent and VUID-VkPresentIdKHR-presentIds-04999 fires.
		long presentId = RtReflex.INSTANCE.advancePresentId();
		RtReflex.INSTANCE.marker(vkDevice, this.swapchain, RtReflex.MARKER_RENDERSUBMIT_END);
		RtReflex.INSTANCE.marker(vkDevice, this.swapchain, RtReflex.MARKER_PRESENT_START);
		int result;
		if (RtDeviceBringup.presentIdEnabled()) {
			long oldChain = presentInfo.pNext();
			try (MemoryStack stack = MemoryStack.stackPush()) {
				VkPresentIdKHR vkPresentId = VkPresentIdKHR.calloc(stack).sType$Default()
						.pNext(oldChain)
						.swapchainCount(1)
						.pPresentIds(stack.longs(presentId));
				presentInfo.pNext(vkPresentId.address());
				try {
					result = caustica$traceRealPresent(queue, presentInfo, presentId, pacedWaitSem);
				} finally {
					presentInfo.pNext(oldChain);
				}
			}
		} else {
			result = caustica$traceRealPresent(queue, presentInfo, 0L, pacedWaitSem);
		}
		RtReflex.INSTANCE.marker(vkDevice, this.swapchain, RtReflex.MARKER_PRESENT_END);
		return result;
	}

	@Unique
	private int caustica$traceRealPresent(VkQueue queue, VkPresentInfoKHR presentInfo, long presentId, long pacedWaitSem) {
		long traceStart = RtPresentTrace.start();
		long start = traceStart != 0L ? traceStart : System.nanoTime();
		VkQueue effectiveQueue = RtPresentPacer.INSTANCE.resolvePresentQueue(this.device, queue);
		int result;
		if (pacedWaitSem != 0L) {
			LongBuffer origWaits = presentInfo.pWaitSemaphores();
			try (MemoryStack stack = MemoryStack.stackPush()) {
				presentInfo.pWaitSemaphores(stack.longs(pacedWaitSem));
				try {
					result = KHRSwapchain.vkQueuePresentKHR(effectiveQueue, presentInfo);
				} finally {
					presentInfo.pWaitSemaphores(origWaits);
				}
			}
		} else {
			result = KHRSwapchain.vkQueuePresentKHR(effectiveQueue, presentInfo);
		}
		long end = System.nanoTime();
		RtFramePresenter.INSTANCE.recordRealPresentNs(end - start);
		RtReflex.INSTANCE.observeRealPresent(this.swapchain, end, end - start,
				pacedWaitSem != 0L && result == VK10.VK_SUCCESS);
		if (traceStart != 0L) {
			RtPresentTrace.record(RtPresentTrace.Step.PRESENT_REAL, traceStart, end, this.swapchain,
					presentId, this.currentImageIndex, 0, result);
		}
		if (result == KHRSwapchain.VK_ERROR_OUT_OF_DATE_KHR) {
			RtPresentPacer.INSTANCE.releaseAllPending();
		}
		return result;
	}

	@WrapOperation(method = "acquireNextTexture",
			at = @At(value = "INVOKE",
					target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkAcquireNextImageKHR(Lorg/lwjgl/vulkan/VkDevice;JJJJLjava/nio/IntBuffer;)I"))
	private int caustica$traceRealAcquire(VkDevice vkDevice, long swapchain, long timeout, long semaphore,
			long fence, IntBuffer image, Operation<Integer> original) {
		long traceStart = RtPresentTrace.start();
		long start = traceStart != 0L ? traceStart : System.nanoTime();
		int result = original.call(vkDevice, swapchain, timeout, semaphore, fence, image);
		long end = System.nanoTime();
		this.caustica$lastRealAcquireNs = Math.max(0L, end - start);
		if (traceStart != 0L) {
			int index = result == VK10.VK_SUCCESS || result == KHRSwapchain.VK_SUBOPTIMAL_KHR
					? image.get(image.position()) : -1;
			RtPresentTrace.record(RtPresentTrace.Step.ACQUIRE_REAL, traceStart, end, swapchain,
					0L, index, 0, result);
		}
		return result;
	}

	/**
	 * Step C — world-only HDR present. When the RT renderer has a fresh PQ HDR image and the swapchain is
	 * PQ, blit that image straight into the swapchain instead of Minecraft's SDR main target. Replaces the
	 * vanilla blit entirely (the SDR target + its UI are bypassed for now; UI compositing is a later step).
	 *
	 * <p>Because this cancels {@code blitFromTexture} at HEAD, the normal {@code caustica$presentGeneratedFrames}
	 * TAIL inject below never runs on HDR frames — so DLSS-FG's extra-present step is invoked explicitly here,
	 * right after the real HDR frame is recorded, using the just-composited {@code hdrDisplayImage} (already
	 * UI-composited by {@code presentHdr}) as the interpolation source instead of the SDR main target.
	 */
	@Inject(method = "blitFromTexture", at = @At("HEAD"), cancellable = true)
	private void caustica$presentHdr(CommandEncoderBackend commandEncoder, GpuTextureView textureView, CallbackInfo ci) {
		if (this.currentImageIndex < 0) {
			return;
		}
		RtComposite rt = RtComposite.INSTANCE;
		long swapchainImage = this.swapchainImages.getLong(this.currentImageIndex);
		long acquireSem = this.acquireSemaphores[this.currentAcquireSemaphore];
		long presentSem = this.presentSemaphores[this.currentImageIndex];
		if (rt.isHdrPresentActive()) {
			VulkanCommandEncoder enc = (VulkanCommandEncoder) commandEncoder;
			rt.presentHdr(enc, swapchainImage, this.swapchainWidth, this.swapchainHeight, acquireSem, presentSem);
			caustica$presentGeneratedFramesHdr(enc, rt);
			ci.cancel();
			return;
		}
		// Non-RT frame (menu, title panorama, loading screen) on a PQ swapchain: vanilla's raw SDR blit would
		// misdisplay (SDR bytes reinterpreted as PQ codes). Convert sRGB -> PQ at paper white instead. Falls
		// through to vanilla SDR if conversion resources aren't ready or the source view is not a Vulkan view.
		if (rt.isPqSdrPresentActive()) {
			long sdrView = caustica$vkImageView(textureView);
			if (sdrView != 0L && rt.presentSdrToPq((VulkanCommandEncoder) commandEncoder, swapchainImage,
					this.swapchainWidth, this.swapchainHeight, sdrView, acquireSem, presentSem)) {
				ci.cancel();
			}
		}
	}

	@Unique
	private static long caustica$vkImageView(GpuTextureView view) {
		return view instanceof com.mojang.renderpearl.backend.vulkan.VulkanGpuTextureView v ? v.vkImageView() : 0L;
	}

	/**
	 * DLSS Frame Generation (slice 2): after Minecraft blits the real frame into its acquired swapchain image
	 * (but before {@code present()} shows it), present the generated frame(s) into additional swapchain images
	 * via {@link RtFramePresenter}, so the display order is generated-then-real. Runs only on the normal
	 * present path — the HDR/PQ present hooks cancel {@code blitFromTexture} at HEAD, so this TAIL is
	 * skipped there (HDR+FG deferred). Iteration 1 duplicates the final frame (no DLSSG eval yet).
	 */
	@Inject(method = "blitFromTexture", at = @At("TAIL"))
	private void caustica$presentGeneratedFrames(CommandEncoderBackend commandEncoder, GpuTextureView textureView, CallbackInfo ci) {
		if (this.currentImageIndex < 0 || !RtFramePresenter.INSTANCE.isActive()) {
			return;
		}
		long srcImage = textureView.texture() instanceof com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture t ? t.vkImage() : 0L;
		long srcView = caustica$vkImageView(textureView);
		if (srcImage == 0L) {
			return;
		}
		int generatedCount = dev.comfyfluffy.caustica.rt.pipeline.RtDlssFg.INSTANCE.effectiveMultiFrameCount();
		RtFramePresenter.INSTANCE.prepareExtraFrames((VulkanCommandEncoder) commandEncoder, this.device,
				this.swapchain, this.swapchainImages, this.presentSemaphores,
				this.swapchainWidth, this.swapchainHeight,
				srcView, srcImage, textureView.getWidth(0), textureView.getHeight(0), generatedCount, false);
	}

	/**
	 * DLSS-FG on the HDR present path: same extra-present mechanism as {@link #caustica$presentGeneratedFrames},
	 * but sourced from the HDR backbuffer ({@link RtComposite#hdrBackbufferView()}/{@code hdrBackbufferImage()})
	 * since HDR frames never reach that TAIL inject (HEAD cancels {@code blitFromTexture} above). No-op if FG
	 * isn't active or the HDR backbuffer isn't available (shouldn't happen right after a successful
	 * {@code presentHdr} call, but mirrors the defensive {@code srcImage == 0L} check in the SDR path).
	 */
	@Unique
	private void caustica$presentGeneratedFramesHdr(VulkanCommandEncoder enc, RtComposite rt) {
		if (this.currentImageIndex < 0 || !RtFramePresenter.INSTANCE.isActive()) {
			return;
		}
		long hdrView = rt.hdrBackbufferView();
		long hdrImage = rt.hdrBackbufferImage();
		if (hdrImage == 0L) {
			return;
		}
		int generatedCount = dev.comfyfluffy.caustica.rt.pipeline.RtDlssFg.INSTANCE.effectiveMultiFrameCount();
		RtFramePresenter.INSTANCE.prepareExtraFrames(enc, this.device, this.swapchain, this.swapchainImages,
				this.presentSemaphores, this.swapchainWidth, this.swapchainHeight,
				hdrView, hdrImage, this.swapchainWidth, this.swapchainHeight, generatedCount, true);
	}

	// Present the FG-generated frame(s) acquired/recorded at blitFromTexture TAIL — at present() HEAD, after
	// Minecraft.java's encoder.submit() has flushed (so our present semaphores are signaled) and before MC
	// presents the real frame, giving display order generated-then-real.
	@Inject(method = "present", at = @At("HEAD"))
	private void caustica$flushGeneratedPresents(CallbackInfo ci) {
		if (this.caustica$refreshDurationNs == 0L) {
			this.caustica$refreshDurationNs = caustica$queryDisplayRefreshDurationNs();
		}
		long realAcquireNs = this.caustica$lastRealAcquireNs;
		this.caustica$lastRealAcquireNs = 0L;
		int realIdx = this.currentImageIndex;
		long rawRealSem = (realIdx >= 0 && this.presentSemaphores != null && realIdx < this.presentSemaphores.length)
				? this.presentSemaphores[realIdx] : 0L;
		VkQueue effectivePresentQueue = RtPresentPacer.INSTANCE.resolvePresentQueue(this.device, this.presentQueue);
		this.caustica$pacedRealWaitSem = RtFramePresenter.INSTANCE.flushPendingPresents(
				this.swapchain, effectivePresentQueue, this.swapchainImages.size(),
				realIdx, rawRealSem, this.caustica$refreshDurationNs, realAcquireNs);
	}
}
