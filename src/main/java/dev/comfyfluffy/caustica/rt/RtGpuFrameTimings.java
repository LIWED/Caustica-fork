package dev.comfyfluffy.caustica.rt;

import com.mojang.blaze3d.buffers.GpuFence;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import com.mojang.blaze3d.vulkan.VulkanQueryPool;
import dev.comfyfluffy.caustica.CausticaConfig;
import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.rt.RtGpuTimingState.FrameContext;
import dev.comfyfluffy.caustica.rt.RtGpuTimingState.FrameSize;
import dev.comfyfluffy.caustica.rt.RtGpuTimingState.Key;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.function.Supplier;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRSynchronization2;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkQueueFamilyProperties;

/**
 * Render-thread diagnostics for raw composite (stage 0) and raw DLSSG (stage 1) GPU elapsed time.
 * These regions exclude CPU waits, HUDless capture and WSI; they do not measure scanout FPS.
 * Reset/write commands belong to the supplied raw command buffer, never the encoder's other buffer.
 * Call submitted only after encoder.execute succeeds; its snapshot fence must refer to that submit.
 */
public final class RtGpuFrameTimings {
    public static final RtGpuFrameTimings INSTANCE = new RtGpuFrameTimings();
    private static final int SLOT_COUNT = 32;
    private static final int MAX_GROUPS = 32;
    private static final long LOG_INTERVAL_NS = 2_000_000_000L;
    static final int CLOUD_ENVIRONMENT_STAGE = 9;
    static final int DH_COMPOSITE_STAGE = 10;
    private static final String[] STAGES = {"composite", "dlssg", "tlas", "primary", "indirect", "rr",
            "exposure", "display", "copy", "cloudEnvironment", "dhComposite"};
    private static final RtGpuTimingOptions OPTIONS = requestedOptions();
    private final RtGpuTimingState state = new RtGpuTimingState(SLOT_COUNT);
    private final Sample[] samples = new Sample[SLOT_COUNT];
    private final GpuFence[] fences = new GpuFence[SLOT_COUNT];
    private final long[] commands = new long[SLOT_COUNT];
    private final Map<Key, Aggregate> windows = new LinkedHashMap<>();
    private RawPool pool;
    private boolean disabled;
    private int timestampBits;
    private double timestampPeriod;
    private long logStartNs;
    private long busySkipped;
    private long metadataSkipped;
    private long compositeFrame;
    private FrameSize size = FrameSize.EMPTY;
    private FrameContext context = FrameContext.EMPTY;

    private RtGpuFrameTimings() {}

    /** False by default; callers may skip all diagnostic metadata reads in this state. */
    public boolean enabled() { return OPTIONS.enabled() && !disabled; }

    public boolean detailedEnabled() { return OPTIONS.stages() && !disabled && pool != null; }

    private static RtGpuTimingOptions requestedOptions() {
        Properties properties = new Properties();
        try (var input = RtGpuFrameTimings.class.getResourceAsStream("/caustica/gpu-stage-timing.properties")) {
            if (input != null) properties.load(input);
            return RtGpuTimingOptions.from(properties, System.getProperty("caustica.rt.gpuRawTimings"),
                    System.getProperty("caustica.rt.gpuStageTimings"));
        } catch (Exception ignored) {
            // An unreadable diagnostic marker must never prevent normal rendering.
            return new RtGpuTimingOptions(false, false);
        }
    }

    /** Sample one complete frame in sixteen; all stages reuse the existing guarded query lifecycle. */
    public int[] beginDetailedFrame(long frame) {
        compositeFrame = frame;
        if (!OPTIONS.stages() || disabled || pool == null || (frame & 15L) != 0L) return null;
        int[] tokens = new int[STAGES.length - 2];
        Arrays.fill(tokens, -1);
        return tokens;
    }

    public void beginStage(VkCommandBuffer cmd, int[] tokens, int stage) {
        if (tokens != null && stage >= 2 && stage < STAGES.length) tokens[stage - 2] = begin(cmd, stage);
    }

    public void endStage(VkCommandBuffer cmd, int[] tokens, int stage) {
        if (tokens != null && stage >= 2 && stage < STAGES.length) end(cmd, tokens[stage - 2]);
    }

    public void cancelStages(int[] tokens) {
        if (tokens != null) for (int token : tokens) cancel(token);
    }

    /** Each completed region owns its own lightweight submit-index snapshot, never a shared closeable fence. */
    public void submitStages(int[] tokens, Supplier<GpuFence> snapshot) {
        if (tokens == null) return;
        for (int token : tokens) {
            if (token < 0) continue;
            try { submitted(token, snapshot.get()); }
            catch (Throwable failure) {
                cancelStages(tokens);
                disable("stage submit snapshot failed", failure);
                return;
            }
        }
    }

    /** Create once before recording. Unsupported/failing diagnostics leave rendering enabled. */
    public void ensureResources(RtContext ctx) {
        if (!OPTIONS.enabled() || disabled || pool != null || ctx == null) return;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var physical = ctx.vk().getPhysicalDevice();
            var count = stack.callocInt(1);
            VK10.vkGetPhysicalDeviceQueueFamilyProperties(physical, count, null);
            var families = VkQueueFamilyProperties.calloc(count.get(0), stack);
            VK10.vkGetPhysicalDeviceQueueFamilyProperties(physical, count, families);
            timestampBits = families.get(ctx.device().graphicsQueue().queueFamilyIndex()).timestampValidBits();
            timestampPeriod = ctx.device().getDeviceInfo().timestampPeriod();
            if (Double.isNaN(RtGpuTimingState.elapsedMillis(0, 1, timestampBits, timestampPeriod))) {
                disable("graphics queue timestamps unsupported", null);
                return;
            }
            pool = new RawPool(ctx.device(), SLOT_COUNT * 2);
            logStartNs = System.nanoTime();
            CausticaMod.LOGGER.info("[RT GPU raw] enabled raw={} stages={} slots={} timestampBits={} timestampPeriodNs={} "
                    + "scope=composite_or_dlssg_raw_commands excludes=cpu_wait,hudless_capture,wsi",
                    OPTIONS.raw(), OPTIONS.stages(), SLOT_COUNT, timestampBits, timestampPeriod);
        } catch (Throwable failure) {
            disable("query pool initialization failed", failure);
        }
    }

    /** Supply actual dimensions immediately before begin; never derive them from a quality ratio. */
    public void frameSize(int renderWidth, int renderHeight, int displayWidth, int displayHeight, boolean hdr) {
        size = FrameSize.update(enabled(), size, renderWidth, renderHeight, displayWidth, displayHeight, hdr);
    }

    /** Snapshot configuration so samples from different light populations/settings never share a window. */
    public void frameContext(int lights, int candidates, int spp, int bounces, int fogMask) {
        context = FrameContext.update(enabled(), context, lights, candidates, spp, bounces, fogMask);
    }

    public int begin(VkCommandBuffer cmd, int stage) {
        if (!OPTIONS.records(stage) || disabled || pool == null || cmd == null) return -1;
        int token = state.reserve();
        if (token < 0) { busySkipped++; return -1; }
        try {
            FrameSize currentSize = size;
            Key key = new Key(stage, CausticaConfig.Rt.DlssRr.QUALITY.value(),
                    CausticaConfig.Rt.DlssRr.ENABLED.value(), RtFramePresenter.INSTANCE.isActive(),
                    CausticaConfig.Rt.Fg.ENABLED.value(), currentSize, context);
            samples[token] = new Sample(key, compositeFrame, System.nanoTime());
            commands[token] = cmd.address();
            VK10.vkCmdResetQueryPool(cmd, pool.handle(), token * 2, 2);
            write(cmd, token * 2);
            return token;
        } catch (Throwable failure) {
            cancel(token);
            disable("start timestamp failed", failure);
            return -1;
        }
    }

    public void end(VkCommandBuffer cmd, int token) {
        if (disabled || pool == null || cmd == null || token < 0 || token >= SLOT_COUNT
                || commands[token] != cmd.address() || !state.end(token)) return;
        try { write(cmd, token * 2 + 1); }
        catch (Throwable failure) { disable("end timestamp failed", failure); }
    }

    /** The MC fence is a submit-index snapshot; taking it must not submit or wait. */
    public void submitted(int token, GpuFence fence) {
        if (disabled || fence == null || !state.submitted(token)) { close(fence); return; }
        fences[token] = fence;
    }

    /** Safe only before encoder.execute accepts the command buffer. */
    public void cancel(int token) {
        if (state.cancel(token)) { samples[token] = null; commands[token] = 0; }
    }

    private void write(VkCommandBuffer cmd, int query) {
        KHRSynchronization2.vkCmdWriteTimestamp2KHR(cmd,
                KHRSynchronization2.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT_KHR, pool.handle(), query);
    }

    /** No current-frame waits. The zero-timeout fence probe guards against stale AVAILABLE query values. */
    public void poll() {
        if (disabled || pool == null) return;
        try {
            for (int token = 0; token < SLOT_COUNT; token++) {
                if (!state.isSubmitted(token) || !fences[token].awaitCompletion(0L)) continue;
                var values = pool.getValues(token * 2, 2); // MC uses 64_BIT | WITH_AVAILABILITY, without WAIT
                if (!state.complete(token, true, values[0].isPresent(), values[1].isPresent())) continue;
                Sample sample = samples[token];
                double milliseconds = RtGpuTimingState.elapsedMillis(values[0].getAsLong(), values[1].getAsLong(),
                        timestampBits, timestampPeriod);
                if (Double.isFinite(milliseconds)) {
                    Aggregate aggregate = windows.get(sample.key());
                    if (aggregate == null && windows.size() < MAX_GROUPS) {
                        aggregate = new Aggregate();
                        windows.put(sample.key(), aggregate);
                    }
                    if (aggregate != null) aggregate.add(sample, milliseconds);
                    else metadataSkipped++;
                }
                close(fences[token]);
                fences[token] = null;
                samples[token] = null;
                commands[token] = 0;
            }
            long now = System.nanoTime();
            if (now - logStartNs < LOG_INTERVAL_NS) return;
            for (var entry : windows.entrySet()) {
                Key key = entry.getKey();
                Aggregate a = entry.getValue();
                FrameSize s = key.size();
                FrameContext c = key.context();
                CausticaMod.LOGGER.info(String.format(Locale.ROOT,
                        "[RT GPU raw] stage=%s rrQuality=%d rrEnabled=%s presenterActive=%s fgRequested=%s "
                                + "render=%dx%d display=%dx%d hdr=%s lights=%d candidates=%d spp=%d bounces=%d fogMask=%d "
                                + "samples=%d gpuMeanMs=%.3f gpuMaxMs=%.3f "
                                + "frameIdFirst=%d frameIdLast=%d cpuBeginFirstNs=%d cpuBeginLastNs=%d "
                                + "busySkipped=%d metadataSkipped=%d excludes=cpu_wait,hudless_capture,wsi",
                        STAGES[key.stage()], key.quality(), key.rr(), key.presenterActive(), key.fgRequested(),
                        s.rw(), s.rh(), s.dw(), s.dh(), s.hdr(),
                        c.lights(), c.candidates(), c.spp(), c.bounces(), c.fogMask(),
                        a.window.count(), a.window.mean(), a.window.max(),
                        a.firstFrame, a.lastFrame, a.firstCpu, a.lastCpu, busySkipped, metadataSkipped));
            }
            windows.clear();
            busySkipped = metadataSkipped = 0;
            logStartNs = now;
        } catch (Throwable failure) {
            disable("query polling failed", failure);
        }
    }

    /** Call only at the existing device-idle teardown; never wait here. */
    public void destroy() {
        for (GpuFence fence : fences) close(fence);
        if (pool != null) {
            try { pool.destroy(); }
            catch (Throwable failure) { disable("query pool destruction failed", failure); }
        }
        pool = null;
        Arrays.fill(samples, null);
        Arrays.fill(fences, null);
        Arrays.fill(commands, 0);
        state.reset();
        windows.clear();
        busySkipped = metadataSkipped = logStartNs = 0;
        size = FrameSize.EMPTY;
        context = FrameContext.EMPTY;
    }

    private void close(GpuFence fence) {
        if (fence == null) return;
        try { fence.close(); }
        catch (Throwable failure) { disable("snapshot fence close failed", failure); }
    }

    private void disable(String reason, Throwable failure) {
        if (!disabled) {
            disabled = true;
            CausticaMod.LOGGER.warn("[RT GPU raw] diagnostics disabled: {}", reason, failure);
        }
    }

    private static final class RawPool extends VulkanQueryPool {
        RawPool(VulkanDevice device, int count) { super(device, count); }
        long handle() { return vkQueryPool(); }
    }
    private record Sample(Key key, long frameId, long cpuBeginNs) {}
    private static final class Aggregate {
        final RtGpuTimingState.Window window = new RtGpuTimingState.Window();
        long firstFrame = Long.MAX_VALUE, lastFrame = Long.MIN_VALUE;
        long firstCpu = Long.MAX_VALUE, lastCpu = Long.MIN_VALUE;
        void add(Sample sample, double milliseconds) {
            window.add(milliseconds);
            firstFrame = Math.min(firstFrame, sample.frameId()); lastFrame = Math.max(lastFrame, sample.frameId());
            firstCpu = Math.min(firstCpu, sample.cpuBeginNs()); lastCpu = Math.max(lastCpu, sample.cpuBeginNs());
        }
    }
}
