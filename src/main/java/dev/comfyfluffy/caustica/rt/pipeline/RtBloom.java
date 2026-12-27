package dev.comfyfluffy.caustica.rt.pipeline;

import dev.comfyfluffy.caustica.rt.RtContext;
import dev.comfyfluffy.caustica.rt.RtDebugLabels;
import dev.comfyfluffy.caustica.rt.accel.RtImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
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

/**
 * Multi-scale energy-conserving HDR bloom mip pyramid (Jimenez 2014 13-tap downsample + progressive
 * 3x3 tent upsample with geometric level normalization, adapted from Ray's physically-based lens
 * bloom). Allocates zero full-size images when disabled, falling back to a 1x1 black image view.
 */
public final class RtBloom {
    private static final String SHADER_DIR = "/caustica/rt/";
    public static final int MAX_LEVELS = 7; // 1/2 .. 1/128
    public static final float LEVEL_DECAY = 0.78f;

    private static final int DOWN_PUSH_BYTES = 16;
    private static final int UP_PUSH_BYTES = 20;

    private RtContext ctx;
    private long linearSampler;
    private long downDsl;
    private long downPool;
    private final long[] downSets = new long[MAX_LEVELS];
    private long downLayout;
    private long downPipeline;

    private long upDsl;
    private long upPool;
    private final long[] upSets = new long[MAX_LEVELS - 1];
    private long upLayout;
    private long upPipeline;

    private final RtImage[] mips = new RtImage[MAX_LEVELS];
    private RtImage fallbackImage;
    private int allocatedWidth;
    private int allocatedHeight;
    private boolean mipsAllocated;
    private long boundSourceView;
    private long boundExposureView;
    private boolean bindingsDirty = true;

    /** Number of mip levels used for Bloom Quality 0 (Low), 1 (Medium), 2 (High). */
    public static int levelCountForQuality(int quality) {
        return switch (Math.clamp(quality, 0, 2)) {
            case 0 -> 4;
            case 2 -> 7;
            default -> 6;
        };
    }

    /** Compute display-res bloom blend fraction (energy-conserving mix weight) from strength in [0..2]. */
    public static float bloomMixForStrength(float strength) {
        if (strength <= 0.001f) {
            return 0.0f;
        }
        return Math.clamp(0.11f * strength, 0.0f, 0.36f);
    }

    /**
     * Compute normalized progressive upsample pair {@code [fineWeight, coarseWeight]} for merging
     * {@code up[level + 1]} into {@code down[level]} so the total PSF across all {@code levelCount}
     * levels sums to exact {@code 1.0} with geometric weights {@code decay^k / sum(decay^j)}.
     */
    public static float[] upsampleWeights(int level, int levelCount, float decay) {
        double fineTerm = Math.pow(decay, level);
        double coarseSum = 0.0;
        for (int j = level + 1; j < levelCount; j++) {
            coarseSum += Math.pow(decay, j);
        }
        double total = fineTerm + coarseSum;
        if (total <= 1e-9) {
            return new float[]{1.0f, 0.0f};
        }
        return new float[]{(float) (fineTerm / total), (float) (coarseSum / total)};
    }

    /** Compute {@code [width, height]} of mip level {@code k} (0 = half display res). */
    public static int[] mipDimensions(int displayWidth, int displayHeight, int level) {
        int w = Math.max(1, (displayWidth + (1 << (level + 1)) - 1) >> (level + 1));
        int h = Math.max(1, (displayHeight + (1 << (level + 1)) - 1) >> (level + 1));
        return new int[]{w, h};
    }

    public void invalidateBindings() {
        bindingsDirty = true;
    }

    /** Destroy resize-volatile mip images after {@code ctx.waitIdle()}. Keeps pipelines and 1x1 fallback intact. */
    public void destroyMips() {
        for (int i = 0; i < MAX_LEVELS; i++) {
            if (mips[i] != null) {
                mips[i].destroy();
                mips[i] = null;
            }
        }
        mipsAllocated = false;
        allocatedWidth = 0;
        allocatedHeight = 0;
        bindingsDirty = true;
    }

    /** Ensure pipelines, 1x1 fallback, and (when enabled) half-res mip chain exist for {@code width x height}. */
    public void ensureResources(RtContext context, int displayWidth, int displayHeight, boolean enabled) {
        ensurePipelines(context);
        if (!enabled) {
            if (mipsAllocated) {
                destroyMips();
            }
            return;
        }
        if (mipsAllocated && allocatedWidth == displayWidth && allocatedHeight == displayHeight) {
            return;
        }
        destroyMips();
        for (int i = 0; i < MAX_LEVELS; i++) {
            int[] dim = mipDimensions(displayWidth, displayHeight, i);
            mips[i] = ctx.createDedicatedStorageImageDeferred(dim[0], dim[1],
                    VK10.VK_FORMAT_R16G16B16A16_SFLOAT, RtContext.MEMORY_PRIORITY_CRITICAL,
                    "bloom mip " + i + " " + dim[0] + "x" + dim[1]);
        }
        ctx.initializeStorageImages(mips);
        allocatedWidth = displayWidth;
        allocatedHeight = displayHeight;
        mipsAllocated = true;
        bindingsDirty = true;
    }

    /** Image view to bind to {@code display.comp}'s {@code bloomTex} sampler (always valid in GENERAL layout). */
    public long outputView() {
        if (mipsAllocated && mips[0] != null) {
            return mips[0].view;
        }
        return fallbackImage != null ? fallbackImage.view : 0L;
    }

    /** Execute downsample + progressive tent upsample pyramid into {@code mips[0]}. */
    public void record(RtContext context, VkCommandBuffer cmd, MemoryStack stack,
                       RtImage sourceImage, RtImage exposureImage, int quality) {
        if (!mipsAllocated || mips[0] == null || downPipeline == 0L || upPipeline == 0L) {
            return;
        }
        int levels = levelCountForQuality(quality);
        int highQuality = quality >= 1 ? 1 : 0;
        updateDescriptors(sourceImage.view, exposureImage.view);

        try (RtDebugLabels.Scope ignored = RtDebugLabels.scope(context, cmd, "HDR bloom pyramid")) {
            VkMemoryBarrier.Buffer barrier = VkMemoryBarrier.calloc(1, stack);
            barrier.get(0).sType$Default()
                    .srcAccessMask(VK10.VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK10.VK_ACCESS_SHADER_READ_BIT | VK10.VK_ACCESS_SHADER_WRITE_BIT);

            // 1. Progressive downsample: source -> mip[0] -> mip[1] -> ... -> mip[levels - 1]
            VK10.vkCmdBindPipeline(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, downPipeline);
            ByteBuffer dPush = stack.malloc(DOWN_PUSH_BYTES);
            int srcW = sourceImage.width;
            int srcH = sourceImage.height;
            for (int l = 0; l < levels; l++) {
                RtImage dst = mips[l];
                dPush.putFloat(0, 1.0f / Math.max(srcW, 1));
                dPush.putFloat(4, 1.0f / Math.max(srcH, 1));
                dPush.putInt(8, l == 0 ? 1 : 0);
                dPush.putInt(12, highQuality);
                VK10.vkCmdBindDescriptorSets(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, downLayout, 0,
                        stack.longs(downSets[l]), null);
                VK10.vkCmdPushConstants(cmd, downLayout, VK10.VK_SHADER_STAGE_COMPUTE_BIT, 0, dPush);
                VK10.vkCmdDispatch(cmd, (dst.width + 15) / 16, (dst.height + 15) / 16, 1);
                VK10.vkCmdPipelineBarrier(cmd, VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                        VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, barrier, null, null);
                srcW = dst.width;
                srcH = dst.height;
            }

            // 2. Progressive tent upsample: mip[levels - 1] -> ... -> mip[0]
            VK10.vkCmdBindPipeline(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, upPipeline);
            ByteBuffer uPush = stack.malloc(UP_PUSH_BYTES);
            for (int k = levels - 2; k >= 0; k--) {
                RtImage coarse = mips[k + 1];
                RtImage fine = mips[k];
                float[] w = upsampleWeights(k, levels, LEVEL_DECAY);
                uPush.putFloat(0, 1.0f / Math.max(coarse.width, 1));
                uPush.putFloat(4, 1.0f / Math.max(coarse.height, 1));
                uPush.putFloat(8, w[0]);
                uPush.putFloat(12, w[1]);
                uPush.putInt(16, highQuality);
                VK10.vkCmdBindDescriptorSets(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, upLayout, 0,
                        stack.longs(upSets[k]), null);
                VK10.vkCmdPushConstants(cmd, upLayout, VK10.VK_SHADER_STAGE_COMPUTE_BIT, 0, uPush);
                VK10.vkCmdDispatch(cmd, (fine.width + 15) / 16, (fine.height + 15) / 16, 1);
                VK10.vkCmdPipelineBarrier(cmd, VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                        VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, barrier, null, null);
            }
        }
    }

    public void destroy() {
        destroyMips();
        if (fallbackImage != null) {
            fallbackImage.destroy();
            fallbackImage = null;
        }
        if (ctx != null) {
            VkDevice vk = ctx.vk();
            if (downPipeline != 0L) { VK10.vkDestroyPipeline(vk, downPipeline, null); downPipeline = 0L; }
            if (downLayout != 0L) { VK10.vkDestroyPipelineLayout(vk, downLayout, null); downLayout = 0L; }
            if (downPool != 0L) { VK10.vkDestroyDescriptorPool(vk, downPool, null); downPool = 0L; }
            if (downDsl != 0L) { VK10.vkDestroyDescriptorSetLayout(vk, downDsl, null); downDsl = 0L; }
            if (upPipeline != 0L) { VK10.vkDestroyPipeline(vk, upPipeline, null); upPipeline = 0L; }
            if (upLayout != 0L) { VK10.vkDestroyPipelineLayout(vk, upLayout, null); upLayout = 0L; }
            if (upPool != 0L) { VK10.vkDestroyDescriptorPool(vk, upPool, null); upPool = 0L; }
            if (upDsl != 0L) { VK10.vkDestroyDescriptorSetLayout(vk, upDsl, null); upDsl = 0L; }
            if (linearSampler != 0L) { VK10.vkDestroySampler(vk, linearSampler, null); linearSampler = 0L; }
            ctx = null;
        }
        boundSourceView = 0L;
        boundExposureView = 0L;
        bindingsDirty = true;
    }

    private void ensurePipelines(RtContext context) {
        if (ctx != null && downPipeline != 0L && upPipeline != 0L && fallbackImage != null) {
            return;
        }
        ctx = context;
        VkDevice vk = ctx.vk();
        fallbackImage = ctx.createStorageImage(1, 1, VK10.VK_FORMAT_R16G16B16A16_SFLOAT, "bloom inactive fallback");

        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer p = stack.mallocLong(1);
            VkSamplerCreateInfo sci = VkSamplerCreateInfo.calloc(stack).sType$Default()
                    .magFilter(VK10.VK_FILTER_LINEAR)
                    .minFilter(VK10.VK_FILTER_LINEAR)
                    .mipmapMode(VK10.VK_SAMPLER_MIPMAP_MODE_NEAREST)
                    .addressModeU(VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .minLod(0.0f).maxLod(0.0f);
            check(VK10.vkCreateSampler(vk, sci, null, p), "vkCreateSampler(bloom linear)");
            linearSampler = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_SAMPLER, linearSampler, "bloom linear sampler");

            // Downsample descriptor set layout: 0 = sampler2D srcTex, 1 = storage dstImg, 2 = storage exposureImg
            VkDescriptorSetLayoutBinding.Buffer dBinds = VkDescriptorSetLayoutBinding.calloc(3, stack);
            dBinds.get(0).binding(0).descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            dBinds.get(1).binding(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            dBinds.get(2).binding(2).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            VkDescriptorSetLayoutCreateInfo dDslci = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                    .sType$Default().pBindings(dBinds);
            check(VK10.vkCreateDescriptorSetLayout(vk, dDslci, null, p), "vkCreateDescriptorSetLayout(bloom down)");
            downDsl = p.get(0);

            VkDescriptorPoolSize.Buffer dSizes = VkDescriptorPoolSize.calloc(2, stack);
            dSizes.get(0).type(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(MAX_LEVELS);
            dSizes.get(1).type(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(MAX_LEVELS * 2);
            VkDescriptorPoolCreateInfo dPoolCi = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType$Default().maxSets(MAX_LEVELS).pPoolSizes(dSizes);
            check(VK10.vkCreateDescriptorPool(vk, dPoolCi, null, p), "vkCreateDescriptorPool(bloom down)");
            downPool = p.get(0);

            LongBuffer dLayouts = stack.mallocLong(MAX_LEVELS);
            for (int i = 0; i < MAX_LEVELS; i++) dLayouts.put(i, downDsl);
            VkDescriptorSetAllocateInfo dAlloc = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType$Default().descriptorPool(downPool).pSetLayouts(dLayouts);
            LongBuffer dOut = stack.mallocLong(MAX_LEVELS);
            check(VK10.vkAllocateDescriptorSets(vk, dAlloc, dOut), "vkAllocateDescriptorSets(bloom down)");
            for (int i = 0; i < MAX_LEVELS; i++) downSets[i] = dOut.get(i);

            VkPushConstantRange.Buffer dPushRange = VkPushConstantRange.calloc(1, stack)
                    .stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(DOWN_PUSH_BYTES);
            VkPipelineLayoutCreateInfo dPlci = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType$Default().pSetLayouts(stack.longs(downDsl)).pPushConstantRanges(dPushRange);
            check(VK10.vkCreatePipelineLayout(vk, dPlci, null, p), "vkCreatePipelineLayout(bloom down)");
            downLayout = p.get(0);
            downPipeline = createCompute(ctx, stack, downLayout, "bloom_down.comp.spv");

            // Upsample descriptor set layout: 0 = sampler2D coarseTex, 1 = storage fineImg
            VkDescriptorSetLayoutBinding.Buffer uBinds = VkDescriptorSetLayoutBinding.calloc(2, stack);
            uBinds.get(0).binding(0).descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            uBinds.get(1).binding(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1).stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            VkDescriptorSetLayoutCreateInfo uDslci = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                    .sType$Default().pBindings(uBinds);
            check(VK10.vkCreateDescriptorSetLayout(vk, uDslci, null, p), "vkCreateDescriptorSetLayout(bloom up)");
            upDsl = p.get(0);

            int upCount = MAX_LEVELS - 1;
            VkDescriptorPoolSize.Buffer uSizes = VkDescriptorPoolSize.calloc(2, stack);
            uSizes.get(0).type(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(upCount);
            uSizes.get(1).type(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(upCount);
            VkDescriptorPoolCreateInfo uPoolCi = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType$Default().maxSets(upCount).pPoolSizes(uSizes);
            check(VK10.vkCreateDescriptorPool(vk, uPoolCi, null, p), "vkCreateDescriptorPool(bloom up)");
            upPool = p.get(0);

            LongBuffer uLayouts = stack.mallocLong(upCount);
            for (int i = 0; i < upCount; i++) uLayouts.put(i, upDsl);
            VkDescriptorSetAllocateInfo uAlloc = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType$Default().descriptorPool(upPool).pSetLayouts(uLayouts);
            LongBuffer uOut = stack.mallocLong(upCount);
            check(VK10.vkAllocateDescriptorSets(vk, uAlloc, uOut), "vkAllocateDescriptorSets(bloom up)");
            for (int i = 0; i < upCount; i++) upSets[i] = uOut.get(i);

            VkPushConstantRange.Buffer uPushRange = VkPushConstantRange.calloc(1, stack)
                    .stageFlags(VK10.VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(UP_PUSH_BYTES);
            VkPipelineLayoutCreateInfo uPlci = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType$Default().pSetLayouts(stack.longs(upDsl)).pPushConstantRanges(uPushRange);
            check(VK10.vkCreatePipelineLayout(vk, uPlci, null, p), "vkCreatePipelineLayout(bloom up)");
            upLayout = p.get(0);
            upPipeline = createCompute(ctx, stack, upLayout, "bloom_up.comp.spv");
        }
    }

    private void updateDescriptors(long sourceView, long exposureView) {
        if (!bindingsDirty && boundSourceView == sourceView && boundExposureView == exposureView) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorImageInfo.Buffer expInfo = VkDescriptorImageInfo.calloc(1, stack);
            expInfo.get(0).imageView(exposureView).imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);

            int totalWrites = MAX_LEVELS * 3 + (MAX_LEVELS - 1) * 2;
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(totalWrites, stack);
            int w = 0;
            for (int l = 0; l < MAX_LEVELS; l++) {
                long srcView = (l == 0) ? sourceView : mips[l - 1].view;
                VkDescriptorImageInfo.Buffer srcInfo = VkDescriptorImageInfo.calloc(1, stack);
                srcInfo.get(0).sampler(linearSampler).imageView(srcView).imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);
                VkDescriptorImageInfo.Buffer dstInfo = VkDescriptorImageInfo.calloc(1, stack);
                dstInfo.get(0).imageView(mips[l].view).imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);

                writes.get(w++).sType$Default().dstSet(downSets[l]).dstBinding(0).descriptorCount(1)
                        .descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).pImageInfo(srcInfo);
                writes.get(w++).sType$Default().dstSet(downSets[l]).dstBinding(1).descriptorCount(1)
                        .descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(dstInfo);
                writes.get(w++).sType$Default().dstSet(downSets[l]).dstBinding(2).descriptorCount(1)
                        .descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(expInfo);
            }
            for (int k = 0; k < MAX_LEVELS - 1; k++) {
                VkDescriptorImageInfo.Buffer coarseInfo = VkDescriptorImageInfo.calloc(1, stack);
                coarseInfo.get(0).sampler(linearSampler).imageView(mips[k + 1].view).imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);
                VkDescriptorImageInfo.Buffer fineInfo = VkDescriptorImageInfo.calloc(1, stack);
                fineInfo.get(0).imageView(mips[k].view).imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);

                writes.get(w++).sType$Default().dstSet(upSets[k]).dstBinding(0).descriptorCount(1)
                        .descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).pImageInfo(coarseInfo);
                writes.get(w++).sType$Default().dstSet(upSets[k]).dstBinding(1).descriptorCount(1)
                        .descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(fineInfo);
            }
            VK10.vkUpdateDescriptorSets(ctx.vk(), writes, null);
        }
        boundSourceView = sourceView;
        boundExposureView = exposureView;
        bindingsDirty = false;
    }

    private static long createCompute(RtContext ctx, MemoryStack stack, long layout, String name) {
        VkDevice vk = ctx.vk();
        byte[] bytes;
        try (InputStream in = RtBloom.class.getResourceAsStream(SHADER_DIR + name)) {
            if (in == null) {
                throw new IllegalStateException("missing SPIR-V resource: " + SHADER_DIR + name);
            }
            bytes = in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("failed to read SPIR-V resource: " + SHADER_DIR + name, e);
        }
        ByteBuffer code = MemoryUtil.memAlloc(bytes.length).put(bytes);
        code.flip();
        long module;
        try {
            VkShaderModuleCreateInfo smci = VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(code);
            LongBuffer pModule = stack.mallocLong(1);
            check(VK10.vkCreateShaderModule(vk, smci, null, pModule), "vkCreateShaderModule(" + name + ")");
            module = pModule.get(0);
        } finally {
            MemoryUtil.memFree(code);
        }
        try {
            VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack).sType$Default()
                    .stage(VK10.VK_SHADER_STAGE_COMPUTE_BIT).module(module).pName(stack.UTF8("main"));
            VkComputePipelineCreateInfo.Buffer cpci = VkComputePipelineCreateInfo.calloc(1, stack);
            cpci.get(0).sType$Default().stage(stage).layout(layout);
            LongBuffer handle = stack.mallocLong(1);
            check(VK10.vkCreateComputePipelines(vk, VK10.VK_NULL_HANDLE, cpci, null, handle),
                    "vkCreateComputePipelines(" + name + ")");
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_PIPELINE, handle.get(0), name);
            return handle.get(0);
        } finally {
            VK10.vkDestroyShaderModule(vk, module, null);
        }
    }
}
