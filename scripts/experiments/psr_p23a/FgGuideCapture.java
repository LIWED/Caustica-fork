package dev.comfyfluffy.caustica.rt;

import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.rt.accel.RtImage;
import net.minecraft.client.Minecraft;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkMemoryBarrier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.lwjgl.vulkan.VK10.*;

/** Read only selected frames of the isolated SDR replay, after DLSSG has generated them. */
final class FgGuideCapture {
    private static final int WIDTH = 640;
    private static final int HEIGHT = 360;
    private static final int COLOR_BYTES = WIDTH * HEIGHT * 4;

    static void record(RtContext ctx, VulkanCommandEncoder encoder, long realImage, RtImage generated, long frame) {
        String arm = RtTirAudit.arm();
        int phase = RtTirAudit.ownerMode() & 0xffff;
        if (arm == null || !arm.endsWith("-guides-images") || phase < 44 || phase > 94 || phase % 2 != 0) return;
        if (generated.width < WIDTH || generated.height < HEIGHT) return;

        Path directory = Minecraft.getInstance().gameDirectory.toPath().resolve("capture").resolve(arm);
        var executor = ctx.gpuExecutor();
        var complete = executor.beginGraphicsUse(encoder);
        var buffer = ctx.createBuffer(2L * COLOR_BYTES, VK_BUFFER_USAGE_TRANSFER_DST_BIT, true, "P3.1 FG test crop");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandBuffer cmd = encoder.allocateAndBeginTransientCommandBuffer();
            var before = VkMemoryBarrier.calloc(1, stack);
            before.get(0).sType$Default().srcAccessMask(VK_ACCESS_MEMORY_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                    0, before, null, null);
            int x = (generated.width - WIDTH) / 2;
            int y = (generated.height - HEIGHT) / 2;
            copy(cmd, stack, realImage, buffer.handle, 0, x, y);
            copy(cmd, stack, generated.image, buffer.handle, COLOR_BYTES, x, y);
            RtTirAudit.hostBarrier(cmd, stack);
            if (vkEndCommandBuffer(cmd) != VK_SUCCESS) throw new IllegalStateException("P3.1 capture recording failed");
            encoder.execute(cmd);
        }
        executor.endGraphicsUse(encoder, complete);
        executor.retireAfterGraphics(complete, () -> {
            try {
                Vma.vmaInvalidateAllocation(ctx.vma(), buffer.allocation, 0, buffer.size);
                byte[] bytes = new byte[2 * COLOR_BYTES];
                MemoryUtil.memByteBuffer(buffer.mapped, bytes.length).get(bytes);
                Files.createDirectories(directory);
                Files.write(directory.resolve(String.format("%07d.fg.rgba", frame)), bytes,
                        StandardOpenOption.CREATE_NEW);
            } catch (Exception e) {
                CausticaMod.LOGGER.error("P3.1 FG capture failed", e);
            } finally {
                buffer.destroy();
            }
        });
    }

    private static void copy(VkCommandBuffer cmd, MemoryStack stack, long image, long buffer, long offset, int x, int y) {
        var region = VkBufferImageCopy.calloc(1, stack);
        region.get(0).bufferOffset(offset).imageSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                .mipLevel(0).baseArrayLayer(0).layerCount(1);
        region.get(0).imageOffset().set(x, y, 0);
        region.get(0).imageExtent().set(WIDTH, HEIGHT, 1);
        vkCmdCopyImageToBuffer(cmd, image, VK_IMAGE_LAYOUT_GENERAL, buffer, region);
    }
}
