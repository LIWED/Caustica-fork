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
 * Per-frame L2-resident presampled light pools for Pass B RIS: one global 64-byte pool and one
 * compact 4-byte-per-entry local cell index pool written before trace with a shared barrier pair.
 */
public final class RtLightPresampler {
    public static final int POOL_SIZE = 8192;
    public static final long POOL_BYTES = (long) POOL_SIZE * 64L;
    public static final int CELL_POOL_SIZE = 256;
    public static final long CELL_POOL_BYTES = (long) CELL_POOL_SIZE * 4L;
    public static final int MAX_POOLED_CELLS = 4096;
    private static final int GROUP_SIZE = 64;
    private static final int PUSH_BYTES = 32;
    private static final int LOCAL_PUSH_BYTES = 48;
    private static final String SHADER_RESOURCE = "/caustica/rt/presample_lights.comp.spv";
    private static final String LOCAL_SHADER_RESOURCE = "/caustica/rt/presample_local_lights.comp.spv";

    private RtContext ctx;
    private RtBuffer poolBuffer;
    private long pipelineLayout;
    private long computePipeline;
    private RtBuffer localPoolBuffer;
    private int localPoolCellCapacity;
    private long localPipelineLayout;
    private long localComputePipeline;

    /** Ensure the global pool exists when active and return its BDA, or 0 when RIS is off. */
    public long ensurePoolAddress(RtContext context, int lightCount, int risCandidates) {
        if (lightCount <= 0 || risCandidates <= 0) {
            return 0L;
        }
        ensureResources(context);
        return poolBuffer.deviceAddress;
    }

    /** Ensure the compact per-cell index pool exists for active grid cells, or 0 when inactive. */
    public long ensureLocalPoolAddress(RtContext context, int pooledCellCount, int risCandidates) {
        if (pooledCellCount <= 0 || risCandidates <= 0) {
            return 0L;
        }
        int capped = Math.min(pooledCellCount, MAX_POOLED_CELLS);
        ensureResources(context);
        if (localPoolBuffer == null || localPoolCellCapacity < capped) {
            int nextCap = Math.min(MAX_POOLED_CELLS, Math.max(512, Integer.highestOneBit(capped - 1) << 1));
            RtBuffer next = ctx.createBuffer((long) nextCap * CELL_POOL_BYTES,
                    VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, false, "presampled local cell light pool");
            RtBuffer prev = localPoolBuffer;
            localPoolBuffer = next;
            localPoolCellCapacity = nextCap;
            if (prev != null) {
                ctx.gpuExecutor().retireAfterGraphics(ctx.gpuExecutor().latestGraphicsUse(), prev::destroy);
            }
        }
        return localPoolBuffer.deviceAddress;
    }

    /** Populate the per-frame presampled global and local light pools before Pass B consumes them. */
    public void prepare(RtContext context, VkCommandBuffer cmd, long worldPushAddr,
                        long lightBufAddr, long lightAliasAddr, long lightLocalAliasAddr,
                        long lightGridSpanAddr, long cellPoolSpanAddr,
                        int lightCount, int pooledCellCount, int risCandidates) {
        if (lightCount <= 0 || risCandidates <= 0 || lightBufAddr == 0L) {
            return;
        }
        ensureResources(context);
        int dispatchCells = localPoolBuffer != null
                && lightLocalAliasAddr != 0L && lightGridSpanAddr != 0L && cellPoolSpanAddr != 0L
                ? Math.min(pooledCellCount, localPoolCellCapacity) : 0;
        try (MemoryStack stack = MemoryStack.stackPush();
             RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "presample lights")) {
            VkMemoryBarrier.Buffer before = VkMemoryBarrier.calloc(1, stack);
            before.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_HOST_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR | VK_PIPELINE_STAGE_HOST_BIT,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, before, null, null);

            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, computePipeline);
            ByteBuffer push = stack.malloc(PUSH_BYTES);
            push.putLong(0, worldPushAddr);
            push.putLong(8, lightBufAddr);
            push.putLong(16, lightAliasAddr);
            push.putLong(24, poolBuffer.deviceAddress);
            vkCmdPushConstants(cmd, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, push);
            vkCmdDispatch(cmd, POOL_SIZE / GROUP_SIZE, 1, 1);

            if (dispatchCells > 0) {
                vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, localComputePipeline);
                ByteBuffer localPush = stack.malloc(LOCAL_PUSH_BYTES);
                localPush.putLong(0, worldPushAddr);
                localPush.putLong(8, lightLocalAliasAddr);
                localPush.putLong(16, lightGridSpanAddr);
                localPush.putLong(24, cellPoolSpanAddr);
                localPush.putLong(32, localPoolBuffer.deviceAddress);
                localPush.putInt(40, dispatchCells);
                localPush.putInt(44, 0);
                vkCmdPushConstants(cmd, localPipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, localPush);
                vkCmdDispatch(cmd, dispatchCells, 1, 1);
            }

            VkMemoryBarrier.Buffer after = VkMemoryBarrier.calloc(1, stack);
            after.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR, 0, after, null, null);
        }
    }

    /** Release the presampled pool buffers and compute pipelines. */
    public void destroy() {
        if (ctx != null) {
            VkDevice vk = ctx.vk();
            if (computePipeline != 0L) {
                vkDestroyPipeline(vk, computePipeline, null);
                computePipeline = 0L;
            }
            if (pipelineLayout != 0L) {
                vkDestroyPipelineLayout(vk, pipelineLayout, null);
                pipelineLayout = 0L;
            }
            if (localComputePipeline != 0L) {
                vkDestroyPipeline(vk, localComputePipeline, null);
                localComputePipeline = 0L;
            }
            if (localPipelineLayout != 0L) {
                vkDestroyPipelineLayout(vk, localPipelineLayout, null);
                localPipelineLayout = 0L;
            }
        }
        if (poolBuffer != null) {
            poolBuffer.destroy();
            poolBuffer = null;
        }
        if (localPoolBuffer != null) {
            localPoolBuffer.destroy();
            localPoolBuffer = null;
        }
        localPoolCellCapacity = 0;
        ctx = null;
    }

    private void ensureResources(RtContext context) {
        if (ctx != null && ctx != context) {
            throw new IllegalStateException("Light presampler belongs to another device");
        }
        ctx = context;
        if (computePipeline != 0L && localComputePipeline != 0L && poolBuffer != null) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (poolBuffer == null) {
                poolBuffer = ctx.createBuffer(POOL_BYTES, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                        false, "presampled global light pool");
            }
            if (computePipeline == 0L) {
                long[] pair = createPipeline(stack, SHADER_RESOURCE, PUSH_BYTES, "presample lights");
                pipelineLayout = pair[0];
                computePipeline = pair[1];
            }
            if (localComputePipeline == 0L) {
                long[] pair = createPipeline(stack, LOCAL_SHADER_RESOURCE, LOCAL_PUSH_BYTES, "presample local lights");
                localPipelineLayout = pair[0];
                localComputePipeline = pair[1];
            }
        } catch (Throwable t) {
            destroy();
            throw t;
        }
    }

    private long[] createPipeline(MemoryStack stack, String resource, int pushBytes, String label) {
        VkPushConstantRange.Buffer range = VkPushConstantRange.calloc(1, stack)
                .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(pushBytes);
        LongBuffer out = stack.mallocLong(1);
        check(vkCreatePipelineLayout(ctx.vk(), VkPipelineLayoutCreateInfo.calloc(stack)
                .sType$Default().pPushConstantRanges(range), null, out),
                "vkCreatePipelineLayout(" + label + ")");
        long layout = out.get(0);
        RtDebugLabels.name(ctx, VK_OBJECT_TYPE_PIPELINE_LAYOUT, layout, label + " layout");
        long module = loadModule(ctx.vk(), stack, resource);
        try {
            VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack)
                    .sType$Default().stage(VK_SHADER_STAGE_COMPUTE_BIT)
                    .module(module).pName(stack.UTF8("main"));
            VkComputePipelineCreateInfo.Buffer cpci = VkComputePipelineCreateInfo.calloc(1, stack);
            cpci.get(0).sType$Default().stage(stage).layout(layout);
            check(vkCreateComputePipelines(ctx.vk(), VK_NULL_HANDLE, cpci, null, out),
                    "vkCreateComputePipelines(" + label + ")");
            long pipeline = out.get(0);
            RtDebugLabels.name(ctx, VK_OBJECT_TYPE_PIPELINE, pipeline, label + " pipeline");
            return new long[]{layout, pipeline};
        } finally {
            vkDestroyShaderModule(ctx.vk(), module, null);
        }
    }

    private static long loadModule(VkDevice vk, MemoryStack stack, String resource) {
        byte[] bytes;
        try (InputStream in = RtLightPresampler.class.getResourceAsStream(resource)) {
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
