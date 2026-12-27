package dev.comfyfluffy.caustica.rt.pipeline;

import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.rt.RtContext;
import dev.comfyfluffy.caustica.rt.RtGpuFrameTimings;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData;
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
import java.util.concurrent.CompletableFuture;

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
    private long weatherPipeline;
    private RtImage weather;
    private long openingPipeline;
    private RtImage openings;
    private long shadowPipeline;
    private RtImage shadow;
    private long lightPipeline;
    private RtImage lightVolume;
    private static final int LIGHT_WIDTH = 128, LIGHT_DEPTH = 16;
    private static final int SHADOW_SIZE = 256;
    private static final int WEATHER_SIZE = 512;
    private long viewPipeline;
    private long resolvePipeline;
    private final RtImage[] screen = new RtImage[2];
    private RtImage blocks, distances;
    private float previousJitterX, previousJitterY, previousCloudTime;
    private boolean historyValid;
    private final RtCloudGridCache grids = new RtCloudGridCache();
    private static final int BINDINGS = 20;
    private static final int SCREEN_PUSH_BYTES = 32;
    private long noiseSampler;
    private long environmentSampler;
    private RtImage noise, detailNoise, profiles, tower, clearance;
    private record Atlas(byte[] model, byte[] radii) {}
    private CompletableFuture<Atlas> pendingAtlas;
    private boolean atlasMissing, overBudget;
    private long nextBudgetPoll, atlasUploaded;
    private final RtImage[] environment = new RtImage[2];
    private final long[] descriptorSets = new long[2];
    private int lastOutput = -1;
    private int lastFrame;

    private static int descriptorType(int binding) {
        return switch (binding) {
            case 0, 1, 3, 5, 8, 10, 12, 14, 15, 16, 17, 18 -> VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
            default -> VK_DESCRIPTOR_TYPE_STORAGE_IMAGE;
        };
    }

    /** Keep this layout alive until every RT pipeline that references it has been destroyed. */
    public long ensureLayout(RtContext context) {
        if (ctx != null && ctx != context) throw new IllegalStateException("Cloud resources belong to another device");
        ctx = context;
        if (descriptorLayout != 0) return descriptorLayout;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(BINDINGS, stack);
            for (int i = 0; i < BINDINGS; i++) {
                bindings.get(i).binding(i).descriptorCount(1).stageFlags(CLOUD_STAGES)
                        .descriptorType(descriptorType(i));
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
    public long prepare(RtContext context, VkCommandBuffer cmd, long worldPushAddr, int frameIndex, boolean resetHistory,
                        int width, int height, WorldPushData frame, int[] timingTokens) {
        int cloudFeatures = (int) frame.cloudShadow().x();
        boolean parallelColumns = frame.cloudClimate().z() < 0.0f;
        ensureLayout(context);
        ensureResources();
        ensureScreen(width, height);
        int output = (lastOutput + 1) & 1;
        historyValid = lastOutput >= 0 && !resetHistory && frameIndex == lastFrame + 1;
        boolean reuse = grids.begin(RtCloudGridCache.Key.from(frame, parallelColumns), historyValid);
        try (MemoryStack stack = MemoryStack.stackPush(); RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "cloud environment")) {
            VkMemoryBarrier.Buffer before = VkMemoryBarrier.calloc(1, stack);
            before.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_HOST_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR
                            | VK_PIPELINE_STAGE_HOST_BIT,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR,
                    0, before, null, null);
            // The preceding barrier also orders the previous frame's RT and
            // compute reads before reusing the single weather image.
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, computeLayout, 0,
                    stack.longs(descriptorSets[output]), null);
            ByteBuffer push = stack.malloc(16);
            push.putLong(0, worldPushAddr).putInt(8, frameIndex).putInt(12, historyValid ? 1 : 0);
            vkCmdPushConstants(cmd, computeLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, push);
            VkMemoryBarrier.Buffer after = VkMemoryBarrier.calloc(1, stack);
            after.get(0).sType$Default().srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT).dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            if (!reuse) {
                vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, weatherPipeline);
                RtGpuFrameTimings.INSTANCE.beginStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_WEATHER_STAGE);
                vkCmdDispatch(cmd, WEATHER_SIZE / 8, WEATHER_SIZE / 8, 1);
                RtGpuFrameTimings.INSTANCE.endStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_WEATHER_STAGE);
                vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                        VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, after, null, null);
                // Both passes consume this frame's weather, but write distinct images.
                if ((cloudFeatures & 2) != 0) {
                    vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, lightPipeline);
                    RtGpuFrameTimings.INSTANCE.beginStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_LIGHT_STAGE);
                    vkCmdDispatch(cmd, LIGHT_WIDTH / 8, LIGHT_WIDTH / 8, LIGHT_DEPTH);
                    RtGpuFrameTimings.INSTANCE.endStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_LIGHT_STAGE);
                }
                if ((cloudFeatures & 1) != 0) {
                    vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, shadowPipeline);
                    RtGpuFrameTimings.INSTANCE.beginStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_SHADOW_STAGE);
                    vkCmdDispatch(cmd, SHADOW_SIZE / 8, SHADOW_SIZE / 8, 1);
                    RtGpuFrameTimings.INSTANCE.endStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_SHADOW_STAGE);
                }
                if ((cloudFeatures & 3) != 0) {
                    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                            VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, after, null, null);
                }
                // Read the completed layered shadows, then make the filtered
                // apertures visible to primary rays. No work outside a rain break.
                if (parallelColumns && (cloudFeatures & 1) != 0) {
                    vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, openingPipeline);
                    RtGpuFrameTimings.INSTANCE.beginStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_OPENINGS_STAGE);
                    vkCmdDispatch(cmd, SHADOW_SIZE / 8, SHADOW_SIZE / 8, 1);
                    RtGpuFrameTimings.INSTANCE.endStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_OPENINGS_STAGE);
                    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                            VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR, 0, after, null, null);
                }
            }
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, computePipeline);
            RtGpuFrameTimings.INSTANCE.beginStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_SKY_STAGE);
            vkCmdDispatch(cmd, (ENV_WIDTH + 7) / 8, (ENV_HEIGHT + 7) / 8, 1);
            RtGpuFrameTimings.INSTANCE.endStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_SKY_STAGE);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, after, null, null);
        }
        lastOutput = output;
        lastFrame = frameIndex;
        return descriptorSets[output];
    }

    /** Called only after the frame command buffer is accepted by the encoder. */
    public void submitted() {
        grids.submitted();
    }

    // Only CPU decompression runs in the worker. No Vulkan object escapes
    // the render thread. Both immutable images belong to a single atlas.
    public boolean hasTower(RtContext context, boolean requested) {
        ensureLayout(context);
        long now = System.nanoTime();
        if (nextBudgetPoll == 0 || now - nextBudgetPoll >= 0) {
            nextBudgetPoll = now + 2_000_000_000L;
            overBudget = ctx.isDeviceMemoryTight(tower == null ? .90 : .96);
            if (overBudget && tower != null) {
                // Retire the old sets only after their last graphics use.
                ctx.submitSync(cmd -> {});
                releaseAtlas();
                if (screen[0] != null) try (MemoryStack stack = MemoryStack.stackPush()) {
                    writeDescriptors(stack);
                }
                CausticaMod.LOGGER.info("Cloud atlas released under memory pressure");
            }
        }
        if (overBudget || !requested || atlasMissing) {
            pendingAtlas = null;
            return false;
        }
        if (tower != null) return true;
        if (pendingAtlas == null) {
            pendingAtlas = CompletableFuture.supplyAsync(() -> {
                byte[] model = RtCloudTower.load();
                return new Atlas(model, model == null ? null : RtCloudTower.loadClearance());
            });
        }
        ensureResources();
        if (!pendingAtlas.isDone()) return false;
        if (pendingAtlas.isCompletedExceptionally()) {
            pendingAtlas = null;
            atlasMissing = true;
            CausticaMod.LOGGER.warn("Unable to load cloud atlas, using procedural clouds");
            return false;
        }
        Atlas atlas = pendingAtlas.getNow(null);
        pendingAtlas = null;
        if (atlas.model() == null) {
            atlasMissing = true;
            return false;
        }
        if (ctx.isDeviceMemoryTight(.90)) {
            overBudget = true;
            return false;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            try {
                tower = RtPeriodicVolume.create(ctx, stack, RtCloudTower.WIDTH, RtCloudTower.ATLAS_DEPTH, "local cloud tower");
                if (atlas.radii() != null) {
                    clearance = RtPeriodicVolume.create(ctx, stack, RtCloudTower.WIDTH/2, RtCloudTower.ATLAS_DEPTH/2,
                            VK_FORMAT_R8_UNORM, 0, "tower empty space bounds");
                }
                initializeTextures(atlas.model(), atlas.radii());
            } catch (UnsupportedOperationException | IllegalStateException e) {
                // Do not swallow device loss, synchronization or pipeline errors.
                if (e instanceof IllegalStateException && !String.valueOf(e.getMessage()).endsWith("failed: " + VK_ERROR_OUT_OF_DEVICE_MEMORY))
                    throw e;
                releaseAtlas();
                atlasMissing = true;
                CausticaMod.LOGGER.warn("Cloud atlas unavailable, using procedural clouds", e);
                return false;
            }
            // The upload fence covers prior frames. Never rewrite in-flight sets.
            if (screen[0] != null) writeDescriptors(stack);
            atlasUploaded = System.nanoTime();
            return true;
        }
    }

    public float towerWeight() {
        return Math.clamp((System.nanoTime() - atlasUploaded) / 600_000_000f, 0f, 1f);
    }

    private void releaseAtlas() {
        grids.clear();
        if (tower != null) tower.destroy();
        if (clearance != null) clearance.destroy();
        tower = clearance = null;
    }

    public boolean hasClearance() { return clearance != null; }

    private void ensureResources() {
        if (computePipeline != 0) return;
        try {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                requireLinearSampling(VK_FORMAT_R8G8B8A8_UNORM);
                requireLinearSampling(VK_FORMAT_R16G16B16A16_SFLOAT);
                requireLinearSampling(VK_FORMAT_R16_SFLOAT);
                requireLinearSampling(VK_FORMAT_R16G16_SFLOAT);
                openings = ctx.createStorageImageDeferred(SHADOW_SIZE, SHADOW_SIZE,
                        VK_FORMAT_R16G16_SFLOAT, "rain column openings");
                lightVolume = RtPeriodicVolume.create(ctx, stack, LIGHT_WIDTH, LIGHT_DEPTH,
                        VK_FORMAT_R16_SFLOAT, VK_IMAGE_USAGE_STORAGE_BIT, "low cloud sunlight depth");
                noise = RtPeriodicVolume.create(ctx, stack, RtCloudNoise.SIZE, RtCloudNoise.SIZE, "original periodic cloud noise");
                detailNoise = RtPeriodicVolume.create(ctx, stack, RtCloudNoise.SIZE, RtCloudNoise.SIZE, "cloud edge noise");
                profiles = ctx.createStorageImageDeferred(RtCloudProfiles.SIZE, RtCloudProfiles.SIZE,
                        VK_FORMAT_R8G8B8A8_UNORM, "low cloud type profiles");
                weather = ctx.createStorageImageDeferred(WEATHER_SIZE, WEATHER_SIZE,
                        VK_FORMAT_R16G16B16A16_SFLOAT, "regional cloud weather");
                shadow = ctx.createStorageImageDeferred(SHADOW_SIZE, SHADOW_SIZE,
                        VK_FORMAT_R16G16B16A16_SFLOAT, "layered cloud shadow");
                environment[0] = ctx.createStorageImageDeferred(ENV_WIDTH, ENV_HEIGHT, VK_FORMAT_R16G16B16A16_SFLOAT, "cloud environment 0");
                environment[1] = ctx.createStorageImageDeferred(ENV_WIDTH, ENV_HEIGHT, VK_FORMAT_R16G16B16A16_SFLOAT, "cloud environment 1");
                noiseSampler = RtPeriodicVolume.sampler(ctx, stack, true);
                environmentSampler = RtPeriodicVolume.sampler(ctx, stack, false);
                createDescriptors(stack);
                VkPushConstantRange.Buffer range = VkPushConstantRange.calloc(1, stack)
                        .offset(0).size(SCREEN_PUSH_BYTES).stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
                LongBuffer out = stack.mallocLong(1);
                check(vkCreatePipelineLayout(ctx.vk(), VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                        .pSetLayouts(stack.longs(descriptorLayout)).pPushConstantRanges(range), null, out), "vkCreatePipelineLayout(clouds)");
                computeLayout = out.get(0);
                initializeTextures(null, null);
                weatherPipeline = createPipeline(stack, "cloud_weather");
                shadowPipeline = createPipeline(stack, "cloud_shadow");
                openingPipeline = createPipeline(stack, "cloud_openings");
                lightPipeline = createPipeline(stack, "cloud_light");
                computePipeline = createPipeline(stack, "cloud_environment");
                viewPipeline = createPipeline(stack, "cloud_view");
                resolvePipeline = createPipeline(stack, "cloud_resolve");
            }
        } catch (Throwable t) {
            // No cloud commands have been submitted yet; preserve the layout owned by the RT pipeline.
            destroyResources();
            throw t;
        }
    }

    private long createPipeline(MemoryStack stack, String name) {
        long module = loadModule(stack, name);
        try {
            VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack).sType$Default()
                    .stage(VK_SHADER_STAGE_COMPUTE_BIT).module(module).pName(stack.UTF8("main"));
            VkComputePipelineCreateInfo.Buffer info = VkComputePipelineCreateInfo.calloc(1, stack);
            info.get(0).sType$Default().stage(stage).layout(computeLayout);
            LongBuffer out = stack.mallocLong(1);
            check(vkCreateComputePipelines(ctx.vk(), VK_NULL_HANDLE, info, null, out), "vkCreateComputePipelines(" + name + ")");
            RtDebugLabels.name(ctx, VK_OBJECT_TYPE_PIPELINE, out.get(0), name);
            return out.get(0);
        } finally {
            vkDestroyShaderModule(ctx.vk(), module, null);
        }
    }

    private void ensureScreen(int width, int height) {
        if (screen[0] != null) return;
        int halfW = (width + 1) / 2, halfH = (height + 1) / 2;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            for (int i = 0; i < 2; i++)
                screen[i] = ctx.createStorageImageDeferred(width, height, VK_FORMAT_R16G16B16A16_SFLOAT, "cloud view " + i);
            blocks = ctx.createStorageImageDeferred(halfW, halfH, VK_FORMAT_R16G16B16A16_SFLOAT, "cloud blocks");
            distances = ctx.createStorageImageDeferred(halfW, halfH, VK_FORMAT_R16G16_SFLOAT, "cloud distance and layer");
            ctx.initializeStorageImages(screen[0], screen[1], blocks, distances);
            writeDescriptors(stack);
        } catch (Throwable t) {
            releaseScreenAfterIdle();
            throw t;
        }
    }

    /** Called during idle resize or teardown. The static noise and pipelines survive resize. */
    public void releaseScreenAfterIdle() {
        grids.clear();
        for (int i = 0; i < 2; i++) {
            if (screen[i] != null) screen[i].destroy();
            screen[i] = null;
        }
        if (blocks != null) blocks.destroy();
        if (distances != null) distances.destroy();
        blocks = distances = null;
        lastOutput = -1;
        historyValid = false;
    }

    /** After the primary visibility write, before B2 reads sky radiance. */
    public void reconstruct(VkCommandBuffer cmd, long worldPushAddr, int width, int height,
                            float jitterX, float jitterY, float cloudTime, int[] timingTokens) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer pc = stack.malloc(SCREEN_PUSH_BYTES);
            pc.putLong(worldPushAddr).putInt(width).putInt(height)
                    .putFloat(previousJitterX).putFloat(previousJitterY)
                    .putFloat(historyValid ? cloudTime - previousCloudTime : 0f)
                    .putInt(historyValid ? 1 : 0).flip();
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, computeLayout, 0,
                    stack.longs(descriptorSets[lastOutput]), null);
            vkCmdPushConstants(cmd, computeLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, pc);
            VkMemoryBarrier.Buffer barrier = VkMemoryBarrier.calloc(1, stack).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, barrier, null, null);
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, viewPipeline);
            RtGpuFrameTimings.INSTANCE.beginStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_MARCH_STAGE);
            vkCmdDispatch(cmd, (width + 15) / 16, (height + 15) / 16, 1);
            RtGpuFrameTimings.INSTANCE.endStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_MARCH_STAGE);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, barrier, null, null);
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, resolvePipeline);
            RtGpuFrameTimings.INSTANCE.beginStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_RESOLVE_STAGE);
            vkCmdDispatch(cmd, (width + 7) / 8, (height + 7) / 8, 1);
            RtGpuFrameTimings.INSTANCE.endStage(cmd, timingTokens, RtGpuFrameTimings.CLOUD_RESOLVE_STAGE);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR, 0, barrier, null, null);
        }
        previousJitterX = jitterX;
        previousJitterY = jitterY;
        previousCloudTime = cloudTime;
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

    private void createDescriptors(MemoryStack stack) {
        VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(2, stack);
        int sampled = 0;
        for (int b = 0; b < BINDINGS; b++) {
            if (descriptorType(b) == VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER) sampled++;
        }
        sizes.get(0).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(2 * sampled);
        sizes.get(1).type(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(2 * (BINDINGS - sampled));
        LongBuffer out = stack.mallocLong(2);
        check(vkCreateDescriptorPool(ctx.vk(), VkDescriptorPoolCreateInfo.calloc(stack).sType$Default()
                .maxSets(2).pPoolSizes(sizes), null, out), "vkCreateDescriptorPool(clouds)");
        descriptorPool = out.get(0);
        check(vkAllocateDescriptorSets(ctx.vk(), VkDescriptorSetAllocateInfo.calloc(stack).sType$Default()
                .descriptorPool(descriptorPool).pSetLayouts(stack.longs(descriptorLayout, descriptorLayout)), out), "vkAllocateDescriptorSets(clouds)");
        for (int i = 0; i < 2; i++) descriptorSets[i] = out.get(i);
    }

    private void writeDescriptors(MemoryStack stack) {
        for (int i = 0; i < 2; i++) {
            VkDescriptorImageInfo.Buffer image = VkDescriptorImageInfo.calloc(BINDINGS, stack);
            image.get(0).sampler(noiseSampler).imageView(noise.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(1).sampler(environmentSampler).imageView(environment[i].view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(2).imageView(environment[i].view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(3).sampler(environmentSampler).imageView(environment[1 - i].view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(4).imageView(screen[i].view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(5).sampler(environmentSampler).imageView(screen[1 - i].view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(6).imageView(blocks.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(7).imageView(distances.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(8).sampler(environmentSampler).imageView(weather.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(9).imageView(weather.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(10).sampler(environmentSampler).imageView(shadow.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(11).imageView(shadow.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(12).sampler(environmentSampler).imageView(lightVolume.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(13).imageView(lightVolume.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(14).sampler(noiseSampler).imageView(detailNoise.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            // Keep a valid 3D descriptor even if the optional model is unavailable.
            image.get(15).sampler(environmentSampler).imageView(tower != null ? tower.view : noise.view)
                    .imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(16).sampler(environmentSampler).imageView(clearance != null ? clearance.view : noise.view)
                    .imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(17).sampler(environmentSampler).imageView(profiles.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(18).sampler(environmentSampler).imageView(openings.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            image.get(19).imageView(openings.view).imageLayout(VK_IMAGE_LAYOUT_GENERAL);
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(BINDINGS, stack);
            for (int b = 0; b < BINDINGS; b++) {
                VkDescriptorImageInfo.Buffer single = VkDescriptorImageInfo.create(image.get(b).address(), 1);
                writes.get(b).sType$Default().dstSet(descriptorSets[i]).dstBinding(b).descriptorCount(1)
                        .descriptorType(descriptorType(b))
                        .pImageInfo(single);
            }
            vkUpdateDescriptorSets(ctx.vk(), writes, null);
        }
    }

    private void initializeTextures(byte[] model, byte[] radii) {
        boolean base = model == null;
        byte[] data = base ? RtCloudNoise.generate() : new byte[0];
        byte[] detail = base ? loadDetail(data.length) : new byte[0];
        uploadTextures(data, detail, model, radii);
    }

    private static byte[] loadDetail(int expected) {
        try (InputStream in = RtCloudVolume.class.getResourceAsStream("/caustica/rt/cloud_detail.rgba")) {
            if (in == null) throw new IllegalStateException("Missing baked cloud detail volume");
            byte[] detail = in.readAllBytes();
            if (detail.length != expected) throw new IllegalStateException("Invalid cloud detail extent");
            return detail;
        } catch (IOException e) {
            throw new IllegalStateException("Could not read cloud detail volume", e);
        }
    }

    private void uploadTextures(byte[] data, byte[] detail, byte[] model, byte[] radii) {
        byte[] table = model == null ? RtCloudProfiles.generate() : new byte[0];
        int tableOffset = data.length + detail.length;
        int modelOffset = tableOffset + table.length;
        int radiusOffset = modelOffset + (model == null ? 0 : model.length);
        int uploadSize = radiusOffset + (radii == null ? 0 : radii.length);
        RtBuffer upload = ctx.createUploadBuffer(uploadSize, "cloud noise upload");
        try {
            ByteBuffer bytes = MemoryUtil.memByteBuffer(upload.mapped, uploadSize).put(data).put(detail).put(table);
            if (model != null) bytes.put(model);
            if (radii != null) bytes.put(radii);
            upload.flush();
            ctx.submitSync(cmd -> {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    RtImage[] images = model == null
                            ? new RtImage[]{noise, environment[0], environment[1], weather, shadow, lightVolume, detailNoise, profiles, openings}
                            : new RtImage[]{tower, clearance};
                    int count = images.length;
                    while (images[count-1] == null) count--;
                    VkImageMemoryBarrier.Buffer barriers = VkImageMemoryBarrier.calloc(count, stack);
                    for (int i = 0; i < count; i++) {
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
                    if (model == null) {
                        copy.get(0).imageExtent().set(RtCloudNoise.SIZE, RtCloudNoise.SIZE, RtCloudNoise.SIZE);
                        vkCmdCopyBufferToImage(cmd, upload.handle, noise.image, VK_IMAGE_LAYOUT_GENERAL, copy);
                        copy.get(0).bufferOffset(data.length);
                        vkCmdCopyBufferToImage(cmd, upload.handle, detailNoise.image, VK_IMAGE_LAYOUT_GENERAL, copy);
                        copy.get(0).bufferOffset(tableOffset);
                        copy.get(0).imageExtent().set(RtCloudProfiles.SIZE, RtCloudProfiles.SIZE, 1);
                        vkCmdCopyBufferToImage(cmd, upload.handle, profiles.image, VK_IMAGE_LAYOUT_GENERAL, copy);
                    }
                    if (tower != null) {
                        copy.get(0).bufferOffset(modelOffset);
                        copy.get(0).imageExtent().set(RtCloudTower.WIDTH, RtCloudTower.WIDTH, RtCloudTower.ATLAS_DEPTH);
                        vkCmdCopyBufferToImage(cmd, upload.handle, tower.image, VK_IMAGE_LAYOUT_GENERAL, copy);
                    }
                    if (clearance != null) {
                        copy.get(0).bufferOffset(radiusOffset);
                        copy.get(0).imageExtent().set(RtCloudTower.WIDTH/2, RtCloudTower.WIDTH/2, RtCloudTower.ATLAS_DEPTH/2);
                        vkCmdCopyBufferToImage(cmd, upload.handle, clearance.image, VK_IMAGE_LAYOUT_GENERAL, copy);
                    }
                    VkClearColorValue clear = VkClearColorValue.calloc(stack);
                    clear.float32(3, 1);
                    VkImageSubresourceRange.Buffer range = VkImageSubresourceRange.calloc(1, stack)
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
                    if (model == null) for (RtImage env : environment) vkCmdClearColorImage(cmd, env.image, VK_IMAGE_LAYOUT_GENERAL, clear, range);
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

    private long loadModule(MemoryStack stack, String name) {
        String path = "/caustica/rt/" + name + ".comp.spv";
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
        releaseScreenAfterIdle();
        if (viewPipeline != 0) vkDestroyPipeline(ctx.vk(), viewPipeline, null);
        if (resolvePipeline != 0) vkDestroyPipeline(ctx.vk(), resolvePipeline, null);
        if (weatherPipeline != 0) vkDestroyPipeline(ctx.vk(), weatherPipeline, null);
        weatherPipeline = 0;
        if (openingPipeline != 0) vkDestroyPipeline(ctx.vk(), openingPipeline, null);
        openingPipeline = 0;
        if (shadowPipeline != 0) vkDestroyPipeline(ctx.vk(), shadowPipeline, null);
        shadowPipeline = 0;
        if (lightPipeline != 0) vkDestroyPipeline(ctx.vk(), lightPipeline, null);
        lightPipeline = 0;
        viewPipeline = resolvePipeline = 0;
        if (computePipeline != 0) vkDestroyPipeline(ctx.vk(), computePipeline, null);
        if (computeLayout != 0) vkDestroyPipelineLayout(ctx.vk(), computeLayout, null);
        if (descriptorPool != 0) vkDestroyDescriptorPool(ctx.vk(), descriptorPool, null);
        if (noiseSampler != 0) vkDestroySampler(ctx.vk(), noiseSampler, null);
        if (environmentSampler != 0) vkDestroySampler(ctx.vk(), environmentSampler, null);
        if (noise != null) noise.destroy();
        if (detailNoise != null) detailNoise.destroy();
        detailNoise = null;
        if (profiles != null) profiles.destroy();
        profiles = null;
        releaseAtlas();
        pendingAtlas = null;
        atlasMissing = overBudget = false;
        nextBudgetPoll = 0;
        if (weather != null) weather.destroy();
        weather = null;
        if (openings != null) openings.destroy();
        openings = null;
        if (shadow != null) shadow.destroy();
        shadow = null;
        if (lightVolume != null) lightVolume.destroy();
        lightVolume = null;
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
