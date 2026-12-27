package dev.comfyfluffy.caustica.rt;

import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTextureView;
import dev.comfyfluffy.caustica.compat.dh.FarTerrainSource;
import dev.comfyfluffy.caustica.rt.accel.RtBuffer;
import dev.comfyfluffy.caustica.rt.accel.RtImage;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.LongBuffer;

import static dev.comfyfluffy.caustica.rt.RtContext.check;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Optional camera-only terrain merge, after RR and before exposure/display mapping.
 * Borrowed source textures are sampled in the same Minecraft graphics queue and are never owned here.
 * Minecraft 26.2's Vulkan texture initialization, attachments and sampled descriptors use GENERAL;
 * the source is accepted only as VulkanGpuTextureView. No OpenGL interop or layout mutation occurs.
 */
public final class RtDistantTerrainPipeline {
    private static final int RING = 4;
    // Five column-major mat4 values, thirteen aligned vec4 values and one padded u64.
    // The CPU shader check asserts this actual reflected layout before a package can be accepted.
    private static final int PARAM_BYTES = 544;
    private static final float SHADED_TO_SCENE = (float) (21.0 / Math.PI);
    private final RtContext ctx;
    private final Slot[] slots = new Slot[RING];
    private long descriptorLayout, descriptorPool, pipelineLayout, pipeline;
    private RtImage output;
    private int cursor;
    private boolean destroyed;
    private final RtNativeSurfaceProbe surfaceProbe=new RtNativeSurfaceProbe();

    private static final class Slot {
        long set;
        RtBuffer uniform;
        final RtGpuExecutor.TrackedGraphicsUse graphicsUse = new RtGpuExecutor.TrackedGraphicsUse();
    }

    private RtDistantTerrainPipeline(RtContext ctx) { this.ctx = ctx; }

    public static RtDistantTerrainPipeline create(RtContext ctx) {
        RtDistantTerrainPipeline result = new RtDistantTerrainPipeline(ctx);
        try { result.initialize(); return result; }
        catch (RuntimeException | Error failure) { result.destroy(); throw failure; }
    }

    private void initialize() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer value = stack.mallocLong(1);
            VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(9, stack);
            for (int i = 0; i < 9; i++) {
                int type = i < 5 ? VK_DESCRIPTOR_TYPE_STORAGE_IMAGE
                        : i == 7 ? VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER : VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE;
                bindings.get(i).binding(i).descriptorType(type).descriptorCount(1).stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
            }
            check(vkCreateDescriptorSetLayout(ctx.vk(), VkDescriptorSetLayoutCreateInfo.calloc(stack)
                    .sType$Default().pBindings(bindings), null, value), "create distant terrain descriptor layout");
            descriptorLayout = value.get(0);
            VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(3, stack);
            sizes.get(0).type(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(5 * RING);
            sizes.get(1).type(VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE).descriptorCount(3 * RING);
            sizes.get(2).type(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(RING);
            check(vkCreateDescriptorPool(ctx.vk(), VkDescriptorPoolCreateInfo.calloc(stack).sType$Default()
                    .maxSets(RING).pPoolSizes(sizes), null, value), "create distant terrain descriptor pool");
            descriptorPool = value.get(0);
            for (int i = 0; i < RING; i++) {
                Slot slot = slots[i] = new Slot();
                check(vkAllocateDescriptorSets(ctx.vk(), VkDescriptorSetAllocateInfo.calloc(stack).sType$Default()
                        .descriptorPool(descriptorPool).pSetLayouts(stack.longs(descriptorLayout)), value),
                        "allocate distant terrain descriptor set");
                slot.set = value.get(0);
                slot.uniform = ctx.createBuffer(PARAM_BYTES, VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT, true,
                        "distant terrain parameters " + i);
            }
            VkPushConstantRange.Buffer range = VkPushConstantRange.calloc(1, stack);
            range.get(0).stageFlags(VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(Integer.BYTES);
            check(vkCreatePipelineLayout(ctx.vk(), VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                    .pSetLayouts(stack.longs(descriptorLayout)).pPushConstantRanges(range), null, value),
                    "create distant terrain pipeline layout");
            pipelineLayout = value.get(0);
            long module = loadModule(stack);
            try {
                VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack).sType$Default()
                        .stage(VK_SHADER_STAGE_COMPUTE_BIT).module(module).pName(stack.UTF8("main"));
                VkComputePipelineCreateInfo.Buffer info = VkComputePipelineCreateInfo.calloc(1, stack);
                info.get(0).sType$Default().stage(stage).layout(pipelineLayout);
                check(vkCreateComputePipelines(ctx.vk(), VK_NULL_HANDLE, info, null, value),
                        "create distant terrain compute pipeline");
                pipeline = value.get(0);
            } finally { vkDestroyShaderModule(ctx.vk(), module, null); }
            RtDebugLabels.name(ctx, VK_OBJECT_TYPE_PIPELINE, pipeline, "distant terrain merge");
        }
    }

    /** Call outside frame command-buffer recording. A resize retires output only after device idle. */
    public void ensureResources(RtContext context, int width, int height) {
        if (context != ctx || destroyed) throw new IllegalStateException("Distant terrain context changed");
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Invalid distant terrain output size");
        if (output != null && output.width == width && output.height == height) return;
        if (output != null) { ctx.waitIdle(); output.destroy(); output = null; }
        output = ctx.createStorageImage(width, height, VK_FORMAT_R16G16B16A16_SFLOAT);
    }

    /** Releases the display-resolution output image when unified native surface ownership renders composite redundant. */
    public void releaseOutput(RtContext context) {
        if (context != ctx || destroyed || output == null) return;
        ctx.waitIdle();
        output.destroy();
        output = null;
    }

    public boolean hasOutput() {
        return output != null;
    }

    /**
     * Returns HDR output to use for exposure and display. Guide depth/motion are updated only after
     * the display-resolution merge has finished reading the original guides. Existing specular
     * interfaces are kept intact; distant geometry through refraction is a later RT integration step.
     */
    public RtImage record(VkCommandBuffer cmd, RtImage rtHdr, RtImage noisy, RtImage albedo, RtImage normal, RtImage depth, RtImage motion, RtImage protection,
                          FarTerrainSource.Frame source, Matrix4fc currentViewProjection,
                          Matrix4fc inverseViewProjection, Matrix4fc previousViewProjection,
                          float cameraDeltaX, float cameraDeltaY, float cameraDeltaZ,
                          float jitterX, float jitterY, RtGpuExecutor.GraphicsUse graphicsUse, WorldPushData world,
                          RtBuffer pathQueue, RtLodScene.Frame lodFrame) {
        if (source == null || graphicsUse == null
                || !(source.colorView() instanceof VulkanGpuTextureView colorView)
                || !(source.depthView() instanceof VulkanGpuTextureView depthView)
                || colorView.isClosed() || depthView.isClosed()) return rtHdr;
        if (output == null || output.width != rtHdr.width || output.height != rtHdr.height)
            throw new IllegalStateException("Distant terrain output was not prepared before recording");
        if (depth.width != motion.width || depth.height != motion.height
                || depth.width != protection.width || depth.height != protection.height)
            throw new IllegalArgumentException("Distant terrain guide sizes disagree");
        VulkanGpuTextureView metadataView = colorView; // valid dummy binding for the legacy-only mode
        boolean unifiedNative = false;
        var surface = source.surface();
        if (world.nativeSurfaceAddr() != 0 && surface != null && surface.sequence() == source.sequence()
                && surface.width() == source.width() && surface.height() == source.height()
                && surface.metadata() instanceof VulkanGpuTextureView metadata && !metadata.isClosed()) {
            metadataView = metadata;
            unifiedNative = true;
        }
        Slot slot = slots[cursor]; cursor = (cursor + 1) % RING;
        ctx.gpuExecutor().graphicsUseWaiter().await(slot.graphicsUse);
        ByteBuffer data = MemoryUtil.memByteBuffer(slot.uniform.mapped, PARAM_BYTES).order(ByteOrder.nativeOrder());
        new Matrix4f(source.projection()).mul(source.modelView()).get(0, data);
        source.inverseModelViewProjection().get(64, data);
        currentViewProjection.get(128, data);
        inverseViewProjection.get(192, data);
        previousViewProjection.get(256, data);
        data.putFloat(320, cameraDeltaX).putFloat(324, cameraDeltaY).putFloat(328, cameraDeltaZ).putFloat(332, 0);
        data.putFloat(336, rtHdr.width).putFloat(340, rtHdr.height).putFloat(344, depth.width).putFloat(348, depth.height);
        // The chosen DH texel centre represents its whole footprint, even below half output resolution.
        float sourceFootprint = Math.max((float) rtHdr.width / source.width(), (float) rtHdr.height / source.height());
        float reprojectionTolerance = Math.max(1.5f, 0.5f * sourceFootprint + 0.5f);
        data.putFloat(352, jitterX).putFloat(356, jitterY).putFloat(360, SHADED_TO_SCENE).putFloat(364, reprojectionTolerance);
        put(data, 368, world.airVolume()); put(data, 384, world.airLayer());
        put(data, 400, world.fogWave0()); put(data, 416, world.fogWave1()); put(data, 432, world.fogWave2());
        put(data, 448, world.weatherColor());
        data.putFloat(460, world.airTuning().x());
        float ambientScale = .55f * world.airTuning().z() * (1f + .35f * Math.clamp(world.weather().z(), 0f, 1f));
        boolean fog = (world.flags() & (1 << 6)) != 0 && (world.flags() & 1) == 0;
        data.putFloat(464, world.fogFeatures().x()).putFloat(468, ambientScale).putFloat(472, fog ? 1f : 0f).putFloat(476, unifiedNative ? 1f : 0f);
        data.putFloat(480, world.camOffset().x()).putFloat(484, world.camOffset().y())
                .putFloat(488, world.camOffset().z()).putFloat(492, world.skyTuning().x());
        put(data, 496, world.fogExposureOrigin());
        var dims = world.fogExposureDims();
        data.putInt(512, dims.x()).putInt(516, dims.y()).putInt(520, dims.z()).putInt(524, dims.w());
        data.putLong(528, world.fogExposureAddr()).putLong(536, 0);
        slot.uniform.flush(0L, PARAM_BYTES);
        surfaceProbe.capture(ctx, cmd, source, depth, protection, data, world.nativeSurfaceAddr() != 0,
                noisy, rtHdr, albedo, normal, motion, pathQueue, world, lodFrame);
        try (MemoryStack stack = MemoryStack.stackPush();
             RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "distant terrain camera merge")) {
            long[] views = {output.view, rtHdr.view, depth.view, motion.view, protection.view,
                    colorView.vkImageView(), depthView.vkImageView()};
            VkDescriptorImageInfo.Buffer images = VkDescriptorImageInfo.calloc(views.length + 1, stack);
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(9, stack);
            for (int i = 0; i < views.length; i++) {
                images.get(i).imageView(views[i]).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
                writes.get(i).sType$Default().dstSet(slot.set).dstBinding(i).descriptorCount(1)
                        .descriptorType(i < 5 ? VK_DESCRIPTOR_TYPE_STORAGE_IMAGE : VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE)
                        .pImageInfo(VkDescriptorImageInfo.create(images.get(i).address(), 1));
            }
            VkDescriptorBufferInfo.Buffer uniform = VkDescriptorBufferInfo.calloc(1, stack);
            uniform.get(0).buffer(slot.uniform.handle).offset(0).range(PARAM_BYTES);
            writes.get(7).sType$Default().dstSet(slot.set).dstBinding(7).descriptorCount(1)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).pBufferInfo(uniform);
            images.get(views.length).imageView(metadataView.vkImageView()).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            writes.get(8).sType$Default().dstSet(slot.set).dstBinding(8).descriptorCount(1)
                    .descriptorType(VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE)
                    .pImageInfo(VkDescriptorImageInfo.create(images.get(views.length).address(), 1));
            vkUpdateDescriptorSets(ctx.vk(), writes, null);
            // Includes DH's earlier color/depth attachment writes and the current RT/RR writes.
            VkMemoryBarrier.Buffer before = VkMemoryBarrier.calloc(1, stack);
            before.get(0).sType$Default().srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT
                    | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT | VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_HOST_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_UNIFORM_READ_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT | VK_PIPELINE_STAGE_HOST_BIT,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, before, null, null);
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0, stack.longs(slot.set), null);
            dispatch(cmd, stack, rtHdr.width, rtHdr.height, 0);
            VulkanCommandEncoder.memoryBarrier(cmd, stack);
            dispatch(cmd, stack, depth.width, depth.height, 1);
            VulkanCommandEncoder.memoryBarrier(cmd, stack);
        }
        slot.graphicsUse.mark(graphicsUse);
        return output;
    }

    public void submittedProbe(RtGpuExecutor.GraphicsUse use){surfaceProbe.submitted(use);}
    public boolean prepareLightingProbe(FarTerrainSource.Frame source){return surfaceProbe.prepareLighting(source);}
    public void abortProbe(){surfaceProbe.abort();}

    private void dispatch(VkCommandBuffer cmd, MemoryStack stack, int width, int height, int guides) {
        vkCmdPushConstants(cmd, pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, stack.ints(guides));
        vkCmdDispatch(cmd, (width + 7) / 8, (height + 7) / 8, 1);
    }

    private static void put(ByteBuffer data, int offset, WorldPushData.Float4 value) {
        data.putFloat(offset, value.x()).putFloat(offset + 4, value.y())
                .putFloat(offset + 8, value.z()).putFloat(offset + 12, value.w());
    }

    public void destroy() {
        if (destroyed) return;
        // This can run when the option is switched off, while older frames still
        // reference the output/descriptors. Teardown is rare; never free them early.
        if (output != null) ctx.waitIdle();
        if (output != null) { output.destroy(); output = null; }
        for (Slot slot : slots) if (slot != null && slot.uniform != null) slot.uniform.destroy();
        if (pipeline != 0L) vkDestroyPipeline(ctx.vk(), pipeline, null);
        if (pipelineLayout != 0L) vkDestroyPipelineLayout(ctx.vk(), pipelineLayout, null);
        if (descriptorPool != 0L) vkDestroyDescriptorPool(ctx.vk(), descriptorPool, null);
        if (descriptorLayout != 0L) vkDestroyDescriptorSetLayout(ctx.vk(), descriptorLayout, null);
        destroyed = true;
    }

    private long loadModule(MemoryStack stack) {
        byte[] bytes;
        try (InputStream input = getClass().getResourceAsStream("/caustica/rt/distant_terrain.comp.spv")) {
            if (input == null) throw new IllegalStateException("Missing distant terrain shader");
            bytes = input.readAllBytes();
        } catch (IOException failure) { throw new IllegalStateException("Cannot read distant terrain shader", failure); }
        ByteBuffer code = MemoryUtil.memAlloc(bytes.length).put(bytes).flip();
        try {
            LongBuffer value = stack.mallocLong(1);
            check(vkCreateShaderModule(ctx.vk(), VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(code),
                    null, value), "create distant terrain shader module");
            return value.get(0);
        } finally { MemoryUtil.memFree(code); }
    }
}
