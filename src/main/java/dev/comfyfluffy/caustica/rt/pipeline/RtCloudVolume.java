package dev.comfyfluffy.caustica.rt.pipeline;

import dev.comfyfluffy.caustica.rt.RtContext;
import dev.comfyfluffy.caustica.rt.RtDebugLabels;
import dev.comfyfluffy.caustica.rt.accel.RtBuffer;
import dev.comfyfluffy.caustica.rt.accel.RtImage;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static dev.comfyfluffy.caustica.rt.RtContext.check;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.*;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Lazy resources for volumetric clouds. The immutable descriptor pairs are shared by the cloud
 * compute pass (set 0) and RT variant (set 2). Planar mode only needs the small descriptor layout;
 * it allocates no noise/environment images, runs no compute work and does not bind a cloud set.
 */
public final class RtCloudVolume {
    public static final int ENV_WIDTH = 192;
    public static final int ENV_HEIGHT = 128;
    private static final int CLOUD_STAGES = VK_SHADER_STAGE_COMPUTE_BIT | VK_SHADER_STAGE_RAYGEN_BIT_KHR
            | VK_SHADER_STAGE_MISS_BIT_KHR;

    private RtContext ctx;
    private long descriptorLayout;
    private long descriptorPool;
    private long computeLayout;
    private long computePipeline;
    private long noiseSampler;
    private long environmentSampler;
    private RtImage noise;
    private final RtImage[] environment = new RtImage[2];
    private final long[] descriptorSets = new long[2];
    private int lastOutput = -1;
    private int lastFrame;

    /** Keep this layout alive until every RT pipeline that references it has been destroyed. */
    public long ensureLayout(RtContext context) {
        if (ctx != null && ctx != context) throw new IllegalStateException("Cloud resources belong to another device");
        ctx = context;
        if (descriptorLayout != 0) return descriptorLayout;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(4, stack);
            for (int i = 0; i < 4; i++) {
                bindings.get(i).binding(i).descriptorCount(1).stageFlags(CLOUD_STAGES)
                        .descriptorType(i == 2 ? VK_DESCRIPTOR_TYPE_STORAGE_IMAGE : VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER);
            }
            LongBuffer out = stack.mallocLong(1);
            check(vkCreateDescriptorSetLayout(ctx.vk(), VkDescriptorSetLayoutCreateInfo.calloc(stack)
                    .sType$Default().pBindings(bindings), null, out), "vkCreateDescriptorSetLayout(clouds)");
            descriptorLayout = out.get(0);
            RtDebugLabels.name(ctx, VK_OBJECT_TYPE_DESCRIPTOR_SET_LAYOUT, descriptorLayout, "volume cloud resources");
        }
        return descriptorLayout;
    }

    /**
     * Record the secondary-ray cloud cache before both RT dispatches. All work uses the graphics
     * queue, with barriers covering earlier frames as well as the two consumers in this frame.
     * resetHistory must be true after a world/rebase, teleport, cloud setting or lighting discontinuity.
     */
    public long prepare(RtContext context, VkCommandBuffer cmd, long worldPushAddr, int frameIndex, boolean resetHistory) {
        ensureLayout(context);
        ensureResources();
        int output = (lastOutput + 1) & 1;
        boolean valid = lastOutput >= 0 && !resetHistory && frameIndex == lastFrame + 1;
        try (MemoryStack stack = MemoryStack.stackPush(); RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "cloud environment")) {
            VkMemoryBarrier.Buffer before = VkMemoryBarrier.calloc(1, stack);
            before.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_HOST_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR
                            | VK_PIPELINE_STAGE_HOST_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    0, before, null, null);
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, computePipeline);
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, computeLayout, 0,
                    stack.longs(descriptorSets[output]), null);
            ByteBuffer push = stack.malloc(16);
            push.putLong(0, worldPushAddr).putInt(8, frameIndex).putInt(12, valid ? 1 : 0);
            vkCmdPushConstants(cmd, computeLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, push);
            vkCmdDispatch(cmd, (ENV_WIDTH + 7) / 8, (ENV_HEIGHT + 7) / 8, 1);
            VkMemoryBarrier.Buffer after = VkMemoryBarrier.calloc(1, stack);
            after.get(0).sType$Default().srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT).dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR, 0, after, null, null);
        }
        lastOutput = output;
        lastFrame = frameIndex;
        return descriptorSets[output];
    }

    private void ensureResources() {
        if (computePipeline != 0) return;
        try {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                requireLinearSampling(VK_FORMAT_R8G8B8A8_UNORM);
                requireLinearSampling(VK_FORMAT_R16G16B16A16_SFLOAT);
                noise = createNoiseImage(stack);
                environment[0] = ctx.createStorageImageDeferred(ENV_WIDTH, ENV_HEIGHT, VK_FORMAT_R16G16B16A16_SFLOAT, "cloud environment 0");
                environment[1] = ctx.createStorageImageDeferred(ENV_WIDTH, ENV_HEIGHT, VK_FORMAT_R16G16B16A16_SFLOAT, "cloud environment 1");
                noiseSampler = createSampler(stack, true);
                environmentSampler = createSampler(stack, false);
                createDescriptors(stack);
                VkPushConstantRange.Buffer range = VkPushConstantRange.calloc(1, stack)
                        .offset(0).size(16).stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
                LongBuffer out = stack.mallocLong(1);
                check(vkCreatePipelineLayout(ctx.vk(), VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                        .pSetLayouts(stack.longs(descriptorLayout)).pPushConstantRanges(range), null, out), "vkCreatePipelineLayout(clouds)");
                computeLayout = out.get(0);
                initializeTextures();
                long module = loadModule(stack);
                try {
                    VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack).sType$Default()
                            .stage(VK_SHADER_STAGE_COMPUTE_BIT).module(module).pName(stack.UTF8("main"));
                    VkComputePipelineCreateInfo.Buffer pipeline = VkComputePipelineCreateInfo.calloc(1, stack);
                    pipeline.get(0).sType$Default().stage(stage).layout(computeLayout);
                    check(vkCreateComputePipelines(ctx.vk(), VK_NULL_HANDLE, pipeline, null, out), "vkCreateComputePipelines(clouds)");
                    computePipeline = out.get(0);
                    RtDebugLabels.name(ctx, VK_OBJECT_TYPE_PIPELINE, computePipeline, "cloud environment cache");
                } finally {
                    vkDestroyShaderModule(ctx.vk(), module, null);
                }
            }
        } catch (Throwable t) {
            // No cloud commands have been submitted yet; preserve the layout owned by the RT pipeline.
            destroyResources();
            throw t;
        }
    }

    private void requireLinearSampling(int format) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkFormatProperties properties = VkFormatProperties.calloc(stack);
            vkGetPhysicalDeviceFormatProperties(ctx.vk().getPhysicalDevice(), format, properties);
            int required = VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT;
            if ((properties.optimalTilingFeatures() & required) != required)
                throw new UnsupportedOperationException("Cloud format " + format + " lacks linear texture filtering");
        }
    }

    private RtImage createNoiseImage(MemoryStack stack) {
        long image = 0, allocation = 0, view = 0;
        try {
            VkImageFormatProperties support = VkImageFormatProperties.calloc(stack);
            int usage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
            check(vkGetPhysicalDeviceImageFormatProperties(ctx.vk().getPhysicalDevice(), VK_FORMAT_R8G8B8A8_UNORM,
                    VK_IMAGE_TYPE_3D, VK_IMAGE_TILING_OPTIMAL, usage, 0, support), "vkGetPhysicalDeviceImageFormatProperties(cloud noise)");
            int n = RtCloudNoise.SIZE;
            if (support.maxExtent().width() < n || support.maxExtent().height() < n || support.maxExtent().depth() < n)
                throw new UnsupportedOperationException("Cloud noise exceeds supported 3D texture extent");
            VkImageCreateInfo info = VkImageCreateInfo.calloc(stack).sType$Default().imageType(VK_IMAGE_TYPE_3D)
                    .format(VK_FORMAT_R8G8B8A8_UNORM).mipLevels(1).arrayLayers(1).samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL).usage(usage).sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            info.extent().set(n, n, n);
            LongBuffer out = stack.mallocLong(1);
            PointerBuffer alloc = stack.mallocPointer(1);
            check(Vma.vmaCreateImage(ctx.vma(), info, VmaAllocationCreateInfo.calloc(stack)
                    .usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE), out, alloc, null), "vmaCreateImage(cloud noise)");
            image = out.get(0);
            allocation = alloc.get(0);
            VkImageViewCreateInfo vci = VkImageViewCreateInfo.calloc(stack).sType$Default()
                    .image(image).viewType(VK_IMAGE_VIEW_TYPE_3D).format(VK_FORMAT_R8G8B8A8_UNORM);
            vci.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
            check(vkCreateImageView(ctx.vk(), vci, null, out), "vkCreateImageView(cloud noise)");
            view = out.get(0);
            RtDebugLabels.nameImage(ctx, image, "original periodic cloud noise");
            return new RtImage(ctx.vma(), ctx.vk(), image, allocation, view, n, n);
        } catch (Throwable t) {
            if (view != 0) vkDestroyImageView(ctx.vk(), view, null);
            if (image != 0) Vma.vmaDestroyImage(ctx.vma(), image, allocation);
            throw t;
        }
    }

    private long createSampler(MemoryStack stack, boolean volume) {
        VkSamplerCreateInfo ci = VkSamplerCreateInfo.calloc(stack).sType$Default().minFilter(VK_FILTER_LINEAR)
                .magFilter(VK_FILTER_LINEAR).mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                .addressModeU(VK_SAMPLER_ADDRESS_MODE_REPEAT)
                .addressModeV(volume ? VK_SAMPLER_ADDRESS_MODE_REPEAT : VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                .addressModeW(volume ? VK_SAMPLER_ADDRESS_MODE_REPEAT : VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                .minLod(0).maxLod(0);
        LongBuffer out = stack.mallocLong(1);
        check(vkCreateSampler(ctx.vk(), ci, null, out), "vkCreateSampler(clouds)");
        return out.get(0);
    }

    private void createDescriptors(MemoryStack stack) {
        VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(2, stack);
        sizes.get(0).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(6);
        sizes.get(1).type(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(2);
        LongBuffer out = stack.mallocLong(2);
        check(vkCreateDescriptorPool(ctx.vk(), VkDescriptorPoolCreateInfo.calloc(stack).sType$Default()
                .maxSets(2).pPoolSizes(sizes), null, out), "vkCreateDescriptorPool(clouds)");
        descriptorPool = out.get(0);
        check(vkAllocateDescriptorSets(ctx.vk(), VkDescriptorSetAllocateInfo.calloc(stack).sType$Default()
                .descriptorPool(descriptorPool).pSetLayouts(stack.longs(descriptorLayout, descriptorLayout)), out), "vkAllocateDescriptorSets(clouds)");
        for (int i = 0; i < 2; i++) {
            descriptorSets[i] = out.get(i);
            VkDescriptorImageInfo.Buffer image = VkDescriptorImageInfo.calloc(4, stack);
            image.get(0).sampler(noiseSampler).imageView(noise.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(1).sampler(environmentSampler).imageView(environment[i].view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(2).imageView(environment[i].view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(3).sampler(environmentSampler).imageView(environment[1 - i].view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(4, stack);
            for (int b = 0; b < 4; b++) {
                VkDescriptorImageInfo.Buffer single = VkDescriptorImageInfo.create(image.get(b).address(), 1);
                writes.get(b).sType$Default().dstSet(descriptorSets[i]).dstBinding(b).descriptorCount(1)
                        .descriptorType(b == 2 ? VK_DESCRIPTOR_TYPE_STORAGE_IMAGE : VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .pImageInfo(single);
            }
            vkUpdateDescriptorSets(ctx.vk(), writes, null);
        }
    }

    private void initializeTextures() {
        byte[] data = RtCloudNoise.generate();
        RtBuffer upload = ctx.createUploadBuffer(data.length, "cloud noise upload");
        try {
            MemoryUtil.memByteBuffer(upload.mapped, data.length).put(data);
            upload.flush();
            ctx.submitSync(cmd -> {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    RtImage[] images = { noise, environment[0], environment[1] };
                    VkImageMemoryBarrier.Buffer barriers = VkImageMemoryBarrier.calloc(3, stack);
                    for (int i = 0; i < 3; i++) {
                        barriers.get(i).sType$Default().oldLayout(VK_IMAGE_LAYOUT_UNDEFINED).newLayout(VK_IMAGE_LAYOUT_GENERAL)
                                .srcAccessMask(0).dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                                .image(images[i].image);
                        barriers.get(i).subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
                    }
                    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                            0, null, null, barriers);
                    VkBufferImageCopy.Buffer copy = VkBufferImageCopy.calloc(1, stack);
                    copy.get(0).imageSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
                    copy.get(0).imageExtent().set(RtCloudNoise.SIZE, RtCloudNoise.SIZE, RtCloudNoise.SIZE);
                    vkCmdCopyBufferToImage(cmd, upload.handle, noise.image, VK_IMAGE_LAYOUT_GENERAL, copy);
                    VkClearColorValue clear = VkClearColorValue.calloc(stack);
                    clear.float32(3, 1);
                    VkImageSubresourceRange.Buffer range = VkImageSubresourceRange.calloc(1, stack)
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
                    for (RtImage env : environment) vkCmdClearColorImage(cmd, env.image, VK_IMAGE_LAYOUT_GENERAL, clear, range);
                    VkMemoryBarrier.Buffer ready = VkMemoryBarrier.calloc(1, stack).sType$Default()
                            .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
                    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT,
                            VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR, 0, ready, null, null);
                }
            });
        } finally {
            upload.destroy();
        }
    }

    private long loadModule(MemoryStack stack) {
        String path = "/caustica/rt/cloud_environment.comp.spv";
        byte[] bytes;
        try (InputStream in = RtCloudVolume.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("Missing cloud compute shader " + path);
            bytes = in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + path, e);
        }
        ByteBuffer code = MemoryUtil.memAlloc(bytes.length);
        try {
            code.put(bytes).flip();
            LongBuffer out = stack.mallocLong(1);
            check(vkCreateShaderModule(ctx.vk(), VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(code), null, out), "vkCreateShaderModule(clouds)");
            return out.get(0);
        } finally {
            MemoryUtil.memFree(code);
        }
    }

    /** Device-idle teardown, after RT pipelines that reference the descriptor layout are gone. */
    public void destroy() {
        if (ctx == null) return;
        destroyResources();
        if (descriptorLayout != 0) vkDestroyDescriptorSetLayout(ctx.vk(), descriptorLayout, null);
        descriptorLayout = 0;
        ctx = null;
    }

    private void destroyResources() {
        if (computePipeline != 0) vkDestroyPipeline(ctx.vk(), computePipeline, null);
        if (computeLayout != 0) vkDestroyPipelineLayout(ctx.vk(), computeLayout, null);
        if (descriptorPool != 0) vkDestroyDescriptorPool(ctx.vk(), descriptorPool, null);
        if (noiseSampler != 0) vkDestroySampler(ctx.vk(), noiseSampler, null);
        if (environmentSampler != 0) vkDestroySampler(ctx.vk(), environmentSampler, null);
        if (noise != null) noise.destroy();
        for (int i = 0; i < 2; i++) {
            if (environment[i] != null) environment[i].destroy();
            environment[i] = null;
            descriptorSets[i] = 0;
        }
        computePipeline = computeLayout = descriptorPool = noiseSampler = environmentSampler = 0;
        noise = null;
        lastOutput = -1;
    }
}
