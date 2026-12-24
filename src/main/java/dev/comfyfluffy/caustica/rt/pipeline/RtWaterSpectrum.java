package dev.comfyfluffy.caustica.rt.pipeline;

import dev.comfyfluffy.caustica.rt.RtContext;
import dev.comfyfluffy.caustica.rt.accel.RtBuffer;
import dev.comfyfluffy.caustica.rt.accel.RtImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;
import java.io.IOException;
import java.io.InputStream;

import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR;
import static org.lwjgl.vulkan.VK10.*;

/** Immutable periodic wave spectrum shared by primary and indirect rays. */
final class RtWaterSpectrum {
    private static final int SIZE = 128, FRAMES = 64;
    RtImage image;
    long sampler;

    void ensureReady(RtContext ctx) {
        if (image != null) return;
        byte[] bytes;
        try (InputStream in = RtWaterSpectrum.class.getResourceAsStream("/caustica/rt/waves.bin")) {
            if (in == null) throw new IOException("Missing water spectrum");
            bytes = in.readAllBytes();
            if (bytes.length != SIZE * SIZE * FRAMES * 4) throw new IOException("Invalid wave texture size");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        RtBuffer upload = ctx.createUploadBuffer(bytes.length, "water spectrum upload");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            image = RtPeriodicVolume.create(ctx, stack, SIZE, FRAMES, "water spectrum");
            sampler = RtPeriodicVolume.sampler(ctx, stack, true);
            MemoryUtil.memByteBuffer(upload.mapped, bytes.length).put(bytes);
            upload.flush();
            ctx.submitSync(cmd -> {
                try (MemoryStack tmp = MemoryStack.stackPush()) {
                    VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, tmp);
                    barrier.get(0).sType$Default().oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                            .newLayout(VK_IMAGE_LAYOUT_GENERAL).dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                            .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                            .image(image.image).subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .levelCount(1).layerCount(1);
                    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                            0, null, null, barrier);
                    VkBufferImageCopy.Buffer copy = VkBufferImageCopy.calloc(1, tmp);
                    copy.get(0).imageSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
                    copy.get(0).imageExtent().set(SIZE, SIZE, FRAMES);
                    vkCmdCopyBufferToImage(cmd, upload.handle, image.image, VK_IMAGE_LAYOUT_GENERAL, copy);
                    barrier.get(0).oldLayout(VK_IMAGE_LAYOUT_GENERAL).srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                            .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
                    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT,
                            VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                            0, null, null, barrier);
                }
            });
        } catch (Throwable error) {
            destroy(ctx);
            throw error;
        } finally {
            upload.destroy();
        }
    }

    void destroy(RtContext ctx) {
        if (sampler != 0) vkDestroySampler(ctx.vk(), sampler, null);
        if (image != null) image.destroy();
        sampler = 0;
        image = null;
    }
}
