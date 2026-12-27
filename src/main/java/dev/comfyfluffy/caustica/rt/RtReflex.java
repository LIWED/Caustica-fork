package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.CausticaConfig;
import dev.comfyfluffy.caustica.CausticaMod;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.NVLowLatency2;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkLatencySleepInfoNV;
import org.lwjgl.vulkan.VkLatencySleepModeInfoNV;
import org.lwjgl.vulkan.VkSemaphoreCreateInfo;
import org.lwjgl.vulkan.VkSemaphoreTypeCreateInfo;
import org.lwjgl.vulkan.VkSemaphoreWaitInfo;
import org.lwjgl.vulkan.VkSetLatencyMarkerInfoNV;

import java.nio.LongBuffer;

/**
 * NVIDIA Reflex (Phase 1b): the per-frame sleep/pacing loop + latency markers, built on the timeline
 * semaphore signaled by {@code vkLatencySleepNV}. Phase 0 (extension + capability probe, see
 * {@link RtDeviceBringup}) and Phase 1a (swapchain {@code VkSwapchainLatencyCreateInfoNV}, see
 * {@code VulkanGpuSurfaceMixin}) are prerequisites this builds on.
 *
 * <p>{@code vkLatencySleepNV} does not itself block — per the extension, it schedules the driver to signal
 * a semaphore value once the paced frame-start time is reached, and the caller is expected to wait on that
 * value itself. That host-side {@code vkWaitSemaphores} in {@link #sleep} IS the actual pacing mechanism;
 * it must run once near the top of the frame, before input sampling/simulation (see
 * {@code MinecraftMixin#caustica$reflexSleep}).
 *
 * <p>Sleep mode + the timeline semaphore are scoped to a specific swapchain object ({@link #applySleepMode}
 * must be re-called whenever the swapchain is (re)created, e.g. on resize) — tracked here by comparing the
 * swapchain handle, so a stale call after a swapchain recreation is a safe no-op until re-applied.
 *
 * <p>Marker IDs identify application-rendered frames, independently of the WSI present sequence and the
 * sleep semaphore value. renderFrame owns a scope, lazily bound when GameRenderer actually renders;
 * synchronous loading/menu renders therefore get their own identity without adding a pacing sleep.
 * {@link #advancePresentId()} remains strictly increasing for VkPresentIdKHR. It is never a marker ID.
 */
public final class RtReflex {
    public static final RtReflex INSTANCE = new RtReflex();

    /** {@code VkLatencyMarkerNV} values (VK_NV_low_latency2); mirrored here to avoid importing the enum at call sites. */
    public static final int MARKER_SIMULATION_START = NVLowLatency2.VK_LATENCY_MARKER_SIMULATION_START_NV;
    public static final int MARKER_SIMULATION_END = NVLowLatency2.VK_LATENCY_MARKER_SIMULATION_END_NV;
    public static final int MARKER_RENDERSUBMIT_START = NVLowLatency2.VK_LATENCY_MARKER_RENDERSUBMIT_START_NV;
    public static final int MARKER_RENDERSUBMIT_END = NVLowLatency2.VK_LATENCY_MARKER_RENDERSUBMIT_END_NV;
    public static final int MARKER_PRESENT_START = NVLowLatency2.VK_LATENCY_MARKER_PRESENT_START_NV;
    public static final int MARKER_PRESENT_END = NVLowLatency2.VK_LATENCY_MARKER_PRESENT_END_NV;

    private static final long SLEEP_WAIT_TIMEOUT_NS = 200_000_000L; // 200ms: generous, never expected to hit

    private long timelineSemaphore;
    private final RtReflexFrameIds frameIds = new RtReflexFrameIds();
    private final RtReflexPacingGuard pacingGuard = new RtReflexPacingGuard();
    private final RtFgPresentGuard fgPresentGuard = new RtFgPresentGuard();
    private long sleepModeSwapchain; // swapchain applySleepMode was last successfully called for; 0 = none yet
    private boolean lastBoost;
    private int lastMinIntervalUs;
    private boolean failed;
    private boolean uncappedPacingSuspended;
    private long sleepWindowStartNs;
    private long sleepWindowTotalNs;
    private long sleepWindowMaxNs;
    private int sleepWindowCount;

    private RtReflex() {
    }

    public static boolean enabled() {
        return CausticaConfig.Rt.Reflex.ENABLED.value() && RtDeviceBringup.reflexEnabled();
    }

    /** Compatibility accessor; application identity is no longer derived from the sleep semaphore. */
    public long currentSimFrameId() {
        long render = frameIds.currentRenderId();
        return render != 0 ? render : frameIds.pendingSimulationId();
    }

    public void beginSimulationFrame() {
        if (enabled() && !failed && sleepModeSwapchain != 0L) frameIds.beginSimulation();
    }

    public long enterRenderScope() {
        if (!enabled() || failed) {
            frameIds.invalidateFrame();
            return 0L;
        }
        return frameIds.enterRenderScope();
    }

    public void endRenderScope(long scope) {
        // Cleanup must run even when the user disables Reflex or destroys the device inside the scope.
        frameIds.endRenderScope(scope);
    }

    public void beginRenderFrame(VkDevice device, long swapchain) {
        if (!enabled() || failed || swapchain == 0L || swapchain != sleepModeSwapchain) return;
        long frame = frameIds.bindRender();
        if (frame != 0L && frameIds.takeSimulationEnd()) marker(device, swapchain, MARKER_SIMULATION_END);
    }

    /**
     * Advance and return a fresh, strictly-increasing presentID for the present about to happen. Call
     * exactly once per identified real {@code vkQueuePresentKHR}, immediately before using the result for
     * chained {@code VkPresentIdKHR} only — guarantees uniqueness even for presents
     * that don't go through {@link #sleep} first.
     */
    public long advancePresentId() {
        return frameIds.nextPresentId();
    }

    /** The swapchain {@link #applySleepMode} last successfully applied to, or 0 if none (not yet ready). */
    public long appliedSwapchain() {
        return sleepModeSwapchain;
    }

    public boolean useSwapchainLatencyMode() {
        return !uncappedPacingSuspended || CausticaConfig.Rt.Reflex.MINIMUM_INTERVAL_US.value() != 0;
    }

    /** A replacement swapchain can reuse the old numeric handle; its Reflex mode still needs reapplying. */
    public void swapchainRecreated() {
        sleepModeSwapchain = 0L;
        frameIds.invalidateFrame();
        pacingGuard.reset();
        fgPresentGuard.reset();
    }

    /**
     * Apply (or refresh) the sleep-mode config on {@code swapchain}. Cheap no-op when already applied for
     * this exact swapchain handle with unchanged boost/interval config; safe to call every frame from the
     * swapchain-configure path. Must be called at least once per swapchain (creation, and again whenever the
     * swapchain is recreated, e.g. resize) before {@link #sleep}/{@link #marker} do anything.
     */
    public void applySleepMode(VkDevice device, long swapchain) {
        if (!enabled() || failed || swapchain == 0L) {
            return;
        }
        boolean boost = CausticaConfig.Rt.Reflex.LOW_LATENCY_BOOST.value();
        int minIntervalUs = CausticaConfig.Rt.Reflex.MINIMUM_INTERVAL_US.value();
        if (!useSwapchainLatencyMode()) return;
        if (swapchain == sleepModeSwapchain && boost == lastBoost && minIntervalUs == lastMinIntervalUs) {
            return;
        }
        try {
            ensureSemaphore(device);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VkLatencySleepModeInfoNV info = VkLatencySleepModeInfoNV.calloc(stack).sType$Default()
                        .lowLatencyMode(true).lowLatencyBoost(boost).minimumIntervalUs(minIntervalUs);
                int r = NVLowLatency2.vkSetLatencySleepModeNV(device, swapchain, info);
                if (r != VK10.VK_SUCCESS) {
                    throw new IllegalStateException("vkSetLatencySleepModeNV failed: " + r);
                }
            }
            sleepModeSwapchain = swapchain;
            lastBoost = boost;
            lastMinIntervalUs = minIntervalUs;
            pacingGuard.reset();
            fgPresentGuard.reset();
            CausticaMod.LOGGER.info("Reflex: sleep mode applied (boost={}, minIntervalUs={})", boost, minIntervalUs);
        } catch (Throwable t) {
            failed = true;
            CausticaMod.LOGGER.error("Reflex: applySleepMode failed; Reflex disabled for session", t);
        }
    }

    /** Observe the real present only. Generated slots and failed presents cannot arm recovery. */
    public void observeRealPresent(long swapchain, long endNs, long waitNs, boolean paced) {
        if (swapchain == 0L || swapchain != sleepModeSwapchain || failed || !enabled()) return;
        if (fgPresentGuard.observe(endNs, waitNs, paced)) {
            CausticaMod.LOGGER.info("[FG pacing] Sustained real present waits (last {} us). "
                    + "Restoring Reflex frame-start sleep with FG pacing active.", waitNs / 1000L);
        }
    }

    /**
     * Per-frame pacing: increment the sleep semaphore value, ask the driver to signal it at the
     * paced frame-start time, then block this (the game) thread until it does. Call once, near the top of
     * the frame, before input sampling/simulation. No-op (returns immediately) unless {@link #applySleepMode}
     * has already been applied for this exact {@code swapchain}.
     */
    public void sleep(VkDevice device, long swapchain, boolean watchForDhStall) {
        if (!enabled() || failed || swapchain == 0L || swapchain != sleepModeSwapchain || timelineSemaphore == 0L) {
            return;
        }
        // Normally yield to the dedicated pacer to overlap rendering with its hold. Some WSI
        // paths instead block the render thread in present without the Reflex frame-start call.
        if (RtFramePresenter.INSTANCE.isPacerActive() && !fgPresentGuard.restoreSleep()) {
            return;
        }
        long started = System.nanoTime();
        long sleepValue = frameIds.nextSleepValue();
        boolean waited = false;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkLatencySleepInfoNV sleepInfo = VkLatencySleepInfoNV.calloc(stack).sType$Default()
                    .signalSemaphore(timelineSemaphore).value(sleepValue);
            int r = NVLowLatency2.vkLatencySleepNV(device, swapchain, sleepInfo);
            if (r != VK10.VK_SUCCESS) {
                throw new IllegalStateException("vkLatencySleepNV failed: " + r);
            }
            VkSemaphoreWaitInfo waitInfo = VkSemaphoreWaitInfo.calloc(stack).sType$Default()
                    .semaphoreCount(1)
                    .pSemaphores(stack.longs(timelineSemaphore)).pValues(stack.longs(sleepValue));
            r = VK12.vkWaitSemaphores(device, waitInfo, SLEEP_WAIT_TIMEOUT_NS);
            waited = r == VK10.VK_SUCCESS;
            if (!waited) {
                // A single missed wait just skips pacing for this frame — not fatal, worth knowing about if
                // it happens constantly (would mean the driver never signals, which needs investigating).
                CausticaMod.LOGGER.warn("Reflex: vkWaitSemaphores({}) returned {}; pacing skipped this frame",
                        sleepValue, r);
            }
        } catch (Throwable t) {
            failed = true;
            CausticaMod.LOGGER.error("Reflex: sleep failed; Reflex disabled for session", t);
        } finally {
            long finished = System.nanoTime();
            RtPresentTrace.record(RtPresentTrace.Step.REFLEX_SLEEP, started, finished, swapchain,
                    0L, -1, 0, waited ? 0 : -1);
            long elapsed = finished - started;
            recordSleep(elapsed);
            if (pacingGuard.observe(started, finished, waited && watchForDhStall && lastMinIntervalUs == 0)) {
                suspendUncappedPacing(device, swapchain, elapsed);
            }
        }
    }

    private void suspendUncappedPacing(VkDevice device, long swapchain, long elapsedNs) {
        uncappedPacingSuspended = true;
        sleepModeSwapchain = 0L;
        frameIds.invalidateFrame();
        pacingGuard.reset();
        fgPresentGuard.reset();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkLatencySleepModeInfoNV disableInfo = VkLatencySleepModeInfoNV.calloc(stack).sType$Default()
                    .lowLatencyMode(false).lowLatencyBoost(false).minimumIntervalUs(0);
            int result = NVLowLatency2.vkSetLatencySleepModeNV(device, swapchain, disableInfo);
            if (result != VK10.VK_SUCCESS) {
                CausticaMod.LOGGER.warn("Reflex: disabling the driver sleep mode returned {}", result);
            }
        } catch (RuntimeException | LinkageError failure) {
            CausticaMod.LOGGER.warn("Reflex: disabling the driver sleep mode failed", failure);
        }
        CausticaMod.LOGGER.info("[Reflex pacing] Sustained DH waits reached {} ms. Using ordinary frame submission.",
                elapsedNs / 1_000_000.0);
    }

    private void recordSleep(long elapsedNs) {
        long now = System.nanoTime();
        if (sleepWindowStartNs == 0L) {
            sleepWindowStartNs = now;
        }
        sleepWindowTotalNs += elapsedNs;
        sleepWindowMaxNs = Math.max(sleepWindowMaxNs, elapsedNs);
        sleepWindowCount++;
        if (now - sleepWindowStartNs < 1_000_000_000L) {
            return;
        }
        double avgMs = sleepWindowTotalNs / (1_000_000.0 * sleepWindowCount);
        double maxMs = sleepWindowMaxNs / 1_000_000.0;
        if (avgMs >= 15.0 || maxMs >= 50.0) {
            CausticaMod.LOGGER.info("[Reflex pacing] calls={} avgSleepMs={} maxSleepMs={}",
                    sleepWindowCount, String.format("%.1f", avgMs), String.format("%.1f", maxMs));
        }
        sleepWindowStartNs = now;
        sleepWindowTotalNs = 0L;
        sleepWindowMaxNs = 0L;
        sleepWindowCount = 0;
    }

    /** Select application identity centrally, so callers cannot substitute an independent WSI sequence. */
    public void marker(VkDevice device, long swapchain, int marker) {
        long frame = marker == MARKER_SIMULATION_START
                ? frameIds.pendingSimulationId() : frameIds.currentRenderId();
        marker(device, swapchain, marker, frame);
    }

    /** Explicit-ID compatibility entry point; internal frame markers use the contextual overload above. */
    public void marker(VkDevice device, long swapchain, int marker, long id) {
        if (!enabled() || failed || id == 0L || swapchain == 0L || swapchain != sleepModeSwapchain) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSetLatencyMarkerInfoNV info = VkSetLatencyMarkerInfoNV.calloc(stack).sType$Default()
                    .presentID(id).marker(marker);
            NVLowLatency2.vkSetLatencyMarkerNV(device, swapchain, info);
        } catch (Throwable t) {
            CausticaMod.LOGGER.warn("Reflex: vkSetLatencyMarkerNV({}) threw; ignoring", marker, t);
        }
    }

    private void ensureSemaphore(VkDevice device) {
        if (timelineSemaphore != 0L) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSemaphoreTypeCreateInfo typeInfo = VkSemaphoreTypeCreateInfo.calloc(stack).sType$Default()
                    .semaphoreType(VK12.VK_SEMAPHORE_TYPE_TIMELINE).initialValue(0L);
            VkSemaphoreCreateInfo sci = VkSemaphoreCreateInfo.calloc(stack).sType$Default().pNext(typeInfo);
            LongBuffer p = stack.mallocLong(1);
            if (VK10.vkCreateSemaphore(device, sci, null, p) != VK10.VK_SUCCESS) {
                throw new IllegalStateException("vkCreateSemaphore(reflex timeline) failed");
            }
            timelineSemaphore = p.get(0);
        }
    }

    /** Device teardown: destroy the timeline semaphore + reset all per-swapchain/per-session state. */
    public void destroy(VkDevice device) {
        if (timelineSemaphore != 0L) {
            VK10.vkDestroySemaphore(device, timelineSemaphore, null);
            timelineSemaphore = 0L;
        }
        sleepModeSwapchain = 0L;
        frameIds.reset();
        failed = false;
        uncappedPacingSuspended = false;
        pacingGuard.reset();
        fgPresentGuard.reset();
        sleepWindowStartNs = 0L;
        sleepWindowTotalNs = 0L;
        sleepWindowMaxNs = 0L;
        sleepWindowCount = 0;
    }
}
