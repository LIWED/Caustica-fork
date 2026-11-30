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
 * Per-frame L2-resident presampled global light pool for Pass B RIS. One tiny descriptorless
 * compute dispatch writes {@link #POOL_SIZE} 64-byte {@code PresampledLight} records before trace.
 */
public final class RtLightPresampler {
    public static final int POOL_SIZE = 8192;
    public static final long POOL_BYTES = (long) POOL_SIZE * 64L;
    private static final int GROUP_SIZE = 64;
    private static final int PUSH_BYTES = 32;
    private static final String SHADER_RESOURCE = "/caustica/rt/presample_lights.comp.spv";

    private RtContext ctx;
    private RtBuffer poolBuffer;
    private long pipelineLayout;
    private long computePipeline;

    /** Ensure the device pool exists when active and return its BDA, or 0 when RIS is off. */
    public long ensurePoolAddress(RtContext context, int lightCount, int risCandidates) {
        if (lightCount <= 0 || risCandidates <= 0) {
            return 0L;
        }
        ensureResources(context);
        return poolBuffer.deviceAddress;
    }

    /** Populate the per-frame presampled global light pool before Pass B consumes it. */
    public void prepare(RtContext context, VkCommandBuffer cmd, long worldPushAddr,
                        long lightBufAddr, long lightAliasAddr, int lightCount, int risCandidates) {
        if (lightCount <= 0 || risCandidates <= 0 || lightBufAddr == 0L) {
            return;
        }
        ensureResources(context);
        try (MemoryStack stack = MemoryStack.stackPush();
             RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "presample global lights")) {
            VkMemoryBarrier.Buffer before = VkMemoryBarrier.calloc(1, stack);
            before.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_HOST_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_WRITE_BIT);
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

            VkMemoryBarrier.Buffer after = VkMemoryBarrier.calloc(1, stack);
            after.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR, 0, after, null, null);
        }
    }

    /** Release the presampled pool buffer and compute pipeline. */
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
        }
        if (poolBuffer != null) {
            poolBuffer.destroy();
            poolBuffer = null;
        }
        ctx = null;
    }

    private void ensureResources(RtContext context) {
        if (ctx != null && ctx != context) {
            throw new IllegalStateException("Light presampler belongs to another device");
        }
        ctx = context;
        if (computePipeline != 0L && poolBuffer != null) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (poolBuffer == null) {
                poolBuffer = ctx.createBuffer(POOL_BYTES, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                        false, "presampled global light pool");
            }
            if (pipelineLayout == 0L) {
                VkPushConstantRange.Buffer range = VkPushConstantRange.calloc(1, stack)
                        .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(PUSH_BYTES);
                LongBuffer out = stack.mallocLong(1);
                check(vkCreatePipelineLayout(ctx.vk(), VkPipelineLayoutCreateInfo.calloc(stack)
                        .sType$Default().pPushConstantRanges(range), null, out),
                        "vkCreatePipelineLayout(presample lights)");
                pipelineLayout = out.get(0);
                RtDebugLabels.name(ctx, VK_OBJECT_TYPE_PIPELINE_LAYOUT, pipelineLayout, "presample lights layout");
            }
            if (computePipeline == 0L) {
                long module = loadModule(ctx.vk(), stack);
                try {
                    VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack)
                            .sType$Default().stage(VK_SHADER_STAGE_COMPUTE_BIT)
                            .module(module).pName(stack.UTF8("main"));
                    VkComputePipelineCreateInfo.Buffer cpci = VkComputePipelineCreateInfo.calloc(1, stack);
                    cpci.get(0).sType$Default().stage(stage).layout(pipelineLayout);
                    LongBuffer out = stack.mallocLong(1);
                    check(vkCreateComputePipelines(ctx.vk(), VK_NULL_HANDLE, cpci, null, out),
                            "vkCreateComputePipelines(presample lights)");
                    computePipeline = out.get(0);
                    RtDebugLabels.name(ctx, VK_OBJECT_TYPE_PIPELINE, computePipeline, "presample lights pipeline");
                } finally {
                    vkDestroyShaderModule(ctx.vk(), module, null);
                }
            }
        } catch (Throwable t) {
            destroy();
            throw t;
        }
    }

    private static long loadModule(VkDevice vk, MemoryStack stack) {
        byte[] bytes;
        try (InputStream in = RtLightPresampler.class.getResourceAsStream(SHADER_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("missing SPIR-V resource: " + SHADER_RESOURCE);
            }
            bytes = in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("failed to read SPIR-V resource: " + SHADER_RESOURCE, e);
        }
        ByteBuffer code = MemoryUtil.memAlloc(bytes.length).put(bytes);
        code.flip();
        try {
            VkShaderModuleCreateInfo ci = VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(code);
            LongBuffer out = stack.mallocLong(1);
            check(vkCreateShaderModule(vk, ci, null, out), "vkCreateShaderModule(presample lights)");
            return out.get(0);
        } finally {
            MemoryUtil.memFree(code);
        }
    }
}
