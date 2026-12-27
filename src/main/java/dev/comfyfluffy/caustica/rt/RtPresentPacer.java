package dev.comfyfluffy.caustica.rt;

import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import dev.comfyfluffy.caustica.CausticaMod;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRSynchronization2;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSemaphoreCreateInfo;
import org.lwjgl.vulkan.VkSemaphoreSignalInfo;
import org.lwjgl.vulkan.VkSemaphoreSubmitInfo;
import org.lwjgl.vulkan.VkSemaphoreTypeCreateInfo;
import org.lwjgl.vulkan.VkSemaphoreWaitInfo;
import org.lwjgl.vulkan.VkSubmitInfo2;

import java.nio.LongBuffer;
import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.lwjgl.vulkan.KHRSynchronization2.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT_KHR;

/**
 * Driver-independent DLSS-FG frame-group present pacer built on an independent spare Vulkan queue
 * and Vulkan 1.2 timeline semaphores — completely avoiding {@code VK_EXT_present_timing}, whose
 * Windows NVIDIA VRR/G-SYNC Independent Flip scheduler stalls for 100–200 ms.
 *
 * <p>Architecture (2× FG example; generalizes to 3×/4× MFG):
 * <ol>
 *   <li>At {@code blitFromTexture} TAIL (before {@code encoder.submit()}), the render thread registers
 *       a monotonic timeline signal {@code gpuReadyTimeline = groupSeq} on Minecraft's graphics submit.</li>
 *   <li>At {@code present()} HEAD, {@code gen[0]} is presented immediately (0 added latency). For the
 *       real frame, the render thread submits a 0-command-buffer {@code vkQueueSubmit2KHR} on the
 *       dedicated spare {@code pacerQueue} that consumes Minecraft's raw {@code presentSemaphores[imgIdx]},
 *       waits for {@code hostReleaseTimeline >= releaseSeq}, and signals {@code pacedRealSemaphores[imgIdx]}.
 *       Minecraft then submits an ordinary {@code vkQueuePresentKHR} waiting on {@code pacedRealSemaphores[imgIdx]}.</li>
 *   <li>A high-priority daemon thread ({@code Caustica-FG-Pacer}) waits on {@code gpuReadyTimeline >= groupSeq}
 *       to observe the exact physical GPU completion timestamp {@code tGpu}, feeds consecutive GPU intervals
 *       to {@link RtFrameCadence}, sleeps until {@code tGpu + spacingNs} (waking immediately if Frame N+1
 *       finishes early on GPU or a resize/flush occurs), and host-signals {@code hostReleaseTimeline}.</li>
 * </ol>
 *
 * <p>Thread safety: {@code pacerQueue} is accessed exclusively on the render thread; the background
 * thread only invokes device-level timeline semaphore wait/query/signal calls, with host signals
 * strictly monotonic under {@link #releaseLock}. Any {@code vkDeviceWaitIdle} or swapchain teardown
 * synchronously calls {@link #releaseAllPending()} / {@link #releaseAndWaitPacerQueue()} first so
 * {@code pacerQueue} unblocks in &lt;0.01 ms and can never deadlock.
 */
public final class RtPresentPacer {
    public static final RtPresentPacer INSTANCE = new RtPresentPacer();

    private static final long GPU_WAIT_TIMEOUT_NS = 200_000_000L;
    private static final long COARSE_WAIT_MARGIN_NS = 2_000_000L;
    private static final long COARSE_WAIT_MAX_SLICE_NS = 4_000_000L;
    private static final int MAX_QUEUED_GROUPS = 16;

    public record Stats(int pacedGroups, long targetSpacingNs, long actualHoldNs,
                        int earlyReleases, int backpressureSkips) {
    }

    private record PacedGroup(
            long swapchain,
            long groupSeq,
            long firstReleaseSeq,
            int delayedSlots,
            int generatedCount,
            long refreshDurationNs,
            long totalAcquireWaitNs,
            long maxAcquireWaitNs,
            long epoch) {
        long lastReleaseSeq() {
            return firstReleaseSeq + delayedSlots - 1L;
        }
    }

    private final Object releaseLock = new Object();
    private final Object queueLock = new Object();
    private final ArrayDeque<PacedGroup> pendingGroups = new ArrayDeque<>(MAX_QUEUED_GROUPS);

    // Owned exclusively by the background pacer thread (reset via volatile flag).
    private final RtFrameCadence cadence = new RtFrameCadence();

    // Render-thread state
    private VkDevice vkDevice;
    private VkQueue pacerQueue;
    private VkQueue dedicatedPresentQueue;
    private long gpuReadyTimeline;
    private long hostReleaseTimeline;
    private long[] pacedRealSemaphores = new long[0];
    private long[] pacedExtraSemaphores = new long[0];
    private long nextGroupSeq;
    private long nextReleaseSeq;
    private long signaledReleaseSeq; // guarded by releaseLock
    private boolean initialized;
    private volatile boolean failed;
    private volatile boolean shutdown;
    private volatile long flushEpoch;
    private volatile boolean cadenceResetPending;
    private Thread workerThread;

    // Window telemetry drained by RtFramePresenter once per second
    private final AtomicInteger pacedGroupsStat = new AtomicInteger();
    private final AtomicLong targetSpacingNsStat = new AtomicLong();
    private final AtomicLong actualHoldNsStat = new AtomicLong();
    private final AtomicInteger earlyReleasesStat = new AtomicInteger();
    private final AtomicInteger backpressureSkipsStat = new AtomicInteger();

    private RtPresentPacer() {
    }

    public boolean isAvailable() {
        return !failed && RtDeviceBringup.pacerQueueReserved() && RtDeviceBringup.presentQueueReserved();
    }

    /**
     * Returns the independent graphics-family queue handle reserved for {@code vkQueuePresentKHR} so
     * presenting on a paced semaphore never stalls Minecraft's {@code graphicsQueue} GPFIFO channel.
     * Uses the same queue for every present (generated, real, paced, and unpaced) to preserve strict
     * FIFO presentation order on the swapchain. Render thread only.
     */
    public VkQueue resolvePresentQueue(VulkanDevice device, VkQueue fallback) {
        if (!RtDeviceBringup.presentQueueReserved() || device == null) {
            return fallback;
        }
        VkDevice dev = device.vkDevice();
        if (dedicatedPresentQueue == null || vkDevice != dev) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                PointerBuffer pQueue = stack.mallocPointer(1);
                VK10.vkGetDeviceQueue(dev, RtDeviceBringup.presentQueueFamilyIndex(),
                        RtDeviceBringup.presentQueueIndex(), pQueue);
                dedicatedPresentQueue = new VkQueue(pQueue.get(0), dev);
                vkDevice = dev;
            }
        }
        return dedicatedPresentQueue;
    }

    /**
     * Registers a monotonic GPU completion signal on Minecraft's graphics submission before
     * {@code encoder.submit()}. Call at {@code blitFromTexture} TAIL on the render thread.
     *
     * @return monotonic {@code groupSeq} (> 0) if active, or {@code 0} if pacer is unavailable/failed.
     */
    public long markGpuFrameReady(VulkanDevice device, VulkanCommandEncoder enc, int swapchainImageCount) {
        if (!isAvailable() || device == null || enc == null) {
            return 0L;
        }
        try {
            ensureInitialized(device, swapchainImageCount);
            long seq = ++nextGroupSeq;
            enc.signalSemaphore(gpuReadyTimeline, seq, VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT_KHR);
            return seq;
        } catch (Throwable t) {
            fail("markGpuFrameReady failed", t);
            return 0L;
        }
    }

    /** Returns the next release sequence that {@link #bridgeSlot} will assign. Render thread only. */
    public long peekNextReleaseSeq() {
        return nextReleaseSeq + 1L;
    }

    /**
     * Submits a 0-command-buffer semaphore bridge on {@code pacerQueue} that consumes
     * {@code rawPresentSem}, waits for the pacer thread to release {@code hostReleaseTimeline},
     * and signals a dedicated binary semaphore to hand to {@code vkQueuePresentKHR}.
     *
     * @return the paced binary semaphore handle, or {@code 0} if bridging failed (caller must use {@code rawPresentSem}).
     */
    public long bridgeSlot(long rawPresentSem, int imageIndex, boolean extraSlot) {
        if (!initialized || failed || rawPresentSem == 0L || imageIndex < 0) {
            return 0L;
        }
        try {
            long pacedSem = selectPacedSemaphore(imageIndex, extraSlot);
            long releaseSeq = ++nextReleaseSeq;
            submitBridge(rawPresentSem, releaseSeq, pacedSem);
            return pacedSem;
        } catch (Throwable t) {
            fail("bridgeSlot failed", t);
            releaseAllPending();
            return 0L;
        }
    }

    /**
     * Hands a group of bridged present slots to the background pacer thread after all
     * {@link #bridgeSlot} calls for this frame succeed. Render thread only.
     */
    public void commitGroup(long swapchain, long groupSeq, long firstReleaseSeq, int delayedSlots,
                            int generatedCount, long refreshDurationNs,
                            long totalAcquireWaitNs, long maxAcquireWaitNs) {
        if (!initialized || failed || delayedSlots <= 0) {
            releaseAllPending();
            return;
        }
        PacedGroup group = new PacedGroup(swapchain, groupSeq, firstReleaseSeq, delayedSlots,
                generatedCount, refreshDurationNs, totalAcquireWaitNs, maxAcquireWaitNs, flushEpoch);
        synchronized (queueLock) {
            // Bounded ring safety: if the worker ever falls behind, immediately release oldest entries.
            while (pendingGroups.size() >= MAX_QUEUED_GROUPS) {
                PacedGroup dropped = pendingGroups.pollFirst();
                if (dropped != null) {
                    signalReleaseUpTo(dropped.lastReleaseSeq());
                }
            }
            pendingGroups.addLast(group);
            queueLock.notify();
        }
    }

    /**
     * Immediately host-signals every pending release sequence and resets cadence so no in-flight
     * {@code pacerQueue} submit can block {@code vkDeviceWaitIdle}, swapchain resize, or live toggle-off.
     * Safe to call from the render thread at any time (no-op if uninitialized).
     */
    public void releaseAllPending() {
        if (!initialized) {
            return;
        }
        flushEpoch++;
        cadenceResetPending = true;
        synchronized (queueLock) {
            pendingGroups.clear();
            queueLock.notifyAll();
        }
        signalReleaseUpTo(nextReleaseSeq);
    }

    /**
     * Releases all pending paced presents and waits for {@code pacerQueue} to become idle.
     * Call at {@code VulkanGpuSurface.destroySwapchain()} HEAD before Minecraft destroys
     * {@code presentSemaphores[]}. Render thread only.
     */
    public void releaseAndWaitPacerQueue() {
        if (!initialized && dedicatedPresentQueue == null) {
            return;
        }
        releaseAllPending();
        RtContext ctx = RtContext.currentOrNull();
        if (ctx != null) {
            synchronized (ctx.deviceQueueHostLock()) {
                if (pacerQueue != null) {
                    VK10.vkQueueWaitIdle(pacerQueue);
                }
                if (dedicatedPresentQueue != null) {
                    VK10.vkQueueWaitIdle(dedicatedPresentQueue);
                }
            }
        } else {
            if (pacerQueue != null) {
                VK10.vkQueueWaitIdle(pacerQueue);
            }
            if (dedicatedPresentQueue != null) {
                VK10.vkQueueWaitIdle(dedicatedPresentQueue);
            }
        }
    }

    /**
     * Destroys per-swapchain paced binary semaphores once both {@code pacerQueue} and
     * {@code graphicsQueue} are idle and the old swapchain has been destroyed, guaranteeing fresh
     * unsignaled semaphores after resize or {@code VK_ERROR_OUT_OF_DATE_KHR}. Render thread only.
     */
    public void destroySwapchainSemaphores() {
        if (!initialized || vkDevice == null) {
            return;
        }
        destroySemaphoreArray(vkDevice, pacedRealSemaphores);
        pacedRealSemaphores = new long[0];
        destroySemaphoreArray(vkDevice, pacedExtraSemaphores);
        pacedExtraSemaphores = new long[0];
    }

    public Stats drainStats() {
        return new Stats(
                pacedGroupsStat.getAndSet(0),
                targetSpacingNsStat.getAndSet(0L),
                actualHoldNsStat.getAndSet(0L),
                earlyReleasesStat.getAndSet(0),
                backpressureSkipsStat.getAndSet(0));
    }

    /** Full device teardown. Render thread only. */
    public void destroy(VulkanDevice device) {
        if (!initialized && vkDevice == null) {
            return;
        }
        shutdown = true;
        releaseAllPending();
        Thread t = workerThread;
        workerThread = null;
        if (t != null) {
            try {
                t.join(500L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
        if (pacerQueue != null) {
            VK10.vkQueueWaitIdle(pacerQueue);
        }
        if (dedicatedPresentQueue != null) {
            VK10.vkQueueWaitIdle(dedicatedPresentQueue);
        }
        VkDevice dev = vkDevice != null ? vkDevice : (device != null ? device.vkDevice() : null);
        if (dev != null) {
            destroySemaphoreArray(dev, pacedRealSemaphores);
            destroySemaphoreArray(dev, pacedExtraSemaphores);
            if (gpuReadyTimeline != 0L) {
                VK10.vkDestroySemaphore(dev, gpuReadyTimeline, null);
            }
            if (hostReleaseTimeline != 0L) {
                VK10.vkDestroySemaphore(dev, hostReleaseTimeline, null);
            }
        }
        pacedRealSemaphores = new long[0];
        pacedExtraSemaphores = new long[0];
        gpuReadyTimeline = 0L;
        hostReleaseTimeline = 0L;
        pacerQueue = null;
        dedicatedPresentQueue = null;
        vkDevice = null;
        nextGroupSeq = 0L;
        nextReleaseSeq = 0L;
        synchronized (releaseLock) {
            signaledReleaseSeq = 0L;
        }
        initialized = false;
        failed = false;
        shutdown = false;
        cadenceResetPending = true;
    }

    private void ensureInitialized(VulkanDevice device, int swapchainImageCount) {
        if (!initialized) {
            VkDevice dev = device.vkDevice();
            int family = RtDeviceBringup.pacerQueueFamilyIndex();
            int index = RtDeviceBringup.pacerQueueIndex();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                PointerBuffer pQueue = stack.mallocPointer(1);
                VK10.vkGetDeviceQueue(dev, family, index, pQueue);
                pacerQueue = new VkQueue(pQueue.get(0), dev);
            }
            vkDevice = dev;
            gpuReadyTimeline = createTimelineSemaphore(dev);
            hostReleaseTimeline = createTimelineSemaphore(dev);
            nextGroupSeq = 0L;
            nextReleaseSeq = 0L;
            synchronized (releaseLock) {
                signaledReleaseSeq = 0L;
            }
            shutdown = false;
            cadenceResetPending = true;
            initialized = true;

            workerThread = new Thread(this::workerLoop, "Caustica-FG-Pacer");
            workerThread.setDaemon(true);
            workerThread.setPriority(Math.min(Thread.MAX_PRIORITY, Thread.NORM_PRIORITY + 2));
            workerThread.start();
            CausticaMod.LOGGER.info(
                    "DLSS-FG semaphore pacer initialized on dedicated queue family={} index={}", family, index);
        }
        if (pacedRealSemaphores.length < swapchainImageCount) {
            pacedRealSemaphores = growBinarySemaphores(vkDevice, pacedRealSemaphores, swapchainImageCount);
        }
    }

    private long selectPacedSemaphore(int imageIndex, boolean extraSlot) {
        if (!extraSlot) {
            if (imageIndex >= pacedRealSemaphores.length) {
                pacedRealSemaphores = growBinarySemaphores(vkDevice, pacedRealSemaphores, imageIndex + 1);
            }
            return pacedRealSemaphores[imageIndex];
        }
        if (imageIndex >= pacedExtraSemaphores.length) {
            pacedExtraSemaphores = growBinarySemaphores(vkDevice, pacedExtraSemaphores, imageIndex + 1);
        }
        return pacedExtraSemaphores[imageIndex];
    }

    private void submitBridge(long rawPresentSem, long releaseSeq, long pacedSem) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSemaphoreSubmitInfo.Buffer waits = VkSemaphoreSubmitInfo.calloc(2, stack);
            waits.get(0).sType$Default()
                    .semaphore(rawPresentSem)
                    .value(0L)
                    .stageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT_KHR);
            waits.get(1).sType$Default()
                    .semaphore(hostReleaseTimeline)
                    .value(releaseSeq)
                    .stageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT_KHR);

            VkSemaphoreSubmitInfo.Buffer signals = VkSemaphoreSubmitInfo.calloc(1, stack);
            signals.get(0).sType$Default()
                    .semaphore(pacedSem)
                    .value(0L)
                    .stageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT_KHR);

            VkSubmitInfo2.Buffer submit = VkSubmitInfo2.calloc(1, stack).sType$Default()
                    .pWaitSemaphoreInfos(waits)
                    .pSignalSemaphoreInfos(signals);

            int r;
            RtContext ctx = RtContext.currentOrNull();
            if (ctx != null) {
                synchronized (ctx.deviceQueueHostLock()) {
                    r = KHRSynchronization2.vkQueueSubmit2KHR(pacerQueue, submit, 0L);
                }
            } else {
                r = KHRSynchronization2.vkQueueSubmit2KHR(pacerQueue, submit, 0L);
            }
            if (r != VK10.VK_SUCCESS) {
                throw new IllegalStateException("vkQueueSubmit2KHR(FG pacer bridge) returned " + r);
            }
        }
    }

    private void workerLoop() {
        while (!shutdown && !failed) {
            PacedGroup group;
            synchronized (queueLock) {
                while (pendingGroups.isEmpty() && !shutdown && !failed) {
                    try {
                        queueLock.wait(50L);
                    } catch (InterruptedException ie) {
                        if (shutdown) {
                            return;
                        }
                    }
                }
                group = pendingGroups.pollFirst();
            }
            if (group == null) {
                continue;
            }
            try {
                processGroup(group);
            } catch (Throwable t) {
                fail("pacer worker threw", t);
                signalReleaseUpTo(group.lastReleaseSeq());
            }
        }
    }

    private void processGroup(PacedGroup group) {
        if (cadenceResetPending) {
            cadenceResetPending = false;
            cadence.reset();
        }
        if (group.epoch() != flushEpoch) {
            signalReleaseUpTo(group.lastReleaseSeq());
            return;
        }

        // Wait for the physical GPU completion of Frame N's render + blit submission.
        boolean gpuDone = waitTimeline(gpuReadyTimeline, group.groupSeq(), GPU_WAIT_TIMEOUT_NS);
        long tGpu = System.nanoTime();
        if (!gpuDone || group.epoch() != flushEpoch || shutdown) {
            cadence.reset();
            signalReleaseUpTo(group.lastReleaseSeq());
            return;
        }

        long spacingNs = cadence.spacing(
                group.swapchain(), tGpu, group.generatedCount(),
                group.refreshDurationNs(), group.totalAcquireWaitNs(), group.maxAcquireWaitNs());
        if (cadence.lastSkippedForBackpressure()) {
            backpressureSkipsStat.incrementAndGet();
        }
        if (spacingNs <= 0L) {
            signalReleaseUpTo(group.lastReleaseSeq());
            return;
        }

        long nextGroupSeq = group.groupSeq() + 1L;
        long totalTargetNs = 0L;
        long totalHeldNs = 0L;
        boolean early = false;
        long slotOriginNs = tGpu;
        for (int slot = 0; slot < group.delayedSlots(); slot++) {
            long targetTimeNs = tGpu + (slot + 1L) * spacingNs;
            early = waitUntilOrNextGpuFrame(targetTimeNs, nextGroupSeq, group.epoch());
            long now = System.nanoTime();
            long releaseSeq = group.firstReleaseSeq() + slot;
            if (early) {
                signalReleaseUpTo(group.lastReleaseSeq());
                totalHeldNs += Math.max(0L, now - slotOriginNs);
                totalTargetNs += spacingNs;
                break;
            }
            signalReleaseUpTo(releaseSeq);
            totalHeldNs += Math.max(0L, now - slotOriginNs);
            totalTargetNs += spacingNs;
            slotOriginNs = now;
        }
        pacedGroupsStat.incrementAndGet();
        targetSpacingNsStat.addAndGet(totalTargetNs / group.delayedSlots());
        actualHoldNsStat.addAndGet(totalHeldNs / group.delayedSlots());
        if (early) {
            earlyReleasesStat.incrementAndGet();
        }
    }

    private boolean waitUntilOrNextGpuFrame(long targetTimeNs, long nextGroupSeq, long expectedEpoch) {
        long remaining = targetTimeNs - System.nanoTime();
        while (remaining > COARSE_WAIT_MARGIN_NS) {
            if (shutdown || failed || flushEpoch != expectedEpoch) {
                return true;
            }
            long slice = Math.min(remaining - COARSE_WAIT_MARGIN_NS, COARSE_WAIT_MAX_SLICE_NS);
            if (waitTimeline(gpuReadyTimeline, nextGroupSeq, slice)) {
                return true;
            }
            remaining = targetTimeNs - System.nanoTime();
        }
        int spins = 0;
        while (remaining > 0L) {
            if (shutdown || failed || flushEpoch != expectedEpoch) {
                return true;
            }
            if ((++spins & 63) == 0 && remaining > 250_000L && timelineValue(gpuReadyTimeline) >= nextGroupSeq) {
                return true;
            }
            Thread.onSpinWait();
            remaining = targetTimeNs - System.nanoTime();
        }
        return false;
    }

    private boolean waitTimeline(long semaphore, long value, long timeoutNs) {
        VkDevice dev = vkDevice;
        if (dev == null || semaphore == 0L || timeoutNs <= 0L) {
            return false;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSemaphoreWaitInfo waitInfo = VkSemaphoreWaitInfo.calloc(stack).sType$Default()
                    .semaphoreCount(1)
                    .pSemaphores(stack.longs(semaphore))
                    .pValues(stack.longs(value));
            int r = VK12.vkWaitSemaphores(dev, waitInfo, timeoutNs);
            return r == VK10.VK_SUCCESS;
        }
    }

    private long timelineValue(long semaphore) {
        VkDevice dev = vkDevice;
        if (dev == null || semaphore == 0L) {
            return 0L;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer pVal = stack.mallocLong(1);
            if (VK12.vkGetSemaphoreCounterValue(dev, semaphore, pVal) == VK10.VK_SUCCESS) {
                return pVal.get(0);
            }
            return 0L;
        }
    }

    private void signalReleaseUpTo(long targetSeq) {
        if (targetSeq <= 0L) {
            return;
        }
        synchronized (releaseLock) {
            VkDevice dev = vkDevice;
            long sem = hostReleaseTimeline;
            if (dev == null || sem == 0L || targetSeq <= signaledReleaseSeq) {
                return;
            }
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VkSemaphoreSignalInfo info = VkSemaphoreSignalInfo.calloc(stack).sType$Default()
                        .semaphore(sem)
                        .value(targetSeq);
                int r = VK12.vkSignalSemaphore(dev, info);
                if (r == VK10.VK_SUCCESS) {
                    signaledReleaseSeq = targetSeq;
                } else {
                    CausticaMod.LOGGER.warn("FG pacer vkSignalSemaphore({}) returned {}", targetSeq, r);
                }
            }
        }
    }

    private void fail(String message, Throwable t) {
        if (!failed) {
            failed = true;
            CausticaMod.LOGGER.error("DLSS-FG present pacer disabled: {}", message, t);
        }
    }

    private static long createTimelineSemaphore(VkDevice device) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSemaphoreTypeCreateInfo typeInfo = VkSemaphoreTypeCreateInfo.calloc(stack).sType$Default()
                    .semaphoreType(VK12.VK_SEMAPHORE_TYPE_TIMELINE)
                    .initialValue(0L);
            VkSemaphoreCreateInfo sci = VkSemaphoreCreateInfo.calloc(stack).sType$Default()
                    .pNext(typeInfo);
            LongBuffer p = stack.mallocLong(1);
            int r = VK10.vkCreateSemaphore(device, sci, null, p);
            if (r != VK10.VK_SUCCESS) {
                throw new IllegalStateException("vkCreateSemaphore(timeline) failed: " + r);
            }
            return p.get(0);
        }
    }

    private static long[] growBinarySemaphores(VkDevice device, long[] existing, int targetCount) {
        long[] expanded = new long[targetCount];
        System.arraycopy(existing, 0, expanded, 0, existing.length);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSemaphoreCreateInfo sci = VkSemaphoreCreateInfo.calloc(stack).sType$Default();
            LongBuffer p = stack.mallocLong(1);
            for (int i = existing.length; i < targetCount; i++) {
                int r = VK10.vkCreateSemaphore(device, sci, null, p);
                if (r != VK10.VK_SUCCESS) {
                    throw new IllegalStateException("vkCreateSemaphore(pacer binary) failed: " + r);
                }
                expanded[i] = p.get(0);
            }
        }
        return expanded;
    }

    private static void destroySemaphoreArray(VkDevice device, long[] semaphores) {
        for (long sem : semaphores) {
            if (sem != 0L) {
                VK10.vkDestroySemaphore(device, sem, null);
            }
        }
    }
}
