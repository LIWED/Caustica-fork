package dev.comfyfluffy.caustica.rt.pipeline;

import dev.comfyfluffy.caustica.rt.RtContext;
import dev.comfyfluffy.caustica.rt.RtDebugLabels;
import dev.comfyfluffy.caustica.rt.accel.RtBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkMemoryBarrier;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static dev.comfyfluffy.caustica.rt.RtContext.check;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR;
import static org.lwjgl.vulkan.VK10.*;

/**
 * World-space Spatial Hash Radiance Cache (SHaRC) for diffuse multi-bounce GI.
 * Allocates 18 MiB of device-local hash storage (512K slots), updates its 64-byte header inline
 * before Pass B, and runs a lightweight compute resolve pass after Pass B to fold current-frame
 * irradiance deposits into temporally smoothed world-space voxels and evict stale entries.
 */
public final class RtRadianceCache {
    public static final int CAPACITY = 1 << 19; // 524,288 slots (~44 MiB total with float3 pure-indirect & visibility caches)
    private static final int GROUP_SIZE = 256;
    private static final long CONFIG_BYTES = 96L;
    private static final int FLAG_CHECKERBOARD_GI = 1 << 16;
    private static final long HASH_KEYS_BYTES = (long) CAPACITY * 4L;
    private static final long ACCUM_BYTES = (long) CAPACITY * 16L;
    private static final long RESOLVED_BYTES = (long) CAPACITY * 16L;
    private static final long VIS_ACCUM_BYTES = (long) CAPACITY * 16L;
    private static final long VIS_RESOLVED_BYTES = (long) CAPACITY * 4L;
    private static final long IND_ACCUM_BYTES = (long) CAPACITY * 16L;
    private static final long IND_RESOLVED_BYTES = (long) CAPACITY * 16L;
    private static final int RESOLVE_PUSH_BYTES = 16;
    private static final int MAX_ACCUM_SAMPLES = 512;
    private static final int MIN_QUERY_SAMPLES = 4;
    private static final int STALE_FRAMES = 90;
    private static final float VIS_LIGHT_DIR_COS_THRESHOLD = 0.995f; // ~5.7 deg sun/moon movement
    private static final String RESOLVE_SHADER = "/caustica/rt/sharc_resolve.comp.spv";

    private RtContext ctx;
    private RtBuffer configBuf;
    private RtBuffer hashKeysBuf;
    private RtBuffer accumBuf;
    private RtBuffer resolvedBuf;
    private RtBuffer visAccumBuf;
    private RtBuffer visResolvedBuf;
    private RtBuffer indAccumBuf;
    private RtBuffer indResolvedBuf;
    private long resolvePipelineLayout;
    private long resolvePipeline;
    private boolean needsClear = true;
    private boolean needsVisClear = true;
    private Object lastWorldKey;
    private boolean lastDaySide;
    private boolean hasLastLightDir;
    private float lastLightX;
    private float lastLightY;
    private float lastLightZ;

    /** Ensure cache resources exist and return the config BDA for WorldPushData. */
    public long ensureConfigAddress(RtContext context) {
        ensureResources(context);
        return configBuf.deviceAddress;
    }

    /** Mark cache storage for clear on next prepare (e.g. world/dimension change). */
    public void invalidate() {
        needsClear = true;
        needsVisClear = true;
        lastWorldKey = null;
        hasLastLightDir = false;
    }

    /**
     * Clear hash/visibility storage if needed and upload the current frame's 96-byte {@code SharcConfig}
     * header before Pass B1/B2 trace rays. Automatically flushes on day/night handoff and refreshes
     * visibility counters whenever the dominant celestial light moves > ~5.7 degrees.
     */
    public void prepare(RtContext context, VkCommandBuffer cmd, Object worldKey,
                        int rebaseX, int rebaseY, int rebaseZ, long frameCounter,
                        boolean sharcEnabled, boolean checkerboardGi, long diagStatsAddr,
                        float lightDirX, float lightDirY, float lightDirZ, boolean daySide) {
        ensureResources(context);
        boolean dayNightFlipped = hasLastLightDir && (daySide != lastDaySide);
        boolean lightMoved = !hasLastLightDir
                || (lightDirX * lastLightX + lightDirY * lastLightY + lightDirZ * lastLightZ)
                        < VIS_LIGHT_DIR_COS_THRESHOLD;
        boolean doClear = sharcEnabled && (needsClear || worldKey != lastWorldKey || dayNightFlipped);
        boolean doVisClear = sharcEnabled && !doClear && (needsVisClear || lightMoved);
        try (MemoryStack stack = MemoryStack.stackPush();
             RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "SHaRC prepare")) {
            if (doClear || doVisClear) {
                VkMemoryBarrier.Buffer preClear = VkMemoryBarrier.calloc(1, stack);
                preClear.get(0).sType$Default()
                        .srcAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT)
                        .dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
                vkCmdPipelineBarrier(cmd,
                        VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                        VK_PIPELINE_STAGE_TRANSFER_BIT, 0, preClear, null, null);
                if (doClear) {
                    vkCmdFillBuffer(cmd, hashKeysBuf.handle, 0L, HASH_KEYS_BYTES, 0);
                    vkCmdFillBuffer(cmd, accumBuf.handle, 0L, ACCUM_BYTES, 0);
                    vkCmdFillBuffer(cmd, resolvedBuf.handle, 0L, RESOLVED_BYTES, 0);
                    vkCmdFillBuffer(cmd, indAccumBuf.handle, 0L, IND_ACCUM_BYTES, 0);
                    vkCmdFillBuffer(cmd, indResolvedBuf.handle, 0L, IND_RESOLVED_BYTES, 0);
                    needsClear = false;
                    lastWorldKey = worldKey;
                }
                vkCmdFillBuffer(cmd, visAccumBuf.handle, 0L, VIS_ACCUM_BYTES, 0);
                vkCmdFillBuffer(cmd, visResolvedBuf.handle, 0L, VIS_RESOLVED_BYTES, 0);
                needsVisClear = false;
                lastDaySide = daySide;
                lastLightX = lightDirX;
                lastLightY = lightDirY;
                lastLightZ = lightDirZ;
                hasLastLightDir = true;
            } else {
                VkMemoryBarrier.Buffer preUpd = VkMemoryBarrier.calloc(1, stack);
                preUpd.get(0).sType$Default()
                        .srcAccessMask(VK_ACCESS_SHADER_READ_BIT)
                        .dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
                vkCmdPipelineBarrier(cmd,
                        VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                        VK_PIPELINE_STAGE_TRANSFER_BIT, 0, preUpd, null, null);
            }

            ByteBuffer cfg = stack.malloc((int) CONFIG_BYTES);
            cfg.putLong(0, hashKeysBuf.deviceAddress);
            cfg.putLong(8, accumBuf.deviceAddress);
            cfg.putLong(16, resolvedBuf.deviceAddress);
            cfg.putLong(24, diagStatsAddr);
            cfg.putLong(32, visAccumBuf.deviceAddress);
            cfg.putLong(40, visResolvedBuf.deviceAddress);
            cfg.putLong(48, indAccumBuf.deviceAddress);
            cfg.putLong(56, indResolvedBuf.deviceAddress);
            cfg.putInt(64, rebaseX);
            cfg.putInt(68, rebaseY);
            cfg.putInt(72, rebaseZ);
            int frameAndFlags = (int) (frameCounter & 0xffffL)
                    | ((sharcEnabled && checkerboardGi) ? FLAG_CHECKERBOARD_GI : 0);
            cfg.putInt(76, frameAndFlags);
            cfg.putInt(80, sharcEnabled ? (CAPACITY - 1) : 0);
            cfg.putInt(84, MAX_ACCUM_SAMPLES);
            cfg.putInt(88, MIN_QUERY_SAMPLES);
            cfg.putInt(92, STALE_FRAMES);
            vkCmdUpdateBuffer(cmd, configBuf.handle, 0L, cfg);

            VkMemoryBarrier.Buffer after = VkMemoryBarrier.calloc(1, stack);
            after.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT,
                    VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    0, after, null, null);
        }
    }

    /** Fold current-frame Pass B atomic irradiance deposits into resolvedBuf and evict stale voxels. */
    public void resolve(VkCommandBuffer cmd) {
        if (ctx == null || resolvePipeline == 0L || configBuf == null) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush();
             RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "SHaRC resolve")) {
            VkMemoryBarrier.Buffer before = VkMemoryBarrier.calloc(1, stack);
            before.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd,
                    VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, before, null, null);

            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, resolvePipeline);
            ByteBuffer push = stack.malloc(RESOLVE_PUSH_BYTES);
            push.putLong(0, configBuf.deviceAddress);
            push.putInt(8, CAPACITY);
            push.putInt(12, 0);
            vkCmdPushConstants(cmd, resolvePipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, push);
            vkCmdDispatch(cmd, CAPACITY / GROUP_SIZE, 1, 1);

            VkMemoryBarrier.Buffer after = VkMemoryBarrier.calloc(1, stack);
            after.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    0, after, null, null);
        }
    }

    /** Release all GPU buffers and compute pipeline. */
    public void destroy() {
        if (ctx != null) {
            VkDevice vk = ctx.vk();
            if (resolvePipeline != 0L) {
                vkDestroyPipeline(vk, resolvePipeline, null);
                resolvePipeline = 0L;
            }
            if (resolvePipelineLayout != 0L) {
                vkDestroyPipelineLayout(vk, resolvePipelineLayout, null);
                resolvePipelineLayout = 0L;
            }
        }
        if (configBuf != null) { configBuf.destroy(); configBuf = null; }
        if (hashKeysBuf != null) { hashKeysBuf.destroy(); hashKeysBuf = null; }
        if (accumBuf != null) { accumBuf.destroy(); accumBuf = null; }
        if (resolvedBuf != null) { resolvedBuf.destroy(); resolvedBuf = null; }
        if (visAccumBuf != null) { visAccumBuf.destroy(); visAccumBuf = null; }
        if (visResolvedBuf != null) { visResolvedBuf.destroy(); visResolvedBuf = null; }
        if (indAccumBuf != null) { indAccumBuf.destroy(); indAccumBuf = null; }
        if (indResolvedBuf != null) { indResolvedBuf.destroy(); indResolvedBuf = null; }
        needsClear = true;
        needsVisClear = true;
        lastWorldKey = null;
        hasLastLightDir = false;
        ctx = null;
    }

    private void ensureResources(RtContext context) {
        if (ctx != null && ctx != context) {
            throw new IllegalStateException("SHaRC radiance cache belongs to another device");
        }
        ctx = context;
        if (resolvePipeline != 0L && configBuf != null && hashKeysBuf != null
                && accumBuf != null && resolvedBuf != null
                && visAccumBuf != null && visResolvedBuf != null
                && indAccumBuf != null && indResolvedBuf != null) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int usage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT;
            if (configBuf == null) {
                configBuf = ctx.createBuffer(CONFIG_BYTES, usage, false, "sharc config");
            }
            if (hashKeysBuf == null) {
                hashKeysBuf = ctx.createDedicatedDeviceBuffer(HASH_KEYS_BYTES, usage, RtContext.MEMORY_PRIORITY_HIGH, "sharc hash keys");
                needsClear = true;
            }
            if (accumBuf == null) {
                accumBuf = ctx.createDedicatedDeviceBuffer(ACCUM_BYTES, usage, RtContext.MEMORY_PRIORITY_HIGH, "sharc accum");
                needsClear = true;
            }
            if (resolvedBuf == null) {
                resolvedBuf = ctx.createDedicatedDeviceBuffer(RESOLVED_BYTES, usage, RtContext.MEMORY_PRIORITY_HIGH, "sharc resolved");
                needsClear = true;
            }
            if (visAccumBuf == null) {
                visAccumBuf = ctx.createDedicatedDeviceBuffer(VIS_ACCUM_BYTES, usage, RtContext.MEMORY_PRIORITY_HIGH, "sharc vis accum");
                needsVisClear = true;
            }
            if (visResolvedBuf == null) {
                visResolvedBuf = ctx.createDedicatedDeviceBuffer(VIS_RESOLVED_BYTES, usage, RtContext.MEMORY_PRIORITY_HIGH, "sharc vis resolved");
                needsVisClear = true;
            }
            if (indAccumBuf == null) {
                indAccumBuf = ctx.createDedicatedDeviceBuffer(IND_ACCUM_BYTES, usage, RtContext.MEMORY_PRIORITY_HIGH, "sharc ind accum");
                needsClear = true;
            }
            if (indResolvedBuf == null) {
                indResolvedBuf = ctx.createDedicatedDeviceBuffer(IND_RESOLVED_BYTES, usage, RtContext.MEMORY_PRIORITY_HIGH, "sharc ind resolved");
                needsClear = true;
            }
            if (resolvePipeline == 0L) {
                VkPushConstantRange.Buffer range = VkPushConstantRange.calloc(1, stack)
                        .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(RESOLVE_PUSH_BYTES);
                LongBuffer out = stack.mallocLong(1);
                check(vkCreatePipelineLayout(ctx.vk(), VkPipelineLayoutCreateInfo.calloc(stack)
                                .sType$Default().pPushConstantRanges(range), null, out),
                        "vkCreatePipelineLayout(sharc resolve)");
                resolvePipelineLayout = out.get(0);
                RtDebugLabels.name(ctx, VK_OBJECT_TYPE_PIPELINE_LAYOUT, resolvePipelineLayout, "sharc resolve layout");
                long module = loadModule(ctx.vk(), stack, RESOLVE_SHADER);
                try {
                    VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack)
                            .sType$Default().stage(VK_SHADER_STAGE_COMPUTE_BIT)
                            .module(module).pName(stack.UTF8("main"));
                    VkComputePipelineCreateInfo.Buffer cpci = VkComputePipelineCreateInfo.calloc(1, stack);
                    cpci.get(0).sType$Default().stage(stage).layout(resolvePipelineLayout);
                    check(vkCreateComputePipelines(ctx.vk(), VK_NULL_HANDLE, cpci, null, out),
                            "vkCreateComputePipelines(sharc resolve)");
                    resolvePipeline = out.get(0);
                    RtDebugLabels.name(ctx, VK_OBJECT_TYPE_PIPELINE, resolvePipeline, "sharc resolve pipeline");
                } finally {
                    vkDestroyShaderModule(ctx.vk(), module, null);
                }
            }
        } catch (Throwable t) {
            destroy();
            throw t;
        }
    }

    private static long loadModule(VkDevice vk, MemoryStack stack, String resource) {
        byte[] bytes;
        try (InputStream in = RtRadianceCache.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("missing SPIR-V resource: " + resource);
            }
            bytes = in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("failed to read SPIR-V resource: " + resource, e);
        }
        ByteBuffer code = MemoryUtil.memAlloc(bytes.length).put(bytes);
        code.flip();
        try {
            VkShaderModuleCreateInfo ci = VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(code);
            LongBuffer out = stack.mallocLong(1);
            check(vkCreateShaderModule(vk, ci, null, out), "vkCreateShaderModule(" + resource + ")");
            return out.get(0);
        } finally {
            MemoryUtil.memFree(code);
        }
    }
}
