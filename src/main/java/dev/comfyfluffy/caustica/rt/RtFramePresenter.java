package dev.comfyfluffy.caustica.rt;

import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;

import dev.comfyfluffy.caustica.CausticaConfig;
import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.rt.accel.RtImage;
import dev.comfyfluffy.caustica.rt.pipeline.RtDlssFg;

import it.unimi.dsi.fastutil.longs.LongList;

import net.minecraft.client.Minecraft;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.KHRSynchronization2;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkImageBlit;
import org.lwjgl.vulkan.VkImageMemoryBarrier2;
import org.lwjgl.vulkan.VkMemoryBarrier2;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSemaphoreCreateInfo;

import java.nio.IntBuffer;
import java.nio.LongBuffer;

/**
 * DLSS Frame Generation present engine (slice 2). Shows more than one image per rendered frame: the
 * generated frame(s), then the real frame.
 *
 * <p>It hooks Minecraft's frame tail (Minecraft.java: {@code blitFromTexture} → {@code encoder.submit()} →
 * {@code present()}). At {@code blitFromTexture} TAIL it acquires extra swapchain image(s) and records a
 * Y-flipped blit into <em>Minecraft's own command encoder</em> (the persistent singleton), so MC's
 * once-per-frame {@code submit()} flushes our work in the same {@code vkQueueSubmit} that signals the real
 * frame — this is what makes our present semaphores actually get signaled (the deferred-submit model is why
 * a self-contained present here failed validation). Then at {@code present()} HEAD we present the extra
 * image(s) before MC presents the real one, giving display order generated-then-real.
 *
 * <p>The generated frame is {@link RtDlssFg}'s real DLSSG-interpolated output (via
 * {@link RtComposite#fgInterpolate}); when there's simply no captured RT frame this tick (menu/loading/
 * transition — routine) it falls back to duplicating the real frame for just that one frame (see
 * {@code interpFallbackDuplicate} in the present-rate log), but a genuine FG failure is fatal (see that
 * method's docs) rather than silently duplicating forever. Called from both present paths — the normal SDR
 * {@code blitFromTexture} TAIL, and (via {@code hdrBackbuffer=true}) explicitly from inside the HDR present
 * hook, since the HDR/PQ path cancels {@code blitFromTexture} at HEAD and never reaches the TAIL inject.
 * Gated by {@code caustica.rt.fg} (default off).
 */
public final class RtFramePresenter {
    public static final RtFramePresenter INSTANCE = new RtFramePresenter();

    private static final long ACQUIRE_TIMEOUT_NS = 5_000_000_000L;

    private static final long LOG_INTERVAL_NS = 1_000_000_000L;

    private long[] acquireSemaphores = new long[0];
    private int acquireCursor;
    private boolean failed;

    // Frames acquired + recorded this frame, awaiting present at present() HEAD (after MC's submit flush).
    private int[] pendingImageIndex = new int[0];
    private long[] pendingPresentSem = new long[0];
    private int pendingCount;
    private int requestedExtraFrames;
    private int interpFallbackThisFrame;
    private long preparedGroupSeq;
    private long genAcquireTotalNsThisFrame;
    private long genAcquireMaxNsThisFrame;
    private volatile boolean lastPacingActive;

    // Present-rate diagnostics: real vs generated vkQueuePresentKHR calls per second, independent of MC's own
    // fps counter (which only counts rendered/simulated frames, not our extra presents).
    private long logWindowStartNs;
    private int realFramesInWindow;
    private int generatedFramesInWindow;
    private int interpOkInWindow;
    private int interpFallbackInWindow;
    private long prepareNsInWindow;
    private long interpolateNsInWindow;
    private long acquireNsInWindow;
    private long presentNsInWindow;
    private long realPresentNsInWindow;

    private RtFramePresenter() {
        if(RtFgPresentDiagnostics.DUPLICATE) {
            CausticaMod.LOGGER.info("FG DIAGNOSTIC: generated presentation slots show the current real backbuffer; "
                    + "NGX evaluation and extra presents still run. This package tests content versus presentation cadence.");
        }
    }

    /** Whether FG extra-present should run this frame (enabled, available, in a world). */
    public boolean isActive() {
        return !failed && RtDlssFg.enabled() && RtDlssFg.INSTANCE.isAvailable()
                && !RtDlssFg.INSTANCE.setupBlockedByMemory()
                && Minecraft.getInstance().level != null;
    }

    /** True while the dedicated-queue FG present pacer is actively spacing frame groups. */
    public boolean isPacerActive() {
        return lastPacingActive && !failed && CausticaConfig.Rt.Fg.FRAME_PACING.value()
                && RtPresentPacer.INSTANCE.isAvailable();
    }

    /**
     * Acquire {@code generatedCount} extra swapchain images and record a Y-flipped blit of {@code srcImage}
     * (the final rendered frame, GENERAL layout) into each, using Minecraft's command encoder {@code enc} so
     * the work rides MC's next {@code submit()}. The presents happen later in {@link #flushPendingPresents}.
     * Blits DLSSG's real interpolated output per generated frame, or a duplicate of the real frame when RT
     * simply isn't producing frames this tick (routine). A genuine DLSSG failure latches FG off for the
     * session — see {@link RtComposite#fgInterpolate}.
     *
     * @param hdrBackbuffer whether {@code backbufferView}/{@code srcImage} is the PQ HDR backbuffer
     *     ({@link RtComposite#hdrBackbufferView()}, already UI-composited) rather than the SDR main target —
     *     selects DLSSG's HDR backbuffer format/flag in {@link RtComposite#fgInterpolate}.
     */
    public void prepareExtraFrames(VulkanCommandEncoder enc, VulkanDevice device, long swapchain,
            LongList swapchainImages, long[] presentSemaphores, int swapW, int swapH,
            long backbufferView, long srcImage, int srcW, int srcH, int generatedCount, boolean hdrBackbuffer) {
        long prepareStart = System.nanoTime();
        pendingCount = 0;
        requestedExtraFrames = generatedCount;
        interpFallbackThisFrame = 0;
        preparedGroupSeq = 0L;
        genAcquireTotalNsThisFrame = 0L;
        genAcquireMaxNsThisFrame = 0L;
        if (failed || swapchain == 0L || srcImage == 0L || generatedCount <= 0) {
            return;
        }
        try {
            ensureCapacity(device, swapchainImages.size() + 1, generatedCount);
            for (int i = 0; i < generatedCount; i++) {
                // null = no captured RT frame this tick (menu/loading/transition — routine, not a bug): fall
                // back to duplicating the real frame for just this one frame. A genuine FG failure instead
                // throws, caught below, which disables FG for the session.
                long interpolateStart = System.nanoTime();
                // NGX sizes every color resource from the backbuffer extent. The swapchain extent
                // only applies to the presentation blit and can differ in fullscreen.
                RtImage interp = RtComposite.INSTANCE.fgInterpolate(enc, backbufferView, srcImage,
                        srcW, srcH, i + 1, generatedCount, hdrBackbuffer);
                long interpolateEnd = System.nanoTime();
                interpolateNsInWindow += interpolateEnd - interpolateStart;
                RtPresentTrace.record(RtPresentTrace.Step.RECORD_GENERATED, interpolateStart, interpolateEnd,
                        swapchain, 0L, -1, i + 1, interp != null ? 0 : -1);
                if (RtDlssFg.INSTANCE.setupBlockedByMemory()) return;
                if (interp != null) {
                    interpOkInWindow++;
                } else {
                    interpFallbackInWindow++;
                    interpFallbackThisFrame++;
                }
                // Evaluate above even in the diagnostic: skipping it would also change GPU workload
                // and timing. Only replace the generated slot's image, preserving acquire/present flow.
                RtFgPresentDiagnostics.Source selected=RtFgPresentDiagnostics.select(RtFgPresentDiagnostics.DUPLICATE,
                        srcImage,srcW,srcH,interp!=null?interp.image:0L,interp!=null?interp.width:0,
                        interp!=null?interp.height:0,swapW,swapH);
                long blitSrc=selected.image();
                int copyW=selected.width(),copyH=selected.height();

                long acquireSem = acquireSemaphores[acquireCursor];
                acquireCursor = (acquireCursor + 1) % acquireSemaphores.length;

                int imageIndex;
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    IntBuffer pIndex = stack.callocInt(1);
                    long acquireStart = System.nanoTime();
                    int r = KHRSwapchain.vkAcquireNextImageKHR(device.vkDevice(), swapchain, ACQUIRE_TIMEOUT_NS, acquireSem, 0L, pIndex);
                    long acquireEnd = System.nanoTime();
                    long acquireElapsed = Math.max(0L, acquireEnd - acquireStart);
                    acquireNsInWindow += acquireElapsed;
                    genAcquireTotalNsThisFrame += acquireElapsed;
                    if (acquireElapsed > genAcquireMaxNsThisFrame) {
                        genAcquireMaxNsThisFrame = acquireElapsed;
                    }
                    boolean acquired = r == VK10.VK_SUCCESS || r == KHRSwapchain.VK_SUBOPTIMAL_KHR;
                    imageIndex = acquired ? pIndex.get(0) : -1;
                    RtPresentTrace.record(RtPresentTrace.Step.ACQUIRE_GENERATED, acquireStart, acquireEnd,
                            swapchain, 0L, imageIndex, i + 1, r);
                    if (!acquired) {
                        return; // out-of-date/timeout: present what we have, let MC recover
                    }
                }
                long dstImage = swapchainImages.getLong(imageIndex);
                long presentSem = presentSemaphores[imageIndex];
                recordBlit(enc, blitSrc, dstImage, copyW, copyH, acquireSem, presentSem);

                pendingImageIndex[pendingCount] = imageIndex;
                pendingPresentSem[pendingCount] = presentSem;
                pendingCount++;
            }
            if (pendingCount == generatedCount
                    && interpFallbackThisFrame == 0
                    && swapchainImages.size() >= 4
                    && CausticaConfig.Rt.Fg.FRAME_PACING.value()
                    && RtPresentPacer.INSTANCE.isAvailable()) {
                preparedGroupSeq = RtPresentPacer.INSTANCE.markGpuFrameReady(device, enc, swapchainImages.size());
            }
        } catch (Throwable t) {
            failed = true;
            pendingCount = 0;
            CausticaMod.LOGGER.error("DLSS-FG present-record failed; frame generation disabled", t);
        } finally {
            prepareNsInWindow += System.nanoTime() - prepareStart;
        }
    }

    /** Records elapsed CPU time of Minecraft's real {@code vkQueuePresentKHR} for diagnostics. */
    public void recordRealPresentNs(long elapsedNs) {
        if (elapsedNs > 0L) {
            realPresentNsInWindow += elapsedNs;
        }
    }

    /**
     * Present the frames acquired in {@link #prepareExtraFrames} (call at {@code present()} HEAD, after MC's
     * {@code submit()} has flushed — so the present semaphores are signaled — and before MC presents the real
     * frame, giving generated-then-real order).
     *
     * <p>When FG Frame Pacing is enabled and a dedicated pacer queue is available on a 4+-image swapchain,
     * {@code gen[0]} is presented immediately (zero added latency) while the real frame's (and any extra MFG
     * generated frames') present wait semaphore is bridged through {@link RtPresentPacer} so the monitor sees
     * evenly spaced GPU completions without touching {@code VK_EXT_present_timing}.
     *
     * @return paced binary wait semaphore for the subsequent real {@code vkQueuePresentKHR}, or {@code 0} to
     *     keep Minecraft's original {@code presentSemaphores[realImageIndex]}.
     */
    public long flushPendingPresents(long swapchain, VkQueue presentQueue, int swapchainImageCount,
            int realImageIndex, long rawRealPresentSem, long refreshDurationNs, long realAcquireWaitNs) {
        int presentedThisFrame = 0;
        boolean pacingEnabled = CausticaConfig.Rt.Fg.FRAME_PACING.value();
        RtPresentPacer pacer = RtPresentPacer.INSTANCE;
        int expected = pendingCount;
        long groupSeq = preparedGroupSeq;
        boolean eligible = !failed
                && pacingEnabled
                && pacer.isAvailable()
                && groupSeq > 0L
                && swapchainImageCount >= 4
                && expected > 0
                && expected == requestedExtraFrames
                && interpFallbackThisFrame == 0
                && realImageIndex >= 0
                && rawRealPresentSem != 0L;
        if (!eligible && lastPacingActive) {
            pacer.releaseAllPending();
            lastPacingActive = false;
        }
        long pacedRealSem = 0L;
        long firstReleaseSeq = eligible ? pacer.peekNextReleaseSeq() : 0L;
        int bridgedSlots = 0;
        boolean outOfDate = false;
        if (!failed && pendingCount != 0) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                for (int i = 0; i < pendingCount; i++) {
                    long waitSem = pendingPresentSem[i];
                    if (eligible && i > 0) {
                        long bridged = pacer.bridgeSlot(waitSem, pendingImageIndex[i], true);
                        if (bridged != 0L) {
                            waitSem = bridged;
                            bridgedSlots++;
                        } else {
                            eligible = false;
                        }
                    }
                    VkPresentInfoKHR present = VkPresentInfoKHR.calloc(stack).sType$Default();
                    present.pWaitSemaphores(stack.longs(waitSem));
                    present.swapchainCount(1);
                    present.pSwapchains(stack.longs(swapchain));
                    present.pImageIndices(stack.ints(pendingImageIndex[i]));
                    long presentStart = System.nanoTime();
                    int result = KHRSwapchain.vkQueuePresentKHR(presentQueue, present);
                    long presentEnd = System.nanoTime();
                    presentNsInWindow += presentEnd - presentStart;
                    RtPresentTrace.record(RtPresentTrace.Step.PRESENT_GENERATED, presentStart, presentEnd,
                            swapchain, 0L, pendingImageIndex[i], i + 1, result);
                    if (result == KHRSwapchain.VK_ERROR_OUT_OF_DATE_KHR) {
                        outOfDate = true;
                        CausticaMod.LOGGER.debug("DLSS-FG generated present returned VK_ERROR_OUT_OF_DATE_KHR; deferring recovery to real present");
                        break;
                    }
                    if (result == VK10.VK_SUCCESS || result == KHRSwapchain.VK_SUBOPTIMAL_KHR) {
                        presentedThisFrame++;
                    } else {
                        CausticaMod.LOGGER.warn("DLSS-FG generated vkQueuePresentKHR returned {}", result);
                    }
                }
                if (eligible && !outOfDate && presentedThisFrame == expected) {
                    long bridgedReal = pacer.bridgeSlot(rawRealPresentSem, realImageIndex, false);
                    if (bridgedReal != 0L) {
                        bridgedSlots++;
                        pacedRealSem = bridgedReal;
                        long totalAcquireWait = Math.max(0L, realAcquireWaitNs) + genAcquireTotalNsThisFrame;
                        long maxAcquireWait = Math.max(Math.max(0L, realAcquireWaitNs), genAcquireMaxNsThisFrame);
                        pacer.commitGroup(swapchain, groupSeq, firstReleaseSeq, bridgedSlots,
                                expected, refreshDurationNs, totalAcquireWait, maxAcquireWait);
                        lastPacingActive = true;
                    } else if (bridgedSlots > 0) {
                        pacer.releaseAllPending();
                    }
                } else if (bridgedSlots > 0) {
                    pacer.releaseAllPending();
                }
            } catch (Throwable t) {
                failed = true;
                pacedRealSem = 0L;
                pacer.releaseAllPending();
                CausticaMod.LOGGER.error("DLSS-FG present failed; frame generation disabled", t);
            } finally {
                pendingCount = 0;
                requestedExtraFrames = 0;
                interpFallbackThisFrame = 0;
                preparedGroupSeq = 0L;
                genAcquireTotalNsThisFrame = 0L;
                genAcquireMaxNsThisFrame = 0L;
            }
        } else {
            requestedExtraFrames = 0;
            interpFallbackThisFrame = 0;
            preparedGroupSeq = 0L;
            genAcquireTotalNsThisFrame = 0L;
            genAcquireMaxNsThisFrame = 0L;
        }
        if (RtDlssFg.enabled()) {
            logPresentRate(presentedThisFrame, pacingEnabled && pacer.isAvailable(), refreshDurationNs);
        }
        return pacedRealSem;
    }

    /**
     * Debug diagnostic (2026-07-01): tracks real vs generated {@code vkQueuePresentKHR} calls per second,
     * separate from MC's own fps counter — that counter only reflects simulated/rendered frames
     * (blitFromTexture calls), so it would NOT show an increase from FG's extra presents even if the display
     * is genuinely receiving more frames. Logged only when {@code caustica.rt.fg} is enabled.
     */
    private void logPresentRate(int generatedThisFrame, boolean pacingAvailable, long refreshDurationNs) {
        realFramesInWindow++;
        generatedFramesInWindow += generatedThisFrame;
        long now = System.nanoTime();
        if (logWindowStartNs == 0L) {
            logWindowStartNs = now;
            return;
        }
        long elapsed = now - logWindowStartNs;
        if (elapsed < LOG_INTERVAL_NS) {
            return;
        }
        double seconds = elapsed / 1.0e9;
        double realFps = realFramesInWindow / seconds;
        double totalFps = (realFramesInWindow + generatedFramesInWindow) / seconds;
        double refreshHz = refreshDurationNs > 0L ? 1.0e9 / refreshDurationNs : 0.0;
        RtPresentPacer.Stats pacerStats = RtPresentPacer.INSTANCE.drainStats();
        int denom = Math.max(pacerStats.pacedGroups(), 1);
        CausticaMod.LOGGER.info(
                "[FG present-rate] real={} gen={} realFps={} totalPresentFps={} configuredMultiFrameCount={} "
                        + "interpOk={} interpFallbackDuplicate={} avgPrepareMs={} avgInterpolateMs={} "
                        + "avgAcquireMs={} avgGeneratedPresentMs={} avgRealPresentMs={} "
                        + "pacing={} pacedGroups={} targetSpacingMs={} actualHoldMs={} earlyRel={} "
                        + "bpSkips={} refreshHz={}",
                realFramesInWindow, generatedFramesInWindow,
                String.format("%.1f", realFps), String.format("%.1f", totalFps),
                RtDlssFg.INSTANCE.effectiveMultiFrameCount(), interpOkInWindow, interpFallbackInWindow,
                String.format("%.1f", prepareNsInWindow / (1_000_000.0 * realFramesInWindow)),
                String.format("%.1f", interpolateNsInWindow / (1_000_000.0 * realFramesInWindow)),
                String.format("%.1f", acquireNsInWindow / (1_000_000.0 * realFramesInWindow)),
                String.format("%.1f", presentNsInWindow / (1_000_000.0 * realFramesInWindow)),
                String.format("%.1f", realPresentNsInWindow / (1_000_000.0 * realFramesInWindow)),
                pacingAvailable,
                pacerStats.pacedGroups(),
                String.format("%.2f", pacerStats.targetSpacingNs() / (1_000_000.0 * denom)),
                String.format("%.2f", pacerStats.actualHoldNs() / (1_000_000.0 * denom)),
                pacerStats.earlyReleases(),
                pacerStats.backpressureSkips(),
                String.format("%.1f", refreshHz));
        logWindowStartNs = now;
        realFramesInWindow = 0;
        generatedFramesInWindow = 0;
        interpOkInWindow = 0;
        interpFallbackInWindow = 0;
        prepareNsInWindow = 0L;
        interpolateNsInWindow = 0L;
        acquireNsInWindow = 0L;
        presentNsInWindow = 0L;
        realPresentNsInWindow = 0L;
    }

    private void recordBlit(VulkanCommandEncoder enc, long srcImage, long dstImage, int copyW, int copyH,
            long acquireSem, long presentSem) {
        VkCommandBuffer cmd = enc.allocateAndBeginTransientCommandBuffer();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Swapchain UNDEFINED -> TRANSFER_DST (stage/access values mirror MC's blitFromTexture).
            VkImageMemoryBarrier2.Buffer toDst = VkImageMemoryBarrier2.calloc(1, stack).sType$Default();
            toDst.get(0).srcStageMask(0L).srcAccessMask(0L).dstStageMask(4096L).dstAccessMask(4096L)
                    .oldLayout(VK10.VK_IMAGE_LAYOUT_UNDEFINED).newLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                    .srcQueueFamilyIndex(-1).dstQueueFamilyIndex(-1).image(dstImage);
            toDst.get(0).subresourceRange().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
            // Make the source's prior writes visible to the blit read — the world render (duplicate path) or
            // the DLSSG evaluate that wrote the interp image earlier in this same submit (interp path).
            VkMemoryBarrier2.Buffer srcVis = VkMemoryBarrier2.calloc(1, stack).sType$Default();
            srcVis.get(0).srcStageMask(65536L).srcAccessMask(65536L).dstStageMask(4096L).dstAccessMask(2048L);
            VkDependencyInfo dep1 = VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(toDst).pMemoryBarriers(srcVis);
            KHRSynchronization2.vkCmdPipelineBarrier2KHR(cmd, dep1);

            // Blit final frame (GENERAL) -> swapchain (TRANSFER_DST), Y-flipped like vanilla.
            VkImageBlit.Buffer region = VkImageBlit.calloc(1, stack);
            region.get(0).srcSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(0).baseArrayLayer(0).layerCount(1);
            region.get(0).dstSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(0).baseArrayLayer(0).layerCount(1);
            region.get(0).srcOffsets(1).set(copyW, copyH, 1); // srcOffsets[0] = (0,0,0) from calloc
            region.get(0).dstOffsets(0).set(0, copyH, 0);
            region.get(0).dstOffsets(1).set(copyW, 0, 1);
            VK10.vkCmdBlitImage(cmd, srcImage, VK10.VK_IMAGE_LAYOUT_GENERAL, dstImage,
                    VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region, VK10.VK_FILTER_NEAREST);

            // Swapchain TRANSFER_DST -> PRESENT_SRC_KHR (1000001002).
            VkImageMemoryBarrier2.Buffer toPresent = VkImageMemoryBarrier2.calloc(1, stack).sType$Default();
            toPresent.get(0).srcStageMask(4096L).srcAccessMask(4096L).dstStageMask(65536L).dstAccessMask(0L)
                    .oldLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL).newLayout(1000001002)
                    .srcQueueFamilyIndex(-1).dstQueueFamilyIndex(-1).image(dstImage);
            toPresent.get(0).subresourceRange().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
            VkMemoryBarrier2.Buffer mem2 = VkMemoryBarrier2.calloc(1, stack).sType$Default();
            mem2.get(0).srcStageMask(4096L).srcAccessMask(2048L).dstStageMask(65536L).dstAccessMask(98304L);
            VkDependencyInfo dep2 = VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(toPresent).pMemoryBarriers(mem2);
            KHRSynchronization2.vkCmdPipelineBarrier2KHR(cmd, dep2);
        }
        if (VK10.vkEndCommandBuffer(cmd) != VK10.VK_SUCCESS) {
            throw new IllegalStateException("vkEndCommandBuffer(fg blit) failed");
        }
        // Register on MC's encoder (same order as MC's blitFromTexture): wait on the acquire, run the blit,
        // signal the image's present semaphore. MC's once-per-frame submit() flushes this in one
        // vkQueueSubmit, which is what actually signals presentSem (deferred-submit model).
        enc.waitSemaphore(acquireSem, 0L, 65536L);
        enc.execute(cmd);
        enc.signalSemaphore(presentSem, 0L, 4096L);
    }

    private void ensureCapacity(VulkanDevice device, int semaphoreCount, int generatedCount) {
        if (pendingImageIndex.length < generatedCount) {
            pendingImageIndex = new int[generatedCount];
            pendingPresentSem = new long[generatedCount];
        }
        if (acquireSemaphores.length >= semaphoreCount) {
            return;
        }
        destroy(device);
        acquireSemaphores = new long[semaphoreCount];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSemaphoreCreateInfo sci = VkSemaphoreCreateInfo.calloc(stack).sType$Default();
            LongBuffer p = stack.mallocLong(1);
            for (int i = 0; i < semaphoreCount; i++) {
                if (VK10.vkCreateSemaphore(device.vkDevice(), sci, null, p) != VK10.VK_SUCCESS) {
                    throw new IllegalStateException("vkCreateSemaphore(fg acquire) failed");
                }
                acquireSemaphores[i] = p.get(0);
            }
        }
        acquireCursor = 0;
    }

    /** Destroy the acquire-semaphore pool (device teardown). */
    public void destroy(VulkanDevice device) {
        for (long sem : acquireSemaphores) {
            if (sem != 0L) {
                VK10.vkDestroySemaphore(device.vkDevice(), sem, null);
            }
        }
        acquireSemaphores = new long[0];
        acquireCursor = 0;
        pendingCount = 0;
        requestedExtraFrames = 0;
        interpFallbackThisFrame = 0;
        preparedGroupSeq = 0L;
        genAcquireTotalNsThisFrame = 0L;
        genAcquireMaxNsThisFrame = 0L;
        lastPacingActive = false;
        RtPresentPacer.INSTANCE.destroy(device);
    }
}
