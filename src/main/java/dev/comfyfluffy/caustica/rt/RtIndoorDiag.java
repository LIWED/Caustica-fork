package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.rt.accel.RtBuffer;
import dev.comfyfluffy.caustica.rt.accel.RtImage;
import net.minecraft.client.Minecraft;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkMemoryBarrier;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Properties;

import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Live hot-reloadable P0-1/P0-2 diagnostic controller for indoor performance & low-light stability
 * investigation. Polls {@code <gameDir>/config/caustica-p0.properties} (when present) at 4 Hz so
 * ablations (bounces, RIS, solar NEE, indirect air/cloud, SHaRC, MIS, RR, SPP, manual EV) and
 * one-shot pre-RR/post-RR HDR + guide readbacks can run from an identical camera without restarting
 * the client. Zero GPU overhead when no diagnostic file or system property is active.
 */
public final class RtIndoorDiag {
    public static final RtIndoorDiag INSTANCE = new RtIndoorDiag();

    public static final int STAT_COUNT = 64;
    public static final long STAT_BYTES = STAT_COUNT * 4L;
    public static final int DIAG_DISABLE_SOLAR_NEE = 1 << 0;
    public static final int DIAG_DISABLE_INDIRECT_AIR_CLOUD = 1 << 1;
    public static final int DIAG_DISABLE_EMITTER_MIS = 1 << 2;
    public static final int DIAG_SHARC_INCLUDE_SMOOTH = 1 << 3;
    public static final int DIAG_DISABLE_VIS_RR = 1 << 4;

    private static final long POLL_INTERVAL_NS = 250_000_000L;
    private static final long LOG_INTERVAL_NS = 1_500_000_000L;
    private static final boolean FORCE_POLL = Boolean.getBoolean("caustica.rt.p0Diag");

    private long lastPollNs;
    private long lastModifiedMs = Long.MIN_VALUE;
    private boolean filePresent;

    // Live overrides (null = fall through to normal CausticaConfig)
    private Integer maxBouncesOverride;
    private Integer sppOverride;
    private Integer risCandidatesOverride;
    private Boolean radianceCacheOverride;
    private Boolean dlssRrOverride;
    private String exposureModeOverride;
    private Float manualEvOverride;
    private int diagFlags;
    private boolean pathStatsEnabled;
    private String requestedCaptureTag = "";
    private String completedCaptureTag = "";

    // GPU per-bounce path telemetry buffers (256 B device + 256 B host readback)
    private RtContext statsCtx;
    private RtBuffer statsDevBuf;
    private RtBuffer statsReadBuf;
    private boolean statsHasFrame;
    private long lastStatsLogNs;
    private final int[] lastStatsSnapshot = new int[STAT_COUNT];

    // Pending one-shot P0-2 HDR + Guides readback (completed right after graphics queue submit)
    private PendingCapture pendingCapture;

    private RtIndoorDiag() {}

    /** Poll {@code config/caustica-p0.properties} at most 4 times/sec; zero work when absent. */
    public void poll() {
        long now = System.nanoTime();
        if (now - lastPollNs < POLL_INTERVAL_NS) return;
        lastPollNs = now;

        Path cfgPath = configPath();
        if (cfgPath == null || !Files.isRegularFile(cfgPath)) {
            if (filePresent) {
                resetOverrides();
                filePresent = false;
                lastModifiedMs = Long.MIN_VALUE;
                CausticaMod.LOGGER.info("[RT P0 DIAG] config/caustica-p0.properties removed; restored normal settings");
            } else if (FORCE_POLL) {
                applySystemPropertyDefaults();
            }
            return;
        }
        try {
            long mod = Files.getLastModifiedTime(cfgPath).toMillis();
            if (filePresent && mod == lastModifiedMs) return;
            Properties p = new Properties();
            try (InputStream in = Files.newInputStream(cfgPath)) {
                p.load(in);
            }
            filePresent = true;
            lastModifiedMs = mod;
            applyProperties(p);
            CausticaMod.LOGGER.info(
                    "[RT P0 DIAG] reloaded: maxBounces={} spp={} ris={} sharc={} rr={} expMode={} manualEv={} "
                            + "diagFlags=0x{} pathStats={} captureTag={}",
                    maxBouncesOverride, sppOverride, risCandidatesOverride, radianceCacheOverride,
                    dlssRrOverride, exposureModeOverride, manualEvOverride,
                    Integer.toHexString(diagFlags), pathStatsEnabled, requestedCaptureTag);
        } catch (Exception e) {
            CausticaMod.LOGGER.warn("[RT P0 DIAG] failed to read {}: {}", cfgPath, e.toString());
        }
    }

    public int resolveMaxBounces(int fallback) {
        return maxBouncesOverride != null ? Math.clamp(maxBouncesOverride, 1, 8) : fallback;
    }

    public int resolveSpp(int fallback) {
        return sppOverride != null ? Math.max(1, sppOverride) : fallback;
    }

    public int resolveRisCandidates(int fallback) {
        return risCandidatesOverride != null ? Math.max(0, risCandidatesOverride) : fallback;
    }

    public boolean resolveRadianceCache(boolean fallback) {
        return radianceCacheOverride != null ? radianceCacheOverride : fallback;
    }

    public boolean resolveDlssRr(boolean fallback) {
        return dlssRrOverride != null ? dlssRrOverride : fallback;
    }

    public String resolveExposureMode(String fallback) {
        return exposureModeOverride != null ? exposureModeOverride : fallback;
    }

    public float resolveManualEv(float fallback) {
        return manualEvOverride != null ? manualEvOverride : fallback;
    }

    public int diagFlags() {
        return diagFlags;
    }

    public boolean pathStatsEnabled() {
        return pathStatsEnabled;
    }

    public long ensureStatsAddress(RtContext ctx) {
        if (!pathStatsEnabled) return 0L;
        ensureStatsBuffers(ctx);
        return statsDevBuf.deviceAddress;
    }

    /** Zero the 256 B telemetry buffer before Pass B when path stats are enabled. */
    public void prepareStats(RtContext ctx, VkCommandBuffer cmd) {
        if (!pathStatsEnabled) return;
        ensureStatsBuffers(ctx);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkMemoryBarrier.Buffer pre = VkMemoryBarrier.calloc(1, stack);
            pre.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_TRANSFER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd,
                    VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR,
                    VK_PIPELINE_STAGE_TRANSFER_BIT, 0, pre, null, null);
            vkCmdFillBuffer(cmd, statsDevBuf.handle, 0L, STAT_BYTES, 0);
            VkMemoryBarrier.Buffer post = VkMemoryBarrier.calloc(1, stack);
            post.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT,
                    VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR, 0, post, null, null);
        }
    }

    /** Copy Pass B telemetry counters into host-visible readback buffer and periodically log them. */
    public void copyAndLogStats(VkCommandBuffer cmd, int maxBounces, int risCandidates,
                                boolean sharcOn, boolean rrOn, int spp) {
        if (!pathStatsEnabled || statsDevBuf == null || statsReadBuf == null) return;
        // Read previous frame's counters (already completed by swapchain pacing; zero waitIdle).
        if (statsHasFrame) {
            long now = System.nanoTime();
            if (now - lastStatsLogNs >= LOG_INTERVAL_NS) {
                lastStatsLogNs = now;
                statsReadBuf.invalidate(0L, STAT_BYTES);
                for (int i = 0; i < STAT_COUNT; i++) {
                    lastStatsSnapshot[i] = MemoryUtil.memGetInt(statsReadBuf.mapped + (long) i * 4L);
                }
                logPathStats(lastStatsSnapshot, maxBounces, risCandidates, sharcOn, rrOn, spp);
            }
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkMemoryBarrier.Buffer pre = VkMemoryBarrier.calloc(1, stack);
            pre.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR,
                    VK_PIPELINE_STAGE_TRANSFER_BIT, 0, pre, null, null);
            VkBufferCopy.Buffer region = VkBufferCopy.calloc(1, stack);
            region.get(0).srcOffset(0L).dstOffset(0L).size(STAT_BYTES);
            vkCmdCopyBuffer(cmd, statsDevBuf.handle, statsReadBuf.handle, region);
            statsHasFrame = true;
        }
    }

    /** Record one-shot pre-RR/post-RR HDR + guide readbacks when a new {@code captureTag} is requested. */
    public void recordCaptureIfRequested(RtContext ctx, VkCommandBuffer cmd, MemoryStack stack,
                                         RtImage preRr, RtImage postRr, RtImage gAlbedo, RtImage gNormal,
                                         RtImage gDepth, RtImage gMotion, RtImage gSpecAlbedo, RtImage exposureImg,
                                         double camX, double camY, double camZ,
                                         int maxBounces, int risCandidates, int spp,
                                         boolean sharcOn, boolean rrOn) {
        if (requestedCaptureTag.isEmpty() || requestedCaptureTag.equals(completedCaptureTag)
                || pendingCapture != null) {
            return;
        }
        CaptureItem[] items = new CaptureItem[] {
                new CaptureItem("pre_rr", preRr, 8, "RGBA16F"),
                new CaptureItem("post_rr", postRr, 8, "RGBA16F"),
                new CaptureItem("g_albedo", gAlbedo, 8, "RGBA16F"),
                new CaptureItem("g_normal", gNormal, 8, "RGBA16F"),
                new CaptureItem("g_depth", gDepth, 4, "R32F"),
                new CaptureItem("g_motion", gMotion, 4, "RG16F"),
                new CaptureItem("g_spec_albedo", gSpecAlbedo, 8, "RGBA16F"),
                new CaptureItem("exposure", exposureImg, 4, "R32F")
        };
        long total = 0L;
        long[] offsets = new long[items.length];
        for (int i = 0; i < items.length; i++) {
            total = (total + 15L) & ~15L;
            offsets[i] = total;
            total += (long) items[i].image.width * items[i].image.height * items[i].bpp;
        }
        RtBuffer staging = ctx.createBuffer(total, VK_BUFFER_USAGE_TRANSFER_DST_BIT, true,
                "p02 capture staging " + requestedCaptureTag);
        VkMemoryBarrier.Buffer pre = VkMemoryBarrier.calloc(1, stack);
        pre.get(0).sType$Default()
                .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT)
                .dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
        vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                VK_PIPELINE_STAGE_TRANSFER_BIT, 0, pre, null, null);
        VkBufferImageCopy.Buffer copy = VkBufferImageCopy.calloc(1, stack);
        for (int i = 0; i < items.length; i++) {
            RtImage img = items[i].image;
            copy.get(0)
                    .bufferOffset(offsets[i])
                    .bufferRowLength(0)
                    .bufferImageHeight(0);
            copy.get(0).imageSubresource()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .mipLevel(0).baseArrayLayer(0).layerCount(1);
            copy.get(0).imageOffset().set(0, 0, 0);
            copy.get(0).imageExtent().set(img.width, img.height, 1);
            vkCmdCopyImageToBuffer(cmd, img.image, VK_IMAGE_LAYOUT_GENERAL, staging.handle, copy);
        }
        pendingCapture = new PendingCapture(ctx, staging, items, offsets, total, requestedCaptureTag,
                camX, camY, camZ, maxBounces, risCandidates, spp, sharcOn, rrOn, diagFlags);
        completedCaptureTag = requestedCaptureTag;
    }

    /** Flush a pending one-shot P0-2 capture immediately after the frame's command buffer executes. */
    public void finishPendingCaptureAfterSubmit() {
        PendingCapture cap = pendingCapture;
        if (cap == null) return;
        pendingCapture = null;
        try {
            cap.ctx.waitIdle();
            cap.staging.invalidate(0L, cap.totalBytes);
            Path outDir = captureRootDir().resolve(sanitizeTag(cap.tag));
            Files.createDirectories(outDir);

            StringBuilder json = new StringBuilder(2048);
            json.append("{\n");
            json.append(String.format(Locale.ROOT,
                    "  \"tag\": \"%s\",\n  \"cam\": [%.3f, %.3f, %.3f],\n"
                            + "  \"maxBounces\": %d, \"risCandidates\": %d, \"spp\": %d,\n"
                            + "  \"sharcOn\": %s, \"rrOn\": %s, \"diagFlags\": %d,\n",
                    cap.tag, cap.camX, cap.camY, cap.camZ,
                    cap.maxBounces, cap.risCandidates, cap.spp,
                    cap.sharcOn, cap.rrOn, cap.diagFlags));

            json.append("  \"buffers\": {\n");
            for (int i = 0; i < cap.items.length; i++) {
                CaptureItem it = cap.items[i];
                long bytes = (long) it.image.width * it.image.height * it.bpp;
                byte[] raw = new byte[(int) bytes];
                ByteBuffer src = MemoryUtil.memByteBuffer(cap.staging.mapped + cap.offsets[i], (int) bytes);
                src.get(raw);
                Files.write(outDir.resolve(it.name + ".bin"), raw);
                String stats = summarizeBuffer(raw, it.format, it.image.width, it.image.height);
                json.append(String.format(Locale.ROOT,
                        "    \"%s\": {\"w\": %d, \"h\": %d, \"format\": \"%s\", %s}%s\n",
                        it.name, it.image.width, it.image.height, it.format, stats,
                        i + 1 < cap.items.length ? "," : ""));
            }
            json.append("  }\n}\n");
            Files.writeString(outDir.resolve("summary.json"), json.toString(), StandardCharsets.UTF_8);
            CausticaMod.LOGGER.info("[RT P0 CAPTURE] wrote {} buffers to {}", cap.items.length, outDir);
        } catch (Throwable t) {
            CausticaMod.LOGGER.error("[RT P0 CAPTURE] failed for tag {}", cap.tag, t);
        } finally {
            cap.staging.destroy();
        }
    }

    public void destroy() {
        if (pendingCapture != null) {
            pendingCapture.staging.destroy();
            pendingCapture = null;
        }
        if (statsDevBuf != null) { statsDevBuf.destroy(); statsDevBuf = null; }
        if (statsReadBuf != null) { statsReadBuf.destroy(); statsReadBuf = null; }
        statsHasFrame = false;
        statsCtx = null;
    }

    private void ensureStatsBuffers(RtContext ctx) {
        if (statsCtx != null && statsCtx != ctx) {
            destroy();
        }
        statsCtx = ctx;
        if (statsDevBuf == null) {
            statsDevBuf = ctx.createBuffer(STAT_BYTES,
                    VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                    false, "p0 path stats dev");
        }
        if (statsReadBuf == null) {
            statsReadBuf = ctx.createBuffer(STAT_BYTES, VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                    true, "p0 path stats readback");
        }
    }

    private void applyProperties(Properties p) {
        maxBouncesOverride = optInt(p, "maxBounces");
        sppOverride = optInt(p, "spp");
        risCandidatesOverride = optInt(p, "risCandidates");
        radianceCacheOverride = optBool(p, "radianceCache");
        dlssRrOverride = optBool(p, "dlssRr");
        String em = p.getProperty("exposureMode", "").trim();
        exposureModeOverride = em.isEmpty() ? null : em;
        manualEvOverride = optFloat(p, "manualEv");
        int f = 0;
        if (Boolean.parseBoolean(p.getProperty("disableSolarNee", "false"))) f |= DIAG_DISABLE_SOLAR_NEE;
        if (Boolean.parseBoolean(p.getProperty("disableIndirectAirCloud", "false"))) f |= DIAG_DISABLE_INDIRECT_AIR_CLOUD;
        if (Boolean.parseBoolean(p.getProperty("disableEmitterMis", "false"))) f |= DIAG_DISABLE_EMITTER_MIS;
        if (Boolean.parseBoolean(p.getProperty("sharcIncludeSmooth", "false"))) f |= DIAG_SHARC_INCLUDE_SMOOTH;
        if (Boolean.parseBoolean(p.getProperty("disableVisRr", "false"))) f |= DIAG_DISABLE_VIS_RR;
        diagFlags = f;
        pathStatsEnabled = Boolean.parseBoolean(p.getProperty("pathStats", "false"));
        requestedCaptureTag = p.getProperty("captureTag", "").trim();
    }

    private void applySystemPropertyDefaults() {
        int f = 0;
        if (Boolean.getBoolean("caustica.rt.diag.disableSolarNee")) f |= DIAG_DISABLE_SOLAR_NEE;
        if (Boolean.getBoolean("caustica.rt.diag.disableIndirectAirCloud")) f |= DIAG_DISABLE_INDIRECT_AIR_CLOUD;
        if (Boolean.getBoolean("caustica.rt.diag.disableEmitterMis")) f |= DIAG_DISABLE_EMITTER_MIS;
        if (Boolean.getBoolean("caustica.rt.diag.sharcIncludeSmooth")) f |= DIAG_SHARC_INCLUDE_SMOOTH;
        diagFlags = f;
        pathStatsEnabled = Boolean.getBoolean("caustica.rt.diag.pathStats");
    }

    private void resetOverrides() {
        maxBouncesOverride = null;
        sppOverride = null;
        risCandidatesOverride = null;
        radianceCacheOverride = null;
        dlssRrOverride = null;
        exposureModeOverride = null;
        manualEvOverride = null;
        diagFlags = 0;
        pathStatsEnabled = false;
        requestedCaptureTag = "";
    }

    private static void logPathStats(int[] s, int maxBounces, int risCandidates,
                                     boolean sharcOn, boolean rrOn, int spp) {
        long sampled = Integer.toUnsignedLong(s[56]);
        if (sampled == 0L) return;
        double invN = 100.0 / sampled;
        StringBuilder active = new StringBuilder();
        StringBuilder sky = new StringBuilder();
        StringBuilder rrSurv = new StringBuilder();
        StringBuilder sharc = new StringBuilder();
        for (int b = 0; b <= Math.min(maxBounces, 8); b++) {
            long act = Integer.toUnsignedLong(s[b]);
            long sk = Integer.toUnsignedLong(s[9 + b]);
            long surv = Integer.toUnsignedLong(s[18 + b]);
            long kill = Integer.toUnsignedLong(s[27 + b]);
            long sh = Integer.toUnsignedLong(s[36 + b]);
            if (b > 0) { active.append('/'); sky.append('/'); rrSurv.append('/'); sharc.append('/'); }
            active.append(String.format(Locale.ROOT, "%.0f%%", act * invN));
            sky.append(String.format(Locale.ROOT, "%.0f%%", act > 0 ? (100.0 * sk / act) : 0.0));
            rrSurv.append(surv + kill > 0 ? String.format(Locale.ROOT, "%.0f%%", 100.0 * surv / (surv + kill)) : "-");
            sharc.append(sh);
        }
        long risCalls = Integer.toUnsignedLong(s[45]);
        long risNz = Integer.toUnsignedLong(s[46]);
        long risSh = Integer.toUnsignedLong(s[47]);
        long risOcc = Integer.toUnsignedLong(s[48]);
        long sunSh = Integer.toUnsignedLong(s[49]);
        long sunOcc = Integer.toUnsignedLong(s[50]);
        long shElig = Integer.toUnsignedLong(s[51]);
        long shRough = Integer.toUnsignedLong(s[52]);
        long shClose = Integer.toUnsignedLong(s[53]);
        long shFull = Integer.toUnsignedLong(s[54]);
        long shMiss = Integer.toUnsignedLong(s[62]);
        long zeroInd = Integer.toUnsignedLong(s[55]);
        long deepZero = Integer.toUnsignedLong(s[63]);
        double dirLum = Integer.toUnsignedLong(s[57]) / (256.0 * sampled);
        double indLum = Integer.toUnsignedLong(s[58]) / (256.0 * sampled);
        double skyLum = Integer.toUnsignedLong(s[59]) / (256.0 * sampled);
        double risLum = Integer.toUnsignedLong(s[60]) / (256.0 * sampled);
        double shLum = Integer.toUnsignedLong(s[61]) / (256.0 * sampled);

        CausticaMod.LOGGER.info(String.format(Locale.ROOT,
                "[RT PATH STATS] sampled=%d bounces=%d ris=%d sharc=%s rr=%s spp=%d diag=0x%x "
                        + "active=[%s] skyMiss=[%s] rrSurv=[%s] sharcHits=[%s] "
                        + "ris(calls=%d nz=%.1f%% sh=%d occ=%.1f%%) sun(sh=%d occ=%.1f%%) "
                        + "sharc(elig=%d rejRough=%d rejClose=%d miss=%d full=%d) "
                        + "zeroInd=%.1f%% deepZero=%.1f%% lum(dir=%.4f ind=%.4f sky=%.4f ris=%.4f sharc=%.4f)",
                sampled, maxBounces, risCandidates, sharcOn, rrOn, spp, INSTANCE.diagFlags,
                active, sky, rrSurv, sharc,
                risCalls, risCalls > 0 ? 100.0 * risNz / risCalls : 0.0,
                risSh, risSh > 0 ? 100.0 * risOcc / risSh : 0.0,
                sunSh, sunSh > 0 ? 100.0 * sunOcc / sunSh : 0.0,
                shElig, shRough, shClose, shMiss, shFull,
                zeroInd * invN, deepZero * invN,
                dirLum, indLum, skyLum, risLum, shLum));
    }

    private static String summarizeBuffer(byte[] raw, String fmt, int w, int h) {
        ByteBuffer bb = ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int n = w * h;
        int stride = Math.max(1, n / 65536); // fast bounded quantile sample
        float[] samples = new float[(n + stride - 1) / stride];
        int sc = 0;
        double sum = 0.0;
        int nans = 0, infs = 0, zeros = 0, negs = 0;
        float minV = Float.POSITIVE_INFINITY, maxV = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            float v;
            if (fmt.equals("RGBA16F")) {
                float r = halfToFloat(bb.getShort(i * 8));
                float g = halfToFloat(bb.getShort(i * 8 + 2));
                float b = halfToFloat(bb.getShort(i * 8 + 4));
                if (Float.isNaN(r) || Float.isNaN(g) || Float.isNaN(b)) { nans++; continue; }
                if (Float.isInfinite(r) || Float.isInfinite(g) || Float.isInfinite(b)) { infs++; continue; }
                if (r < 0f || g < 0f || b < 0f) negs++;
                v = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            } else if (fmt.equals("RG16F")) {
                float x = halfToFloat(bb.getShort(i * 4));
                float y = halfToFloat(bb.getShort(i * 4 + 2));
                if (Float.isNaN(x) || Float.isNaN(y)) { nans++; continue; }
                if (Float.isInfinite(x) || Float.isInfinite(y)) { infs++; continue; }
                v = (float) Math.hypot(x, y);
            } else {
                v = bb.getFloat(i * 4);
                if (Float.isNaN(v)) { nans++; continue; }
                if (Float.isInfinite(v)) { infs++; continue; }
                if (v < 0f) negs++;
            }
            if (v == 0f) zeros++;
            sum += v;
            if (v < minV) minV = v;
            if (v > maxV) maxV = v;
            if (i % stride == 0 && sc < samples.length) samples[sc++] = v;
        }
        Arrays.sort(samples, 0, sc);
        float p50 = sc > 0 ? samples[sc / 2] : 0f;
        float p95 = sc > 0 ? samples[(int) ((sc - 1) * 0.95)] : 0f;
        float p99 = sc > 0 ? samples[(int) ((sc - 1) * 0.99)] : 0f;
        double mean = n > 0 ? sum / n : 0.0;
        double zeroFrac = n > 0 ? (double) zeros / n : 0.0;
        return String.format(Locale.ROOT,
                "\"min\": %.6g, \"mean\": %.6g, \"p50\": %.6g, \"p95\": %.6g, \"p99\": %.6g, \"max\": %.6g, "
                        + "\"zeroFrac\": %.4f, \"nan\": %d, \"inf\": %d, \"neg\": %d",
                Float.isFinite(minV) ? minV : 0f, mean, p50, p95, p99, Float.isFinite(maxV) ? maxV : 0f,
                zeroFrac, nans, infs, negs);
    }

    private static float halfToFloat(short hbits) {
        int h = hbits & 0xffff;
        int s = (h >>> 15) << 31;
        int e = (h >>> 10) & 0x1f;
        int m = h & 0x3ff;
        if (e == 0) {
            if (m == 0) return Float.intBitsToFloat(s);
            while ((m & 0x400) == 0) { m <<= 1; e--; }
            e++; m &= ~0x400;
        } else if (e == 31) {
            return Float.intBitsToFloat(s | 0x7f800000 | (m << 13));
        }
        return Float.intBitsToFloat(s | ((e + 112) << 23) | (m << 13));
    }

    private static Path configPath() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.gameDirectory != null) {
                return mc.gameDirectory.toPath().resolve("config").resolve("caustica-p0.properties");
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static Path captureRootDir() {
        Minecraft mc = Minecraft.getInstance();
        Path base = (mc != null && mc.gameDirectory != null)
                ? mc.gameDirectory.toPath() : Path.of(".");
        return base.resolve("logs").resolve("p02-captures");
    }

    private static String sanitizeTag(String tag) {
        return tag.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static Integer optInt(Properties p, String k) {
        String s = p.getProperty(k);
        if (s == null || s.isBlank()) return null;
        return Integer.parseInt(s.trim());
    }

    private static Float optFloat(Properties p, String k) {
        String s = p.getProperty(k);
        if (s == null || s.isBlank()) return null;
        return Float.parseFloat(s.trim());
    }

    private static Boolean optBool(Properties p, String k) {
        String s = p.getProperty(k);
        if (s == null || s.isBlank()) return null;
        return Boolean.parseBoolean(s.trim());
    }

    private record CaptureItem(String name, RtImage image, int bpp, String format) {}

    private record PendingCapture(RtContext ctx, RtBuffer staging, CaptureItem[] items, long[] offsets,
                                  long totalBytes, String tag, double camX, double camY, double camZ,
                                  int maxBounces, int risCandidates, int spp, boolean sharcOn,
                                  boolean rrOn, int diagFlags) {}
}
