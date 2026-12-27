package dev.comfyfluffy.caustica.rt.pipeline;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBindingFlagsCreateInfo;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkRayTracingPipelineCreateInfoKHR;
import org.lwjgl.vulkan.VkRayTracingShaderGroupCreateInfoKHR;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;
import org.lwjgl.vulkan.VkStridedDeviceAddressRegionKHR;
import org.lwjgl.vulkan.VkWriteDescriptorSet;
import org.lwjgl.vulkan.VkWriteDescriptorSetAccelerationStructureKHR;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

import dev.comfyfluffy.caustica.rt.RtContext;
import dev.comfyfluffy.caustica.rt.RtDebugLabels;
import dev.comfyfluffy.caustica.rt.RtDeviceBringup;
import dev.comfyfluffy.caustica.rt.RtGpuExecutor;
import dev.comfyfluffy.caustica.rt.accel.RtAccel;
import dev.comfyfluffy.caustica.rt.accel.RtBuffer;

import static dev.comfyfluffy.caustica.rt.RtContext.check;
import static org.lwjgl.vulkan.EXTOpacityMicromap.VK_PIPELINE_CREATE_RAY_TRACING_OPACITY_MICROMAP_BIT_EXT;
import static org.lwjgl.vulkan.KHRAccelerationStructure.VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR;
import static org.lwjgl.vulkan.KHRAccelerationStructure.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET_ACCELERATION_STRUCTURE_KHR;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_BUFFER_USAGE_SHADER_BINDING_TABLE_BIT_KHR;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_PIPELINE_BIND_POINT_RAY_TRACING_KHR;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_RAY_TRACING_SHADER_GROUP_TYPE_GENERAL_KHR;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_RAY_TRACING_SHADER_GROUP_TYPE_TRIANGLES_HIT_GROUP_KHR;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_SHADER_STAGE_ANY_HIT_BIT_KHR;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_SHADER_STAGE_CLOSEST_HIT_BIT_KHR;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_SHADER_STAGE_MISS_BIT_KHR;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_SHADER_STAGE_RAYGEN_BIT_KHR;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_SHADER_UNUSED_KHR;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.vkCmdTraceRaysIndirectKHR;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.vkCmdTraceRaysKHR;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.vkCreateRayTracingPipelinesKHR;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.vkGetRayTracingShaderGroupHandlesKHR;

/** World shader programs share one descriptor layout and ring, with a separate SBT per variant. */
public final class RtPipeline {
    private static final String SHADER_DIR = "/caustica/rt/";
    private static final int FIRST_GUIDE_BINDING = 3;
    private static final int GUIDE_COUNT = 8; // includes disocclusion mask
    static final int SKY_ATLAS_BINDING = 10; // existing miss shader ABI
    private static final int DISOCCLUSION_BINDING = 11;
    static final int WORLD_PUSH_BINDING = 12;
    private static final int FIRST_INTERFACE_DEPTH_BINDING = 13;
    private static final int FIRST_INTERFACE_MOTION_BINDING = 14;
    private static final int FG_MOTION_BINDING = 15;
    private static final int WATER_GLINT_BINDING = 16;
    private static final int WAVE_FIELD_BINDING = 17;
    private final RtWaterSpectrum waves = new RtWaterSpectrum();
    static final int SKY_LUT_BINDING = 18; // precomputed 256x96 atmosphere Sky-View LUT
    private static final int WATER_GLINT_HISTORY_BINDING = 19; // prior-frame underwater shaft accumulator
    /** Set 1: entity albedo plus three independently indexed canonical material-page arrays. */
    private static final int BINDLESS_BINDINGS = 4;
    private static final int ENTITY_ALBEDO_BINDING = 0;
    private static final int MATERIAL_SURFACE0_BINDING = 1;
    private static final int MATERIAL_NORMAL_AO_BINDING = 2;
    private static final int MATERIAL_SURFACE1_BINDING = 3;
    // A ring of descriptor sets: setTlas waits for the selected slot's exact prior graphics use before
    // rewriting it. Ring depth is only a performance choice that avoids routine host waits.
    private static final int RING = 6;

    private final RtContext ctx;
    private final long descriptorSetLayout;
    private final long descriptorPool;
    private final long[] descriptorSets;
    private final RtGpuExecutor.TrackedGraphicsUse[] descriptorSetUses;
    private int currentSet;
    private final long pipelineLayout;
    private final int pushConstantSize;
    private final int pushConstantStages;
    // Optional second descriptor set (set 1) holding entity albedo and canonical material-page arrays.
    // Only entity albedo is update-after-bind: its RenderType→slot registry is append-only. Material
    // pages are populated once at the resource-epoch boundary. 0 when created without bindless textures.
    private final long bindlessLayout;
    private final long bindlessPool;
    private final long bindlessSet;
    // Set 2 is externally owned. Planar modules do not statically access it and never bind it.
    private final long cloudDescriptorLayout;
    private final long nativeDescriptorLayout;
    private final String closestHitShader;
    private final String anyHitShader;
    private final String shadowAnyHitShader;
    private final Map<ProgramKey, ShaderProgram> programs = new HashMap<>();
    private final ShaderProgram[] bouncePrograms = new ShaderProgram[4]; // (nearOnly ? 2 : 0) | (volumeClouds ? 1 : 0)
    private final long[] directPipelines = new long[4]; // (nearOnly ? 2 : 0) | (volumeClouds ? 1 : 0)
    private long hpWaterCausticPipeline;
    private long hpWaterHeightPipeline;
    private boolean destroyed;

    private record ProgramKey(Variant variant, boolean psr) {}

    public enum Variant {
        GENERAL("world", false),
        GENERAL_VOLUME("world_volume", true),
        NEAR_ONLY("world_near", false),
        NEAR_ONLY_VOLUME("world_near_volume", true),
        NEAR_ONLY_FG_MIRROR("world_near", false, true),
        NEAR_ONLY_VOLUME_FG_MIRROR("world_near_volume", true, true);

        private final String raygenStem;
        private final boolean volumeClouds;
        private final boolean fgMirrorMotion;

        Variant(String raygenStem, boolean volumeClouds) {
            this(raygenStem, volumeClouds, false);
        }

        Variant(String raygenStem, boolean volumeClouds, boolean fgMirrorMotion) {
            this.raygenStem = raygenStem;
            this.volumeClouds = volumeClouds;
            this.fgMirrorMotion = fgMirrorMotion;
        }

        public static Variant select(boolean distantRaysRequested, boolean volumeClouds, boolean forceGeneral) {
            if (distantRaysRequested || forceGeneral) {
                return volumeClouds ? GENERAL_VOLUME : GENERAL;
            }
            return volumeClouds ? NEAR_ONLY_VOLUME : NEAR_ONLY;
        }

        public boolean volumeClouds() {
            return volumeClouds;
        }

        public boolean usesDistantSurface() {
            return this == GENERAL || this == GENERAL_VOLUME;
        }

        public Variant withFgMirrorMotion() {
            if (usesDistantSurface()) return this;
            return volumeClouds ? NEAR_ONLY_VOLUME_FG_MIRROR : NEAR_ONLY_FG_MIRROR;
        }

        public boolean fgMirrorMotion() {
            return fgMirrorMotion;
        }

        String[] raygenShaders(boolean ser) {
            return raygenShaders(ser, false);
        }

        String[] raygenShaders(boolean ser, boolean psr) {
            String stem = psr ? raygenStem + (fgMirrorMotion ? "_psr_fg" : "_psr") : raygenStem;
            return new String[]{stem + "_primary.rgen.spv", stem + (ser ? "_ser.rgen.spv" : ".rgen.spv")};
        }

        int bounceSlot() {
            return (usesDistantSurface() ? 0 : 2) | (volumeClouds ? 1 : 0);
        }

        String[] bounceRaygenShaders(boolean ser) {
            String stem = switch (this) {
                case GENERAL -> "world_bounce";
                case GENERAL_VOLUME -> "world_bounce_volume";
                case NEAR_ONLY, NEAR_ONLY_FG_MIRROR -> "world_bounce_near";
                case NEAR_ONLY_VOLUME, NEAR_ONLY_VOLUME_FG_MIRROR -> "world_bounce_near_volume";
            };
            String sky = volumeClouds ? "world_sky_volume.rgen.spv" : "world_sky.rgen.spv";
            return new String[]{stem + (ser ? "_ser.rgen.spv" : ".rgen.spv"), sky};
        }

        String[] missShaders() {
            return new String[]{volumeClouds ? "world_volume.rmiss.spv" : "world.rmiss.spv",
                    "world_guide.rmiss.spv", "shadow.rmiss.spv"};
        }
    }

    public static boolean psrVariantRequested(int debugView, boolean rrEnabled, boolean fgActive,
            boolean distantEnabled, boolean dofEnabled, boolean motionBlurEnabled,
            boolean mirrorPsr, boolean directGlassPsr) {
        return dev.comfyfluffy.caustica.rt.RtOpticalGuideStatus.psrVariantRequested(debugView,
                rrEnabled, fgActive, distantEnabled, dofEnabled, motionBlurEnabled, mirrorPsr, directGlassPsr);
    }

    private RtPipeline(RtContext ctx, long dsl, long pool, long[] sets, long layout,
                       int pushConstantSize, int pushConstantStages, long bindlessLayout, long bindlessPool, long bindlessSet,
                       long cloudDescriptorLayout, long nativeDescriptorLayout,
                       String closestHitShader, String anyHitShader, String shadowAnyHitShader) {
        this.ctx = ctx;
        this.descriptorSetLayout = dsl;
        this.descriptorPool = pool;
        this.descriptorSets = sets;
        this.descriptorSetUses = new RtGpuExecutor.TrackedGraphicsUse[sets.length];
        for (int i = 0; i < descriptorSetUses.length; i++) {
            descriptorSetUses[i] = new RtGpuExecutor.TrackedGraphicsUse();
        }
        this.currentSet = 0;
        this.pipelineLayout = layout;
        this.pushConstantSize = pushConstantSize;
        this.pushConstantStages = pushConstantStages;
        this.bindlessLayout = bindlessLayout;
        this.bindlessPool = bindlessPool;
        this.bindlessSet = bindlessSet;
        this.cloudDescriptorLayout = cloudDescriptorLayout;
        this.nativeDescriptorLayout = nativeDescriptorLayout;
        this.closestHitShader = closestHitShader;
        this.anyHitShader = anyHitShader;
        this.shadowAnyHitShader = shadowAnyHitShader;
    }

    /** The cloud and native surface layouts are borrowed and must outlive this pipeline. */
    public static RtPipeline create(RtContext ctx, Variant variant, String rchit, String rahit,
                                    int pushConstantSize, int bindlessTextures,
                                    long cloudDescriptorLayout, long nativeDescriptorLayout) {
        return create(ctx, variant, false, rchit, rahit, pushConstantSize, bindlessTextures,
                cloudDescriptorLayout, nativeDescriptorLayout);
    }

    /** The cloud and native surface layouts are borrowed and must outlive this pipeline. */
    public static RtPipeline create(RtContext ctx, Variant variant, boolean psr, String rchit, String rahit,
                                    int pushConstantSize, int bindlessTextures,
                                    long cloudDescriptorLayout, long nativeDescriptorLayout) {
        return create(ctx, variant, psr, rchit, rahit, rahit != null ? "world_shadow.rahit.spv" : null,
                pushConstantSize, bindlessTextures, cloudDescriptorLayout, nativeDescriptorLayout);
    }

    /** The cloud and native surface layouts are borrowed and must outlive this pipeline. */
    public static RtPipeline create(RtContext ctx, Variant variant, boolean psr,
                                    String rchit, String rahit, String shadowRahit,
                                    int pushConstantSize, int bindlessTextures,
                                    long cloudDescriptorLayout, long nativeDescriptorLayout) {
        if(nativeDescriptorLayout!=0&&cloudDescriptorLayout==0)throw new IllegalArgumentException("native set3 requires the world set2 layout");
        if (cloudDescriptorLayout != 0L && bindlessTextures <= 0) {
            throw new IllegalArgumentException("cloud set 2 requires the world bindless set 1");
        }
        VkDevice vk = ctx.vk();
        boolean hasAhit = rahit != null || shadowRahit != null;
        String label = "world RT pipeline";
        if (bindlessTextures > 0) {
            long requiredCombinedSamplers = Math.addExact(
                    Math.multiplyExact((long) bindlessTextures, BINDLESS_BINDINGS),
                    4L + (cloudDescriptorLayout != 0L ? 3L : 0L));
            long deviceLimit = ctx.updateAfterBindCombinedImageSamplerLimit();
            if (requiredCombinedSamplers > deviceLimit) {
                throw new UnsupportedOperationException("Configured bindless texture capacity " + bindlessTextures
                        + " requires " + requiredCombinedSamplers + " combined image samplers, device limit is "
                        + deviceLimit);
            }
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorSetLayoutBinding.Buffer binds = VkDescriptorSetLayoutBinding.calloc(WATER_GLINT_HISTORY_BINDING + 1, stack);
            binds.get(0).binding(0).descriptorType(VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR)
                    .descriptorCount(1).stageFlags(VK_SHADER_STAGE_RAYGEN_BIT_KHR | VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            binds.get(1).binding(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1).stageFlags(VK_SHADER_STAGE_RAYGEN_BIT_KHR | VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            int atlasStages = VK_SHADER_STAGE_RAYGEN_BIT_KHR | VK_SHADER_STAGE_CLOSEST_HIT_BIT_KHR
                    | VK10.VK_SHADER_STAGE_COMPUTE_BIT | (hasAhit ? VK_SHADER_STAGE_ANY_HIT_BIT_KHR : 0);
            binds.get(2).binding(2).descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).stageFlags(atlasStages);
            for (int binding = FIRST_GUIDE_BINDING; binding < SKY_ATLAS_BINDING; binding++) {
                binds.get(binding).binding(binding).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                        .descriptorCount(1).stageFlags(VK_SHADER_STAGE_RAYGEN_BIT_KHR);
            }
            binds.get(SKY_ATLAS_BINDING).binding(SKY_ATLAS_BINDING).descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).stageFlags(VK_SHADER_STAGE_MISS_BIT_KHR);
            binds.get(DISOCCLUSION_BINDING).binding(DISOCCLUSION_BINDING).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1).stageFlags(VK_SHADER_STAGE_RAYGEN_BIT_KHR);
            for (int binding = FIRST_INTERFACE_DEPTH_BINDING; binding <= WATER_GLINT_BINDING; binding++) {
                binds.get(binding).binding(binding).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                        .descriptorCount(1).stageFlags(VK_SHADER_STAGE_RAYGEN_BIT_KHR);
            }
            binds.get(WAVE_FIELD_BINDING).binding(WAVE_FIELD_BINDING).descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).stageFlags(VK_SHADER_STAGE_RAYGEN_BIT_KHR | VK10.VK_SHADER_STAGE_COMPUTE_BIT);
            int worldPushStages = VK_SHADER_STAGE_RAYGEN_BIT_KHR | VK_SHADER_STAGE_CLOSEST_HIT_BIT_KHR
                    | VK_SHADER_STAGE_MISS_BIT_KHR | VK10.VK_SHADER_STAGE_COMPUTE_BIT
                    | (hasAhit ? VK_SHADER_STAGE_ANY_HIT_BIT_KHR : 0);
            binds.get(WORLD_PUSH_BINDING).binding(WORLD_PUSH_BINDING).descriptorType(VK10.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER)
                    .descriptorCount(1).stageFlags(worldPushStages);
            binds.get(SKY_LUT_BINDING).binding(SKY_LUT_BINDING).descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).stageFlags(VK_SHADER_STAGE_MISS_BIT_KHR);
            binds.get(WATER_GLINT_HISTORY_BINDING).binding(WATER_GLINT_HISTORY_BINDING).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                    .descriptorCount(1).stageFlags(VK_SHADER_STAGE_RAYGEN_BIT_KHR);
            VkDescriptorSetLayoutCreateInfo dslci = VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default().pBindings(binds);
            LongBuffer p = stack.mallocLong(1);
            check(VK10.vkCreateDescriptorSetLayout(vk, dslci, null, p), "vkCreateDescriptorSetLayout");
            long dsl = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_SET_LAYOUT, dsl, label + " descriptor set layout");

            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(4, stack);
            poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR).descriptorCount(RING);
            // output image (binding 1) + the extra guide images share the storage-image type.
            poolSizes.get(1).type(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(RING * (1 + GUIDE_COUNT + 5));
            poolSizes.get(2).type(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(RING * 4);
            poolSizes.get(3).type(VK10.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(RING);
            VkDescriptorPoolCreateInfo dpci = VkDescriptorPoolCreateInfo.calloc(stack).sType$Default().maxSets(RING).pPoolSizes(poolSizes);
            check(VK10.vkCreateDescriptorPool(vk, dpci, null, p), "vkCreateDescriptorPool");
            long pool = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_POOL, pool, label + " descriptor pool");
            LongBuffer layouts = stack.mallocLong(RING);
            for (int i = 0; i < RING; i++) {
                layouts.put(i, dsl);
            }
            VkDescriptorSetAllocateInfo dsai = VkDescriptorSetAllocateInfo.calloc(stack).sType$Default()
                    .descriptorPool(pool).pSetLayouts(layouts);
            LongBuffer pSet = stack.mallocLong(RING);
            check(VK10.vkAllocateDescriptorSets(vk, dsai, pSet), "vkAllocateDescriptorSets");
            long[] sets = new long[RING];
            pSet.get(sets);
            for (int i = 0; i < RING; i++) {
                RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_SET, sets[i], label + " descriptor set " + i);
            }

            // Optional bindless set (set 1): entity albedo plus canonical material page arrays.
            long bindlessLayout = 0L, bindlessPool = 0L, bindlessSet = 0L;
            if (bindlessTextures > 0) {
                // Entity albedo and canonical material pages have independent index spaces. All arrays
                // use the configured capacity here; material pages occupy compact indices from zero.
                int nb = BINDLESS_BINDINGS;
                VkDescriptorSetLayoutBinding.Buffer bl = VkDescriptorSetLayoutBinding.calloc(nb, stack);
                java.nio.IntBuffer bindFlags = stack.mallocInt(nb);
                for (int b = 0; b < nb; b++) {
                    int stages = VK_SHADER_STAGE_CLOSEST_HIT_BIT_KHR;
                    if (b == ENTITY_ALBEDO_BINDING) {
                        stages |= VK_SHADER_STAGE_RAYGEN_BIT_KHR | VK10.VK_SHADER_STAGE_COMPUTE_BIT;
                        if (hasAhit) stages |= VK_SHADER_STAGE_ANY_HIT_BIT_KHR;
                    }
                    bl.get(b).binding(b).descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                            .descriptorCount(bindlessTextures).stageFlags(stages);
                    int flags = VK12.VK_DESCRIPTOR_BINDING_PARTIALLY_BOUND_BIT;
                    if (b == ENTITY_ALBEDO_BINDING) flags |= VK12.VK_DESCRIPTOR_BINDING_UPDATE_AFTER_BIND_BIT;
                    bindFlags.put(b, flags);
                }
                VkDescriptorSetLayoutBindingFlagsCreateInfo bf = VkDescriptorSetLayoutBindingFlagsCreateInfo.calloc(stack).sType$Default()
                        .pBindingFlags(bindFlags);
                VkDescriptorSetLayoutCreateInfo bdslci = VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default()
                        .pNext(bf.address()).flags(VK12.VK_DESCRIPTOR_SET_LAYOUT_CREATE_UPDATE_AFTER_BIND_POOL_BIT).pBindings(bl);
                check(VK10.vkCreateDescriptorSetLayout(vk, bdslci, null, p), "vkCreateDescriptorSetLayout(bindless)");
                bindlessLayout = p.get(0);
                RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_SET_LAYOUT, bindlessLayout, label + " bindless descriptor set layout");
                VkDescriptorPoolSize.Buffer bps = VkDescriptorPoolSize.calloc(1, stack);
                bps.get(0).type(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(bindlessTextures * nb);
                VkDescriptorPoolCreateInfo bdpci = VkDescriptorPoolCreateInfo.calloc(stack).sType$Default()
                        .flags(VK12.VK_DESCRIPTOR_POOL_CREATE_UPDATE_AFTER_BIND_BIT).maxSets(1).pPoolSizes(bps);
                check(VK10.vkCreateDescriptorPool(vk, bdpci, null, p), "vkCreateDescriptorPool(bindless)");
                bindlessPool = p.get(0);
                RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_POOL, bindlessPool, label + " bindless descriptor pool");
                VkDescriptorSetAllocateInfo bdsai = VkDescriptorSetAllocateInfo.calloc(stack).sType$Default()
                        .descriptorPool(bindlessPool).pSetLayouts(stack.longs(bindlessLayout));
                LongBuffer bpSet = stack.mallocLong(1);
                check(VK10.vkAllocateDescriptorSets(vk, bdsai, bpSet), "vkAllocateDescriptorSets(bindless)");
                bindlessSet = bpSet.get(0);
                RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_DESCRIPTOR_SET, bindlessSet, label + " bindless descriptor set");
            }

            VkPipelineLayoutCreateInfo plci = VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                    .pSetLayouts(nativeDescriptorLayout!=0L?stack.longs(dsl,bindlessLayout,cloudDescriptorLayout,nativeDescriptorLayout):cloudDescriptorLayout != 0L ? stack.longs(dsl, bindlessLayout, cloudDescriptorLayout)
                            : bindlessTextures > 0 ? stack.longs(dsl, bindlessLayout) : stack.longs(dsl));
            // Push constants are visible to raygen + closest-hit + miss (+ any-hit when present).
            // vkCmdPushConstants must be called with exactly these stages, so store them for trace().
            // Miss reads pc for the dynamic sky; widening the stage mask is the whole cost — no gotcha #3.
            int pcStages = VK_SHADER_STAGE_RAYGEN_BIT_KHR | VK_SHADER_STAGE_CLOSEST_HIT_BIT_KHR
                    | VK_SHADER_STAGE_MISS_BIT_KHR | VK10.VK_SHADER_STAGE_COMPUTE_BIT
                    | (hasAhit ? VK_SHADER_STAGE_ANY_HIT_BIT_KHR : 0);
            if (pushConstantSize > 0) {
                VkPushConstantRange.Buffer pcr = VkPushConstantRange.calloc(1, stack)
                        .stageFlags(pcStages)
                        .offset(0).size(pushConstantSize);
                plci.pPushConstantRanges(pcr);
            }
            check(VK10.vkCreatePipelineLayout(vk, plci, null, p), "vkCreatePipelineLayout");
            long layout = p.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_PIPELINE_LAYOUT, layout, label + " pipeline layout");

            RtPipeline world = new RtPipeline(ctx, dsl, pool, sets, layout, pushConstantSize, pcStages,
                    bindlessLayout, bindlessPool, bindlessSet, cloudDescriptorLayout, nativeDescriptorLayout,
                    rchit, rahit, shadowRahit);
            try {
                world.ensureVariant(variant, psr);
                return world;
            } catch (RuntimeException | Error failure) {
                world.destroy();
                throw failure;
            }
        }
    }

    /** Compile on first use on the render thread and retain the program for later frames. */
    public void ensureVariant(Variant variant) {
        ensureVariant(variant, false);
    }

    /** Compile on first use on the render thread and retain the program for later frames. */
    public void ensureVariant(Variant variant, boolean psr) {
        if (destroyed) throw new IllegalStateException("pipeline is destroyed");
        ProgramKey key = new ProgramKey(variant, psr);
        if (!programs.containsKey(key)) {
            if (variant.volumeClouds() && cloudDescriptorLayout == 0L) {
                throw new IllegalStateException("pipeline has no cloud layout");
            }
            ShaderProgram program = createProgram(ctx, pipelineLayout,
                    variant.raygenShaders(RtDeviceBringup.serExtEnabled(), psr),
                    variant.missShaders(), closestHitShader, anyHitShader, shadowAnyHitShader,
                    "world RT " + variant + (psr ? " PSR" : ""));
            programs.put(key, program);
        }
    }

    /** Compile on first use on the render thread and retain the lean bounce/sky indirect program. */
    public void ensureBounceVariant(Variant variant) {
        if (destroyed) throw new IllegalStateException("pipeline is destroyed");
        int slot = variant.bounceSlot();
        if (bouncePrograms[slot] == null) {
            if (variant.volumeClouds() && cloudDescriptorLayout == 0L) {
                throw new IllegalStateException("pipeline has no cloud layout");
            }
            String label = "world RT bounce " + (variant.usesDistantSurface() ? "GENERAL" : "NEAR_ONLY")
                    + (variant.volumeClouds() ? "_VOLUME" : "");
            bouncePrograms[slot] = createProgram(ctx, pipelineLayout,
                    variant.bounceRaygenShaders(RtDeviceBringup.serExtEnabled()),
                    variant.missShaders(), closestHitShader, anyHitShader, shadowAnyHitShader, label);
        }
    }

    private record ShaderProgram(long pipeline, RtBuffer sbt, long stride,
                                 int raygenCount, int missCount, int hitGroupCount) {}

    private static ShaderProgram createProgram(RtContext ctx, long layout, String[] rgen, String[] rmiss,
                                               String rchit, String rahit, String shadowRahit, String label) {
        VkDevice vk = ctx.vk();
        boolean hasAhit = rahit != null;
        boolean hasShadowAhit = shadowRahit != null && !shadowRahit.equals(rahit);
        boolean hasAnyAhit = hasAhit || shadowRahit != null;
        long pipeline = 0L;
        RtBuffer sbt = null;
        boolean success = false;
        int stageCount = rgen.length + rmiss.length + 1 + (hasAhit ? 1 : 0) + (hasShadowAhit ? 1 : 0);
        long[] modules = new long[stageCount];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Stages: one per rgen entry, one miss per rmiss entry, the closest-hit, then (optionally)
            // the radiance any-hit and dedicated shadow any-hit. Shadow hit groups leave closest-hit unused
            // and bind shadow any-hit so Vulkan never couples shadow traversal with the 48B radiance Payload.
            int raygenCount = rgen.length;
            int missCount = rmiss.length;
            int hitGroupCount = hasAnyAhit ? RtAccel.SBT_HIT_GROUP_COUNT : 1;
            int groupCount = raygenCount + missCount + hitGroupCount;
            int hitGroupIdx = raygenCount + missCount;
            int chitStage = raygenCount + missCount;
            int ahitStage = hasAhit ? chitStage + 1 : -1;
            int shadowAhitStage = hasShadowAhit ? (hasAhit ? chitStage + 2 : chitStage + 1)
                    : (shadowRahit != null ? ahitStage : -1);
            long[] mGen = new long[raygenCount];
            for (int g = 0; g < raygenCount; g++) {
                mGen[g] = modules[g] = loadModule(vk, stack, rgen[g]);
                RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_SHADER_MODULE, mGen[g], label + " " + rgen[g]);
            }
            long[] mMiss = new long[missCount];
            for (int m = 0; m < missCount; m++) {
                mMiss[m] = modules[raygenCount + m] = loadModule(vk, stack, rmiss[m]);
                RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_SHADER_MODULE, mMiss[m], label + " " + rmiss[m]);
            }
            long mHit = modules[chitStage] = loadModule(vk, stack, rchit);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_SHADER_MODULE, mHit, label + " " + rchit);
            long mAhit = hasAhit ? (modules[ahitStage] = loadModule(vk, stack, rahit)) : 0L;
            if (hasAhit) {
                RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_SHADER_MODULE, mAhit, label + " " + rahit);
            }
            long mShadowAhit = hasShadowAhit ? (modules[shadowAhitStage] = loadModule(vk, stack, shadowRahit)) : 0L;
            if (hasShadowAhit) {
                RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_SHADER_MODULE, mShadowAhit, label + " " + shadowRahit);
            }
            ByteBuffer entry = stack.UTF8("main");
            VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(stageCount, stack);
            for (int g = 0; g < raygenCount; g++) {
                stages.get(g).sType$Default().stage(VK_SHADER_STAGE_RAYGEN_BIT_KHR).module(mGen[g]).pName(entry);
            }
            for (int m = 0; m < missCount; m++) {
                stages.get(raygenCount + m).sType$Default().stage(VK_SHADER_STAGE_MISS_BIT_KHR).module(mMiss[m]).pName(entry);
            }
            stages.get(chitStage).sType$Default().stage(VK_SHADER_STAGE_CLOSEST_HIT_BIT_KHR).module(mHit).pName(entry);
            if (hasAhit) {
                stages.get(ahitStage).sType$Default().stage(VK_SHADER_STAGE_ANY_HIT_BIT_KHR).module(mAhit).pName(entry);
            }
            if (hasShadowAhit) {
                stages.get(shadowAhitStage).sType$Default().stage(VK_SHADER_STAGE_ANY_HIT_BIT_KHR).module(mShadowAhit).pName(entry);
            }

            VkRayTracingShaderGroupCreateInfoKHR.Buffer groups = VkRayTracingShaderGroupCreateInfoKHR.calloc(groupCount, stack);
            for (int g = 0; g < raygenCount; g++) {
                groups.get(g).sType$Default().type(VK_RAY_TRACING_SHADER_GROUP_TYPE_GENERAL_KHR)
                        .generalShader(g).closestHitShader(VK_SHADER_UNUSED_KHR).anyHitShader(VK_SHADER_UNUSED_KHR).intersectionShader(VK_SHADER_UNUSED_KHR);
            }
            for (int m = 0; m < missCount; m++) {
                groups.get(raygenCount + m).sType$Default().type(VK_RAY_TRACING_SHADER_GROUP_TYPE_GENERAL_KHR)
                        .generalShader(raygenCount + m).closestHitShader(VK_SHADER_UNUSED_KHR).anyHitShader(VK_SHADER_UNUSED_KHR).intersectionShader(VK_SHADER_UNUSED_KHR);
            }
            for (int h = 0; h < hitGroupCount; h++) {
                boolean shadowGroup = hitGroupIsShadow(h);
                int groupClosestHit = shadowGroup ? VK_SHADER_UNUSED_KHR : chitStage;
                int groupAnyHit = VK_SHADER_UNUSED_KHR;
                if (hitGroupUsesAnyHit(h)) {
                    int candidate = shadowGroup ? shadowAhitStage : ahitStage;
                    if (candidate >= 0) {
                        groupAnyHit = candidate;
                    }
                }
                groups.get(hitGroupIdx + h).sType$Default().type(VK_RAY_TRACING_SHADER_GROUP_TYPE_TRIANGLES_HIT_GROUP_KHR)
                        .generalShader(VK_SHADER_UNUSED_KHR).closestHitShader(groupClosestHit)
                        .anyHitShader(groupAnyHit)
                        .intersectionShader(VK_SHADER_UNUSED_KHR);
            }

            VkRayTracingPipelineCreateInfoKHR.Buffer rtpci = VkRayTracingPipelineCreateInfoKHR.calloc(1, stack);
            // Depth 1: secondary shadow/visibility rays are issued sequentially from raygen (not
            // nested in closest-hit), so each traceRayEXT is depth 1 — no recursion budget needed.
            rtpci.get(0).sType$Default().pStages(stages).pGroups(groups).maxPipelineRayRecursionDepth(1).layout(layout);
            if (RtDeviceBringup.ommEnabled()) {
                rtpci.get(0).flags(VK_PIPELINE_CREATE_RAY_TRACING_OPACITY_MICROMAP_BIT_EXT);
            }
            LongBuffer pPipeline = stack.mallocLong(1);
            check(vkCreateRayTracingPipelinesKHR(vk, VK10.VK_NULL_HANDLE, VK10.VK_NULL_HANDLE, rtpci, null, pPipeline),
                    "vkCreateRayTracingPipelinesKHR");
            pipeline = pPipeline.get(0);
            RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_PIPELINE, pipeline, label);

            // SBT: one record per group. Over-align the stride so every region start is base-aligned and
            // every individual record satisfies shaderGroupHandleAlignment.
            int handleSize = ctx.shaderGroupHandleSize();
            ByteBuffer handles = stack.malloc(groupCount * handleSize);
            check(vkGetRayTracingShaderGroupHandlesKHR(vk, pipeline, 0, groupCount, handles), "vkGetRayTracingShaderGroupHandlesKHR");
            long stride = align(handleSize,
                    Math.max(ctx.shaderGroupBaseAlignment(), ctx.shaderGroupHandleAlignment()));
            if (stride > Integer.toUnsignedLong(ctx.maxShaderGroupStride())) {
                throw new UnsupportedOperationException("SBT stride " + stride + " exceeds maxShaderGroupStride "
                        + Integer.toUnsignedLong(ctx.maxShaderGroupStride()));
            }
            sbt = ctx.createAlignedBuffer(stride * groupCount,
                    VK_BUFFER_USAGE_SHADER_BINDING_TABLE_BIT_KHR, true,
                    label + " shader binding table", ctx.shaderGroupBaseAlignment());
            for (int g = 0; g < groupCount; g++) {
                MemoryUtil.memCopy(MemoryUtil.memAddress(handles) + (long) g * handleSize, sbt.mapped + g * stride, handleSize);
            }
            sbt.flush();
            success = true;
            return new ShaderProgram(pipeline, sbt, stride, raygenCount, missCount, hitGroupCount);
        } finally {
            for (long module : modules) {
                if (module != 0L) VK10.vkDestroyShaderModule(vk, module, null);
            }
            if (!success) {
                if (sbt != null) sbt.destroy();
                if (pipeline != 0L) VK10.vkDestroyPipeline(vk, pipeline, null);
            }
        }
    }

    static boolean hitGroupIsShadow(int relativeHitGroup) {
        if (relativeHitGroup < RtAccel.SBT_ENTITY_OFFSET) {
            return (relativeHitGroup / RtAccel.TERRAIN_BUCKETS) == RtAccel.SBT_RAY_SHADOW;
        }
        return ((relativeHitGroup - RtAccel.SBT_ENTITY_OFFSET) / RtAccel.TERRAIN_BUCKETS) == RtAccel.SBT_RAY_SHADOW;
    }

    static boolean hitGroupUsesAnyHit(int relativeHitGroup) {
        if (relativeHitGroup < RtAccel.SBT_ENTITY_OFFSET) {
            int rayType = relativeHitGroup / RtAccel.TERRAIN_BUCKETS;
            int bucket = relativeHitGroup % RtAccel.TERRAIN_BUCKETS;
            if (rayType == RtAccel.SBT_RAY_RADIANCE) {
                return bucket == RtAccel.BUCKET_CUTOUT;
            }
            return bucket != RtAccel.BUCKET_SOLID;
        }
        int entityBucket = (relativeHitGroup - RtAccel.SBT_ENTITY_OFFSET) % RtAccel.TERRAIN_BUCKETS;
        return entityBucket == RtAccel.ENTITY_BUCKET_ANY_HIT;
    }

    /** Bind a new TLAS and WorldPush UBO slot after the descriptor ring slot's prior use completes. */
    public void setTlas(long tlas, long worldPushBuffer, long worldPushSize, long firstDepthView, long firstMotionView,
                        long fgMotionView,
                        RtGpuExecutor.GraphicsUse graphicsUse,
                        RtGpuExecutor.GraphicsUseWaiter graphicsUseWaiter) {
        currentSet = (currentSet + 1) % RING;
        RtGpuExecutor.TrackedGraphicsUse slotUse = descriptorSetUses[currentSet];
        graphicsUseWaiter.await(slotUse);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkWriteDescriptorSetAccelerationStructureKHR asWrite = VkWriteDescriptorSetAccelerationStructureKHR.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET_ACCELERATION_STRUCTURE_KHR).pAccelerationStructures(stack.longs(tlas));
            VkDescriptorBufferInfo.Buffer uboInfo = VkDescriptorBufferInfo.calloc(1, stack);
            uboInfo.get(0).buffer(worldPushBuffer).offset(0L).range(worldPushSize);
            VkDescriptorImageInfo.Buffer firstDepth = VkDescriptorImageInfo.calloc(1, stack);
            firstDepth.get(0).imageView(firstDepthView).imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);
            VkDescriptorImageInfo.Buffer firstMotion = VkDescriptorImageInfo.calloc(1, stack);
            firstMotion.get(0).imageView(firstMotionView).imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);
            VkDescriptorImageInfo.Buffer fgMotion = VkDescriptorImageInfo.calloc(1, stack);
            fgMotion.get(0).imageView(fgMotionView).imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);
            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(5, stack);
            write.get(0).sType$Default().pNext(asWrite.address()).dstSet(descriptorSets[currentSet]).dstBinding(0)
                    .descriptorCount(1).descriptorType(VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR);
            write.get(1).sType$Default().dstSet(descriptorSets[currentSet]).dstBinding(WORLD_PUSH_BINDING)
                    .descriptorCount(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).pBufferInfo(uboInfo);
            write.get(2).sType$Default().dstSet(descriptorSets[currentSet]).dstBinding(FIRST_INTERFACE_DEPTH_BINDING)
                    .descriptorCount(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(firstDepth);
            write.get(3).sType$Default().dstSet(descriptorSets[currentSet]).dstBinding(FIRST_INTERFACE_MOTION_BINDING)
                    .descriptorCount(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(firstMotion);
            write.get(4).sType$Default().dstSet(descriptorSets[currentSet]).dstBinding(FG_MOTION_BINDING)
                    .descriptorCount(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(fgMotion);
            VK10.vkUpdateDescriptorSets(ctx.vk(), write, null);
        }
        slotUse.mark(graphicsUse);
    }

    /** Write the storage image into every ring slot (set once at init / on resize, when idle). */
    public void setStorageImage(long imageView) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorImageInfo.Buffer imgInfo = VkDescriptorImageInfo.calloc(1, stack);
            imgInfo.get(0).imageView(imageView).imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);
            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(RING, stack);
            for (int i = 0; i < RING; i++) {
                write.get(i).sType$Default().dstSet(descriptorSets[i]).dstBinding(1)
                        .descriptorCount(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(imgInfo);
            }
            VK10.vkUpdateDescriptorSets(ctx.vk(), write, null);
        }
    }

    /** Write a guide image into its binding across every ring slot. */
    public void setExtraStorageImage(int slot, long imageView) {
        if (slot < 0 || slot >= GUIDE_COUNT) throw new IllegalArgumentException("guide slot " + slot);
        setSharedStorageImage(slot == GUIDE_COUNT - 1 ? DISOCCLUSION_BINDING : FIRST_GUIDE_BINDING + slot, imageView);
    }

    public void setWaterGlints(long imageView, long historyImageView) {
        setSharedStorageImage(WATER_GLINT_BINDING, imageView);
        setSharedStorageImage(WATER_GLINT_HISTORY_BINDING, historyImageView);
    }

    private void setSharedStorageImage(int binding, long imageView) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorImageInfo.Buffer imgInfo = VkDescriptorImageInfo.calloc(1, stack);
            imgInfo.get(0).imageView(imageView).imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);
            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(RING, stack);
            for (int i = 0; i < RING; i++) {
                write.get(i).sType$Default().dstSet(descriptorSets[i]).dstBinding(binding)
                        .descriptorCount(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).pImageInfo(imgInfo);
            }
            VK10.vkUpdateDescriptorSets(ctx.vk(), write, null);
        }
    }

    /** Bind the block albedo atlas into every ring slot. */
    public void setBlockAlbedoAtlas(long imageView, long sampler) {
        writeAtlasBinding(2, imageView, sampler);
    }

    /** Bind the vanilla celestials atlas (sun + moon phases), sampled by world.rmiss for the discs. */
    public void setSkyAtlas(long imageView, long sampler) {
        writeAtlasBinding(SKY_ATLAS_BINDING, imageView, sampler);
        waves.ensureReady(ctx);
        writeAtlasBinding(WAVE_FIELD_BINDING, waves.image.view, waves.sampler);
    }

    /** Bind the precomputed 256x96 atmospheric Sky-View LUT sampled by world.rmiss. */
    public void setSkyLut(long imageView, long sampler) {
        writeAtlasBinding(SKY_LUT_BINDING, imageView, sampler);
    }

    private void writeAtlasBinding(int binding, long imageView, long sampler) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorImageInfo.Buffer info = VkDescriptorImageInfo.calloc(1, stack);
            info.get(0).sampler(sampler).imageView(imageView).imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);
            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(RING, stack);
            for (int i = 0; i < RING; i++) {
                write.get(i).sType$Default().dstSet(descriptorSets[i]).dstBinding(binding)
                        .descriptorCount(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).pImageInfo(info);
            }
            VK10.vkUpdateDescriptorSets(ctx.vk(), write, null);
        }
    }

    /** Append or initialize one entity-albedo slot. Existing slots never change while frames are in flight. */
    public void setEntityAlbedoTexture(int slot, long imageView, long sampler) {
        setBindlessTexture(ENTITY_ALBEDO_BINDING, slot, imageView, sampler);
    }

    /** Bind one compact canonical page bundle at a resource-epoch boundary. */
    public void setMaterialPage(int page, long surface0View, long normalAoView, long surface1View,
                                long sampler) {
        setBindlessTexture(MATERIAL_SURFACE0_BINDING, page, surface0View, sampler);
        setBindlessTexture(MATERIAL_NORMAL_AO_BINDING, page, normalAoView, sampler);
        setBindlessTexture(MATERIAL_SURFACE1_BINDING, page, surface1View, sampler);
    }

    private void setBindlessTexture(int binding, int slot, long imageView, long sampler) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorImageInfo.Buffer info = VkDescriptorImageInfo.calloc(1, stack);
            info.get(0).sampler(sampler).imageView(imageView).imageLayout(VK10.VK_IMAGE_LAYOUT_GENERAL);
            VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack);
            write.get(0).sType$Default().dstSet(bindlessSet).dstBinding(binding).dstArrayElement(slot)
                    .descriptorCount(1).descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).pImageInfo(info);
            VK10.vkUpdateDescriptorSets(ctx.vk(), write, null);
        }
    }

    /** True if this pipeline was created with a bindless entity-texture set. */
    public boolean hasBindless() {
        return bindlessSet != 0L;
    }

    /** Select the program for this frame and a single raygen record for this pass. */
    public void trace(VkCommandBuffer cmd, int width, int height, ByteBuffer pushConstants, int raygenIndex,
                      Variant variant, long cloudSet, long nativeSet) {
        trace(cmd, width, height, pushConstants, raygenIndex, variant, false, cloudSet, nativeSet);
    }

    /** Select the program for this frame and a single raygen record for this pass. */
    public void trace(VkCommandBuffer cmd, int width, int height, ByteBuffer pushConstants, int raygenIndex,
                      Variant variant, boolean psr, long cloudSet, long nativeSet) {
        if (destroyed) throw new IllegalStateException("pipeline is destroyed");
        boolean bindDistantSurface = variant.usesDistantSurface() && nativeDescriptorLayout != 0L;
        if (bindDistantSurface && nativeSet == 0L) {
            throw new IllegalArgumentException("native surface descriptor missing");
        }
        ShaderProgram program = programs.get(new ProgramKey(variant, psr));
        boolean volumetricClouds = variant.volumeClouds();
        if (program == null || (volumetricClouds && cloudSet == 0L)) {
            throw new IllegalStateException("world program and descriptors must be ready before trace: " + variant);
        }
        int raygenCount = program.raygenCount();
        if (raygenIndex < 0 || raygenIndex >= raygenCount) {
            throw new IllegalArgumentException("raygen index " + raygenIndex + " out of range [0, " + raygenCount + ")");
        }
        try (MemoryStack stack = MemoryStack.stackPush(); RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "trace rays")) {
            VK10.vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_RAY_TRACING_KHR, program.pipeline());
            LongBuffer boundSets = volumetricClouds
                    ? stack.longs(descriptorSets[currentSet], bindlessSet, cloudSet)
                    : bindlessSet != 0L ? stack.longs(descriptorSets[currentSet], bindlessSet)
                    : stack.longs(descriptorSets[currentSet]);
            VK10.vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_RAY_TRACING_KHR, pipelineLayout, 0, boundSets, null);
            if (bindDistantSurface) {
                VK10.vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_RAY_TRACING_KHR, pipelineLayout, 3,
                        stack.longs(nativeSet), null);
            }
            if (pushConstants != null && pushConstantSize > 0) {
                VK10.vkCmdPushConstants(cmd, pipelineLayout, pushConstantStages, 0, pushConstants);
            }
            // The raygen region must name exactly one record (size == stride), so selecting a pass is a
            // matter of which record it points at.
            long sbtAddress = program.sbt().deviceAddress;
            long stride = program.stride();
            int missCount = program.missCount();
            VkStridedDeviceAddressRegionKHR raygen = VkStridedDeviceAddressRegionKHR.calloc(stack)
                    .deviceAddress(sbtAddress + raygenIndex * stride).stride(stride).size(stride);
            VkStridedDeviceAddressRegionKHR miss = VkStridedDeviceAddressRegionKHR.calloc(stack)
                    .deviceAddress(sbtAddress + raygenCount * stride).stride(stride).size(missCount * stride);
            VkStridedDeviceAddressRegionKHR hit = VkStridedDeviceAddressRegionKHR.calloc(stack)
                    .deviceAddress(sbtAddress + (raygenCount + missCount) * stride).stride(stride)
                    .size(program.hitGroupCount() * stride);
            VkStridedDeviceAddressRegionKHR callable = VkStridedDeviceAddressRegionKHR.calloc(stack);
            vkCmdTraceRaysKHR(cmd, raygen, miss, hit, callable, width, height, 1);
        }
    }

    /** Dispatch a 1D compacted indirect raygen pass on the main world program (complex bucket). */
    public void traceIndirect(VkCommandBuffer cmd, long indirectDeviceAddress, ByteBuffer pushConstants, int raygenIndex,
                              Variant variant, boolean psr, long cloudSet, long nativeSet) {
        if (destroyed) throw new IllegalStateException("pipeline is destroyed");
        ShaderProgram program = programs.get(new ProgramKey(variant, psr));
        if (program == null) {
            throw new IllegalStateException("world program must be ready before traceIndirect: " + variant);
        }
        traceProgramIndirect(cmd, program, indirectDeviceAddress, pushConstants, raygenIndex, variant,
                cloudSet, nativeSet, "trace rays indirect (complex)");
    }

    /** Dispatch a 1D compacted indirect raygen pass on the lean bounce/sky program (0 = bounce, 1 = sky). */
    public void traceBounceIndirect(VkCommandBuffer cmd, long indirectDeviceAddress, ByteBuffer pushConstants, int raygenIndex,
                                    Variant variant, long cloudSet, long nativeSet) {
        if (destroyed) throw new IllegalStateException("pipeline is destroyed");
        ShaderProgram program = bouncePrograms[variant.bounceSlot()];
        if (program == null) {
            throw new IllegalStateException("world bounce program must be ready before traceBounceIndirect: " + variant);
        }
        traceProgramIndirect(cmd, program, indirectDeviceAddress, pushConstants, raygenIndex, variant,
                cloudSet, nativeSet, raygenIndex == 0 ? "trace rays indirect (bounce)" : "trace rays indirect (sky)");
    }

    private void traceProgramIndirect(VkCommandBuffer cmd, ShaderProgram program, long indirectDeviceAddress,
                                      ByteBuffer pushConstants, int raygenIndex, Variant variant,
                                      long cloudSet, long nativeSet, String label) {
        boolean bindDistantSurface = variant.usesDistantSurface() && nativeDescriptorLayout != 0L;
        if (bindDistantSurface && nativeSet == 0L) {
            throw new IllegalArgumentException("native surface descriptor missing");
        }
        boolean volumetricClouds = variant.volumeClouds();
        if (volumetricClouds && cloudSet == 0L) {
            throw new IllegalStateException("cloud descriptor missing for traceIndirect: " + variant);
        }
        int raygenCount = program.raygenCount();
        if (raygenIndex < 0 || raygenIndex >= raygenCount) {
            throw new IllegalArgumentException("raygen index " + raygenIndex + " out of range [0, " + raygenCount + ")");
        }
        if (indirectDeviceAddress == 0L) {
            throw new IllegalArgumentException("indirectDeviceAddress is 0");
        }
        try (MemoryStack stack = MemoryStack.stackPush(); RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, label)) {
            VK10.vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_RAY_TRACING_KHR, program.pipeline());
            LongBuffer boundSets = volumetricClouds
                    ? stack.longs(descriptorSets[currentSet], bindlessSet, cloudSet)
                    : bindlessSet != 0L ? stack.longs(descriptorSets[currentSet], bindlessSet)
                    : stack.longs(descriptorSets[currentSet]);
            VK10.vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_RAY_TRACING_KHR, pipelineLayout, 0, boundSets, null);
            if (bindDistantSurface) {
                VK10.vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_RAY_TRACING_KHR, pipelineLayout, 3,
                        stack.longs(nativeSet), null);
            }
            if (pushConstants != null && pushConstantSize > 0) {
                VK10.vkCmdPushConstants(cmd, pipelineLayout, pushConstantStages, 0, pushConstants);
            }
            long sbtAddress = program.sbt().deviceAddress;
            long stride = program.stride();
            int missCount = program.missCount();
            VkStridedDeviceAddressRegionKHR raygen = VkStridedDeviceAddressRegionKHR.calloc(stack)
                    .deviceAddress(sbtAddress + raygenIndex * stride).stride(stride).size(stride);
            VkStridedDeviceAddressRegionKHR miss = VkStridedDeviceAddressRegionKHR.calloc(stack)
                    .deviceAddress(sbtAddress + raygenCount * stride).stride(stride).size(missCount * stride);
            VkStridedDeviceAddressRegionKHR hit = VkStridedDeviceAddressRegionKHR.calloc(stack)
                    .deviceAddress(sbtAddress + (raygenCount + missCount) * stride).stride(stride)
                    .size(program.hitGroupCount() * stride);
            VkStridedDeviceAddressRegionKHR callable = VkStridedDeviceAddressRegionKHR.calloc(stack);
            vkCmdTraceRaysIndirectKHR(cmd, raygen, miss, hit, callable, indirectDeviceAddress);
        }
    }

    /**
     * Dispatch Pass B1 (Wavefront Direct Lighting Compute + inline RayQuery shadows), reusing the
     * active world descriptor sets and push constants with zero extra allocations.
     */
    public void dispatchDirect(VkCommandBuffer cmd, int width, int height, ByteBuffer pushConstants,
                               boolean nearOnly, boolean volumeClouds, long cloudSet) {
        if (destroyed) throw new IllegalStateException("pipeline is destroyed");
        if (volumeClouds && (cloudDescriptorLayout == 0L || cloudSet == 0L)) {
            throw new IllegalStateException("cloud descriptor missing for direct volume compute");
        }
        long computePipeline = ensureDirectPipeline(nearOnly, volumeClouds);
        String label = nearOnly
                ? (volumeClouds ? "world direct near volume compute" : "world direct near compute")
                : (volumeClouds ? "world direct volume compute" : "world direct compute");
        try (MemoryStack stack = MemoryStack.stackPush();
             RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, label)) {
            VK10.vkCmdBindPipeline(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, computePipeline);
            LongBuffer boundSets = volumeClouds
                    ? stack.longs(descriptorSets[currentSet], bindlessSet, cloudSet)
                    : bindlessSet != 0L ? stack.longs(descriptorSets[currentSet], bindlessSet)
                    : stack.longs(descriptorSets[currentSet]);
            VK10.vkCmdBindDescriptorSets(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0, boundSets, null);
            if (pushConstants != null && pushConstantSize > 0) {
                VK10.vkCmdPushConstants(cmd, pipelineLayout, pushConstantStages, 0, pushConstants);
            }
            VK10.vkCmdDispatch(cmd, (width + 7) / 8, (height + 7) / 8, 1);
        }
    }

    private long ensureDirectPipeline(boolean nearOnly, boolean volumeClouds) {
        int slot = (nearOnly ? 2 : 0) | (volumeClouds ? 1 : 0);
        long existing = directPipelines[slot];
        if (existing != 0L) {
            return existing;
        }
        VkDevice vk = ctx.vk();
        String shaderName = switch (slot) {
            case 0 -> "world_direct.comp.spv";
            case 1 -> "world_direct_volume.comp.spv";
            case 2 -> "world_direct_near.comp.spv";
            default -> "world_direct_near_volume.comp.spv";
        };
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long module = loadModule(vk, stack, shaderName);
            try {
                VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack)
                        .sType$Default().stage(VK10.VK_SHADER_STAGE_COMPUTE_BIT)
                        .module(module).pName(stack.UTF8("main"));
                VkComputePipelineCreateInfo.Buffer cpci = VkComputePipelineCreateInfo.calloc(1, stack);
                cpci.get(0).sType$Default().stage(stage).layout(pipelineLayout);
                LongBuffer p = stack.mallocLong(1);
                check(VK10.vkCreateComputePipelines(vk, VK10.VK_NULL_HANDLE, cpci, null, p),
                        "vkCreateComputePipelines(" + shaderName + ")");
                long created = p.get(0);
                RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_PIPELINE, created, shaderName);
                directPipelines[slot] = created;
                return created;
            } finally {
                VK10.vkDestroyShaderModule(vk, module, null);
            }
        }
    }

    public void dispatchHpWaterHeights(VkCommandBuffer cmd, ByteBuffer pushConstants) {
        if (destroyed) throw new IllegalStateException("pipeline is destroyed");
        if (hpWaterHeightPipeline == 0L) {
            hpWaterHeightPipeline = createWaterCompute("hpwater_height.comp.spv");
        }
        dispatchWater(cmd, pushConstants, hpWaterHeightPipeline, "HPWater shared mesh heights",
                RtHpWater.HEIGHT_SIZE, RtHpWater.HEIGHT_SIZE);
    }

    public void dispatchHpWaterCaustics(VkCommandBuffer cmd, ByteBuffer pushConstants) {
        if (destroyed) throw new IllegalStateException("pipeline is destroyed");
        if (hpWaterCausticPipeline == 0L) {
            hpWaterCausticPipeline = createWaterCompute("hpwater_caustic.comp.spv");
        }
        dispatchWater(cmd, pushConstants, hpWaterCausticPipeline, "HPWater photon caustics",
                RtHpWater.ATLAS_WIDTH, RtHpWater.ATLAS_HEIGHT);
    }

    private void dispatchWater(VkCommandBuffer cmd, ByteBuffer pushConstants, long computePipeline,
                               String label, int width, int height) {
        try (MemoryStack stack = MemoryStack.stackPush();
             RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, label)) {
            VK10.vkCmdBindPipeline(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, computePipeline);
            LongBuffer boundSets = bindlessSet != 0L
                    ? stack.longs(descriptorSets[currentSet], bindlessSet)
                    : stack.longs(descriptorSets[currentSet]);
            VK10.vkCmdBindDescriptorSets(cmd, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, pipelineLayout, 0, boundSets, null);
            if (pushConstants != null && pushConstantSize > 0) {
                VK10.vkCmdPushConstants(cmd, pipelineLayout, pushConstantStages, 0, pushConstants);
            }
            VK10.vkCmdDispatch(cmd, width / 16, height / 16, 1);
        }
    }

    private long createWaterCompute(String shaderName) {
        VkDevice vk = ctx.vk();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long module = loadModule(vk, stack, shaderName);
            try {
                VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack)
                        .sType$Default().stage(VK10.VK_SHADER_STAGE_COMPUTE_BIT)
                        .module(module).pName(stack.UTF8("main"));
                VkComputePipelineCreateInfo.Buffer cpci = VkComputePipelineCreateInfo.calloc(1, stack);
                cpci.get(0).sType$Default().stage(stage).layout(pipelineLayout);
                LongBuffer p = stack.mallocLong(1);
                check(VK10.vkCreateComputePipelines(vk, VK10.VK_NULL_HANDLE, cpci, null, p),
                        "vkCreateComputePipelines(" + shaderName + ")");
                long created = p.get(0);
                RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_PIPELINE, created, shaderName);
                return created;
            } finally {
                VK10.vkDestroyShaderModule(vk, module, null);
            }
        }
    }

    public void destroy() {
        if (destroyed) {
            return;
        }
        VkDevice vk = ctx.vk();
        if (hpWaterHeightPipeline != 0L) {
            VK10.vkDestroyPipeline(vk, hpWaterHeightPipeline, null);
            hpWaterHeightPipeline = 0L;
        }
        if (hpWaterCausticPipeline != 0L) {
            VK10.vkDestroyPipeline(vk, hpWaterCausticPipeline, null);
            hpWaterCausticPipeline = 0L;
        }
        for (int i = 0; i < directPipelines.length; i++) {
            if (directPipelines[i] != 0L) {
                VK10.vkDestroyPipeline(vk, directPipelines[i], null);
                directPipelines[i] = 0L;
            }
        }
        for (int i = 0; i < bouncePrograms.length; i++) {
            if (bouncePrograms[i] != null) {
                bouncePrograms[i].sbt().destroy();
                VK10.vkDestroyPipeline(vk, bouncePrograms[i].pipeline(), null);
                bouncePrograms[i] = null;
            }
        }
        for (ShaderProgram program : programs.values()) {
            program.sbt().destroy();
            VK10.vkDestroyPipeline(vk, program.pipeline(), null);
        }
        programs.clear();
        VK10.vkDestroyPipelineLayout(vk, pipelineLayout, null);
        VK10.vkDestroyDescriptorPool(vk, descriptorPool, null);
        waves.destroy(ctx);
        VK10.vkDestroyDescriptorSetLayout(vk, descriptorSetLayout, null);
        if (bindlessPool != 0L) {
            VK10.vkDestroyDescriptorPool(vk, bindlessPool, null);
        }
        if (bindlessLayout != 0L) {
            VK10.vkDestroyDescriptorSetLayout(vk, bindlessLayout, null);
        }
        destroyed = true;
    }

    private static long align(long v, long a) {
        return (v + a - 1) & ~(a - 1);
    }

    private static long loadModule(VkDevice vk, MemoryStack stack, String name) {
        byte[] bytes;
        try (InputStream in = RtPipeline.class.getResourceAsStream(SHADER_DIR + name)) {
            if (in == null) {
                throw new IllegalStateException("missing SPIR-V resource: " + SHADER_DIR + name);
            }
            bytes = in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("failed to read SPIR-V resource: " + SHADER_DIR + name, e);
        }
        ByteBuffer code = MemoryUtil.memAlloc(bytes.length).put(bytes);
        code.flip();
        try {
            VkShaderModuleCreateInfo smci = VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(code);
            LongBuffer pModule = stack.mallocLong(1);
            check(VK10.vkCreateShaderModule(vk, smci, null, pModule), "vkCreateShaderModule(" + name + ")");
            return pModule.get(0);
        } finally {
            MemoryUtil.memFree(code);
        }
    }
}
