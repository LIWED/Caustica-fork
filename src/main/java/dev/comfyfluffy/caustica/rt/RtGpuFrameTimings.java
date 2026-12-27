package dev.comfyfluffy.caustica.rt;

import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanQueryPool;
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
 * Render-thread diagnostics for raw composite, DLSSG and native DH capture.
 * Raw regions record into the supplied command buffer and use the fence snapshot after encoder.execute.
 * Native regions use the game encoder, which also records DH's draws and transfer commands.
 */
public final class RtGpuFrameTimings {
    public static final RtGpuFrameTimings INSTANCE = new RtGpuFrameTimings();
    private static final int SLOT_COUNT = 48;
    private static final int MAX_GROUPS = 256;
    private static final long LOG_INTERVAL_NS = 2_000_000_000L;
    static final int CLOUD_ENVIRONMENT_STAGE = 9;
    static final int DH_COMPOSITE_STAGE = 10;
    static final int DIRECT_STAGE = 11;
    static final int CLOUD_VIEW_STAGE = 12;
    static final int WAVE_STAGE = 13;
    static final int PHOTON_STAGE = 14;
    static final int WATER_HEIGHT_STAGE = 15;
    // Sub-stages are nested in cloudEnvironment and cloudView. Do not
    // include both totals and children when summing a frame.
    public static final int CLOUD_WEATHER_STAGE = 16;
    public static final int CLOUD_LIGHT_STAGE = 17;
    public static final int CLOUD_SHADOW_STAGE = 18;
    public static final int CLOUD_OPENINGS_STAGE = 19;
    public static final int CLOUD_SKY_STAGE = 20;
    public static final int CLOUD_MARCH_STAGE = 21;
    public static final int CLOUD_RESOLVE_STAGE = 22;
    private static final String[] STAGES = {"composite", "dlssg", "tlas", "primary", "indirect", "rr",
            "exposure", "display", "copy", "cloudEnvironment", "dhComposite", "direct", "cloudView", "waveGrid", "waterPhotons", "waterHeights",
            "cloudWeather", "cloudLight", "cloudShadow", "cloudOpenings", "cloudSky", "cloudMarch", "cloudResolve"};
    public enum DistantStage { CAPTURE, OPAQUE, SSAO, TRANSPARENT, OPAQUE_SNAPSHOT }
    private static final DistantStage[] DISTANT_STAGES = DistantStage.values();
    public interface Scope extends AutoCloseable { @Override void close(); }
    private static final Scope NO_SCOPE = () -> {};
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
    private DistantCapture distantCapture;
    private DistantWork terrainWork;

    private RtGpuFrameTimings() {}

    /** False by default; callers may skip all diagnostic metadata reads in this state. */
    public boolean enabled() { return OPTIONS.enabled() && !disabled; }

    public boolean detailedEnabled() { return OPTIONS.stages() && !disabled && pool != null; }

    /** Use the same encoder as DH. Its timestamps may span existing submits without adding one. */
    public Scope beginDistantCapture(long frame, int width, int height, int displayWidth, int displayHeight,
                                     boolean distantRays) {
        if (!detailedEnabled() || (frame & 15L) != 0L) return NO_SCOPE;
        try {
            distantCapture = new DistantCapture(RenderSystem.getDevice().createCommandEncoder(), frame,
                    new FrameSize(width, height, displayWidth, displayHeight, CausticaConfig.Rt.Hdr.enabled()), distantRays);
            Scope capture = beginDistantStage(DistantStage.CAPTURE);
            return () -> {
                distantCapture = null;
                terrainWork = null;
                capture.close();
            };
        } catch (RuntimeException | LinkageError failure) {
            distantCapture = null;
            disable("DH capture timestamp setup failed", failure);
            return NO_SCOPE;
        }
    }

    /** Call outside a render pass, so a diagnostic cannot change how a pass is submitted. */
    public Scope beginDistantStage(DistantStage stage) {
        DistantCapture active = distantCapture;
        if (active == null || disabled) return NO_SCOPE;
        int token = state.reserve();
        if (token < 0) { busySkipped++; return NO_SCOPE; }
        try {
            DistantWork work = new DistantWork();
            Key key = key(STAGES.length + stage.ordinal(), active.size(), FrameContext.EMPTY, active.distantRays());
            samples[token] = new Sample(key, active.frame(), System.nanoTime(), work);
            active.encoder().writeTimestamp(pool, token * 2);
            if (stage == DistantStage.OPAQUE || stage == DistantStage.TRANSPARENT) terrainWork = work;
            return () -> endDistantStage(active.encoder(), token, work);
        } catch (RuntimeException | LinkageError failure) {
            cancel(token);
            disable("DH start timestamp failed", failure);
            return NO_SCOPE;
        }
    }

    private void endDistantStage(CommandEncoder encoder, int token, DistantWork work) {
        if (terrainWork == work) terrainWork = null;
        if (disabled || !state.end(token)) return;
        try {
            Sample sample = samples[token];
            work.cpuNanos = System.nanoTime() - sample.cpuBeginNs();
            if (work.packedOpaqueTerrain) {
                samples[token] = new Sample(sample.key().withPackedOpaqueTerrain(), sample.frameId(), sample.cpuBeginNs(), work);
            }
            encoder.writeTimestamp(pool, token * 2 + 1);
            submitted(token, encoder.createFence());
        } catch (RuntimeException | LinkageError failure) {
            disable("DH end timestamp failed", failure);
        }
    }

    public void recordDistantDraw(int count, boolean indexed) {
        if (terrainWork != null && count > 0) {
            terrainWork.draws++;
            if (indexed) terrainWork.indices += count;
        }
    }

    public void recordPackedOpaqueShader() {
        if (terrainWork != null) terrainWork.packedOpaqueTerrain = true;
    }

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
            samples[token] = new Sample(key(stage, size, context, false), compositeFrame, System.nanoTime(), null);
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

    private static Key key(int stage, FrameSize size, FrameContext context, boolean distantRays) {
        return new Key(stage, CausticaConfig.Rt.DlssRr.QUALITY.value(),
                CausticaConfig.Rt.DlssRr.ENABLED.value(), RtFramePresenter.INSTANCE.isActive(),
                CausticaConfig.Rt.Fg.ENABLED.value(), size, context, distantRays, false);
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
                if (key.stage() >= STAGES.length) {
                    DistantStage stage = DISTANT_STAGES[key.stage() - STAGES.length];
                    String opaqueShader = stage == DistantStage.OPAQUE ? (key.packedOpaqueTerrain() ? "packed" : "original") : "n/a";
                    CausticaMod.LOGGER.info(String.format(Locale.ROOT,
                            "[DH GPU] stage=%s capture=%dx%d display=%dx%d distantRt=%s samples=%d gpuMeanMs=%.3f gpuMaxMs=%.3f "
                                    + "cpuMeanMs=%.3f drawsMean=%.1f indicesMean=%.1f frameIdFirst=%d frameIdLast=%d busySkipped=%d opaqueShader=%s",
                            stage, s.rw(), s.rh(), s.dw(), s.dh(), key.distantRays(),
                            a.window.count(), a.window.mean(), a.window.max(), a.cpuNanos / (1e6 * a.window.count()),
                            (double) a.draws / a.window.count(),
                            (double) a.indices / a.window.count(), a.firstFrame, a.lastFrame, busySkipped, opaqueShader));
                    continue;
                }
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
        distantCapture = null;
        terrainWork = null;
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
    private record DistantCapture(CommandEncoder encoder, long frame, FrameSize size, boolean distantRays) {}
    private static final class DistantWork {
        long cpuNanos, draws, indices;
        boolean packedOpaqueTerrain;
    }
    private record Sample(Key key, long frameId, long cpuBeginNs, DistantWork distantWork) {}
    private static final class Aggregate {
        final RtGpuTimingState.Window window = new RtGpuTimingState.Window();
        long firstFrame = Long.MAX_VALUE, lastFrame = Long.MIN_VALUE;
        long firstCpu = Long.MAX_VALUE, lastCpu = Long.MIN_VALUE;
        long cpuNanos, draws, indices;
        void add(Sample sample, double milliseconds) {
            window.add(milliseconds);
            firstFrame = Math.min(firstFrame, sample.frameId()); lastFrame = Math.max(lastFrame, sample.frameId());
            firstCpu = Math.min(firstCpu, sample.cpuBeginNs()); lastCpu = Math.max(lastCpu, sample.cpuBeginNs());
            DistantWork work = sample.distantWork();
            if (work != null) {
                cpuNanos += work.cpuNanos;
                draws += work.draws;
                indices += work.indices;
            }
        }
    }
}
