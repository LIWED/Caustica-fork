package dev.comfyfluffy.caustica.rt.pipeline;

import dev.comfyfluffy.caustica.rt.RtContext;
import dev.comfyfluffy.caustica.rt.RtDebugLabels;
import dev.comfyfluffy.caustica.rt.accel.RtImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkMemoryBarrier;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkSamplerCreateInfo;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static dev.comfyfluffy.caustica.rt.RtContext.check;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Per-frame precomputed 256x96 RGBA16F Sky-View LUT for physically-based atmospheric single
 * scattering (Rayleigh + Mie + ozone). Replaces the 16x8 nested exp() raymarch in world.rmiss
 * with a single bilinear lookup (~0.015 ms compute dispatch only when sunDir changes).
 */
public final class RtSkyLut {
    public static final int WIDTH = 256;
    public static final int HEIGHT = 96;
    private static final int GROUP_X = 16;
    private static final int GROUP_Y = 16;
    private static final int PUSH_BYTES = 16;
    private static final float SUN_DIR_COS_EPSILON = 1.0e-9f;
    private static final String SHADER = "/caustica/rt/sky_lut.comp.spv";

    private RtContext ctx;
    private RtImage lutImage;
    private long sampler;
    private long descriptorSetLayout;
    private long descriptorPool;
    private long descriptorSet;
    private long pipelineLayout;
    private long pipeline;
    private boolean populated;
    private float lastSunX;
    private float lastSunY;
    private float lastSunZ;

    public void ensureResources(RtContext context) {
        if (lutImage != null && ctx == context) {
            return;
        }
        destroy();
        this.ctx = context;
        VkDevice vk = context.vk();
        this.lutImage = context.createStorageImage(WIDTH, HEIGHT, VK_FORMAT_R16G16B16A16_SFLOAT,
                "sky view LUT", VK_IMAGE_USAGE_SAMPLED_BIT);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer p = stack.mallocLong(1);

            // Repeat seamlessly across azimuth (U), clamp at horizon/zenith (V).
            VkSamplerCreateInfo sci = VkSamplerCreateInfo.calloc(stack).sType$Default()
                    .magFilter(VK_FILTER_LINEAR).minFilter(VK_FILTER_LINEAR)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .maxLod(0.0f);
            check(vkCreateSampler(vk, sci, null, p), "vkCreateSampler(skyLut)");
            this.sampler = p.get(0);
            RtDebugLabels.name(context, VK_OBJECT_TYPE_SAMPLER, sampler, "sky view LUT sampler");

            VkDescriptorSetLayoutBinding.Buffer bind = VkDescriptorSetLayoutBinding.calloc(1, stack);
            bind.get(0).binding(0).descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1).stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
            VkDescriptorSetLayoutCreateInfo dslci = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                    .sType$Default().pBindings(bind);
            check(vkCreateDescriptorSetLayout(vk, dslci, null, p), "vkCreateDescriptorSetLayout(skyLut)");
            this.descriptorSetLayout = p.get(0);

            VkDescriptorPoolSize.Buffer ps = VkDescriptorPoolSize.calloc(1, stack);
            ps.get(0).type(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(1);
            VkDescriptorPoolCreateInfo dpci = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType$Default().maxSets(1).pPoolSizes(ps);
            check(vkCreateDescriptorPool(vk, dpci, null, p), "vkCreateDescriptorPool(skyLut)");
            this.descriptorPool = p.get(0);

            VkDescriptorSetAllocateInfo dsai = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType$Default().descriptorPool(descriptorPool).pSetLayouts(stack.longs(descriptorSetLayout));
            check(vkAllocateDescriptorSets(vk, dsai, p), "vkAllocateDescriptorSets(skyLut)");
            this.descriptorSet = p.get(0);

            VkDescriptorImageInfo.Buffer imgInfo = VkDescriptorImageInfo.calloc(1, stack);
            imgInfo.get(0).imageView(lutImage.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack);
            write.get(0).sType$Default().dstSet(descriptorSet).dstBinding(0)
                    .descriptorCount(1).descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(imgInfo);
            vkUpdateDescriptorSets(vk, write, null);

            VkPushConstantRange.Buffer pcr = VkPushConstantRange.calloc(1, stack)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(PUSH_BYTES);
            VkPipelineLayoutCreateInfo plci = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType$Default().pSetLayouts(stack.longs(descriptorSetLayout)).pPushConstantRanges(pcr);
            check(vkCreatePipelineLayout(vk, plci, null, p), "vkCreatePipelineLayout(skyLut)");
            this.pipelineLayout = p.get(0);

            long shaderModule = loadShaderModule(vk, SHADER);
            try {
                VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack)
                        .sType$Default().stage(VK_SHADER_STAGE_COMPUTE_BIT)
                        .module(shaderModule).pName(stack.UTF8("main"));
                VkComputePipelineCreateInfo cpci = VkComputePipelineCreateInfo.calloc(stack)
                        .sType$Default().stage(stage).layout(pipelineLayout);
                check(vkCreateComputePipelines(vk, VK_NULL_HANDLE, VkComputePipelineCreateInfo.create(cpci.address(), 1),
                        null, p), "vkCreateComputePipelines(skyLut)");
                this.pipeline = p.get(0);
                RtDebugLabels.name(context, VK_OBJECT_TYPE_PIPELINE, pipeline, "sky view LUT compute");
            } finally {
                vkDestroyShaderModule(vk, shaderModule, null);
            }
        }
        this.populated = false;
    }

    public long imageView() {
        return lutImage != null ? lutImage.view : 0L;
    }

    public long sampler() {
        return sampler;
    }

    public void invalidate() {
        populated = false;
    }

    /** Recompute the 256x96 LUT only when sunDir changes (or on first frame after creation). */
    public void prepare(RtContext context, VkCommandBuffer cmd, float sunX, float sunY, float sunZ) {
        ensureResources(context);
        float len = (float) Math.sqrt((double) sunX * sunX + (double) sunY * sunY + (double) sunZ * sunZ);
        float nx = len > 1.0e-6f ? sunX / len : 0.0f;
        float ny = len > 1.0e-6f ? sunY / len : 1.0f;
        float nz = len > 1.0e-6f ? sunZ / len : 0.0f;
        if (populated) {
            float dot = nx * lastSunX + ny * lastSunY + nz * lastSunZ;
            if (dot >= 1.0f - SUN_DIR_COS_EPSILON) {
                return;
            }
        }
        try (MemoryStack stack = MemoryStack.stackPush();
             RtDebugLabels.Scope ignored = RtDebugLabels.scope(context, cmd, "sky view LUT")) {
            if (populated) {
                VkMemoryBarrier.Buffer pre = VkMemoryBarrier.calloc(1, stack);
                pre.get(0).sType$Default()
                        .srcAccessMask(VK_ACCESS_SHADER_READ_BIT)
                        .dstAccessMask(VK_ACCESS_SHADER_WRITE_BIT);
                vkCmdPipelineBarrier(cmd,
                        VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR,
                        VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, pre, null, null);
            }
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0,
                    stack.longs(descriptorSet), null);
            ByteBuffer push = stack.malloc(PUSH_BYTES);
            push.putFloat(0, nx).putFloat(4, ny).putFloat(8, nz).putFloat(12, 0.0f);
            vkCmdPushConstants(cmd, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, push);
            vkCmdDispatch(cmd, (WIDTH + GROUP_X - 1) / GROUP_X, (HEIGHT + GROUP_Y - 1) / GROUP_Y, 1);

            VkMemoryBarrier.Buffer post = VkMemoryBarrier.calloc(1, stack);
            post.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            vkCmdPipelineBarrier(cmd,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR, 0, post, null, null);
        }
        lastSunX = nx;
        lastSunY = ny;
        lastSunZ = nz;
        populated = true;
    }

    public void destroy() {
        if (ctx != null) {
            VkDevice vk = ctx.vk();
            if (pipeline != 0L) vkDestroyPipeline(vk, pipeline, null);
            if (pipelineLayout != 0L) vkDestroyPipelineLayout(vk, pipelineLayout, null);
            if (descriptorPool != 0L) vkDestroyDescriptorPool(vk, descriptorPool, null);
            if (descriptorSetLayout != 0L) vkDestroyDescriptorSetLayout(vk, descriptorSetLayout, null);
            if (sampler != 0L) vkDestroySampler(vk, sampler, null);
        }
        if (lutImage != null) {
            lutImage.destroy();
        }
        pipeline = 0L;
        pipelineLayout = 0L;
        descriptorPool = 0L;
        descriptorSetLayout = 0L;
        descriptorSet = 0L;
        sampler = 0L;
        lutImage = null;
        populated = false;
        ctx = null;
    }

    private static long loadShaderModule(VkDevice vk, String resource) {
        byte[] bytes;
        try (InputStream in = RtSkyLut.class.getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("missing shader resource: " + resource);
            bytes = in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("failed to read shader resource: " + resource, e);
        }
        ByteBuffer buf = MemoryUtil.memAlloc(bytes.length);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            buf.put(bytes).flip();
            VkShaderModuleCreateInfo ci = VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(buf);
            LongBuffer p = stack.mallocLong(1);
            check(vkCreateShaderModule(vk, ci, null, p), "vkCreateShaderModule(" + resource + ")");
            return p.get(0);
        } finally {
            MemoryUtil.memFree(buf);
        }
    }
}
