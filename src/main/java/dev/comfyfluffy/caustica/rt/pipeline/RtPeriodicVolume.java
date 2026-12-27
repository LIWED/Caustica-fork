package dev.comfyfluffy.caustica.rt.pipeline;

import dev.comfyfluffy.caustica.rt.RtContext;
import dev.comfyfluffy.caustica.rt.RtDebugLabels;
import dev.comfyfluffy.caustica.rt.accel.RtImage;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;

import static dev.comfyfluffy.caustica.rt.RtContext.check;
import static org.lwjgl.vulkan.VK10.*;

final class RtPeriodicVolume {
    private RtPeriodicVolume() {}

    static RtImage create(RtContext ctx, MemoryStack stack, int n, int depth, String label) {
        return create(ctx, stack, n, depth, VK_FORMAT_R8G8B8A8_UNORM, 0, label);
    }

    static RtImage create(RtContext ctx, MemoryStack stack, int n, int depth, int format, int extraUsage, String label) {
        long image = 0, allocation = 0, view = 0;
        try {
            VkImageFormatProperties support = VkImageFormatProperties.calloc(stack);
            int usage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | extraUsage;
            check(vkGetPhysicalDeviceImageFormatProperties(ctx.vk().getPhysicalDevice(), format,
                    VK_IMAGE_TYPE_3D, VK_IMAGE_TILING_OPTIMAL, usage, 0, support), "vkGetPhysicalDeviceImageFormatProperties(wave or noise volume)");
            if (support.maxExtent().width() < n || support.maxExtent().height() < n || support.maxExtent().depth() < depth)
                throw new UnsupportedOperationException("Volume exceeds supported 3D texture extent");
            VkImageCreateInfo info = VkImageCreateInfo.calloc(stack).sType$Default().imageType(VK_IMAGE_TYPE_3D)
                    .format(format).mipLevels(1).arrayLayers(1).samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL).usage(usage).sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            info.extent().set(n, n, depth);
            LongBuffer out = stack.mallocLong(1);
            PointerBuffer alloc = stack.mallocPointer(1);
            check(Vma.vmaCreateImage(ctx.vma(), info, VmaAllocationCreateInfo.calloc(stack)
                    .usage(Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE), out, alloc, null), "vmaCreateImage(wave or noise volume)");
            image = out.get(0);
            allocation = alloc.get(0);
            VkImageViewCreateInfo vci = VkImageViewCreateInfo.calloc(stack).sType$Default()
                    .image(image).viewType(VK_IMAGE_VIEW_TYPE_3D).format(format);
            vci.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
            check(vkCreateImageView(ctx.vk(), vci, null, out), "vkCreateImageView(wave or noise volume)");
            view = out.get(0);
            RtDebugLabels.nameImage(ctx, image, label);
            return new RtImage(ctx.vma(), ctx.vk(), image, allocation, view, n, n);
        } catch (Throwable t) {
            if (view != 0) vkDestroyImageView(ctx.vk(), view, null);
            if (image != 0) Vma.vmaDestroyImage(ctx.vma(), image, allocation);
            throw t;
        }
    }

    static long sampler(RtContext ctx, MemoryStack stack, boolean volume) {
        VkSamplerCreateInfo ci = VkSamplerCreateInfo.calloc(stack).sType$Default().minFilter(VK_FILTER_LINEAR)
                .magFilter(VK_FILTER_LINEAR).mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                .addressModeU(VK_SAMPLER_ADDRESS_MODE_REPEAT)
                .addressModeV(volume ? VK_SAMPLER_ADDRESS_MODE_REPEAT : VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                .addressModeW(volume ? VK_SAMPLER_ADDRESS_MODE_REPEAT : VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                .minLod(0).maxLod(0);
        LongBuffer out = stack.mallocLong(1);
        check(vkCreateSampler(ctx.vk(), ci, null, out), "vkCreateSampler(volume)");
        return out.get(0);
    }
}
