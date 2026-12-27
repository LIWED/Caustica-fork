package dev.comfyfluffy.caustica.rt;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTextureView;
import dev.comfyfluffy.caustica.CausticaConfig;
import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.compat.dh.DistantHorizonsCompat;
import dev.comfyfluffy.caustica.compat.dh.FarTerrainSource;
import dev.comfyfluffy.caustica.compat.dh.DistantLodBridge;
import dev.comfyfluffy.caustica.compat.dh.LodMeshSource;
import dev.comfyfluffy.caustica.client.CausticaJitter;
import dev.comfyfluffy.caustica.mixin.CommandEncoderAccessor;
import dev.comfyfluffy.caustica.mixin.ClientLevelInvoker;
import dev.comfyfluffy.caustica.rt.gen.WorldPushConstantsData;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.BreakEntry;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float2;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float3;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float4;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Int4;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.core.BlockPos;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.MoonPhase;
import net.minecraft.world.level.material.FluidState;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.KHRRayTracingPipeline;
import org.lwjgl.vulkan.KHRSynchronization2;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkImageBlit;
import org.lwjgl.vulkan.VkImageCopy;
import org.lwjgl.vulkan.VkImageMemoryBarrier2;
import org.lwjgl.vulkan.VkMemoryBarrier;
import org.lwjgl.vulkan.VkMemoryBarrier2;
import org.lwjgl.vulkan.VkSamplerCreateInfo;

import dev.comfyfluffy.caustica.rt.accel.RtAccel;
import dev.comfyfluffy.caustica.rt.accel.RtBuffer;
import dev.comfyfluffy.caustica.rt.accel.RtImage;
import dev.comfyfluffy.caustica.rt.entity.RtEntities;
import dev.comfyfluffy.caustica.rt.entity.RtEntityTextures;
import dev.comfyfluffy.caustica.rt.material.RtBlockMaterials;
import dev.comfyfluffy.caustica.rt.material.RtEmissionSemantics;
import dev.comfyfluffy.caustica.rt.material.RtMaterialOverrides;
import dev.comfyfluffy.caustica.rt.material.RtMaterialRegistry;
import dev.comfyfluffy.caustica.rt.material.RtParallax;
import dev.comfyfluffy.caustica.rt.pipeline.RtDisplayPipeline;
import dev.comfyfluffy.caustica.rt.pipeline.RtDlssFg;
import dev.comfyfluffy.caustica.rt.pipeline.RtDlssRr;
import dev.comfyfluffy.caustica.rt.overlay.RtWorldOverlay;
import dev.comfyfluffy.caustica.rt.pipeline.RtHdrCompositePipeline;
import dev.comfyfluffy.caustica.rt.pipeline.RtSdrPresentPipeline;
import dev.comfyfluffy.caustica.rt.pipeline.RtExposure;
import dev.comfyfluffy.caustica.rt.pipeline.RtPipeline;
import dev.comfyfluffy.caustica.rt.terrain.RtTerrain;
import dev.comfyfluffy.caustica.rt.terrain.RtRainExposure;
import dev.comfyfluffy.caustica.rt.terrain.RtFogExposure;
import dev.comfyfluffy.caustica.rt.terrain.RtFogExposureField;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

/**
 * On-screen composite. Each frame, ray-trace into a render-res storage image (+ guide buffers), use
 * DLSS Ray Reconstruction to denoise and upscale it to display res, write that into a storage-capable
 * copy of the world color, and copy the result back to the world target at the
 * end-of-world seam. Gated by {@code -Dcaustica.rt=true}.
 *
 * <p>The path tracer and its guide buffers run at the configured render scale of display res with a per-frame
 * sub-pixel camera jitter; DLSS-RR ({@link RtDlssRr}) reconstructs the display-res image. With RR
 * disabled the trace runs at 1:1 and a linear blit stands in for the upscale (a raw, noisy reference).
 *
 * <p>Traces the extracted {@link RtTerrain} with perspective camera rays (camera matrices captured
 * each frame via {@link #captureFrame}); writes nothing until terrain is available.
 * Pipelines/SBT/descriptors are built once; sized images rebuilt on resize.
 */
public final class RtComposite {
    public static final RtComposite INSTANCE = new RtComposite();
    private static final boolean DH_INSTALLED = FabricLoader.getInstance().isModLoaded("distanthorizons");
    private static final boolean FORCE_GENERAL_WORLD_SHADERS = Boolean.getBoolean("caustica.rt.forceGeneralWorldShaders");
    // Kept byte-for-byte equivalent to world.rmiss.slang; the atmospheric contract checks both sides.
    public static boolean enabled() {
        return CausticaConfig.Rt.ENABLED.value();
    }

    // WorldPushData and its serializer are generated from Slang's reflected Std430DataLayout. Java never
    // owns or calculates a shader byte offset, struct size, array stride, or fixed-array capacity.
    private static final int WORLD_PUSH_SIZE = WorldPushData.BYTE_SIZE;
    private static final int FIRST_INTERFACE_GUIDES_FLAG = 1 << 3;
    // Real inline push constants (fast constant-bank reads), separate from the WorldPush BDA ring above.
    // Hot addresses/frameIndex and raygen's debugView avoid unnecessary global-memory dereferences;
    // WorldPushConstantsData is generated from the same Slang module and owns this second ABI as well.
    private static final long PATH_RECORD_BYTES = 48L;
    private static final long PRIMARY_HIT_RECORD_BYTES = 48L;
    static final int COMPACT_INDIRECT_FLAG = 1 << 30;
    static final long COMPACT_HEADER_BYTES = 64L;
    static final long COMPACT_CMD_BOUNCE_OFFSET = 0L;
    static final long COMPACT_CMD_SKY_OFFSET = 16L;
    static final long COMPACT_CMD_COMPLEX_OFFSET = 32L;
    static final long COMPACT_CMD_WATER_GLINT_OFFSET = 48L;

    static long compactHeaderOffset(long pixelRecords) {
        long raw = Math.multiplyExact(pixelRecords, PRIMARY_HIT_RECORD_BYTES);
        return (raw + 63L) & ~63L;
    }

    static long compactListStride(long pixelRecords) {
        long raw = Math.multiplyExact(pixelRecords, 4L);
        return (raw + 63L) & ~63L;
    }

    static long primaryHitBufferTotalBytes(long pixelRecords) {
        long headerEnd = Math.addExact(compactHeaderOffset(pixelRecords), COMPACT_HEADER_BYTES);
        return Math.addExact(headerEnd, Math.multiplyExact(compactListStride(pixelRecords), 3L));
    }
    private static int debugView() {
        return CausticaConfig.Rt.Composite.DEBUG_VIEW.value();
    }

    private static int spp() {
        return RtIndoorDiag.INSTANCE.resolveSpp(CausticaConfig.Rt.Composite.SPP.value());
    }

    private static int maxBounces() {
        return RtIndoorDiag.INSTANCE.resolveMaxBounces(CausticaConfig.Rt.Composite.MAX_BOUNCES.value());
    }

    private static boolean waterWaves() {
        return CausticaConfig.Rt.Composite.WATER_WAVES.value();
    }

    private static float waterWaveStrength() {
        return CausticaConfig.Rt.Composite.WATER_WAVE_STRENGTH.value();
    }

    private static boolean waterFog() {
        return CausticaConfig.Rt.Composite.WATER_FOG.value();
    }

    private static float waterFogStrength() {
        return CausticaConfig.Rt.Composite.WATER_FOG_STRENGTH.value();
    }

    private static float waterTransparency() {
        return CausticaConfig.Rt.Composite.WATER_TRANSPARENCY.value();
    }

    private static boolean airFog() {
        return CausticaConfig.Rt.Composite.AIR_FOG.value();
    }

    private static float airFogStrength() {
        return CausticaConfig.Rt.Composite.AIR_FOG_STRENGTH.value();
    }

    private static boolean volumetricLight() {
        return CausticaConfig.Rt.Composite.VOLUMETRIC_LIGHT.value();
    }

    private static float volumetricAbsorption() {
        return CausticaConfig.Rt.Composite.VOLUMETRIC_ABSORPTION.value();
    }

    // Finite sun/moon angular sizes let NEE shadow rays sample the light disk (soft, contact-hardening
    // penumbrae). Radii in degrees; the real sun/moon are ~0.27°, but a touch larger reads pleasantly.
    private static final int WATER_ANCHOR_MASK = 4095;
    private static final Identifier SUN_ID = Identifier.withDefaultNamespace("sun");
    private static final Identifier[] MOON_IDS = createMoonIds();
    // Celestial rotation axis (the pole the sun/moon arc about): perpendicular to the east-west arc,
    // tilted by SUN_NOON_SOUTH_TILT. Pushed so the sky shader can build the sun/moon square's tangent
    // frame (right = travel direction) and wheel the starfield. = normalize(noonDir x sunriseDir).
    // Signs of the primary-ray sample offset. RR receives the opposite projection/image
    // displacement; changing the Halton orientation alone is not a jitter-convention fix.
    private static float jitterSignX() {
        return CausticaConfig.Rt.Composite.JITTER_SIGN_X.value();
    }

    private static float jitterSignY() {
        return CausticaConfig.Rt.Composite.JITTER_SIGN_Y.value();
    }

    private static float sunNoonTilt() {
        return CausticaConfig.Rt.Composite.SUN_NOON_SOUTH_TILT.value();
    }

    private static float sunNoonY() {
        return Mth.cos(sunNoonTilt());
    }

    private static float sunNoonZ() {
        return Mth.sin(sunNoonTilt());
    }

    private static float celestialAxisY() {
        return -sunNoonZ();
    }

    private static float celestialAxisZ() {
        return sunNoonY();
    }

    // Monotonic per-composite frame counter used for cache eviction, shader sampling, and diagnostics.
    private static volatile long frameCounter;

    public static long frameCounter() {
        return frameCounter;
    }

    private RtPipeline worldPipeline;
    private RtPipeline.Variant lastWorldVariant;
    private boolean lastWorldPsr;
    private boolean lastDistantEnabled;
    private boolean lastDistantRaysRequested;
    private final RtNativeSurface nativeSurface=new RtNativeSurface();
    private final dev.comfyfluffy.caustica.rt.pipeline.RtCloudVolume cloudVolume =
            new dev.comfyfluffy.caustica.rt.pipeline.RtCloudVolume();
    private Float4 previousLighting;
    private final RtCloudForecast cloudForecast = new RtCloudForecast();
    private final RtCloudClock cloudClock = new RtCloudClock();
    private final RtCloudPlacement cloudPlacement = new RtCloudPlacement();
    private final dev.comfyfluffy.caustica.rt.pipeline.RtCloudHistory cloudHistory =
            new dev.comfyfluffy.caustica.rt.pipeline.RtCloudHistory();
    private final dev.comfyfluffy.caustica.rt.pipeline.RtLightPresampler lightPresampler =
            new dev.comfyfluffy.caustica.rt.pipeline.RtLightPresampler();
    private final dev.comfyfluffy.caustica.rt.pipeline.RtRadianceCache radianceCache =
            new dev.comfyfluffy.caustica.rt.pipeline.RtRadianceCache();
    private final dev.comfyfluffy.caustica.rt.pipeline.RtSkyLut skyLut =
            new dev.comfyfluffy.caustica.rt.pipeline.RtSkyLut();
    private final dev.comfyfluffy.caustica.rt.pipeline.RtHpWater hpWater =
            new dev.comfyfluffy.caustica.rt.pipeline.RtHpWater();
    private final dev.comfyfluffy.caustica.rt.pipeline.RtBloom bloom =
            new dev.comfyfluffy.caustica.rt.pipeline.RtBloom();
    private boolean waterGlintNeedsInitialSweep = true;
    // Set at the HEAD of Minecraft.reloadResourcePacks() (mixin): a resource reload recreates the block
    // atlas + entity textures. We tear down the world pipeline there (drops all descriptor references) and
    // rebuild it once the NEW atlas is in place — detected by the atlas view handle changing away from
    // boundBlockAlbedoAtlasHandle to a fresh non-zero value (MC's deferred free keeps the old handle live for a few
    // frames, so "handle != 0" alone isn't enough to tell old from new).
    private volatile boolean reloadRebindRequested;
    // The block-atlas view handle currently bound into the world pipeline (set by bindWorldTextures).
    private long boundBlockAlbedoAtlasHandle;
    private int bindlessTextureCapacity;
    // True after the LabPBR atlases have been resolved/bound for the currently alive world pipeline.
    private boolean materialBindingsReady;
    // Set when a new material epoch is published. The first composite returns to vanilla so the next
    // client tick can apply RtTerrain's full-clear before any old-epoch primitive IDs are traced.
    private boolean materialEpochTraceGate;
    // World push data lives in a host-visible BDA ring; only the slot address and a small hot subset are
    // pushed inline (the full generated structure exceeds NVIDIA's 256-byte push-constant ceiling).
    // Exact graphics completion guards host writes; ring depth only avoids routine waits.
    private static final int PUSH_RING = 6;
    private PushSlot[] pushRing;
    private int pushSlot;
    private RtDisplayPipeline displayPipeline;
    private RtImage output;
    // Packed primary -> indirect continuations. Pass A is fixed at one sample and owns two records per
    // render pixel (base + optional transmission); Pass B resamples them at the configured SPP.
    private RtBuffer continuationQueue;
    private RtBuffer primaryHitBuffer;
    private RtImage displayImage;
    // Parallel PQ-encoded ([0,1], ST.2084) HDR display image. Written alongside displayImage when HDR is
    // enabled. When the PQ swapchain is active, the combined UI overlay is composited over this image, then
    // this image is blitted straight to the swapchain.
    private RtImage hdrDisplayImage;
    // Depth-of-field temporal accumulation: two ping-pong buffers at display res holding
    // rgb = resolved colour, a = the centre depth it was resolved with. display.comp reads one and
    // writes the other, then they swap, so the pass never reads and writes the same image. Display res
    // is the right size because the effect runs after DLSS-RR, on the already reconstructed image.
    private RtImage dofHistoryImage;
    private RtImage dofHistoryOutImage;
    private boolean displayHasHdr;
    private boolean displayHasDof;
    private boolean displayHasBloom;
    // False until a frame has actually written history (reset whenever the images are recreated or the
    // world is rebuilt): the first dispatch after that must not blend against uninitialised contents.
    private boolean dofHistoryValid;
    // The reprojection matrices are not cached: display.comp takes this frame's inverted
    // view-projection and the previous frame's view-projection as separate inputs, and both already
    // exist here (frameInvViewProj, mvPushMatrix). They must not be pre-multiplied — the shader has to
    // divide through the back-projected point before applying the camera delta.
    // Set true after this frame's display dispatch wrote hdrDisplayImage (HDR enabled + RT ran); gates the
    // HDR present blit so a frame where RT did not run falls back to the vanilla SDR present.
    private boolean hdrWrittenThisFrame;
    // DLSS-FG "hudless" resource: a copy of the main render target before the combined UI overlay
    // composites back on top. Lazily allocated (only meaningful once FG + the UI overlay redirect are both
    // active), resized on demand.
    private RtImage fgHudlessImage;
    // Same idea as fgHudlessImage but for the HDR present path: a copy of hdrDisplayImage taken in
    // presentHdr right before its own combined-UI composite dispatch overwrites it in place (see
    // captureFgHdrHudless). Already PQ-encoded (same as hdrDisplayImage), so this is a plain image copy, not
    // a format conversion — DLSS-FG requires a display-ready EOTF-encoded [0,1] signal (its programming
    // guide explicitly disallows scRGB), and PQ is exactly that.
    private RtImage fgHdrHudlessImage;
    // Step C.2: composites the combined UI overlay over hdrDisplayImage at paper white, just before present.
    private RtHdrCompositePipeline hdrCompositePipeline;
    private long hdrUiSampler;

    private static final class PushSlot {
        final RtBuffer buffer;
        RtBuffer fogBuffer;
        RtFogExposureField.Field fogField;
        final RtGpuExecutor.TrackedGraphicsUse graphicsUse = new RtGpuExecutor.TrackedGraphicsUse();

        PushSlot(RtBuffer buffer) {
            this.buffer = buffer;
        }
    }
    // Menu/non-RT present: converts the SDR main target (sRGB) to PQ-encoded at paper white so menus,
    // the title panorama and the loading screen present correctly to the PQ swapchain instead of being
    // raw-copied (misdisplayed). Lazily created; the image is sized to the swapchain.
    private RtSdrPresentPipeline sdrPresentPipeline;
    private RtImage sdrPresentImage;
    // DLSS Frame Generation: per-generated-frame interpolated output images (backbuffer size/format), and
    // the jitter-free reprojection matrices derived from the MV view-projections each frame. In HDR mode
    // these hold DLSSG's raw PQ-encoded output, which is blitted straight to the (PQ) swapchain — no decode
    // needed since the swapchain itself is PQ-native.
    private RtImage[] fgInterp = new RtImage[0];
    private int fgInterpW = -1;
    private int fgInterpH = -1;
    private int fgInterpFormat = Integer.MIN_VALUE;
    private boolean fgReset = true;
    private boolean lastFgHadScreen;
    private boolean lastFgWindowActive = true;
    private boolean lastCameraInWater;
    private final RtFgCamera fgCamera = new RtFgCamera();
    private float fgGuideJitterX;
    private float fgGuideJitterY;
    private boolean mirrorPsrLastFrame;
    private int psrOptionsLastFrame;
    private boolean cutoutCoverageLastFrame;
    // Guide buffers for DLSS-RR: normal+roughness, albedo, depth, motion,
    // specular albedo, and reflection motion.
    private RtImage gNormal;
    private RtImage gAlbedo;
    private RtImage waterGlints;
    private RtImage waterGlintsHistory;
    private boolean waterShaftHistoryValid;
    private RtImage gDepth;
    private RtImage gMotion;
    private RtImage gSpecAlbedo;
    private RtImage gSpecMotion;
    private RtImage gPrimaryProtection;
    private RtImage gDisocclusionMask;
    private record FirstInterfaceImages(RtImage depth, RtImage motion) {
        void destroy() {
            motion.destroy();
            depth.destroy();
        }
    }
    private FirstInterfaceImages firstInterfaceImages;
    private FirstInterfaceImages fgFirstInterfaceFrame;
    private boolean firstInterfaceInitialized;
    private RtImage fgMirrorMotion;
    private RtImage fgMirrorMotionFrame;
    private boolean fgMirrorMotionInitialized;
    private boolean fgUsedMirrorMotion;
    // Display-res RT image the display mapper reads: DLSS-RR writes it (render -> display denoise+upscale), or a
    // linear blit of `output` fills it when RR is off/unavailable (the no-RR reference / fallback).
    private RtImage rrOutput;
    private RtDistantTerrainPipeline distantTerrain;
    private FarTerrainSource.Frame distantFrame;
    private final RtLodScene lodScene=new RtLodScene();
    private LodMeshSource.Frame lodMeshes=LodMeshSource.Frame.empty(0);
    private boolean lodProjectionActive;
    private boolean distantLowResolutionActive;
    private boolean prevNativeSurfaceReadyForDedicatedRt;
    private int skippedDistantCompositeFrames;
    private float lodProjectionFar=10000f;
    private final RtExposure exposure = new RtExposure();

    // Trace + guide buffers run at render res; composite (display-mapping) runs at display res.
    private int displayW = -1;
    private int displayH = -1;
    private int renderW = -1;
    private int renderH = -1;
    // What ensureOutput last sized the render/guide images for, so a quality change (or RR being
    // toggled) at a fixed window size is noticed even though displayW/displayH didn't change.
    private boolean renderSizeRrEnabled;
    private int renderSizeRrQuality = Integer.MIN_VALUE;

    // Motion-vector reprojection state: the previous frame's camera-relative view-projection and
    // camera position, read into the push constant each frame then advanced at frame end.
    private final Matrix4f mvPrevProjView = new Matrix4f();
    private final Matrix4f mvCurProjView = new Matrix4f();
    private final Matrix4f mvPushMatrix = new Matrix4f();
    private final Matrix4f frameInvViewProj = new Matrix4f();
    private final BlockPos.MutableBlockPos cameraBlockPos = new BlockPos.MutableBlockPos();
    private double mvPrevCamX;
    private double mvPrevCamY;
    private double mvPrevCamZ;
    private float mvCamDeltaX;
    private float mvCamDeltaY;
    private float mvCamDeltaZ;
    private boolean mvHasPrev;
    private float previousWaterWaveTime;
    private boolean waterWaveTimeValid;
    private RtWaterProfile previousWaterProfile;
    private int previousWaterIndirect;
    private long atlasSampler;
    private long materialPageSampler;
    private boolean failed;
    private boolean loggedActive;

    // Camera captured each frame from GameRenderer (unjittered level projection + camera rotation + pos).
    private final Matrix4f frameProjection = new Matrix4f();
    private final Matrix4f frameViewRotation = new Matrix4f();
    private final RtSurfaceWetness surfaceWetness = new RtSurfaceWetness();
    private final RtAirFog airFog = new RtAirFog();
    private double camX;
    private double camY;
    private double camZ;
    private boolean frameCaptured;
    private long celestialUvAtlasHandle;
    private int celestialUvMoonPhase = -1;
    private float sunU0;
    private float sunV0;
    private float sunU1 = 1f;
    private float sunV1 = 1f;
    private float moonU0;
    private float moonV0;
    private float moonU1 = 1f;
    private float moonV1 = 1f;

    // Per-frame TLAS resources, rebuilt in place from a small ring of persistent slots (see
    // RtAccel.TlasRing — replaces the old create-and-defer-destroy-per-frame churn whose VMA slow path
    // showed up as rare multi-ms prepareTlas spikes).
    private final RtAccel.TlasRing tlasRing = new RtAccel.TlasRing();

    // This frame's TLAS handle, published after prepareTlas so the world-overlay pass (block outline's
    // rayQueryEXT occlusion test) can bind the exact same acceleration structure the primary trace used —
    // same-queue submission order (RtWorldOverlay's transient buffer runs later, same graphics queue)
    // makes the TLAS build's writes visible without an extra semaphore, matching every other overlay
    // feature's reliance on in-order queue execution for this frame's world content.
    private volatile long currentTlasHandle;
    private RtGpuExecutor.GraphicsUse pendingGraphicsUse;

    private RtComposite() {
    }

    /** This frame's TLAS handle (0 if none built yet), for {@code dev.comfyfluffy.caustica.rt.overlay} occlusion queries. */
    public long currentTlasHandle() {
        return currentTlasHandle;
    }

    private static Identifier[] createMoonIds() {
        MoonPhase[] phases = MoonPhase.values();
        Identifier[] ids = new Identifier[phases.length];
        for (int i = 0; i < phases.length; i++) {
            ids[i] = Identifier.withDefaultNamespace("moon/" + phases[i].getSerializedName());
        }
        return ids;
    }

    public boolean hasFailed() {
        return this.failed;
    }

    /**
     * Whether the current frame must retain vanilla world rendering while RT resource state converges.
     *
     * <p>The composite still runs at the normal seam so it can consume the one-frame epoch gate or observe
     * the newly uploaded atlas. This method only prevents {@code LevelRenderer} from being cancelled before
     * a deliberately transient {@link #composite} return. Such a return is not a renderer failure and must
     * not trip {@code VanillaRenderController}'s permanent safety latch.</p>
     */
    public boolean requiresVanillaWorldFallback() {
        // Pipeline creation publishes a new material epoch and deliberately makes composite() return
        // false once so RtTerrain can apply the matching full clear. Keep vanilla alive for that bring-up
        // frame; otherwise LevelRenderer is cancelled before composite() discovers it must fall back and
        // VanillaRenderController permanently latches the resulting missing replacement frame.
        if (worldPipeline == null || !materialBindingsReady) {
            return true;
        }
        if (materialEpochTraceGate) {
            return true;
        }
        if (RtEntityTextures.maxTextures() > bindlessTextureCapacity) {
            return true;
        }
        if (reloadRebindRequested) {
            long atlas = blockAlbedoAtlasView();
            return atlas == 0L || atlas == boundBlockAlbedoAtlasHandle;
        }
        return false;
    }

    /**
     * Clear the failure latch on an explicit render-state invalidation (F3+A, dimension change) so RT
     * re-arms after a transient error instead of staying on vanilla until restart. A deterministic
     * failure just latches again on the next frame (bounded log spam: one error line per invalidation).
     */
    public void resetFailureLatch() {
        if (failed) {
            failed = false;
            CausticaMod.LOGGER.info("RT failure latch cleared by render-state invalidation; retrying RT");
        }
    }

    /** Capture the frame's camera for the next composite. Called from GameRendererMixin. */
    public void captureFrame(Matrix4f projection, Matrix4fc viewRotation, double cameraX, double cameraY, double cameraZ) {
        frameProjection.set(projection);
        frameViewRotation.set(viewRotation);
        camX = cameraX;
        camY = cameraY;
        camZ = cameraZ;
        frameCaptured = true;
    }

    /**
     * The frame's forward camera-relative view-projection (jitter-free), exactly what {@code world.rgen}
     * traced with — overlay raster passes ({@code dev.comfyfluffy.caustica.rt.overlay}) reuse it so their content lands
     * pixel-exact on the RT image. Valid after {@code updateMotion} ran this frame; do not mutate.
     */
    public Matrix4fc currentViewProjection() {
        return mvCurProjView;
    }

    /** Angular support of one actual trace pixel, including NGX's chosen internal resolution. */
    public float renderPixelAngle() {
        float x=Math.abs(frameProjection.m00()), y=Math.abs(frameProjection.m11());
        return renderW>0 && renderH>0 && x>1e-6f && y>1e-6f
                ? Math.max(2f/(x*renderW),2f/(y*renderH)) : 0f;
    }

    /**
     * Reset per-frame present state at the very start of {@link net.minecraft.client.renderer.GameRenderer}
     * render (before any RT work). Critical for menu/no-world frames: {@link #composite()} is only called
     * while a level is rendering ({@code WorldRenderScaler} opens its window in {@code renderLevel}), so on
     * menu frames {@code composite} never runs and {@code hdrWrittenThisFrame} would otherwise keep its stale
     * {@code true} from the last world frame — presenting a black/stale HDR image behind the menu. Clearing it
     * here every frame makes {@link #isHdrPresentActive()} false on menu frames so the SDR convert-present path
     * runs instead.
     */
    public void beginFrame() {
        fgFirstInterfaceFrame = null;
        fgMirrorMotionFrame = null;
        DistantHorizonsCompat.beginFrame();
        distantFrame = null;
        lodMeshes=LodMeshSource.Frame.empty(0);
        if(Minecraft.getInstance().level==null||!enabled()||!CausticaConfig.Rt.Composite.DISTANT_HORIZONS.value()||!CausticaConfig.Rt.Composite.DISTANT_RAY_TRACING.value()){
            DistantLodBridge.setEnabled(false);
            var context=RtContext.currentOrNull();if(context!=null)lodScene.deactivate(context);
        }
        if (pendingGraphicsUse != null) {
            throw new IllegalStateException("Previous RT graphics use was never completed");
        }
        RtFrameStats.FRAME.beginIfInactive();
        hdrWrittenThisFrame = false;
    }

    /** This frame's completion token, valid until {@link #finishGraphicsUse()} signals it. */
    public RtGpuExecutor.GraphicsUse currentGraphicsUse() {
        RenderSystem.assertOnRenderThread();
        return pendingGraphicsUse;
    }

    /** Signal this RT frame's shared completion token after its final TLAS consumer (world overlay). */
    public void finishGraphicsUse() {
        RtGpuExecutor.GraphicsUse graphicsUse = pendingGraphicsUse;
        if (graphicsUse == null) {
            return;
        }
        RtContext ctx = RtContext.currentOrNull();
        if (ctx == null) {
            throw new IllegalStateException("RT context disappeared before graphics use completed");
        }
        var encoder = (VulkanCommandEncoder) ((CommandEncoderAccessor) RenderSystem.getDevice()
                .createCommandEncoder()).caustica$getBackend();
        ctx.gpuExecutor().endGraphicsUse(encoder, graphicsUse);
        pendingGraphicsUse = null;
    }

    public void endFrame() {
        RtFrameStats.FRAME.end();
    }

    public boolean composite(GpuTexture nativeColor, int width, int height) {
        frameCounter++; // global frame serial used by remaining per-frame/entity rings and diagnostics
        VulkanDiagnostics.setInFlight("graphics-latest", "frame=" + frameCounter + " size=" + width + "x" + height);
        hdrWrittenThisFrame = false; // set true again below once this frame's HDR display image is written
        if (failed) {
            return false;
        }
        RtContext ctx = RtContext.get();
        if (ctx == null) {
            return false;
        }
        ctx.gpuExecutor().throwIfFailed();
        // Count-bounded terrain streaming (dispatch/drain/build kick) runs here once per render frame — before
        // the ready gate below, because it is what MAKES terrain ready during the initial fill.
        try {
            RtTerrain.frame(ctx);
        } catch (Throwable t) {
            ctx.gpuExecutor().throwIfFailed();
            failed = true;
            CausticaMod.LOGGER.error("RT terrain streaming failed; reverting to vanilla path", t);
            return false;
        }
        if (RtTerrain.currentOrNull() == null || !frameCaptured || Minecraft.getInstance().level == null) {
            if (Minecraft.getInstance().level == null) RtFogExposure.INSTANCE.clear();
            // No world this frame (incl. after quitting to the title — terrain residency + frameCaptured can
            // linger until an explicit invalidate, which would otherwise present a stale/empty HDR image as a
            // black menu background). Skip RT so the present path falls back to vanilla SDR / the PQ SDR
            // convert path, which shows the menu + panorama correctly.
            return false;
        }
        try {
            RtIndoorDiag.INSTANCE.finishPendingCaptureAfterSubmit();
            RtIndoorDiag.INSTANCE.poll();
            if (displayPipeline == null) {
                displayPipeline = RtDisplayPipeline.create(ctx);
            }
            // A resource reload re-stitches the block atlas. We've already torn down the world pipeline
            // (onResourceReloadStart) so nothing references the old atlas, but MC's deferred free keeps the
            // old view handle live for a few frames, then swaps in the new atlas (whose GPU upload may lag,
            // leaving the handle 0 transiently). Skip RT — vanilla renders — until the handle becomes a
            // fresh, non-zero value different from what we last bound; only then rebuild against it.
            if (reloadRebindRequested) {
                long atlas = blockAlbedoAtlasView();
                if (atlas == 0L || atlas == boundBlockAlbedoAtlasHandle) {
                    return false;
                }
            }
            ensureOutput(ctx, width, height);
            // Cheap idempotent check every frame (not just on resize): if the exposure mode is switched
            // manual -> auto at runtime (video settings), the auto-mode histogram/state/pipeline must be
            // allocated before recordFrame's exposure.record() below needs them, or it throws.
            exposure.ensureResources(ctx);
            refreshPipelineShapeIfNeeded(ctx);
            var guideInputs = opticalGuideInputs();
            boolean distantEnabled = guideInputs.dh();
            boolean lodRequested = distantRaysRequested(distantEnabled);
            RtPipeline.Variant variant = worldVariant(lodRequested);
            if (guideInputs.fgMirrorMotionAllowed() && RtFramePresenter.INSTANCE.isActive()) {
                variant = variant.withFgMirrorMotion();
            }
            boolean psrRequested = guideInputs.psrVariant();
            RtPipeline active = ensureWorld(ctx, variant, psrRequested);
            if (materialEpochTraceGate) {
                materialEpochTraceGate = false;
                return false;
            }
            refreshMaterialBindingsIfNeeded(ctx);
            boolean distantLowResolution = distantEnabled && CausticaConfig.Rt.Composite.DISTANT_LOW_RESOLUTION.value()
                    && (renderW < displayW || renderH < displayH);
            boolean distantResolutionChanged = distantLowResolutionActive != distantLowResolution;
            distantLowResolutionActive = distantLowResolution;
            RtTerrain currentTerrain = RtTerrain.currentOrNull();
            boolean nearCoverageReadyForDedicatedRt = lodRequested && prevNativeSurfaceReadyForDedicatedRt
                    && currentTerrain != null && currentTerrain.lodCoverageSnapshot().valid()
                    && currentTerrain.lodCoverageSnapshot().words().length > 0;
            DistantLodBridge.setEnabled(lodRequested);
            try (RtFrameStats.Scope ignoredStats = RtFrameStats.FRAME.stage("frame.dhNative")) {
                distantFrame = null;
                if (distantEnabled) {
                    var timings = RtGpuFrameTimings.INSTANCE;
                    timings.ensureResources(ctx);
                    try (var ignored = timings.beginDistantCapture(frameCounter, distantLowResolution ? renderW : displayW,
                            distantLowResolution ? renderH : displayH, displayW, displayH, lodRequested)) {
                        distantFrame = DistantHorizonsCompat.capture(frameViewRotation, renderW, renderH,
                                distantLowResolution, frameCounter, nearCoverageReadyForDedicatedRt);
                    }
                }
            }
            // Release the previous frame's optional raw-payload references before the provider
            // admits another batch. Renderer decode leases travel with the demand separately.
            lodMeshes=LodMeshSource.Frame.empty(0);
            if(lodRequested)lodMeshes=DistantLodBridge.snapshot(lodScene.demand());
            float projectionFar = lodRequested
                    ? RtLodProjection.retainFar(RtNativeSurface.farLimit(distantFrame), lodProjectionActive ? lodProjectionFar : 10000f)
                    : 10000f;
            boolean projectionExtended=lodRequested&&lodMeshes.epoch()!=0&&RtLodProjection.extend(frameProjection,projectionFar);
            boolean lodModeChanged = lodProjectionActive != projectionExtended;
            if (lodModeChanged || distantResolutionChanged
                    || (projectionExtended && Float.compare(lodProjectionFar, projectionFar) != 0)) {
                lodProjectionFar = projectionFar;
                mvHasPrev = false;
                fgReset = true;
                dofHistoryValid = false;
                waterShaftHistoryValid = false;
                RtDlssRr.INSTANCE.requestHistoryReset();
                lodProjectionActive = projectionExtended;
            }
            if (lodModeChanged) {
                CausticaMod.LOGGER.info("[DH RT mode] active={} render={}x{} output={}x{} rrQuality={}",
                        projectionExtended, renderW, renderH, displayW, displayH, renderSizeRrQuality);
            }
            if(lodRequested&&!projectionExtended){DistantLodBridge.setEnabled(false);lodMeshes=LodMeshSource.Frame.empty(0);}
            updateMotion();
            boolean canSkipDistantCompositeEarly = distantFrame != null
                    && distantFrame.surface() != null
                    && distantFrame.surface().rtOnly()
                    && distantFrame.surface().completeGenerationMetadata()
                    && lodRequested && projectionExtended && variant.usesDistantSurface()
                    && currentTerrain != null && currentTerrain.lodCoverageSnapshot().valid()
                    && currentTerrain.lodCoverageSnapshot().words().length > 0
                    && !RtNativeSurfaceProbe.captureRequested();
            if (distantFrame != null) {
                ensureDistantProtection(ctx);
                if (!canSkipDistantCompositeEarly) {
                    if (distantTerrain == null) distantTerrain = RtDistantTerrainPipeline.create(ctx);
                    distantTerrain.ensureResources(ctx, displayW, displayH);
                } else if (distantTerrain != null && skippedDistantCompositeFrames >= 8) {
                    distantTerrain.releaseOutput(ctx);
                }
            } else if (!distantEnabled && distantTerrain != null) {
                ctx.waitIdle();
                distantTerrain.destroy();
                distantTerrain = null;
                DistantHorizonsCompat.release();
                prevNativeSurfaceReadyForDedicatedRt = false;
                skippedDistantCompositeFrames = 0;
                if (gPrimaryProtection.width != 1 || gPrimaryProtection.height != 1) {
                    replaceDistantProtectionAfterIdle(ctx, 1, 1);
                }
            }
            recordFrame(ctx, active, variant, guideInputs, nativeColor);
            if (lastWorldVariant != variant || lastWorldPsr != psrRequested || lastDistantEnabled != distantEnabled || lastDistantRaysRequested != lodRequested) {
                CausticaMod.LOGGER.info("[RT world shader] variant={} dh={} ser={} psr={} compactIndirect={} forceGeneral={} distantRt={}",
                        variant, distantEnabled, RtDeviceBringup.serExtEnabled(), psrRequested,
                        RtDeviceBringup.traceRaysIndirectEnabled(), FORCE_GENERAL_WORLD_SHADERS, lodRequested);
                lastWorldVariant = variant;
                lastWorldPsr = psrRequested;
                lastDistantEnabled = distantEnabled;
                lastDistantRaysRequested = lodRequested;
            }
            if (!loggedActive) {
                loggedActive = true;
                CausticaMod.LOGGER.info("RT composite active (terrain): {}x{}, RT output replaces the world target", width, height);
            }
            return true;
        } catch (Throwable t) {
            if(distantTerrain!=null)distantTerrain.abortProbe();
            try{lodScene.abort(ctx);lodScene.deactivate(ctx);DistantLodBridge.setEnabled(false);}catch(Throwable cleanup){t.addSuppressed(cleanup);}
            ctx.gpuExecutor().throwIfFailed();
            failed = true;
            CausticaMod.LOGGER.error("RT composite failed; reverting to vanilla path", t);
            return false;
        }
    }

    /**
     * Bring the world pipeline + LabPBR atlases up as soon as we're in a world and the block atlas is
     * loaded — <em>before</em> terrain tessellates — so the immutable material snapshot is available to
     * the first worker section. Driven from the client tick ahead of {@link RtTerrain#update}. Live
     * terrain normally rebinds in composite() after a reload. The heavy {@code _s}/{@code _n} atlases are
     * deliberately not built at the menu — only once a world is entered.
     */
    public void ensureResourcesReady(RtContext ctx) {
        if (failed || worldPipeline != null) {
            return;
        }
        var client = Minecraft.getInstance();
        if (client.level == null) return;
        // After RT shutdown, composite() needs ready terrain, but terrain needs these materials.
        // Bootstrap only after the reload overlay closes and the old atlas has been replaced.
        if (reloadRebindRequested && (RtTerrain.currentOrNull() != null || client.gui.overlay() != null)) {
            return;
        }
        long atlas = blockAlbedoAtlasView();
        if (atlas == 0L || (reloadRebindRequested && atlas == boundBlockAlbedoAtlasHandle)) {
            return;
        }
        try {
            var guideInputs = opticalGuideInputs();
            ensureWorld(ctx, worldVariant(distantRaysRequested(guideInputs.dh())), guideInputs.psrVariant());
        } catch (Throwable t) {
            failed = true;
            CausticaMod.LOGGER.error("RT resource bring-up failed; reverting to vanilla path", t);
        }
    }

    private static boolean volumeClouds() {
        return CausticaConfig.Rt.Composite.PLANAR_CLOUDS.value()
                && "volume".equals(CausticaConfig.Rt.Composite.CLOUD_MODE.get());
    }

    public static boolean distantHorizonsEnabled() {
        return DH_INSTALLED && CausticaConfig.Rt.Composite.DISTANT_HORIZONS.value() && debugView() == 0;
    }

    static RtOpticalGuideStatus.Inputs opticalGuideInputs() {
        boolean fg = CausticaConfig.Rt.Fg.ENABLED.value() || RtFramePresenter.INSTANCE.isActive();
        boolean incompatibleFg = RtOpticalGuideStatus.incompatibleFrameGeneration(fg, CausticaConfig.Rt.Hdr.enabled(),
                RtDlssFg.INSTANCE.effectiveMultiFrameCount());
        return RtOpticalGuideStatus.readInputs(debugView(), incompatibleFg,
                distantHorizonsEnabled(), CausticaConfig.Rt.Composite.DEPTH_OF_FIELD.value(),
                CausticaConfig.Rt.Composite.MOTION_BLUR.value(), maxBounces());
    }

    private static boolean distantRaysRequested(boolean distantEnabled) {
        return distantEnabled && CausticaConfig.Rt.Composite.DISTANT_RAY_TRACING.value();
    }

    private static RtPipeline.Variant worldVariant(boolean distantRaysRequested) {
        return RtPipeline.Variant.select(distantRaysRequested, volumeClouds(), FORCE_GENERAL_WORLD_SHADERS);
    }

    private RtPipeline ensureWorld(RtContext ctx, RtPipeline.Variant variant, boolean psrRequested) {
        if (worldPipeline == null) {
            bindlessTextureCapacity = RtEntityTextures.maxTextures();
            worldPipeline = RtPipeline.create(ctx, variant, psrRequested,
                    "world.rchit.spv", "world.rahit.spv", "world_shadow.rahit.spv",
                    WorldPushConstantsData.BYTE_SIZE, bindlessTextureCapacity,
                    cloudVolume.ensureLayout(ctx), nativeSurface.ensureLayout(ctx));
            lastWorldVariant = null;
            // Per-frame world data lives in this BDA ring; the pipeline pushes its address and hot fields.
            if (pushRing == null) {
                pushRing = new PushSlot[PUSH_RING];
                for (int i = 0; i < PUSH_RING; i++) {
                    pushRing[i] = new PushSlot(ctx.createBuffer(WORLD_PUSH_SIZE,
                            VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK10.VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT,
                            true, "rt world push " + i));
                }
            }
            if (output != null) {
                worldPipeline.setStorageImage(output.view);
                bindGuideImages();
            }
            bindWorldTextures(ctx);
            reloadRebindRequested = false;
        } else {
            worldPipeline.ensureVariant(variant, psrRequested);
        }
        if (RtDeviceBringup.traceRaysIndirectEnabled()) {
            worldPipeline.ensureBounceVariant(variant);
        }
        // The TLAS is rebuilt and bound per frame in recordFrame since dynamic entity content animates
        // the instance set every frame.
        return worldPipeline;
    }

    private void refreshPipelineShapeIfNeeded(RtContext ctx) {
        if (worldPipeline == null || reloadRebindRequested) {
            return;
        }
        int desiredBindlessCapacity = RtEntityTextures.maxTextures();
        if (desiredBindlessCapacity <= bindlessTextureCapacity) {
            return;
        }
        ctx.waitIdle();
        worldPipeline.destroy();
        worldPipeline = null;
        nativeSurface.destroy();
        DistantHorizonsCompat.release();
        cloudVolume.destroy();
        cloudHistory.clear();
        cloudPlacement.clear();
        cloudClock.clear();
        cloudForecast.clear();
        lightPresampler.destroy();
        radianceCache.destroy();
        skyLut.destroy();
        hpWater.destroy();
        RtIndoorDiag.INSTANCE.destroy();
        bindlessTextureCapacity = 0;
        materialBindingsReady = false;
    }

    /**
     * Resolve + bind every world-pipeline texture: the block atlas (binding 2 + bindless fallback slot 0)
     * and the canonical material page bundles in reserved bindless slots. Shared by first creation and
     * the post-reload rebind. Resets the entity bindless registry, recreates material pages, builds
     * the shared material registry, and invalidates old-epoch geometry before tracing resumes.
     */
    private void bindWorldTextures(RtContext ctx) {
        long sampler = atlasSampler(ctx);
        long atlasView = blockAlbedoAtlasView();
        boundBlockAlbedoAtlasHandle = atlasView; // remember what we bound so a reload can detect the new atlas
        worldPipeline.setBlockAlbedoAtlas(atlasView, sampler);
        // Bindless slot 0 = fallback texture (the block atlas) so an entity whose texture can't be
        // resolved samples something defined rather than an unbound (partially-bound) descriptor.
        RtBlockMaterials.INSTANCE.reset();
        RtMaterialOverrides materialOverrides = RtMaterialOverrides.load();
        RtEmissionSemantics emissionSemantics = RtEmissionSemantics.analyze();
        RtBlockMaterials.INSTANCE.prepareAll(ctx, bindlessTextureCapacity, emissionSemantics, materialOverrides);
        RtEntityTextures.INSTANCE.reset(bindlessTextureCapacity);
        worldPipeline.setEntityAlbedoTexture(0, atlasView, sampler);
        RtBlockMaterials.INSTANCE.bindPages(worldPipeline, materialPageSampler(ctx));
        RtMaterialRegistry.INSTANCE.rebuild(ctx, RtBlockMaterials.INSTANCE, materialOverrides);
        materialBindingsReady = true;
        // Sky rewrite: bind the vanilla celestials atlas (sun + moon phases) for world.rmiss. The view
        // handle is stable across frames; the shader only samples it inside the sun/moon discs (sky
        // directions), so the block-atlas fallback is never read if the celestials atlas isn't ready.
        long celView = celestialsAtlasView();
        worldPipeline.setSkyAtlas(celView != 0L ? celView : atlasView, sampler);
        setCelestialUvAtlas(celView);
        skyLut.ensureResources(ctx);
        worldPipeline.setSkyLut(skyLut.imageView(), skyLut.sampler());
        // Atlas UVs and material IDs are one resource epoch. Drop old terrain as a unit rather than
        // incrementally displaying old UVs/IDs against the new atlas/table.
        RtTerrain.requestFullClear();
        materialEpochTraceGate = true;
    }

    private void refreshMaterialBindingsIfNeeded(RtContext ctx) {
        if (worldPipeline == null || reloadRebindRequested) {
            return;
        }
        if (!materialBindingsReady) {
            bindWorldTextures(ctx);
        }
    }

    /** Vulkan image-view of the vanilla celestials atlas (sun + moon-phase sprites), or 0 if unavailable. */
    private static long celestialsAtlasView() {
        try {
            GpuTextureView view = Minecraft.getInstance().getAtlasManager()
                    .getAtlasOrThrow(AtlasIds.CELESTIALS).getTextureView();
            return vkImageView(view);
        } catch (Exception e) {
            return 0L;
        }
    }

    /**
     * Hooked at the HEAD of {@link net.minecraft.client.Minecraft#reloadResourcePacks()} (mixin). A
     * resource reload re-stitches the block atlas (and reloads entity textures): MC frees the old GPU
     * images via its deferred destruction queue, which refuses while any descriptor set still references
     * them ("in use by VkDescriptorSet" → device lost). So we drain in-flight frames and then <b>destroy
     * the world pipeline outright</b> — dropping every descriptor reference (block atlas binding 2 +
     * bindless set) — so MC can free its textures cleanly. The pipeline is cheap to rebuild (no terrain
     * re-upload); {@code ensureWorld} recreates it on the first world frame after the reload, once the new
     * atlas is ready (gated in {@link #composite}). The new material epoch clears terrain before trace.
     */
    public void onResourceReloadStart() {
        reloadRebindRequested = true;
        materialBindingsReady = false;
        setCelestialUvAtlas(0L);
        RtEntities.INSTANCE.onResourceReload();
        RtContext ctx = RtContext.currentOrNull();
        if (ctx != null) {
            ctx.waitIdle();
            if (worldPipeline != null) {
                worldPipeline.destroy();
                worldPipeline = null;
                bindlessTextureCapacity = 0;
            }
            RtMaterialRegistry.INSTANCE.destroy();
        }
    }

    /** Bind the guide buffers into the world pipeline's extra storage-image slots. */
    private void bindGuideImages() {
        if (worldPipeline == null || gNormal == null) {
            return;
        }
        worldPipeline.setExtraStorageImage(0, gNormal.view);
        worldPipeline.setExtraStorageImage(1, gAlbedo.view);
        worldPipeline.setExtraStorageImage(2, gDepth.view);
        worldPipeline.setExtraStorageImage(3, gMotion.view);
        worldPipeline.setExtraStorageImage(4, gSpecAlbedo.view);
        worldPipeline.setExtraStorageImage(5, gSpecMotion.view);
        worldPipeline.setExtraStorageImage(6, gPrimaryProtection.view);
        worldPipeline.setExtraStorageImage(7, gDisocclusionMask.view);
        worldPipeline.setWaterGlints(waterGlints.view, waterGlintsHistory.view);
    }

    private void ensureDistantProtection(RtContext ctx) {
        if (gPrimaryProtection.width == renderW && gPrimaryProtection.height == renderH) return;
        // Grow only after a live DH frame exists. With DH absent/off, the shader's
        // uniform flag skips all mask writes and a one-pixel descriptor is sufficient.
        ctx.waitIdle();
        replaceDistantProtectionAfterIdle(ctx, renderW, renderH);
    }

    private void replaceDistantProtectionAfterIdle(RtContext ctx, int width, int height) {
        gPrimaryProtection.destroy();
        gPrimaryProtection = ctx.createDedicatedStorageImageDeferred(width, height, VK10.VK_FORMAT_R32G32B32A32_SFLOAT,
                RtContext.MEMORY_PRIORITY_CRITICAL, "first interface protection " + width + "x" + height);
        ctx.initializeStorageImages(gPrimaryProtection);
        bindGuideImages();
    }

    private void destroyGuideImages() {
        fgFirstInterfaceFrame = null;
        fgMirrorMotionFrame = null;
        if (fgMirrorMotion != null) {
            fgMirrorMotion.destroy();
            fgMirrorMotion = null;
            fgMirrorMotionInitialized = false;
        }
        if (firstInterfaceImages != null) {
            firstInterfaceImages.destroy();
            firstInterfaceImages = null;
            firstInterfaceInitialized = false;
        }
        if (gPrimaryProtection != null) {
            gPrimaryProtection.destroy();
            gPrimaryProtection = null;
        }
        if (gNormal != null) {
            gNormal.destroy();
            gNormal = null;
        }
        if (waterGlints != null) {
            waterGlints.destroy();
            waterGlints = null;
        }
        if (waterGlintsHistory != null) {
            waterGlintsHistory.destroy();
            waterGlintsHistory = null;
        }
        waterShaftHistoryValid = false;
        if (gAlbedo != null) {
            gAlbedo.destroy();
            gAlbedo = null;
        }
        if (gDepth != null) {
            gDepth.destroy();
            gDepth = null;
        }
        if (gMotion != null) {
            gMotion.destroy();
            gMotion = null;
        }
        if (gSpecAlbedo != null) {
            gSpecAlbedo.destroy();
            gSpecAlbedo = null;
        }
        if (gSpecMotion != null) {
            gSpecMotion.destroy();
            gSpecMotion = null;
        }
        if (gDisocclusionMask != null) {
            gDisocclusionMask.destroy();
            gDisocclusionMask = null;
        }
        if (rrOutput != null) {
            rrOutput.destroy();
            rrOutput = null;
        }
    }

    private FirstInterfaceImages ensureFirstInterfaceImages(RtContext ctx) {
        if (firstInterfaceImages != null) return firstInterfaceImages;
        RtImage depth = ctx.createDedicatedStorageImageDeferred(renderW, renderH, VK10.VK_FORMAT_R32_SFLOAT,
                RtContext.MEMORY_PRIORITY_CRITICAL, "physical first interface depth");
        RtImage motion = null;
        try {
            motion = ctx.createDedicatedStorageImageDeferred(renderW, renderH, VK10.VK_FORMAT_R16G16_SFLOAT,
                    RtContext.MEMORY_PRIORITY_CRITICAL, "physical first interface motion");
            firstInterfaceImages = new FirstInterfaceImages(depth, motion);
            return firstInterfaceImages;
        } catch (RuntimeException | Error failure) {
            if (motion != null) motion.destroy();
            depth.destroy();
            throw failure;
        }
    }

    private void ensureOutput(RtContext ctx, int width, int height) {
        boolean rrEnabled = RtDlssRr.enabled();
        int rrQuality = rrEnabled ? RtDlssRr.quality() : Integer.MIN_VALUE;
        boolean hdrEnabled = CausticaConfig.Rt.Hdr.enabled();
        boolean dofEnabled = CausticaConfig.Rt.Composite.DEPTH_OF_FIELD.value() && debugView() == 0;
        boolean bloomEnabled = CausticaConfig.Rt.Composite.BLOOM.value() && debugView() == 0;
        if (output != null && continuationQueue != null && primaryHitBuffer != null
                && displayImage != null && hdrDisplayImage != null && rrOutput != null && exposure.ready()
                && displayW == width && displayH == height
                && displayHasHdr == hdrEnabled && displayHasDof == dofEnabled && displayHasBloom == bloomEnabled
                && renderSizeRrEnabled == rrEnabled && renderSizeRrQuality == rrQuality) {
            if (RtDlssFg.INSTANCE.setupBlockedByMemory()
                    && (fgHudlessImage != null || fgHdrHudlessImage != null || fgInterp.length != 0)) {
                ctx.waitIdle();
                releaseFgImagesAfterIdle();
            }
            return;
        }
        ctx.waitIdle(); // resize is rare; no in-flight frame may use the old image/descriptor
        // Device is idle: flush any queued terrain/LOD/entity retirements before allocating new fullscreen
        // targets and NGX features so WDDM sees maximum free VRAM during maximize transitions.
        ctx.gpuExecutor().flushDestroysAfterDeviceIdle();
        // Vulkan may recycle a destroyed view's numeric handle. Refresh cached descriptors even if
        // all new handles happen to compare equal, before later UI/blur allocations reuse the memory.
        cloudVolume.releaseScreenAfterIdle();
        if (displayPipeline != null) displayPipeline.invalidateBindings();
        exposure.invalidateBindings();
        bloom.invalidateBindings();
        if (hdrCompositePipeline != null) hdrCompositePipeline.invalidateBindings();
        // Drop old NGX history before allocating the replacement images. Keeping both live can
        // push a full-resolution mode change over the GPU memory budget.
        RtDlssRr.INSTANCE.releaseFeatureAfterIdle();
        RtDlssFg.INSTANCE.releaseFeatureAfterIdle();
        releaseFgImagesAfterIdle();
        if (displayImage != null) {
            displayImage.destroy();
        }
        if (hdrDisplayImage != null) {
            hdrDisplayImage.destroy();
        }
        if (dofHistoryImage != null) {
            dofHistoryImage.destroy();
        }
        if (dofHistoryOutImage != null) {
            dofHistoryOutImage.destroy();
        }
        if (output != null) {
            output.destroy();
        }
        if (continuationQueue != null) {
            continuationQueue.destroy();
            continuationQueue = null;
        }
        if (primaryHitBuffer != null) {
            primaryHitBuffer.destroy();
            primaryHitBuffer = null;
        }
        destroyGuideImages();
        bloom.destroyMips();
        VulkanDiagnostics.logRtMemory(ctx, "old released");

        displayW = width;
        displayH = height;
        displayHasHdr = hdrEnabled;
        displayHasDof = dofEnabled;
        displayHasBloom = bloomEnabled;
        // The path tracer + its guide buffers run at render res; DLSS-RR (or a fallback blit) upscales
        // to display res. With RR off there is no reconstruction pass, so trace at 1:1 for a faithful reference.
        // With RR on, ask NGX what render resolution its chosen quality mode actually expects rather
        // than assuming a fixed ratio: different quality modes (and driver versions) use different
        // ratios, and DLSSD's own optimal-settings query is the source of truth for what it will accept.
        int[] optimal = rrEnabled ? RtDlssRr.INSTANCE.queryOptimalRenderSize(width, height) : null;
        renderW = optimal != null ? optimal[0] : width;
        renderH = optimal != null ? optimal[1] : height;
        renderSizeRrEnabled = rrEnabled;
        renderSizeRrQuality = rrQuality;

        // Pre-create DLSS-RR at the post-release VRAM trough BEFORE allocating ~290 MiB of fullscreen RT
        // images. NGX allocates internal RR buffers at default driver priority (0.5), whereas our fullscreen
        // RT targets allocate at CRITICAL (1.0): creating RR first while VRAM is ~290 MiB lower prevents
        // WDDM from placing a newly created RR feature directly in system RAM on tight 8 GiB GPUs.
        if (rrEnabled) {
            ctx.submitSync(c -> RtDlssRr.INSTANCE.ensureFeature(c.address(), renderW, renderH, displayW, displayH));
        }

        // RT traces into an HDR (R16G16B16A16_SFLOAT) target so radiance > 1 survives to the display
        // mapping seam. displayImage stays R8G8B8A8 to match the main target it is copied into
        // (vkCmdCopyImage requires texel-size-compatible formats). Resize-volatile fullscreen/render-res
        // targets use dedicated allocations at CRITICAL priority so destroying them returns 100% of their
        // VRAM immediately to WDDM and WDDM keeps them resident ahead of cold material pages.
        output = ctx.createDedicatedStorageImageDeferred(renderW, renderH, VK10.VK_FORMAT_R16G16B16A16_SFLOAT,
                RtContext.MEMORY_PRIORITY_CRITICAL, "trace color " + renderW + "x" + renderH);
        long pixelRecords = Math.multiplyExact((long) renderW, (long) renderH);
        long continuationBytes = Math.multiplyExact(
                Math.multiplyExact(pixelRecords, 2L), PATH_RECORD_BYTES);
        continuationQueue = ctx.createDedicatedDeviceBuffer(continuationBytes,
                VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT|VK10.VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                RtContext.MEMORY_PRIORITY_CRITICAL,
                "path continuation queue " + renderW + "x" + renderH + "x2");
        long primaryHitBytes = primaryHitBufferTotalBytes(pixelRecords);
        primaryHitBuffer = ctx.createDedicatedDeviceBuffer(primaryHitBytes,
                VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT
                        | VK10.VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT
                        | VK10.VK_BUFFER_USAGE_TRANSFER_DST_BIT,
                RtContext.MEMORY_PRIORITY_CRITICAL,
                "primary hit handoff + compaction " + renderW + "x" + renderH);
        displayImage = ctx.createDedicatedStorageImageDeferred(width, height, VK10.VK_FORMAT_R8G8B8A8_UNORM,
                RtContext.MEMORY_PRIORITY_CRITICAL, "RT display image " + width + "x" + height);
        // PQ-encoded ([0,1], ST.2084) HDR display image, written in parallel by display.comp when HDR mode is active.
        hdrDisplayImage = ctx.createDedicatedStorageImageDeferred(hdrEnabled ? width : 1, hdrEnabled ? height : 1,
                VK10.VK_FORMAT_R16G16B16A16_SFLOAT, RtContext.MEMORY_PRIORITY_CRITICAL, "RT HDR display");
        // DOF temporal accumulation ping-pong pair (rgb = colour, a = centre depth). HDR format so the
        // blend happens in the same linear space the blur reads from, before tonemapping.
        int historyWidth = dofEnabled ? width : 1;
        int historyHeight = dofEnabled ? height : 1;
        dofHistoryImage = ctx.createDedicatedStorageImageDeferred(historyWidth, historyHeight,
                VK10.VK_FORMAT_R16G16B16A16_SFLOAT, RtContext.MEMORY_PRIORITY_CRITICAL, "DOF history A");
        dofHistoryOutImage = ctx.createDedicatedStorageImageDeferred(historyWidth, historyHeight,
                VK10.VK_FORMAT_R16G16B16A16_SFLOAT, RtContext.MEMORY_PRIORITY_CRITICAL, "DOF history B");
        // Guide buffers match the trace (render) resolution; DLSS-RR consumes them at render res.
        gNormal = ctx.createDedicatedStorageImageDeferred(renderW, renderH, VK10.VK_FORMAT_R16G16B16A16_SFLOAT,
                RtContext.MEMORY_PRIORITY_CRITICAL, "guide normal roughness " + renderW + "x" + renderH);
        waterGlints = ctx.createDedicatedStorageImageDeferred(renderW, renderH, VK10.VK_FORMAT_R16G16B16A16_SFLOAT,
                RtContext.MEMORY_PRIORITY_CRITICAL, "water highlights " + renderW + "x" + renderH);
        waterGlintsHistory = ctx.createDedicatedStorageImageDeferred(renderW, renderH, VK10.VK_FORMAT_R16G16B16A16_SFLOAT,
                RtContext.MEMORY_PRIORITY_CRITICAL, "water highlights history " + renderW + "x" + renderH);
        gAlbedo = ctx.createDedicatedStorageImageDeferred(renderW, renderH, VK10.VK_FORMAT_R16G16B16A16_SFLOAT,
                RtContext.MEMORY_PRIORITY_CRITICAL, "guide diffuse albedo " + renderW + "x" + renderH);
        gDepth = ctx.createDedicatedStorageImageDeferred(renderW, renderH, VK10.VK_FORMAT_R32_SFLOAT,
                RtContext.MEMORY_PRIORITY_CRITICAL, "guide linear depth " + renderW + "x" + renderH);
        gMotion = ctx.createDedicatedStorageImageDeferred(renderW, renderH, VK10.VK_FORMAT_R16G16_SFLOAT,
                RtContext.MEMORY_PRIORITY_CRITICAL, "guide motion " + renderW + "x" + renderH);
        gSpecAlbedo = ctx.createDedicatedStorageImageDeferred(renderW, renderH, VK10.VK_FORMAT_R16G16B16A16_SFLOAT,
                RtContext.MEMORY_PRIORITY_CRITICAL, "guide specular albedo " + renderW + "x" + renderH);
        gSpecMotion = ctx.createDedicatedStorageImageDeferred(renderW, renderH, VK10.VK_FORMAT_R16G16_SFLOAT,
                RtContext.MEMORY_PRIORITY_CRITICAL, "guide specular motion " + renderW + "x" + renderH);
        gPrimaryProtection = ctx.createDedicatedStorageImageDeferred(1, 1, VK10.VK_FORMAT_R32G32B32A32_SFLOAT,
                RtContext.MEMORY_PRIORITY_CRITICAL, "inactive first interface descriptor");
        gDisocclusionMask = ctx.createDedicatedStorageImageDeferred(renderW, renderH, VK10.VK_FORMAT_R8_UNORM,
                RtContext.MEMORY_PRIORITY_CRITICAL, "RR optical disocclusion mask");
        // Display-res RT image the display mapper reads. Always present (DLSS-RR target, or blit-upscale fallback).
        rrOutput = ctx.createDedicatedStorageImageDeferred(width, height, VK10.VK_FORMAT_R16G16B16A16_SFLOAT,
                RtContext.MEMORY_PRIORITY_CRITICAL, "DLSS-RR output " + width + "x" + height);
        ctx.initializeStorageImages(output, displayImage, hdrDisplayImage, gNormal, gAlbedo, waterGlints, waterGlintsHistory,
                gDepth, gMotion, gSpecAlbedo, gSpecMotion, gPrimaryProtection, gDisocclusionMask, rrOutput, dofHistoryImage, dofHistoryOutImage);
        exposure.ensureResources(ctx);
        bloom.ensureResources(ctx, width, height, bloomEnabled);
        VulkanDiagnostics.logRtMemory(ctx, "new allocated");

        mvHasPrev = false; // recreated images -> first MV frame is zero
        waterWaveTimeValid = false;
        dofHistoryValid = false; // fresh buffers hold nothing worth blending against
        waterShaftHistoryValid = false;
        waterGlintNeedsInitialSweep = true;
        if (worldPipeline != null) {
            worldPipeline.setStorageImage(output.view);
            bindGuideImages();
        }
        displayPipeline.setImages(displayImage.view, rrOutput.view, exposure.image().view,
                hdrDisplayImage.view, gDepth.view, dofHistoryImage.view, dofHistoryOutImage.view,
                gMotion.view, waterGlints.view, bloom.outputView(), gDisocclusionMask.view);
        RtDlssFg.INSTANCE.outputReconfigured(displayW, displayH, renderW, renderH);
    }

    /**
     * Compute this frame's motion-vector push data: the matrix that projects a current world point
     * into the previous frame's clip space, plus the per-frame camera translation. On the first frame
     * (or after a reset) push the current view-projection with zero delta so MVs come out zero.
     */
    private void updateMotion() {
        mvCurProjView.set(frameProjection).mul(frameViewRotation);
        if (mvHasPrev) {
            mvPushMatrix.set(mvPrevProjView);
            mvCamDeltaX = (float) (camX - mvPrevCamX);
            mvCamDeltaY = (float) (camY - mvPrevCamY);
            mvCamDeltaZ = (float) (camZ - mvPrevCamZ);
        } else {
            mvPushMatrix.set(mvCurProjView);
            mvCamDeltaX = 0f;
            mvCamDeltaY = 0f;
            mvCamDeltaZ = 0f;
        }
        mvPrevProjView.set(mvCurProjView);
        mvPrevCamX = camX;
        mvPrevCamY = camY;
        mvPrevCamZ = camZ;
        mvHasPrev = true;
    }

    private void recordFrame(RtContext ctx, RtPipeline active, RtPipeline.Variant variant,
                             RtOpticalGuideStatus.Inputs guideInputs, GpuTexture nativeColor) {
        FirstInterfaceImages firstInterface = RtFramePresenter.INSTANCE.isActive()
                ? ensureFirstInterfaceImages(ctx) : null;
        RtImage mirrorMotion = null;
        if (variant.fgMirrorMotion()) {
            if (fgMirrorMotion == null) {
                fgMirrorMotion = ctx.createDedicatedStorageImageDeferred(renderW, renderH, VK10.VK_FORMAT_R16G16_SFLOAT,
                        RtContext.MEMORY_PRIORITY_CRITICAL, "FG mirror motion");
            }
            mirrorMotion = fgMirrorMotion;
        }
        var gpuTimings=RtGpuFrameTimings.INSTANCE;
        gpuTimings.ensureResources(ctx);gpuTimings.poll();
        gpuTimings.frameSize(renderW,renderH,displayW,displayH,CausticaConfig.Rt.Hdr.enabled());
        int[] gpuStageTokens=gpuTimings.beginDetailedFrame(frameCounter);boolean timingEnqueued=false;
        try {
        long dstImage = vkImage(nativeColor);
        var encoder = (VulkanCommandEncoder) ((CommandEncoderAccessor) RenderSystem.getDevice().createCommandEncoder()).caustica$getBackend();
        RtGpuExecutor gpuExecutor = ctx.gpuExecutor();
        // Reserve the graphics-use value that guards this frame's reusable TLAS and entity resources.
        RtGpuExecutor.GraphicsUse graphicsUse = gpuExecutor.beginGraphicsUse(encoder);
        RtGpuExecutor.GraphicsUseWaiter graphicsUseWaiter = gpuExecutor.graphicsUseWaiter();
        pendingGraphicsUse = graphicsUse;
        RtEntities.FrameEntities frameEntities = null;
        RtLodScene.Frame lodFrame = null;
        RtNativeSurface.Frame nativeSurfaceFrame=null;
        VkCommandBuffer cmd = encoder.allocateAndBeginTransientCommandBuffer();
        RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_COMMAND_BUFFER, cmd.address(), "composite command buffer");
        int debugView = guideInputs.debugView();
        boolean psrRequested = guideInputs.psrVariant();
        var maskSupport = RtDlssRr.INSTANCE.maskSupport();
        var guidePlan = guideInputs.resolve(distantFrame != null, maskSupport);
        RtTerrain terrain = RtTerrain.currentOrNull();
        RtDlssRr.Evaluation rrResult = guideInputs.rrPath()
                ? RtDlssRr.Evaluation.UNAVAILABLE : RtDlssRr.Evaluation.NOT_ATTEMPTED;
        try (MemoryStack stack = MemoryStack.stackPush(); RtDebugLabels.Scope frameLabel = RtDebugLabels.scope(ctx, cmd, "composite frame")) {
            if (firstInterface != null && !firstInterfaceInitialized) {
                ctx.recordStorageImageInitialization(cmd,stack,firstInterface.depth(),firstInterface.motion());
            }
            if (mirrorMotion != null && !fgMirrorMotionInitialized) {
                ctx.recordStorageImageInitialization(cmd, stack, mirrorMotion);
            }
            // RR drives the upscale: trace + jitter at render res, DLSS-RR denoises+upscales to display.
            // Jitter is suppressed for the no-RR reference and for the debug guide views (raw inspection).
            boolean rrPath = guideInputs.rrPath();
            float jitterX = 0f;
            float jitterY = 0f;
            if (rrPath) {
                CausticaJitter.INSTANCE.prepare(renderW, renderH, displayW);
                jitterX = CausticaJitter.INSTANCE.jitterPixelsX() * jitterSignX();
                jitterY = CausticaJitter.INSTANCE.jitterPixelsY() * jitterSignY();
            }
            // Snapshot the exact guides' sampling displacement, including zero for no-RR/debug frames.
            // FG uses clip-space units; RR below keeps its existing render-pixel convention.
            fgGuideJitterX = RtFgCamera.clipJitter(jitterX, renderW);
            fgGuideJitterY = RtFgCamera.clipJitter(jitterY, renderH);

            // Select the next BDA ring slot; the generated WorldPushData serializer fills it once all
            // frame-derived values (including entity addresses and block-breaking entries) are known.
            pushSlot = (pushSlot + 1) % PUSH_RING;
            PushSlot selectedPushSlot = pushRing[pushSlot];
            graphicsUseWaiter.await(selectedPushSlot.graphicsUse);
            selectedPushSlot.graphicsUse.mark(graphicsUse);
            RtBuffer pushBuf = selectedPushSlot.buffer;
            ByteBuffer push = MemoryUtil.memByteBuffer(pushBuf.mapped, WORLD_PUSH_SIZE);
            frameInvViewProj.set(frameProjection).mul(frameViewRotation).invert();
            // flags: camera-in-water (so the path tracer starts in the water medium when the eye is
            // submerged, fixing the air→water first-segment orientation) + W1 wave normals. Bit 1 used to
            // gate a Lambertian fallback BRDF that nothing ever turned off; the GGX path is unconditional
            // now, so that bit is unused rather than reassigned, to avoid a stale reader elsewhere.
            int flags = 0;
            if (distantFrame != null) flags |= 1 << 13;
            if (firstInterface != null) flags |= FIRST_INTERFACE_GUIDES_FLAG;
            flags |= guidePlan.flags();
            boolean mirrorPsr = guidePlan.flags() != 0;
            int psrOptions = guidePlan.options();
            if (mirrorPsr != mirrorPsrLastFrame || psrOptions != psrOptionsLastFrame) {
                RtDlssRr.INSTANCE.requestHistoryReset();
                dofHistoryValid = false;
                fgReset = true;
                mirrorPsrLastFrame = mirrorPsr;
                psrOptionsLastFrame = psrOptions;
            }
            // OMM encodes mip-zero binary opacity in the BLAS; changing the any-hit
            // predicate while OMM is active would silently disagree with traversal.
            boolean cutoutCoverage = (rrPath || (RtDlssRr.enabled() && debugView != 0))
                    && CausticaConfig.Rt.DlssRr.CUTOUT_COVERAGE.value()
                    && !RtDeviceBringup.ommEnabled();
            if (cutoutCoverage) flags |= 1 << 1;
            if (cutoutCoverage != cutoutCoverageLastFrame) {
                RtDlssRr.INSTANCE.requestHistoryReset();
                cutoutCoverageLastFrame = cutoutCoverage;
            }
            if(debugView==0&&distantTerrain!=null&&distantTerrain.prepareLightingProbe(distantFrame))flags|=RtNativeSurfaceProbe.LIGHTING_FLAG;
            var level = Minecraft.getInstance().level;
            if (level != null) {
                cameraBlockPos.set(Mth.floor(camX), Mth.floor(camY), Mth.floor(camZ));
                // Height-aware, mirroring vanilla's own Camera.getFluidInCamera(): a plain block-granular
                // test wrongly flags the eye submerged anywhere in a water column's top block, even well
                // above its actual surface (shallow/flowing water, or standing with your head just over a
                // source block).
                FluidState fs = level.getFluidState(cameraBlockPos);
                if (fs.is(FluidTags.WATER) && camY < cameraBlockPos.getY() + fs.getHeight(level, cameraBlockPos)) {
                    flags |= 0b01;
                }
            }
            int waterSystem = CausticaConfig.Rt.Composite.WATER_SYSTEM.value();
            RtWaterProfile waterProfile = RtWaterProfile.resolve(waterSystem,
                    CausticaConfig.Rt.Composite.WATER_V05_RIPPLES.value(),
                    CausticaConfig.Rt.Composite.WATER_V05_CAUSTICS.value());
            int waterIndirect = CausticaConfig.Rt.Composite.WATER_INDIRECT.value();
            if (previousWaterProfile != null && (!previousWaterProfile.equals(waterProfile)
                    || waterIndirect != previousWaterIndirect)) {
                // Never reproject one wave field or its cached caustics into another.
                RtDlssRr.INSTANCE.requestHistoryReset();
                radianceCache.invalidate();
                if (waterProfile.ripples() != previousWaterProfile.ripples()) hpWater.invalidate();
                waterShaftHistoryValid = false;
                waterWaveTimeValid = false;
                fgReset = true;
            }
            previousWaterProfile = waterProfile;
            previousWaterIndirect = waterIndirect;
            boolean cameraInWater = (flags & 1) != 0;
            if (cameraInWater != lastCameraInWater) {
                fgReset = true;
                waterShaftHistoryValid = false;
                lastCameraInWater = cameraInWater;
            }
            if (waterWaves()) {
                flags |= 0b10000; // W1: animated water wave normals
            }
            if (waterFog()) {
                flags |= 0b100000; // W2: water-medium fog and Tyndall scattering
            }
            if (airFog()) {
                flags |= 1 << 6;
            }
            if (volumetricLight()) {
                flags |= 1 << 7;
            }
            boolean skyClouds = CausticaConfig.Rt.Composite.PLANAR_CLOUDS.value() && level != null
                    && level.dimensionType().hasSkyLight() && !level.dimensionType().hasCeiling();
            if (skyClouds) flags |= 1 << 9;
            boolean volumeClouds = variant.volumeClouds();
            if (volumeClouds) flags |= 1 << 12;
            flags |= CausticaConfig.Rt.Composite.CLOUD_QUALITY.value() << 10;
            flags |= Math.round(CausticaConfig.Rt.Composite.CLOUD_DENSITY.value() * 100.0f) << 24;
            flags |= RtParallax.flags(CausticaConfig.Rt.Composite.PARALLAX.value(),
                    CausticaConfig.Rt.Composite.PARALLAX_DEPTH.value());

            // W1/W2 water parameters: camera-biome tint plus wrapped animation time. Per-water-body tint
            // comes from the primitive; this is the fallback for a camera already inside the medium.
            float wtr = 0.25f, wtg = 0.46f, wtb = 0.9f; // neutral ocean-ish default if no level/biome
            if (level != null) {
                int wc = BiomeColors.getAverageWaterColor(level, cameraBlockPos);
                wtr = ((wc >> 16) & 0xFF) / 255f;
                wtg = ((wc >> 8) & 0xFF) / 255f;
                wtb = (wc & 0xFF) / 255f;
            }
            float waterWaveTime = (float) (System.nanoTime() / 1.0e9 % 3600.0);
            float waterWaveDelta = waterWaveTime - previousWaterWaveTime;
            // A first frame, long pause, or one-hour phase wrap has no adjacent wave frame to reproject.
            // Use the current phase so the reflection MV is neutral instead of manufacturing a huge jump.
            float priorWaterWaveTime = waterWaveTimeValid
                    && waterWaveDelta >= 0f && waterWaveDelta <= 0.25f
                    ? previousWaterWaveTime : waterWaveTime;
            previousWaterWaveTime = waterWaveTime;
            waterWaveTimeValid = true;
            Float4 waterParams = new Float4(wtr, wtg, wtb, waterWaveTime);
            // W1 wave-domain anchor: the terrain rebase origin reduced mod 4096 (kept small for shader
            // float precision). hitPos.xz (rebased) + anchor reconstructs a world-pinned coordinate, so the
            // ripple pattern stays fixed in the world as the player moves and the rebase origin shifts.
            Float4 waterAnchor = new Float4(terrain.blockX & WATER_ANCHOR_MASK,
                    terrain.blockZ & WATER_ANCHOR_MASK, priorWaterWaveTime, waterFogStrength());

            // Rebuild the TLAS this frame from static section instances merged with dynamic entity
            // instances, bind it into the pipeline's descriptor ring, record the build, then barrier so
            // the trace sees the finished TLAS. Section BLASes are already built (async, by RtTerrain);
            // only the cheap instance-level TLAS is rebuilt per frame. Retired terrain geometry/table
            // generations are reclaimed by graphics-timeline completion.
            // Entity BLASes are built inline below and merged into the per-frame TLAS. geomTableAddr
            // feeds the hit shader entity path (per-prim normal/tint) and motion vectors.
            boolean completeCameraSurface=distantFrame!=null&&distantFrame.surface()!=null&&distantFrame.surface().completeGenerationMetadata();
            boolean captureShadowSelection = (flags & RtNativeSurfaceProbe.LIGHTING_FLAG) != 0;
            lodFrame = lodScene.prepare(ctx, cmd, terrain, lodMeshes, lodProjectionActive, camX, camZ,
                    completeCameraSurface, captureShadowSelection);
            java.util.List<RtAccel.Instance> baseInstances=terrain.staticInstances();
            if(!lodFrame.instances().isEmpty()){
                var combined=new java.util.ArrayList<RtAccel.Instance>(baseInstances.size()+lodFrame.instances().size());combined.addAll(baseInstances);combined.addAll(lodFrame.instances());baseInstances=combined;
            }
            RtEntities.FrameEntities fe = RtEntities.INSTANCE.beginFrame(ctx, baseInstances,
                    terrain.blockX, terrain.blockY, terrain.blockZ, camX, camY, camZ, frameProjection, frameViewRotation);
            frameEntities = fe;
            if (fe.hasWaterMask()) {
                flags |= 1 << 2; // BOAT_WATER_MASK_FLAG: floating boat water-suppression cavity active in CULL_WATER_MASK
            }
            // Block-breaking overlay: resolves each destroy-stage RenderType's texture into the
            // SAME bindless entity-texture array (destroy_stage_N.png is a standalone Sampler0 texture,
            // not a block-atlas sprite — see ModelBakery.BREAKING_LOCATIONS/DESTROY_TYPES), so any newly
            // resolved slot rides along with the uploadPending() call right below.
            BreakEntry[] breaking = breakingEntries(terrain);
            SkyPush sky = skyPush(terrain);
            var client = Minecraft.getInstance();
            float amount = CausticaConfig.Rt.Composite.CLOUD_COVERAGE.value();
            var forecast = cloudForecast.update(level, level == null ? 0L : level.getGameTime(),
                    client.getDeltaTracker().getGameTimeDeltaPartialTick(false), amount,
                    sky.weather().x(), sky.weather().y(), volumeClouds && CausticaConfig.Rt.Composite.VARIABLE_CLOUDS.value(),
                    volumeClouds ? CausticaConfig.Rt.Composite.CLEARING_SECONDS.value() : 0,
                    sky.weather().z(), client.options.hideLightningFlash().get() || level == null || !level.canHaveWeather());
            // Sign selects the post-rain integration path. Zero disables both.
            float rainBeams = forecast.opening() * CausticaConfig.Rt.Composite.RAIN_BREAK_RAYS.value();
            if (CausticaConfig.Rt.Composite.PARALLEL_RAIN_COLUMNS.value()) {
                boolean columnsEnabled = volumeClouds && skyClouds && volumetricLight()
                        && CausticaConfig.Rt.Composite.CLOUD_SHADOW_CACHE.value()
                        && CausticaConfig.Rt.Composite.CLOUD_SHADOW_STRENGTH.value() > 0
                        && CausticaConfig.Rt.Composite.SHAFT_STRENGTH.value() > 0
                        && sky.sunDir().y() > 0.10f && sky.lightDir().y() > 0.10f;
                rainBeams = columnsEnabled ? -rainBeams : 0f;
            }
            Float4 climate = new Float4(forecast.rainOffset(), forecast.thunderOffset(),
                    rainBeams,
                    forecast.flash() * CausticaConfig.Rt.Composite.STORM_FLASH.value());
            Float4 lighting = new Float4(CausticaConfig.Rt.Composite.AMBIENT_LIGHT.value(),
                    CausticaConfig.Rt.Composite.DIRECT_LIGHT.value(),
                    CausticaConfig.Rt.Composite.INDIRECT_LIGHT.value(),
                    CausticaConfig.Rt.Composite.EMISSIVE_LIGHT.value());
            if (!lighting.equals(previousLighting)) {
                radianceCache.invalidate();
                previousLighting = lighting;
            }
            Float4 daylight = new Float4(CausticaConfig.Rt.Composite.DAY_CONTRAST.value(),
                    CausticaConfig.Rt.Composite.SUN_GLARE.value(),
                    CausticaConfig.Rt.Composite.CLOUD_SUNLIGHT.value(), forecast.azimuth());
            // Full X/Z rebase keeps the non-periodic cloud field continuous across terrain rebases.
            // Float integer precision becomes coarse only at extreme coordinates beyond ~16M blocks.
            Float4 cloudAnchor = new Float4(terrain.blockX, terrain.blockZ,
                    forecast.coverage(), CausticaConfig.Rt.Composite.CLOUD_SPEED.value());
            // One CPU profile drives ambient extinction and directional shafts, including both user
            // density multipliers. The low layer is analytic too; it needs no raymarch or extra images.
            var fogLevel = Minecraft.getInstance().level;
            RtAirFog.Profile fog = airFog.update(fogLevel, fogLevel != null ? fogLevel.getGameTime() : 0L,
                    sky.sunDir().x(), sky.sunDir().y(), sky.weather().x(), sky.weather().y(),
                    new RtAirFog.Settings(airFogStrength(), CausticaConfig.Rt.Composite.AIR_FOG_BASE.value(),
                            CausticaConfig.Rt.Composite.AIR_FOG_VISIBILITY.value(),
                            CausticaConfig.Rt.Composite.AIR_FOG_MORNING.value(),
                            CausticaConfig.Rt.Composite.AIR_FOG_NOON.value(),
                            CausticaConfig.Rt.Composite.AIR_FOG_EVENING.value(),
                            CausticaConfig.Rt.Composite.AIR_FOG_NIGHT.value(),
                            CausticaConfig.Rt.Composite.AIR_FOG_RAIN.value(),
                            CausticaConfig.Rt.Composite.AIR_FOG_THUNDER.value(),
                            CausticaConfig.Rt.Composite.AIR_FOG_LOW_LAYER.value(),
                            CausticaConfig.Rt.Composite.AIR_FOG_LAYER_STRENGTH.value()));
            float hazeDepth = CausticaConfig.Rt.Composite.AIR_FOG_DEPTH.value();
            Float4 airVolume = new Float4(fog.baseDensity() * hazeDepth, 0.012f, 64.0f - terrain.blockY, 512.0f);
            Float4 airLayer = new Float4(fog.layerDensity() * hazeDepth,
                    1.0f / CausticaConfig.Rt.Composite.AIR_FOG_LAYER_THICKNESS.value(),
                    CausticaConfig.Rt.Composite.AIR_FOG_LAYER_HEIGHT.value() - terrain.blockY,
                    RtFogNoise.patchPeak(fog.effectiveScale(), CausticaConfig.Rt.Composite.AIR_FOG_LAYER_THICKNESS.value()));
            float patchAmount = CausticaConfig.Rt.Composite.AIR_FOG_PATCHES.value()
                    ? CausticaConfig.Rt.Composite.AIR_FOG_PATCH_STRENGTH.value() : 0.0f;
            double fogSeconds = fogLevel == null ? 0.0 : ((double) fogLevel.getGameTime()
                    + Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false)) / 20.0;
            Float4[] fogWaves = RtFogNoise.waves(fogSeconds, CausticaConfig.Rt.Composite.AIR_FOG_PATCH_SCALE.value(),
                    CausticaConfig.Rt.Composite.AIR_FOG_PATCH_SPEED.value(), terrain.blockX, terrain.blockY, terrain.blockZ);
            boolean fogMediumActive = (flags & 192) != 0 && airVolume.x() + airLayer.x() + airLayer.w() * patchAmount > 0.0f;
            var fogField = RtFogExposure.INSTANCE.update(fogLevel, Mth.floor(camX), Mth.floor(camY), Mth.floor(camZ),
                    fogLevel != null ? fogLevel.getGameTime() : 0L,
                    fogMediumActive && CausticaConfig.Rt.Composite.AIR_FOG_SHELTER.value());
            if (fogField != null && selectedPushSlot.fogField != fogField) {
                // The existing slot wait above guards this host write as well as WorldPush: no buffer
                // is rewritten while a prior frame can read it, and unchanged generations upload once.
                if (selectedPushSlot.fogBuffer == null) {
                    selectedPushSlot.fogBuffer = ctx.createBuffer(RtFogExposureField.CAPACITY,
                            VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, true, "rt local fog " + pushSlot);
                }
                MemoryUtil.memByteBuffer(selectedPushSlot.fogBuffer.mapped, RtFogExposureField.CAPACITY)
                        .put(fogField.packed());
                selectedPushSlot.fogBuffer.flush(0L, fogField.packed().length);
                selectedPushSlot.fogField = fogField;
            }
            long fogFieldAddress = fogField == null ? 0L : selectedPushSlot.fogBuffer.deviceAddress;
            boolean sssEnabled = CausticaConfig.Rt.Composite.SSS.value();
            float sssStrength = sssEnabled ? CausticaConfig.Rt.Composite.SSS_STRENGTH.value() : 0.0f;
            int sssBits = 0x8000_0000 | (sssEnabled ? 1 : 0)
                    | ((CausticaConfig.Rt.Composite.SSS_QUALITY.value() & 3) << 1);
            Float4 fogFieldOrigin = fogField == null ? new Float4(0, 0, 0, sssStrength)
                    : new Float4(fogField.x() - terrain.blockX, fogField.y() - terrain.blockY,
                            fogField.z() - terrain.blockZ, sssStrength);
            Int4 fogFieldDims = fogField == null ? new Int4(0, 0, 0, sssBits)
                    : new Int4(fogField.sizeX(), fogField.sizeY(), fogField.sizeZ(), sssBits);
            Float4 cloudShape = new Float4(CausticaConfig.Rt.Composite.CLOUD_DISTANCE.value(),
                    CausticaConfig.Rt.Composite.CLOUD_TYPE.value(), CausticaConfig.Rt.Composite.CLOUD_TOWERS.value(),
                    CausticaConfig.Rt.Composite.CLOUD_FRACTUS.value());
            Float4 cloudStyle = new Float4(CausticaConfig.Rt.Composite.CLOUD_SHEAR.value(),
                    CausticaConfig.Rt.Composite.CLOUD_RELIEF.value(), CausticaConfig.Rt.Composite.CLOUD_MIDDLE.value(),
                    CausticaConfig.Rt.Composite.CLOUD_CIRRUS.value());
            Float4 cloudLighting = new Float4(CausticaConfig.Rt.Composite.CLOUD_DIFFUSE.value(),
                    CausticaConfig.Rt.Composite.CLOUD_SILVER.value(), CausticaConfig.Rt.Composite.CLOUD_WARMTH.value(),
                    CausticaConfig.Rt.Composite.SKY_BLUE.value());
            // Keep the feature bits in the existing cloud vector so a toggle also invalidates history.
            int cloudFeatures = (CausticaConfig.Rt.Composite.CLOUD_SHADOW_CACHE.value() ? 1 : 0)
                    | (CausticaConfig.Rt.Composite.CLOUD_LIGHT_VOLUME.value() ? 2 : 0)
                    | (CausticaConfig.Rt.Composite.CLOUD_FAR_DETAIL.value() ? 4 : 0)
                    | (CausticaConfig.Rt.Composite.CLOUD_SCULPTED_EDGES.value() ? 8 : 0);
            if (volumeClouds && CausticaConfig.Rt.Composite.CLOUD_PHI_FWD.value()) {
                cloudFeatures |= 1 << 18;
                if (CausticaConfig.Rt.Composite.CLOUD_BOUNDARY.value()) cloudFeatures |= 1 << 19;
            }
            if (volumeClouds) {
                // cloudShadow.x is a float. Bit 23 is the last exact integer flag.
                if (CausticaConfig.Rt.Composite.CLOUD_PROFILES.value()) cloudFeatures |= 1 << 20;
                if (CausticaConfig.Rt.Composite.CLOUD_STRATOCUMULUS.value()) cloudFeatures |= 1 << 21;
                if (CausticaConfig.Rt.Composite.CLOUD_UPPER.value()) cloudFeatures |= 1 << 22;
                if (CausticaConfig.Rt.Composite.CLOUD_LAYER_WEATHER.value()) cloudFeatures |= 1 << 23;
            }
            if (!skyClouds) cloudFeatures = 0;
            boolean towers = volumeClouds && cloudVolume.hasTower(ctx,
                    skyClouds && CausticaConfig.Rt.Composite.CLOUD_VOXEL_TOWER.value());
            int softness = Math.round(CausticaConfig.Rt.Composite.CLOUD_SOFTNESS.value() * 100);
            if (softness != 100) cloudFeatures |= (softness + 1) << 10;
            if (towers && CausticaConfig.Rt.Composite.CLOUD_WEATHER.value()
                    && CausticaConfig.Rt.Composite.CLOUD_MULTIPLE_TOWERS.value()
                    && CausticaConfig.Rt.Composite.CLOUD_MODEL.value() == 1) cloudFeatures |= 512;
            if (towers) cloudFeatures |= CausticaConfig.Rt.Composite.CLOUD_MODEL.value() << 6;
            if (towers && CausticaConfig.Rt.Composite.CLOUD_MULTIPLE_TOWERS.value()) cloudFeatures |= 16;
            if (towers && cloudVolume.hasClearance() && CausticaConfig.Rt.Composite.CLOUD_DISTANCE_SKIP.value())
                cloudFeatures |= 32;
            Float4 cloudShadow = new Float4(cloudFeatures,
                    CausticaConfig.Rt.Composite.CLOUD_SHADOW_STRENGTH.value(),
                    CausticaConfig.Rt.Composite.CLOUD_LAYER_SHADOW.value(),
                    CausticaConfig.Rt.Composite.CLOUD_GAP_RAYS.value());
            Float4 cloudTower = cloudPlacement.update(level,
                    towers,
                    CausticaConfig.Rt.Composite.CLOUD_GROUPS.value(), camX, camZ, terrain.blockX, terrain.blockZ,
                    sky.weather().w(), cloudAnchor.w());
            if (towers) cloudTower = new Float4(cloudTower.x(), cloudTower.y(), cloudVolume.towerWeight(), cloudTower.w());
            float cloudBaseY = sky.weatherColor().w() + terrain.blockY;
            dev.comfyfluffy.caustica.rt.pipeline.RtCloudHistory.Frame cloudFrame;
            if (volumeClouds) {
                int cloudSettings = java.util.Objects.hash(CausticaConfig.Rt.Composite.CLOUD_LAYERS.value(),
                        CausticaConfig.Rt.Composite.CLOUD_SAMPLES.value(), CausticaConfig.Rt.Composite.CLOUD_QUALITY.value(),
                        CausticaConfig.Rt.Composite.CLOUD_COVERAGE.value(), CausticaConfig.Rt.Composite.CLOUD_DENSITY.value(),
                        CausticaConfig.Rt.Composite.CLOUD_SPEED.value(), sky.weatherColor().w() + terrain.blockY,
                        CausticaConfig.Rt.Composite.VARIABLE_CLOUDS.value(), CausticaConfig.Rt.Composite.CLEARING_SECONDS.value(),
                        daylight.z(), cloudShape, cloudStyle, cloudLighting, cloudShadow, towers, cloudTower.w(), CausticaConfig.Rt.Composite.SUNSET_HALO.value());
                cloudFrame = cloudHistory.update(new dev.comfyfluffy.caustica.rt.pipeline.RtCloudHistory.State(
                        level, cloudSettings, camX, camY, camZ, sky.lightDir().x(), sky.lightDir().y(), sky.lightDir().z(),
                        sky.weather().x(), sky.weather().y(), Math.max(sky.weather().z(),climate.w()), sky.weather().w()), frameCounter, System.nanoTime());
            } else {
                cloudHistory.clear();
                cloudFrame = new dev.comfyfluffy.caustica.rt.pipeline.RtCloudHistory.Frame(true, 1.0f / 60.0f);
            }
            long nativeSurfaceAddress = 0;
            long nativeSurfaceSet = 0;
            if (variant.usesDistantSurface()) {
                nativeSurfaceFrame = nativeSurface.prepare(cmd, lodFrame.nearCoverageReady() ? distantFrame : null, renderW, renderH);
                nativeSurfaceAddress = nativeSurfaceFrame.address();
                nativeSurfaceSet = nativeSurfaceFrame.descriptor();
            }
            int risCandidates = RtIndoorDiag.INSTANCE.resolveRisCandidates(
                    CausticaConfig.Rt.Lights.RIS_CANDIDATES.value());
            boolean presamplePools = CausticaConfig.Rt.Lights.PRESAMPLE_POOL.value();
            long lightGlobalPoolAddr = presamplePools && terrain.lightBufferAddress() != 0L
                    ? lightPresampler.ensurePoolAddress(ctx, terrain.lightCount(), risCandidates) : 0L;
            int pooledCellCount = presamplePools ? terrain.lightGridPooledCellCount() : 0;
            long lightCellPoolAddr = presamplePools && terrain.lightBufferAddress() != 0L && pooledCellCount > 0
                    ? lightPresampler.ensureLocalPoolAddress(ctx, pooledCellCount, risCandidates) : 0L;
            boolean sharcActive = RtIndoorDiag.INSTANCE.resolveRadianceCache(
                    CausticaConfig.Rt.Lights.RADIANCE_CACHE.value())
                    && debugView == 0
                    && maxBounces() >= 2;
            boolean pathStatsActive = RtIndoorDiag.INSTANCE.pathStatsEnabled() && debugView == 0;
            long diagStatsAddr = pathStatsActive ? RtIndoorDiag.INSTANCE.ensureStatsAddress(ctx) : 0L;
            long sharcConfigAddr = (sharcActive || pathStatsActive)
                    ? radianceCache.ensureConfigAddress(ctx) : 0L;
            boolean hpWaterEnabled = waterProfile.needsHpWater();
            long hpWaterConfigAddr = hpWaterEnabled ? hpWater.ensureConfigAddress(ctx) : 0L;
            float windStrength = waterWaveStrength();
            boolean windWaves = (flags & 16) != 0 && windStrength > 0f;
            float waveHeave = CausticaConfig.Rt.Composite.WATER_WAVE_HEAVE.value();
            if (hpWaterEnabled && hpWaterConfigAddr != 0L) {
                // Camera world forward direction = -positiveZ(viewRotation)
                float hpLookX = -frameViewRotation.m02();
                float hpLookZ = -frameViewRotation.m22();
                hpWater.prepare(ctx, cmd, level, camX, camY, camZ,
                        hpLookX, hpLookZ,
                        terrain.blockX, terrain.blockY, terrain.blockZ,
                        frameCounter, waterWaveTime,
                        sky.lightDir().x(), sky.lightDir().y(), sky.lightDir().z(), sky.sunDir().w(),
                        windWaves, cameraInWater,
                        waterProfile.ripples() ? CausticaConfig.Rt.Composite.HPWATER_RIPPLE_STRENGTH.value() : 0f,
                        waterProfile.caustics() == RtWaterProfile.PHOTONS
                                ? CausticaConfig.Rt.Composite.HPWATER_CAUSTIC_STRENGTH.value() : 0f,
                        CausticaConfig.Rt.Composite.HPWATER_DISPERSION.value(),
                        CausticaConfig.Rt.Composite.HPWATER_CAUSTIC_DEPTH.value(),
                        waterSystem == CausticaConfig.Rt.Composite.WATER_HP ? CausticaConfig.Rt.Composite.HPWATER_FOAM.value() : 0f,
                        CausticaConfig.Rt.Composite.HPWATER_CAUSTIC_MODE.value() == 0,
                        waterFogStrength(), sky.weather().x(),
                        waterSystem == CausticaConfig.Rt.Composite.WATER_HP && !cameraInWater
                                && waveHeave > 0.001f && CausticaConfig.Rt.Composite.WATER_HEIGHT_CACHE.value());
            } else {
                hpWater.invalidate();
            }
            boolean waveMotion = windWaves || hpWater.hasRipples();
            int activeCaustics = waterProfile.caustics();
            if (activeCaustics == RtWaterProfile.PHOTONS && !hpWater.causticLookupEnabled())
                activeCaustics = RtWaterProfile.OFF;
            // B1 rejects mirrors before writing the bounce-1 handoff. PSR
            // can therefore coexist with B1 on the other primary surfaces.
            boolean runDirectCompute = Boolean.parseBoolean(System.getProperty("caustica.rt.directCompute", "true"))
                    && spp() == 1 && debugView == 0
                    && primaryHitBuffer != null && !pathStatsActive
                    && RtIndoorDiag.INSTANCE.diagFlags() == 0;
            boolean compactIndirect = runDirectCompute && RtDeviceBringup.traceRaysIndirectEnabled();
            dev.comfyfluffy.caustica.rt.entity.RtHandLight.Sample handLight =
                    dev.comfyfluffy.caustica.rt.entity.RtHandLight.INSTANCE.sample(
                            Minecraft.getInstance(), frameViewRotation, camX, camY, camZ,
                            terrain.blockX, terrain.blockY, terrain.blockZ);
            dev.comfyfluffy.caustica.rt.entity.RtHandLight.DroppedLights droppedLights =
                    dev.comfyfluffy.caustica.rt.entity.RtHandLight.INSTANCE.sampleDroppedLights(
                            Minecraft.getInstance(), camX, camY, camZ,
                            terrain.blockX, terrain.blockY, terrain.blockZ);
            WorldPushData framePush = new WorldPushData(
                    frameInvViewProj,
                    new Float3((float) (camX - terrain.blockX), (float) (camY - terrain.blockY),
                            (float) (camZ - terrain.blockZ)),
                    (int) frameCounter,
                    mvPushMatrix,
                    new Float3(mvCamDeltaX, mvCamDeltaY, mvCamDeltaZ),
                    spp(),
                    new Float2(jitterX, jitterY),
                    flags,
                    maxBounces(),
                    sky.sunDir(),
                    sky.lightDir(),
                    sky.lightRadiance(),
                    sky.moonDir(),
                    sky.celestial(),
                    sky.sunUv(),
                    sky.moonUv(),
                    sky.weather(),
                    sky.weatherColor(),
                    cloudAnchor,
                    new Float4(CausticaConfig.Rt.Composite.CLOUD_LAYERS.value(),
                            CausticaConfig.Rt.Composite.CLOUD_SAMPLES.value(), fog.effectiveScale(), volumeClouds ? cloudFrame.seconds() : 0.0f),
                    airVolume,
                    waterParams,
                    waterAnchor,
                    new Float4(windStrength, waterTransparency(), sky.surfaceWetness(), volumetricAbsorption()),
                    mvCurProjView,
                    breaking.length,
                    activeCaustics, waterProfile.ripples() && waveMotion ? 1 : 0,
                    waterIndirect, breaking,
                    // RIS emitter NEE: candidate count (0 = emitter NEE off; the shader also requires
                    // lightCount > 0, so an empty buffer degrades to legacy gather). The light buffer
                    // device addresses themselves are pc.light*Addr — every 64-bit address lives in the
                    // push-constant block; the optional cold fog-field address stays with its parameters.
                    new Float4(terrain.lightRebaseOffsetX(), terrain.lightRebaseOffsetY(),
                            terrain.lightRebaseOffsetZ(), terrain.lightInvGlobalPowerSum()),
                    new Float4(terrain.lightGridOriginX(), terrain.lightGridOriginY(), terrain.lightGridOriginZ(), 16f),
                    new Int4(terrain.lightGridDimX(), terrain.lightGridDimY(), terrain.lightGridDimZ(),
                            RtIndoorDiag.INSTANCE.diagFlags() | (compactIndirect ? COMPACT_INDIRECT_FLAG : 0)),
                    terrain.lightCount(),
                    risCandidates,
                    RtRainExposure.biomeMask(CausticaConfig.Rt.Composite.DRY_BIOME_RAIN.value()),
                    waterSystem,
                    airLayer,
                    fogWaves[0], fogWaves[1], fogWaves[2],
                    new Float4(patchAmount, CausticaConfig.Rt.Composite.SUNSET_HALO.value(),
                            CausticaConfig.Rt.Composite.AIR_FOG_INDIRECT_QUALITY.value() == 0 ? 1.0f : 0.0f, psrOptions),
                    fogFieldAddress, fogFieldOrigin, fogFieldDims,
                    new Float4(dev.comfyfluffy.caustica.rt.entity.RtFirstPerson.INSTANCE.bounds().x,
                            dev.comfyfluffy.caustica.rt.entity.RtFirstPerson.INSTANCE.bounds().y,
                            dev.comfyfluffy.caustica.rt.entity.RtFirstPerson.INSTANCE.bounds().z,
                            dev.comfyfluffy.caustica.rt.entity.RtFirstPerson.INSTANCE.bounds().w),
                    lodFrame.tableAddress(),lodFrame.coverageAddress(),lodFrame.coverageOrigin(),lodFrame.coverageDims(),nativeSurfaceAddress,
                    lodFrame.columnShadowAddress(), lodFrame.columnShadowOrigin(),
                    lightGlobalPoolAddr,
                    primaryHitBuffer != null ? primaryHitBuffer.deviceAddress : 0L,
                    lightCellPoolAddr,
                    sharcConfigAddr,
                    handLight.pos(),
                    handLight.color(),
                    new Float4(CausticaConfig.Rt.Composite.SHAFT_STRENGTH.value(),
                            CausticaConfig.Rt.Composite.SHAFT_WARMTH.value(),
                            CausticaConfig.Rt.Composite.SHAFT_FOCUS.value(),
                            CausticaConfig.Rt.Composite.SHAFT_DISTANCE.value()),
                    new Float4(CausticaConfig.Rt.Composite.AIR_FOG_QUALITY.value(),
                            CausticaConfig.Rt.Composite.SHAFT_CLOUD_CONTRAST.value(),
                            CausticaConfig.Rt.Composite.AIR_FOG_AMBIENT.value(),
                            CausticaConfig.Rt.Composite.SUNSET_WIDTH.value()),
                    new Float4(CausticaConfig.Rt.Composite.WATER_FOG_QUALITY.value(),
                            CausticaConfig.Rt.Composite.WATER_SHAFT_STRENGTH.value(),
                            CausticaConfig.Rt.Composite.WATER_FOG_TURQUOISE.value(),
                            (waterShaftHistoryValid && (flags & 1) != 0 && (flags & 32) != 0
                                    && waterAnchor.w() > 0f && mvHasPrev && debugView == 0
                                    && (mvCamDeltaX * mvCamDeltaX + mvCamDeltaY * mvCamDeltaY + mvCamDeltaZ * mvCamDeltaZ) < 16f * 16f)
                                    ? 1.0f : 0.0f),
                    new Float4(16f * Math.max(1, Minecraft.getInstance().options.getEffectiveRenderDistance()),
                            // The 0.5 profile uses the traced solar reflection without the extra sparkle pass.
                            waterSystem == CausticaConfig.Rt.Composite.WATER_V05 || !waveMotion
                                    ? 0f : CausticaConfig.Rt.Composite.WATER_GLITTER.value(),
                            CausticaConfig.Rt.Composite.MOON_GLOW.value(),
                            CausticaConfig.Rt.Composite.STAR_TWINKLE.value()),
                    droppedLights.count(),
                    packWaterWaveShape(CausticaConfig.Rt.Composite.WATER_WAVE_DENSITY.value(),
                            waveHeave),
                    hpWaterConfigAddr,
                    droppedLights.lights(),
                    cloudShape, cloudStyle, cloudLighting,
                    RtCloudLighting.layer(sky.sunDir(), sky.moonDir(), cloudBaseY, 0, cloudLighting.z()),
                    RtCloudLighting.layer(sky.sunDir(), sky.moonDir(), cloudBaseY, 1, cloudLighting.z()),
                    RtCloudLighting.layer(sky.sunDir(), sky.moonDir(), cloudBaseY, 2, cloudLighting.z()), cloudShadow, cloudTower, climate, daylight, lighting
            );
            framePush.write(push);
            gpuTimings.frameContext(terrain.lightCount(),framePush.risCandidates(),framePush.spp(),framePush.maxBounces(),flags&0xf0);
            pushBuf.flush(0L, WORLD_PUSH_SIZE);
            if (presamplePools) {
                lightPresampler.prepare(ctx, cmd, pushBuf.deviceAddress, terrain.lightBufferAddress(),
                        terrain.lightAliasBufferAddress(), terrain.lightLocalAliasBufferAddress(),
                        terrain.lightGridSpanBufferAddress(), terrain.lightGridCellPoolSpanAddress(),
                        terrain.lightCount(), pooledCellCount, risCandidates);
            }
            if (pathStatsActive) {
                RtIndoorDiag.INSTANCE.prepareStats(ctx, cmd);
            }
            // The primary shortcut combines sky misses and reflected irradiance.
            // Separate them with the normal continuation when GI is adjusted.
            boolean checkerboardGi = sharcActive && runDirectCompute && lighting.z() == 1.0f
                    && CausticaConfig.Rt.Lights.CHECKERBOARD_DIFFUSE_GI.value();
            if ((sharcActive || pathStatsActive) && sharcConfigAddr != 0L) {
                radianceCache.prepare(ctx, cmd, level, terrain.blockX, terrain.blockY, terrain.blockZ,
                        frameCounter, sharcActive, checkerboardGi, diagStatsAddr,
                        sky.lightDir().x(), sky.lightDir().y(), sky.lightDir().z(),
                        sky.sunDir().y() > -0.05f);
            }
            if (!sharcActive) {
                radianceCache.invalidate();
            }
            skyLut.prepare(ctx, cmd, sky.sunDir().x(), sky.sunDir().y(), sky.sunDir().z());
            long cloudSet = 0L;
            if (volumeClouds) {
                gpuTimings.beginStage(cmd, gpuStageTokens, RtGpuFrameTimings.CLOUD_ENVIRONMENT_STAGE);
                cloudSet = cloudVolume.prepare(ctx, cmd, pushBuf.deviceAddress, (int) frameCounter, cloudFrame.reset(),
                        renderW, renderH, framePush, gpuStageTokens);
                gpuTimings.endStage(cmd, gpuStageTokens, RtGpuFrameTimings.CLOUD_ENVIRONMENT_STAGE);
            }
            // Upload any entity textures registered this frame into the bindless set before the trace.
            RtEntityTextures.INSTANCE.uploadPending(active, atlasSampler(ctx));
            // Build the entity BLAS, the TLAS that references it and the terrain BLAS, then the trace.
            // Barriers separate each stage; the graphics-use timeline guards resource reuse.
            if (!fe.blas().isEmpty()) {
                try (RtFrameStats.Scope ignored = RtFrameStats.FRAME.stage("entity.blasRecord")) {
                    RtAccel.recordBlasBuilds(ctx, cmd, fe.blas());
                }
                VulkanCommandEncoder.memoryBarrier(cmd, stack); // entity BLAS writes visible to the TLAS build
            }
            RtAccel.PreparedTlas frameTlas;
            try (RtFrameStats.Scope ignored = RtFrameStats.FRAME.stage("frame.prepareTlas")) {
                frameTlas = RtAccel.prepareTlas(ctx, fe.baseInstances(), fe.dynamicInstances(), tlasRing,
                        graphicsUse);
            }
            // Alias the typed descriptors to live images while the optional writer is disabled.
            active.setTlas(frameTlas.accel.handle, pushBuf.handle, WORLD_PUSH_SIZE,
                    firstInterface != null ? firstInterface.depth().view : gDepth.view,
                    firstInterface != null ? firstInterface.motion().view : gMotion.view,
                    mirrorMotion != null ? mirrorMotion.view : gMotion.view,
                    graphicsUse, graphicsUseWaiter);
            currentTlasHandle = frameTlas.accel.handle;
            try (RtFrameStats.Scope ignored = RtFrameStats.FRAME.stage("frame.recordTlas")) {
                gpuTimings.beginStage(cmd,gpuStageTokens,2);
                RtAccel.recordTlasBuild(ctx, cmd, frameTlas);
                gpuTimings.endStage(cmd,gpuStageTokens,2);
            }
            long pixelRecords = Math.multiplyExact((long) renderW, (long) renderH);
            long compactHeaderOffset = compactHeaderOffset(pixelRecords);
            boolean waterLight = (framePush.flags() & 1) != 0
                    ? (framePush.flags() & 32) != 0 && framePush.waterAnchor().w() > 0f
                    : (((framePush.flags() & 16) != 0 && framePush.waterTuning().x() > 0f)
                            || framePush.hpWaterConfigAddr() != 0L)
                            && framePush.skyTuning().y() > 0f;
            boolean useWaterGlintIndirect = debugView == 0 && waterLight && primaryHitBuffer != null;
            if (useWaterGlintIndirect) {
                VK10.vkCmdPipelineBarrier(cmd,
                        VK10.VK_PIPELINE_STAGE_DRAW_INDIRECT_BIT
                                | VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT
                                | KHRRayTracingPipeline.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR,
                        VK10.VK_PIPELINE_STAGE_TRANSFER_BIT,
                        0, null, null, null);
                int glintGroupsX = (displayW + 15) / 16;
                int glintGroupsY = (displayH + 15) / 16;
                long glintCtrlOffset = compactHeaderOffset + COMPACT_CMD_WATER_GLINT_OFFSET;
                if (waterGlintNeedsInitialSweep) {
                    int prevStamp = (((int) frameCounter - 1) & 0x7fffffff) + 1;
                    VK10.vkCmdUpdateBuffer(cmd, primaryHitBuffer.handle, glintCtrlOffset,
                            stack.ints(glintGroupsX, glintGroupsY, 0, prevStamp));
                    waterGlintNeedsInitialSweep = false;
                } else {
                    VK10.vkCmdUpdateBuffer(cmd, primaryHitBuffer.handle, glintCtrlOffset,
                            stack.ints(glintGroupsX, glintGroupsY, 0));
                }
            } else {
                waterGlintNeedsInitialSweep = true;
            }
            VulkanCommandEncoder.memoryBarrier(cmd, stack); // TLAS build & glint ctrl visible to the trace

            // Push the BDA ring slot's address plus the small hot subset used directly by the shaders.
            // Every 64-bit device address the trace needs lives here, not behind worldPushAddr: the
            // section/entity/material tables are read from world.rahit/world.rchit, which never load
            // WorldPush at all, and the RIS light buffers are read from world.rgen's hot inner loop, so
            // none of them should cost an extra BDA dereference to find.
            ByteBuffer pushConstants = stack.malloc(WorldPushConstantsData.BYTE_SIZE);
            new WorldPushConstantsData(pushBuf.deviceAddress, terrain.tableAddress(), fe.geomTableAddr(),
                    RtMaterialRegistry.INSTANCE.tableAddress(),
                    terrain.lightBufferAddress(), terrain.lightAliasBufferAddress(),
                    terrain.lightLocalAliasBufferAddress(), terrain.lightGridCellBufferAddress(),
                    terrain.lightGridSpanBufferAddress(), continuationQueue.deviceAddress,
                    (int) frameCounter, debugView).write(pushConstants);
            if (hpWaterEnabled && hpWaterConfigAddr != 0L) {
                if (hpWater.hasRipples()) {
                    gpuTimings.beginStage(cmd, gpuStageTokens, RtGpuFrameTimings.WAVE_STAGE);
                    hpWater.dispatchWave(cmd);
                    gpuTimings.endStage(cmd, gpuStageTokens, RtGpuFrameTimings.WAVE_STAGE);
                }
                if (hpWater.heightsActiveThisFrame()) {
                    gpuTimings.beginStage(cmd, gpuStageTokens, RtGpuFrameTimings.WATER_HEIGHT_STAGE);
                    active.dispatchHpWaterHeights(cmd, pushConstants);
                    VulkanCommandEncoder.memoryBarrier(cmd, stack);
                    gpuTimings.endStage(cmd, gpuStageTokens, RtGpuFrameTimings.WATER_HEIGHT_STAGE);
                }
                if (hpWater.causticsActiveThisFrame()) {
                    gpuTimings.beginStage(cmd, gpuStageTokens, RtGpuFrameTimings.PHOTON_STAGE);
                    hpWater.prepareCaustics(cmd);
                    active.dispatchHpWaterCaustics(cmd, pushConstants);
                    hpWater.filterAndBuildMips(cmd);
                    gpuTimings.endStage(cmd, gpuStageTokens, RtGpuFrameTimings.PHOTON_STAGE);
                }
            }
            try (RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "world primary trace");
                 RtFrameStats.Scope ignoredStats = RtFrameStats.FRAME.stage("frame.tracePrimary")) {
                gpuTimings.beginStage(cmd,gpuStageTokens,3);
                active.trace(cmd, renderW, renderH, pushConstants, 0, variant, psrRequested, cloudSet, nativeSurfaceSet);
                gpuTimings.endStage(cmd,gpuStageTokens,3);
            }
            VulkanCommandEncoder.memoryBarrier(cmd, stack); // continuation/guide writes visible to pass B
            if (volumeClouds) {
                gpuTimings.beginStage(cmd, gpuStageTokens, RtGpuFrameTimings.CLOUD_VIEW_STAGE);
                cloudVolume.reconstruct(cmd, pushBuf.deviceAddress, renderW, renderH, jitterX, jitterY, sky.weather().w(), gpuStageTokens);
                gpuTimings.endStage(cmd, gpuStageTokens, RtGpuFrameTimings.CLOUD_VIEW_STAGE);
            }
            if (runDirectCompute) {
                if (compactIndirect) {
                    // Guard against prior frame's DRAW_INDIRECT / RT reads before resetting the 3 indirect headers.
                    VK10.vkCmdPipelineBarrier(cmd,
                            VK10.VK_PIPELINE_STAGE_DRAW_INDIRECT_BIT
                                    | KHRRayTracingPipeline.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR,
                            VK10.VK_PIPELINE_STAGE_TRANSFER_BIT,
                            0, null, null, null);
                    VK10.vkCmdUpdateBuffer(cmd, primaryHitBuffer.handle, compactHeaderOffset,
                            stack.ints(0, 1, 1, 0, 0, 1, 1, 0, 0, 1, 1, 0));
                    VkMemoryBarrier.Buffer preCompact = VkMemoryBarrier.calloc(1, stack).sType$Default()
                            .srcAccessMask(VK10.VK_ACCESS_TRANSFER_WRITE_BIT)
                            .dstAccessMask(VK10.VK_ACCESS_SHADER_READ_BIT | VK10.VK_ACCESS_SHADER_WRITE_BIT);
                    VK10.vkCmdPipelineBarrier(cmd,
                            VK10.VK_PIPELINE_STAGE_TRANSFER_BIT,
                            VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                            0, preCompact, null, null);
                }
                try (RtFrameStats.Scope ignoredStats = RtFrameStats.FRAME.stage("frame.traceDirect")) {
                    gpuTimings.beginStage(cmd, gpuStageTokens, RtGpuFrameTimings.DIRECT_STAGE);
                    active.dispatchDirect(cmd, renderW, renderH, pushConstants,
                            !variant.usesDistantSurface(), volumeClouds, cloudSet);
                    gpuTimings.endStage(cmd, gpuStageTokens, RtGpuFrameTimings.DIRECT_STAGE);
                }
                if (compactIndirect) {
                    VkMemoryBarrier.Buffer postDirect = VkMemoryBarrier.calloc(1, stack).sType$Default()
                            .srcAccessMask(VK10.VK_ACCESS_SHADER_WRITE_BIT)
                            .dstAccessMask(VK10.VK_ACCESS_INDIRECT_COMMAND_READ_BIT
                                    | VK10.VK_ACCESS_SHADER_READ_BIT | VK10.VK_ACCESS_SHADER_WRITE_BIT);
                    VK10.vkCmdPipelineBarrier(cmd,
                            VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                            VK10.VK_PIPELINE_STAGE_DRAW_INDIRECT_BIT
                                    | KHRRayTracingPipeline.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR
                                    | VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                            0, postDirect, null, null);
                } else {
                    VulkanCommandEncoder.memoryBarrier(cmd, stack); // Pass B1 writes visible to Pass B2
                }
            }
            try (RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "world indirect trace");
                 RtFrameStats.Scope ignoredStats = RtFrameStats.FRAME.stage("frame.traceIndirect")) {
                gpuTimings.beginStage(cmd, gpuStageTokens, 4);
                if (compactIndirect) {
                    long hdrAddr = primaryHitBuffer.deviceAddress + compactHeaderOffset;
                    active.traceBounceIndirect(cmd, hdrAddr + COMPACT_CMD_SKY_OFFSET, pushConstants, 1, variant, cloudSet, nativeSurfaceSet);
                    active.traceBounceIndirect(cmd, hdrAddr + COMPACT_CMD_BOUNCE_OFFSET, pushConstants, 0, variant, cloudSet, nativeSurfaceSet);
                    active.traceIndirect(cmd, hdrAddr + COMPACT_CMD_COMPLEX_OFFSET, pushConstants, 1, variant, psrRequested, cloudSet, nativeSurfaceSet);
                } else {
                    active.trace(cmd, renderW, renderH, pushConstants, 1, variant, psrRequested, cloudSet, nativeSurfaceSet);
                }
                gpuTimings.endStage(cmd, gpuStageTokens, 4);
            }
            if (sharcActive && sharcConfigAddr != 0L) {
                radianceCache.resolve(cmd);
            }
            if (hpWaterEnabled && hpWaterConfigAddr != 0L) {
                hpWater.recordVisibilityBarrier(cmd);
            }
            if (pathStatsActive) {
                RtIndoorDiag.INSTANCE.copyAndLogStats(cmd, maxBounces(), risCandidates, sharcActive, rrPath, spp());
            }
            VulkanCommandEncoder.memoryBarrier(cmd, stack); // RT writes visible to DLSS reads
            // DLSS-RR denoise + upscale. The RT pass wrote noisy color (render res) + guides;
            // RR reads them and writes the display-res denoised result straight into rrOutput.
            if (rrPath && RtDlssRr.INSTANCE.ensureFeature(cmd.address(), renderW, renderH, displayW, displayH)) {
                try (RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "DLSS-RR evaluate");
                     RtFrameStats.Scope ignoredStats = RtFrameStats.FRAME.stage("frame.dlssRr")) {
                    gpuTimings.beginStage(cmd,gpuStageTokens,5);
                    rrResult = RtDlssRr.INSTANCE.evaluate(cmd.address(), output, gDepth, gMotion, gAlbedo,
                            gSpecAlbedo, gNormal, gSpecMotion, guidePlan.mask() ? gDisocclusionMask : null,
                            rrOutput, renderW, renderH, displayW, displayH,
                            // Ray sampling at pixel+j moves the projected image by -j. NGX wants
                            // that image/projection displacement in render pixels (X right, Y down).
                            -jitterX, -jitterY, frameViewRotation, frameProjection);
                    gpuTimings.endStage(cmd,gpuStageTokens,5);
                }
            }

            // When DLSS-RR did not produce the display-res image (disabled, debug view, or a runtime
            // failure), bring the render-res trace up to display res with a linear blit so the display mapper
            // always has a display-res RT image. With RR off render == display, so this is a 1:1 copy.
            if (!rrResult.successful()) {
                VulkanCommandEncoder.memoryBarrier(cmd, stack);
                try (RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "fallback upscale");
                     RtFrameStats.Scope ignoredStats = RtFrameStats.FRAME.stage("frame.upscale")) {
                    blitUpscale(cmd, stack, output, rrOutput);
                }
            }
            VulkanCommandEncoder.memoryBarrier(cmd, stack); // rrOutput visible to exposure histogram

            RtImage displaySource = rrOutput;
            boolean nativeSurfaceReadyForDedicatedRt = distantFrame != null
                    && distantFrame.surface() != null
                    && distantFrame.surface().completeGenerationMetadata()
                    && nativeSurfaceAddress != 0L
                    && variant.usesDistantSurface()
                    && lodFrame != null && lodFrame.nearCoverageReady()
                    && !RtNativeSurfaceProbe.captureRequested();
            prevNativeSurfaceReadyForDedicatedRt = nativeSurfaceReadyForDedicatedRt;
            boolean skipDistantComposite = nativeSurfaceReadyForDedicatedRt && distantFrame.surface().rtOnly();
            if (skipDistantComposite) {
                skippedDistantCompositeFrames = Math.min(skippedDistantCompositeFrames + 1, 100);
            } else {
                skippedDistantCompositeFrames = 0;
            }
            if (distantFrame != null && distantTerrain != null && distantTerrain.hasOutput() && !skipDistantComposite) {
                gpuTimings.beginStage(cmd, gpuStageTokens, RtGpuFrameTimings.DH_COMPOSITE_STAGE);
                displaySource = distantTerrain.record(cmd, rrOutput, output, gAlbedo, gNormal, gDepth, gMotion, gPrimaryProtection,
                        distantFrame, mvCurProjView, frameInvViewProj, mvPushMatrix,
                        mvCamDeltaX, mvCamDeltaY, mvCamDeltaZ, jitterX, jitterY, graphicsUse, framePush,
                        continuationQueue, lodFrame);
                gpuTimings.endStage(cmd, gpuStageTokens, RtGpuFrameTimings.DH_COMPOSITE_STAGE);
                VulkanCommandEncoder.memoryBarrier(cmd, stack);
            }

            // Temporal accumulation reads one history slot and writes the other, so the bindings have
            // to be refreshed every frame rather than cached: the pass never reads and writes the
            // same image, and the two swap after each dispatch.
            RtImage historyRead = dofHistoryImage;
            RtImage historyWrite = dofHistoryOutImage;
            displayPipeline.setImages(displayImage.view, displaySource.view, exposure.image().view,
                    hdrDisplayImage.view, gDepth.view, historyRead.view, historyWrite.view,
                    gMotion.view, waterGlints.view, bloom.outputView(), gDisocclusionMask.view);
            boolean underwaterShaftFrame = debugView == 0 && (framePush.flags() & 1) != 0
                    && (framePush.flags() & 32) != 0 && framePush.waterAnchor().w() > 0f;
            if (debugView == 0 && waterLight) {
                if (useWaterGlintIndirect) {
                    VkMemoryBarrier.Buffer preGlint = VkMemoryBarrier.calloc(1, stack).sType$Default()
                            .srcAccessMask(VK10.VK_ACCESS_SHADER_WRITE_BIT)
                            .dstAccessMask(VK10.VK_ACCESS_INDIRECT_COMMAND_READ_BIT | VK10.VK_ACCESS_SHADER_READ_BIT);
                    VK10.vkCmdPipelineBarrier(cmd,
                            KHRRayTracingPipeline.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR,
                            VK10.VK_PIPELINE_STAGE_DRAW_INDIRECT_BIT | VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                            0, preGlint, null, null);
                    displayPipeline.compositeWaterGlintsIndirect(cmd, primaryHitBuffer.handle,
                            compactHeaderOffset + COMPACT_CMD_WATER_GLINT_OFFSET, jitterX, jitterY);
                } else {
                    displayPipeline.compositeWaterGlints(cmd, displayW, displayH, jitterX, jitterY);
                }
                VulkanCommandEncoder.memoryBarrier(cmd, stack);
            }
            if (underwaterShaftFrame) {
                VK10.vkCmdCopyImage(cmd, waterGlints.image, VK10.VK_IMAGE_LAYOUT_GENERAL,
                        waterGlintsHistory.image, VK10.VK_IMAGE_LAYOUT_GENERAL, copyRegion(stack, renderW, renderH));
                VulkanCommandEncoder.memoryBarrier(cmd, stack);
                waterShaftHistoryValid = true;
            } else {
                waterShaftHistoryValid = false;
            }

            // Auto-exposure meters rrOutput (the post-RR, denoised/converged image), not the raw
            // pre-RR trace: RR has no notion of exposure (DLSS-RR Integration Guide §3.7 — ignore
            // exposure/auto-exposure/sharpness entirely for RR), so this is purely our own metering
            // choice, independent of RR's pipeline placement. Metering the noisy pre-RR buffer made
            // the histogram's log-luminance average biased by Monte-Carlo noise (Jensen's inequality
            // on the concave log()), so the computed exposure drifted with SPP; rrOutput is stable
            // regardless of SPP, keeping exposure consistent.
            try (RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "exposure");
                 RtFrameStats.Scope ignoredStats = RtFrameStats.FRAME.stage("frame.exposure")) {
                gpuTimings.beginStage(cmd,gpuStageTokens,6);
                float maxAutoEv = CausticaConfig.Rt.Exposure.maxEv();
                float sunsetStops = 0;
                if (level != null && level.dimensionType().hasSkyLight()) {
                    maxAutoEv = RtNightLighting.exposureCeiling(CausticaConfig.Rt.Exposure.minEv(),
                            maxAutoEv, sky.sunDir().y());
                    if ((flags & 1) == 0) {
                        sunsetStops = RtNightLighting.sunsetStops(sky.sunDir().x(), sky.sunDir().y(), sky.weather().x());
                        // Avoid dimming caves and lamp-lit interiors as the sun sets outside.
                        if (sunsetStops > 0f) {
                            int skyLight = level.getLightEngine().getLayerListener(LightLayer.SKY).getLightValue(cameraBlockPos);
                            sunsetStops *= smoothstep(0f, 12f, skyLight);
                        }
                    }
                }
                exposure.record(ctx, cmd, stack, displaySource, maxAutoEv - sunsetStops,
                        RtNightLighting.meterStops(sunsetStops, sky.sunDir().y()));
                gpuTimings.endStage(cmd,gpuStageTokens,6);
            }
            VulkanCommandEncoder.memoryBarrier(cmd, stack); // exposure image visible to the display mapper
            RtIndoorDiag.INSTANCE.recordCaptureIfRequested(ctx, cmd, stack,
                    output, rrOutput, gAlbedo, gNormal, gDepth, gMotion, gSpecAlbedo, exposure.image(),
                    camX, camY, camZ, maxBounces(), risCandidates, spp(), sharcActive, rrPath);

            float bloomMix = (debugView == 0 && displayHasBloom && CausticaConfig.Rt.Composite.BLOOM.value())
                    ? dev.comfyfluffy.caustica.rt.pipeline.RtBloom.bloomMixForStrength(
                            CausticaConfig.Rt.Composite.BLOOM_STRENGTH.value())
                    : 0.0f;
            int bloomQuality = CausticaConfig.Rt.Composite.BLOOM_QUALITY.value();
            if (bloomMix > 0.0f) {
                try (RtFrameStats.Scope ignoredStats = RtFrameStats.FRAME.stage("frame.bloom")) {
                    bloom.record(ctx, cmd, stack, displaySource, exposure.image(), bloomQuality);
                }
                VulkanCommandEncoder.memoryBarrier(cmd, stack);
            }

            try (RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "map RT to display");
                 RtFrameStats.Scope ignoredStats = RtFrameStats.FRAME.stage("frame.displayMap")) {
                gpuTimings.beginStage(cmd,gpuStageTokens,7);
                float focusDistance = CausticaConfig.Rt.Composite.DEPTH_OF_FIELD_FOCUS_DISTANCE.value();
                float focusViewZ = -focusDistance;
                float focusClipW = frameProjection.m23() * focusViewZ + frameProjection.m33();
                float focusDepth = Math.abs(focusClipW) > 1.0e-6f
                        ? (frameProjection.m22() * focusViewZ + frameProjection.m32()) / focusClipW : 0.0f;
                float farDepth = Math.abs(frameProjection.m23()) > 1.0e-6f
                        ? frameProjection.m22() / frameProjection.m23() : 0.0f;
                boolean dofEnabled = displayHasDof;
                // Reprojection runs on the motion-vector image DLSS-RR itself consumes: those vectors
                // come from the actual primary hit, so they carry object motion and no back-projection
                // error. They are stored at render resolution, so pass the render -> display scale and
                // let the shader convert. On the first frame after a reset the vectors are zero, so the
                // reprojection is an identity and the depth test rejects its own history.
                float motionScaleX = renderW > 0 ? (float) displayW / (float) renderW : 1f;
                float motionScaleY = renderH > 0 ? (float) displayH / (float) renderH : 1f;
                float cameraTravelSquared = mvCamDeltaX * mvCamDeltaX + mvCamDeltaY * mvCamDeltaY
                        + mvCamDeltaZ * mvCamDeltaZ;
                float motionBlurStrength = debugView == 0 && cameraTravelSquared < 16f * 16f
                        && CausticaConfig.Rt.Composite.MOTION_BLUR.value()
                        ? CausticaConfig.Rt.Composite.MOTION_BLUR_STRENGTH.value() : 0f;
                displayPipeline.dispatch(cmd, displayW, displayH, displayHasHdr,
                        CausticaConfig.Rt.Hdr.paperWhiteNits(), CausticaConfig.Rt.Hdr.headroom(),
                        dofEnabled,
                        CausticaConfig.Rt.Composite.DEPTH_OF_FIELD_STRENGTH.value(),
                        CausticaConfig.Rt.Composite.DEPTH_OF_FIELD_QUALITY.value(),
                        CausticaConfig.Rt.Composite.DEPTH_OF_FIELD_MODE.value(), focusDepth, farDepth,
                        CausticaConfig.Rt.Composite.DEPTH_OF_FIELD_FOREGROUND_QUALITY.value(),
                        dofEnabled && dofHistoryValid, (int) frameCounter,
                        motionScaleX, motionScaleY, motionBlurStrength,
                        debugView == 8 || debugView == 9 || debugView == 10,
                        bloomMix, bloomQuality >= 2);
                if (dofEnabled) {
                    dofHistoryImage = historyWrite;
                    dofHistoryOutImage = historyRead;
                    dofHistoryValid = true;
                }
                gpuTimings.endStage(cmd,gpuStageTokens,7);
            }
            hdrWrittenThisFrame = displayHasHdr;
            VulkanCommandEncoder.memoryBarrier(cmd, stack);

            try (RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "copy composite to main target");
                 RtFrameStats.Scope ignoredStats = RtFrameStats.FRAME.stage("frame.copyOutput")) {
                gpuTimings.beginStage(cmd,gpuStageTokens,8);
                VK10.vkCmdCopyImage(cmd, displayImage.image, VK10.VK_IMAGE_LAYOUT_GENERAL,
                        dstImage, VK10.VK_IMAGE_LAYOUT_GENERAL, copyRegion(stack, displayW, displayH));
                gpuTimings.endStage(cmd,gpuStageTokens,8);
            }
            VulkanCommandEncoder.memoryBarrier(cmd, stack);
        }
        if (VK10.vkEndCommandBuffer(cmd) != VK10.VK_SUCCESS) {
            throw new IllegalStateException("vkEndCommandBuffer(rt composite) failed");
        }
        encoder.execute(cmd); // deferred into the frame's submission — correct for per-frame work
        if (variant.volumeClouds()) cloudVolume.submitted();
        fgFirstInterfaceFrame = firstInterface;
        firstInterfaceInitialized = firstInterface != null;
        if (firstInterface == null && firstInterfaceImages != null) {
            // FG reads through the present encoder after the previous world token.
            // This submitted frame is later than those reads on the graphics queue.
            FirstInterfaceImages retired = firstInterfaceImages;
            gpuExecutor.retireAfterGraphics(graphicsUse, retired::destroy);
            firstInterfaceImages = null;
        }
        fgMirrorMotionFrame = mirrorMotion;
        fgMirrorMotionInitialized = mirrorMotion != null;
        if (mirrorMotion == null && fgMirrorMotion != null) {
            gpuExecutor.retireAfterGraphics(graphicsUse, fgMirrorMotion::destroy);
            fgMirrorMotion = null;
        }
        RtOpticalGuideStatus.observe(new RtOpticalGuideStatus.Frame(guideInputs, guidePlan, maskSupport, rrResult));
        gpuTimings.submitStages(gpuStageTokens,encoder::createFence);timingEnqueued=true;
        if(distantTerrain!=null)distantTerrain.submittedProbe(graphicsUse);
        lodScene.submitted(ctx,lodFrame,graphicsUse);
        nativeSurface.submitted(nativeSurfaceFrame,graphicsUse);
        dev.comfyfluffy.caustica.rt.entity.RtFirstPerson.INSTANCE.submitted();
        // Do not attach a merely reserved token: failed recording may never signal it. Once execute succeeds,
        // every owner in this frame's manifest is protected through the final overlay consumer.
        RtEntities.INSTANCE.markGraphicsUse(frameEntities, graphicsUse);
        }finally{if(!timingEnqueued)gpuTimings.cancelStages(gpuStageTokens);}
    }

    private static int packWaterWaveShape(float density, float heave) {
        int d = Math.clamp(Math.round(Math.clamp(density, 0.0f, 2.0f) * 10000.0f), 0, 20000);
        int h = Math.clamp(Math.round(Math.clamp(heave, 0.0f, 2.5f) * 10000.0f), 0, 25000);
        return 0x8000_0000 | d | (h << 15);
    }

    /**
     * Block-breaking overlay: mirrors vanilla's {@code ClientLevel.destructionProgress()} (populated
     * by network packets, independent of the cancelled {@code LevelRenderer.render()} — see
     * [[rt-native-overlay-tier1]]) into the push's {@code breaking[]} list, so {@code world.rchit} can blend
     * the matching destroy-stage crack texture into a hit terrain block's albedo. Each block's own
     * destroy-stage texture ({@code minecraft:textures/block/destroy_stage_N.png}, resolved via
     * {@link ModelBakery#DESTROY_TYPES}) is a standalone {@code Sampler0} texture, not a block-atlas sprite,
     * so it rides the same bindless entity-texture array as entity textures ({@link RtEntityTextures}).
     */
    private BreakEntry[] breakingEntries(RtTerrain terrain) {
        BreakEntry[] result = new BreakEntry[WorldPushData.BREAKING_CAPACITY];
        int count = 0;
        var level = Minecraft.getInstance().level;
        if (level != null) {
            for (var entry : level.destructionProgress().long2ObjectEntrySet()) {
                if (count >= result.length) {
                    break;
                }
                var progresses = entry.getValue();
                if (progresses == null || progresses.isEmpty()) {
                    continue;
                }
                int stage = Mth.clamp(progresses.last().getProgress(), 0, 9);
                BlockPos pos = BlockPos.of(entry.getLongKey());
                int slot = RtEntityTextures.INSTANCE.slotFor(ModelBakery.DESTROY_TYPES.get(stage));
                result[count++] = new BreakEntry(new Int4(
                        pos.getX() - terrain.blockX,
                        pos.getY() - terrain.blockY,
                        pos.getZ() - terrain.blockZ,
                        slot));
            }
        }
        return count == result.length ? result : java.util.Arrays.copyOf(result, count);
    }

    private record SkyPush(Float4 sunDir, Float4 lightDir, Float4 lightRadiance, Float4 moonDir,
                           Float4 celestial, Float4 sunUv, Float4 moonUv, Float4 weather,
                           Float4 weatherColor, float surfaceWetness) {}

    private record CelestialUv(Float4 sun, Float4 moon) {}

    /**
     * Derive the celestial light from Minecraft's time of day as typed values for {@link WorldPushData}.
     * Celestial angles come from the camera's {@link EnvironmentAttributeProbe} (partial-tick
     * interpolated). {@code caustica.rt.sunNoonSouthDeg} tilts the east-west arc toward south (+Z) at
     * noon.
     */
    private SkyPush skyPush(RtTerrain terrain) {
        float sunX, sunY, sunZ, dayFactor, lx, ly, lz, rr, rg, rb, lightRadius;
        float moonX, moonY, moonZ, moonPhase, starAngle, starBrightness;
        Minecraft mc = Minecraft.getInstance();
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var probe = mc.gameRenderer.mainCamera().attributeProbe();
        var level = mc.level;
        float rain = level != null ? level.getRainLevel(partial) : 0.0f;
        float wetness = surfaceWetness.update(level, level != null ? level.getGameTime() : 0L, rain);
        float thunder = level != null ? level.getThunderLevel(partial) : 0.0f;
        int skyFlashTime = level != null ? ((ClientLevelInvoker) level).caustica$getSkyFlashTime() : 0;
        float lightningFlash = Mth.clamp(skyFlashTime / 2.0f, 0.0f, 1.0f);
        float cloudTime = cloudClock.seconds(level, level == null ? 0L : level.getGameTime(), partial,
                mc.getDeltaTracker().getGameTimeDeltaTicks());
        var fog = probe.getValue(EnvironmentAttributes.FOG_COLOR, partial);
        var cloud = probe.getValue(EnvironmentAttributes.CLOUD_COLOR, partial);
        float cloudHeight = probe.getValue(EnvironmentAttributes.CLOUD_HEIGHT, partial);
        Float3 fogColor = linearColor(fog.x(), fog.y(), fog.z());
        Float3 cloudColor = linearColor(cloud.x(), cloud.y(), cloud.z());
        // Cap the cloud-colour share hard. weatherColor also drives the air fog's radiance (air_volume),
        // and CLOUD_COLOR goes near-black in a thunderstorm, so a full blend erased the fog exactly when
        // the weather should be thickest. The extra darkening for rain/thunder comes from the
        // cover-driven term in the cloud shader instead, which does not touch the fog.
        float weatherBlend = Mth.clamp(rain * 0.65f + thunder * 0.35f, 0.0f, 1.0f) * 0.4f;
        Float4 weather = new Float4(rain, thunder, lightningFlash, cloudTime);
        Float4 weatherColor = new Float4(
                Mth.lerp(weatherBlend, fogColor.x(), cloudColor.x()),
                Mth.lerp(weatherBlend, fogColor.y(), cloudColor.y()),
                Mth.lerp(weatherBlend, fogColor.z(), cloudColor.z()),
                cloudHeight - terrain.blockY + CausticaConfig.Rt.Composite.CLOUD_HEIGHT_OFFSET.value());
        float sunAngle = probe.getValue(EnvironmentAttributes.SUN_ANGLE, partial) * (float) (Math.PI / 180.0);
        float moonAngle = probe.getValue(EnvironmentAttributes.MOON_ANGLE, partial) * (float) (Math.PI / 180.0);
        float sunNoon = Mth.cos(sunAngle);
        sunX = -Mth.sin(sunAngle); sunY = sunNoonY() * sunNoon; sunZ = sunNoonZ() * sunNoon;
        float moonNoon = Mth.cos(moonAngle);
        moonX = -Mth.sin(moonAngle); moonY = sunNoonY() * moonNoon; moonZ = sunNoonZ() * moonNoon;
        moonPhase = probe.getValue(EnvironmentAttributes.MOON_PHASE, partial).index(); // 0 full .. 4 new
        // Stars: use Minecraft's actual celestial rotation + brightness (the same values vanilla's
        // SkyRenderer uses), so the starfield wheels about the celestial pole tied to world time and
        // fades in/out at dusk/dawn exactly like vanilla. STAR_ANGLE is in degrees -> radians.
        starAngle = probe.getValue(EnvironmentAttributes.STAR_ANGLE, partial) * (float) (Math.PI / 180.0);
        starBrightness = probe.getValue(EnvironmentAttributes.STAR_BRIGHTNESS, partial);
        dayFactor = smoothstep(-0.08f, 0.10f, sunY);
        float[] trans = new float[3];
        if (sunY > -0.05f) {
            // Sun stays the NEE light through the whole sunset: its colour/intensity is the atmosphere's
            // own transmittance (same Rayleigh+Mie+ozone march as the sky shader — see
            // atmosphereTransmittance), so it whitens overhead and reddens+dims into the horizon on
            // exactly the curve the visible sky follows. The old hand-tuned warmth ramp switched to the
            // moon at sunY == 0 while the sun was still at ~16% strength, which read as a hard light pop
            // at sunset/sunrise; transmittance is already near zero at the horizon, and the short
            // smoothstep below carries the remainder to exactly zero before the moon takes over.
            atmosphereTransmittance(sunX, sunY, sunZ, trans);
            float fade = smoothstep(-0.05f, 0.005f, sunY);
            float sunPeak = 21.0f;
            // Push the low-sun colour warmer than pure atmospheric transmittance gives, so sunrise and
            // sunset read distinctly golden rather than merely dimmer.
            float warmth = 1.0f - smoothstep(0.02f, 0.30f, sunY);
            lx = sunX; ly = sunY; lz = sunZ;
            rr = sunPeak * trans[0] * fade * (1.0f + 0.35f * warmth);
            rg = sunPeak * trans[1] * fade * (1.0f + 0.08f * warmth);
            rb = sunPeak * trans[2] * fade * (1.0f - 0.20f * warmth);
            // Neutral diffuse fill near the western horizon. The orange aureole
            // belongs to the sky, not every sunlit surface in the world.
            float lowWest = smoothstep(0.0f, 0.8f, -sunX) * (1.0f - smoothstep(0.0f, 0.16f, sunY));
            float energy = 0.2126f * rr + 0.7152f * rg + 0.0722f * rb;
            rr = Mth.lerp(lowWest, rr, 1.28f * energy);
            rg = Mth.lerp(lowWest, rg, 0.96f * energy);
            rb = Mth.lerp(lowWest, rb, 0.76f * energy);
            lightRadius = CausticaConfig.Rt.Composite.SUN_ANGULAR_RADIUS.value();
        } else {
            // Moon: dim cool light, ramping up from zero at the sun→moon handoff (sunY = -0.05, where
            // the sun fade also reaches zero) so the switch is invisible. Scaled by the lit fraction so
            // a new moon gives near-zero moonlight, and tinted by the same transmittance so a low moon
            // is warm amber, silver once high (or zero while it is below the horizon).
            atmosphereTransmittance(moonX, moonY, moonZ, trans);
            float moonStrength = smoothstep(0.04f, 0.22f, -sunY);
            float litFraction = 1.0f - Math.abs(moonPhase - 4.0f) / 4.0f; // 0 new .. 1 full
            float moonPeak = 0.13f * (0.15f + 0.85f * litFraction);
            lx = moonX; ly = moonY; lz = moonZ;
            rr = 0.30f * moonPeak * moonStrength * trans[0];
            rg = 0.36f * moonPeak * moonStrength * trans[1];
            rb = 0.55f * moonPeak * moonStrength * trans[2];
            lightRadius = CausticaConfig.Rt.Composite.MOON_ANGULAR_RADIUS.value();
        }
        // Planar cloud shadows are evaluated from each shaded world point in the GPU NEE path.
        CelestialUv uv = celestialUv(moonPhase);
        return new SkyPush(
                new Float4(sunX, sunY, sunZ, dayFactor),
                new Float4(lx, ly, lz, lightRadius),
                new Float4(rr, rg, rb, starBrightness),
                new Float4(moonX, moonY, moonZ, moonPhase),
                new Float4(0f, celestialAxisY(), celestialAxisZ(), starAngle),
                uv.sun(),
                uv.moon(),
                weather,
                weatherColor,
                wetness);
    }

    private static Float3 linearColor(float r, float g, float b) {
        return new Float3(srgbToLinear(r), srgbToLinear(g), srgbToLinear(b));
    }

    private static float srgbToLinear(float encoded) {
        return encoded <= 0.04045f
                ? encoded / 12.92f
                : (float) Math.pow((encoded + 0.055f) / 1.055f, 2.4f);
    }

    /**
     * Push the celestials-atlas UV rects (u0,v0,u1,v1) for the sun sprite and the current moon-phase
     * sprite, so world.rmiss can sample the real vanilla textures on the discs. Atlas-not-ready (early
     * boot / no resources) leaves full-range UVs and the shader's block-atlas fallback covers it.
     */
    private CelestialUv celestialUv(float moonPhaseIndex) {
        if (celestialUvAtlasHandle == 0L) {
            setCelestialUvAtlas(celestialsAtlasView());
        }
        int phase = Math.clamp((int) moonPhaseIndex, 0, MOON_IDS.length - 1);
        if (phase != celestialUvMoonPhase) {
            refreshCelestialUvCache(phase);
        }
        return new CelestialUv(
                new Float4(sunU0, sunV0, sunU1, sunV1),
                new Float4(moonU0, moonV0, moonU1, moonV1));
    }

    private void setCelestialUvAtlas(long atlasHandle) {
        if (celestialUvAtlasHandle == atlasHandle) {
            return;
        }
        celestialUvAtlasHandle = atlasHandle;
        celestialUvMoonPhase = -1;
        sunU0 = 0f; sunV0 = 0f; sunU1 = 1f; sunV1 = 1f;
        moonU0 = 0f; moonV0 = 0f; moonU1 = 1f; moonV1 = 1f;
    }

    private void refreshCelestialUvCache(int moonPhase) {
        sunU0 = 0f; sunV0 = 0f; sunU1 = 1f; sunV1 = 1f;
        moonU0 = 0f; moonV0 = 0f; moonU1 = 1f; moonV1 = 1f;
        try {
            if (celestialUvAtlasHandle != 0L) {
                TextureAtlas atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.CELESTIALS);
                TextureAtlasSprite sun = atlas.getSprite(SUN_ID);
                sunU0 = sun.getU0(); sunV0 = sun.getV0(); sunU1 = sun.getU1(); sunV1 = sun.getV1();
                TextureAtlasSprite moon = atlas.getSprite(MOON_IDS[moonPhase]);
                moonU0 = moon.getU0(); moonV0 = moon.getV0(); moonU1 = moon.getU1(); moonV1 = moon.getV1();
            }
        } catch (Exception ignored) {
            // celestials atlas not yet loaded — keep full-range UVs (fallback texture is the block atlas)
        }
        celestialUvMoonPhase = moonPhase;
    }

    /** Hermite smoothstep matching GLSL semantics (0 below edge0, 1 above edge1). */
    private static float smoothstep(float edge0, float edge1, float x) {
        float t = Math.clamp((x - edge0) / (edge1 - edge0), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    /**
     * RGB transmittance from the camera to space along {@code dir} — a verbatim port of
     * {@code world.rmiss}'s {@code transmittanceToSpace} (Rayleigh + Mie + ozone optical depth, 8-step
     * march from 2 km altitude; constants must stay in lock-step with the shader). This is what colours
     * the NEE sun/moonlight: because the sky shader tints its visible discs with the identical function,
     * the light on terrain and the sky's sunset can never disagree. A direction below the geometric
     * horizon accumulates enormous optical depth, so the result rolls to zero smoothly on its own —
     * no explicit planet-shadow test needed.
     */
    private static void atmosphereTransmittance(float dx, float dy, float dz, float[] out) {
        RtCloudLighting.transmittance(dx, dy, dz, 2000.0, out);
    }

    public void destroy() {
        RtOpticalGuideStatus.clear();
        RtGpuFrameTimings.INSTANCE.destroy();
        DistantLodBridge.setEnabled(false);
        lodScene.destroy();
        distantFrame = null;
        if (distantTerrain != null) {
            distantTerrain.destroy();
            distantTerrain = null;
        }
        RtFogExposure.INSTANCE.clear();
        // Teardown runs after the device is idle (CLIENT_STOPPING waits), so the TLAS ring's slots are no
        // longer in flight and can be freed immediately.
        tlasRing.destroy();
        if (RtDlssRr.enabled()) {
            RtDlssRr.INSTANCE.destroy();
        }
        if (displayImage != null) {
            displayImage.destroy();
            displayImage = null;
        }
        if (hdrDisplayImage != null) {
            hdrDisplayImage.destroy();
            hdrDisplayImage = null;
        }
        if (dofHistoryImage != null) {
            dofHistoryImage.destroy();
            dofHistoryImage = null;
        }
        if (dofHistoryOutImage != null) {
            dofHistoryOutImage.destroy();
            dofHistoryOutImage = null;
        }
        releaseFgImagesAfterIdle();
        RtWorldOverlay.INSTANCE.destroy(); // overlay features/pipelines/scratch live on the same device lifetime
        if (output != null) {
            output.destroy();
            output = null;
        }
        if (continuationQueue != null) {
            continuationQueue.destroy();
            continuationQueue = null;
        }
        if (primaryHitBuffer != null) {
            primaryHitBuffer.destroy();
            primaryHitBuffer = null;
        }
        destroyGuideImages();
        exposure.destroy();
        bloom.destroy();
        if (displayPipeline != null) {
            displayPipeline.destroy();
            displayPipeline = null;
        }
        if (hdrCompositePipeline != null) {
            hdrCompositePipeline.destroy();
            hdrCompositePipeline = null;
        }
        if (hdrUiSampler != 0L) {
            RtContext hdrCtx = RtContext.currentOrNull();
            if (hdrCtx != null) {
                VK10.vkDestroySampler(hdrCtx.vk(), hdrUiSampler, null);
            }
            hdrUiSampler = 0L;
        }
        if (sdrPresentPipeline != null) {
            sdrPresentPipeline.destroy();
            sdrPresentPipeline = null;
        }
        if (sdrPresentImage != null) {
            sdrPresentImage.destroy();
            sdrPresentImage = null;
        }
        if (worldPipeline != null) {
            worldPipeline.destroy();
            worldPipeline = null;
        }
        nativeSurface.destroy();
        DistantHorizonsCompat.release();
        cloudVolume.destroy();
        cloudHistory.clear();
        cloudPlacement.clear();
        cloudClock.clear();
        cloudForecast.clear();
        lightPresampler.destroy();
        radianceCache.destroy();
        skyLut.destroy();
        hpWater.destroy();
        RtIndoorDiag.INSTANCE.destroy();
        bindlessTextureCapacity = 0;
        materialBindingsReady = false;
        materialEpochTraceGate = false;
        RtMaterialRegistry.INSTANCE.destroy();
        if (pushRing != null) {
            for (PushSlot slot : pushRing) {
                if (slot != null) {
                    slot.buffer.destroy();
                    if (slot.fogBuffer != null) slot.fogBuffer.destroy();
                }
            }
            pushRing = null;
        }
        if (atlasSampler != 0L) {
            RtContext ctx = RtContext.currentOrNull();
            if (ctx != null) {
                VK10.vkDestroySampler(ctx.vk(), atlasSampler, null);
            }
            atlasSampler = 0L;
        }
        if (materialPageSampler != 0L) {
            RtContext ctx = RtContext.currentOrNull();
            if (ctx != null) {
                VK10.vkDestroySampler(ctx.vk(), materialPageSampler, null);
            }
            materialPageSampler = 0L;
        }
    }

    private long atlasSampler(RtContext ctx) {
        if (atlasSampler == 0L) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VkSamplerCreateInfo sci = VkSamplerCreateInfo.calloc(stack).sType$Default()
                        .magFilter(VK10.VK_FILTER_NEAREST).minFilter(VK10.VK_FILTER_NEAREST)
                        .mipmapMode(VK10.VK_SAMPLER_MIPMAP_MODE_LINEAR)
                        .addressModeU(VK10.VK_SAMPLER_ADDRESS_MODE_REPEAT)
                        .addressModeV(VK10.VK_SAMPLER_ADDRESS_MODE_REPEAT)
                        .addressModeW(VK10.VK_SAMPLER_ADDRESS_MODE_REPEAT)
                        .minLod(0f).maxLod(16f);
                LongBuffer p = stack.mallocLong(1);
                if (VK10.vkCreateSampler(ctx.vk(), sci, null, p) != VK10.VK_SUCCESS) {
                    throw new IllegalStateException("vkCreateSampler(block atlas) failed");
                }
                atlasSampler = p.get(0);
                RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_SAMPLER, atlasSampler, "block atlas sampler");
            }
        }
        return atlasSampler;
    }

    private long materialPageSampler(RtContext ctx) {
        if (materialPageSampler == 0L) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VkSamplerCreateInfo sci = VkSamplerCreateInfo.calloc(stack).sType$Default()
                        .magFilter(VK10.VK_FILTER_LINEAR).minFilter(VK10.VK_FILTER_LINEAR)
                        .mipmapMode(VK10.VK_SAMPLER_MIPMAP_MODE_LINEAR)
                        .addressModeU(VK10.VK_SAMPLER_ADDRESS_MODE_REPEAT)
                        .addressModeV(VK10.VK_SAMPLER_ADDRESS_MODE_REPEAT)
                        .addressModeW(VK10.VK_SAMPLER_ADDRESS_MODE_REPEAT)
                        .minLod(0f).maxLod(16f);
                LongBuffer p = stack.mallocLong(1);
                if (VK10.vkCreateSampler(ctx.vk(), sci, null, p) != VK10.VK_SUCCESS) {
                    throw new IllegalStateException("vkCreateSampler(material pages) failed");
                }
                materialPageSampler = p.get(0);
                RtDebugLabels.name(ctx, VK10.VK_OBJECT_TYPE_SAMPLER, materialPageSampler,
                        "material page sampler");
            }
        }
        return materialPageSampler;
    }

    private static long blockAlbedoAtlasView() {
        GpuTextureView view = Minecraft.getInstance().getTextureManager()
                .getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
        return vkImageView(view);
    }

    private static long vkImageView(GpuTextureView view) {
        if (view instanceof VulkanGpuTextureView vulkanView) {
            return vulkanView.vkImageView();
        }
        throw new IllegalStateException("cannot resolve VkImageView for " + view);
    }

    private static long vkImage(GpuTexture texture) {
        if (texture instanceof VulkanGpuTexture vulkanTexture) {
            return vulkanTexture.vkImage();
        }
        throw new IllegalStateException("cannot resolve VkImage for " + texture);
    }

    private static VkImageCopy.Buffer copyRegion(MemoryStack stack, int width, int height) {
        VkImageCopy.Buffer region = VkImageCopy.calloc(1, stack);
        region.get(0).srcSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(0).baseArrayLayer(0).layerCount(1);
        region.get(0).dstSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(0).baseArrayLayer(0).layerCount(1);
        region.get(0).extent().set(width, height, 1);
        return region;
    }

    /** Whether the HDR present path (HDR image + combined UI -> PQ swapchain) should replace the vanilla SDR blit. */
    public boolean isHdrPresentActive() {
        return CausticaConfig.Rt.Hdr.enabled()
                && hdrWrittenThisFrame
                && hdrDisplayImage != null;
    }

    /**
     * DLSS-FG: the PQ-encoded HDR backbuffer (view/image), valid only right after {@link #presentHdr} has run
     * this frame (it's the same image {@code presentHdr} just composited UI into and blitted to the
     * swapchain) — used as the interpolation source for HDR frame generation instead of the SDR main target.
     * Already display-ready PQ, so it's fed to DLSSG directly with no extra encode step. 0 if HDR isn't
     * active this frame.
     */
    public long hdrBackbufferView() {
        return hdrDisplayImage != null ? hdrDisplayImage.view : 0L;
    }

    public long hdrBackbufferImage() {
        return hdrDisplayImage != null ? hdrDisplayImage.image : 0L;
    }

    /**
     * Blit this frame's PQ-encoded HDR image straight into the swapchain image, replacing Minecraft's SDR
     * blit. Replicates {@code VulkanGpuSurface.blitFromTexture}'s barrier + acquire-wait/present-signal
     * sequence with the HDR {@link RtImage} as the (GENERAL-layout) source; an added memory barrier makes the
     * display-compute writes visible to the blit read. The SDR main target is bypassed; the combined UI image
     * is blended over the HDR image here at paper white before the swapchain blit. The magic stage/access
     * values mirror vanilla {@code blitFromTexture} exactly. Y is flipped to match the vanilla swapchain blit.
     */
    public void presentHdr(VulkanCommandEncoder enc, long swapchainImage, int swapW, int swapH, long acquireSem, long presentSem) {
        RtImage src = hdrDisplayImage;
        int copyW = Math.min(swapW, src.width);
        int copyH = Math.min(swapH, src.height);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandBuffer cmd = enc.allocateAndBeginTransientCommandBuffer();

            // DLSS-FG "hudless" capture: hdrDisplayImage right now holds the RT world before the combined
            // UI overlay is blended in. Snapshot it before that composite overwrites it in place, mirroring
            // captureFgHudless's SDR pattern (pre-UI copy) but reusing this frame's already-open command
            // buffer.
            if (RtFramePresenter.INSTANCE.isActive()) {
                captureFgHdrHudless(cmd, stack, src);
            }

            // Step C.2: composite the combined UI overlay over the HDR world image (in place) at paper white,
            // before the swapchain blit. The overlay is an MC render target kept in GENERAL layout, sampled by
            // the compute pass. A memory barrier first makes the overlay writes + the world HDR writes visible
            // to the compute; the dep1 barrier below (ALL writes -> transfer read) then covers the compute's
            // HDR write for the blit.
            long overlayView = RtUiOverlay.populatedThisFrame() ? RtUiOverlay.overlayColorView() : 0L;
            if (overlayView != 0L) {
                ensureHdrUiResources();
                if (hdrCompositePipeline != null) {
                    VkMemoryBarrier2.Buffer pre = VkMemoryBarrier2.calloc(1, stack).sType$Default();
                    pre.get(0).srcStageMask(65536L).srcAccessMask(65536L).dstStageMask(2048L).dstAccessMask(98304L);
                    VkDependencyInfo preDep = VkDependencyInfo.calloc(stack).sType$Default().pMemoryBarriers(pre);
                    KHRSynchronization2.vkCmdPipelineBarrier2KHR(cmd, preDep);
                    hdrCompositePipeline.setImages(hdrDisplayImage.view, overlayView, hdrUiSampler);
                    hdrCompositePipeline.dispatch(cmd, src.width, src.height, CausticaConfig.Rt.Hdr.paperWhiteNits());
                }
                RtUiOverlay.markConsumed();
            }
            // Swapchain UNDEFINED -> TRANSFER_DST, plus make the HDR compute writes visible to the blit read.
            VkImageMemoryBarrier2.Buffer toDst = VkImageMemoryBarrier2.calloc(1, stack).sType$Default();
            toDst.get(0).srcStageMask(0L).srcAccessMask(0L).dstStageMask(4096L).dstAccessMask(4096L)
                    .oldLayout(VK10.VK_IMAGE_LAYOUT_UNDEFINED).newLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                    .srcQueueFamilyIndex(-1).dstQueueFamilyIndex(-1).image(swapchainImage);
            toDst.get(0).subresourceRange().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
            VkMemoryBarrier2.Buffer srcVis = VkMemoryBarrier2.calloc(1, stack).sType$Default();
            srcVis.get(0).srcStageMask(65536L).srcAccessMask(65536L).dstStageMask(4096L).dstAccessMask(2048L);
            VkDependencyInfo dep1 = VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(toDst).pMemoryBarriers(srcVis);
            KHRSynchronization2.vkCmdPipelineBarrier2KHR(cmd, dep1);

            // Blit HDR (GENERAL) -> swapchain (TRANSFER_DST), Y-flipped like vanilla.
            VkImageBlit.Buffer region = VkImageBlit.calloc(1, stack);
            region.get(0).srcSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(0).baseArrayLayer(0).layerCount(1);
            region.get(0).dstSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(0).baseArrayLayer(0).layerCount(1);
            region.get(0).srcOffsets(1).set(copyW, copyH, 1); // srcOffsets[0] = (0,0,0) from calloc
            region.get(0).dstOffsets(0).set(0, copyH, 0);
            region.get(0).dstOffsets(1).set(copyW, 0, 1);
            VK10.vkCmdBlitImage(cmd, src.image, VK10.VK_IMAGE_LAYOUT_GENERAL, swapchainImage,
                    VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region, VK10.VK_FILTER_NEAREST);

            // Swapchain TRANSFER_DST -> PRESENT_SRC_KHR (1000001002).
            VkImageMemoryBarrier2.Buffer toPresent = VkImageMemoryBarrier2.calloc(1, stack).sType$Default();
            toPresent.get(0).srcStageMask(4096L).srcAccessMask(4096L).dstStageMask(65536L).dstAccessMask(0L)
                    .oldLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL).newLayout(1000001002)
                    .srcQueueFamilyIndex(-1).dstQueueFamilyIndex(-1).image(swapchainImage);
            toPresent.get(0).subresourceRange().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
            VkMemoryBarrier2.Buffer mem2 = VkMemoryBarrier2.calloc(1, stack).sType$Default();
            mem2.get(0).srcStageMask(4096L).srcAccessMask(2048L).dstStageMask(65536L).dstAccessMask(98304L);
            VkDependencyInfo dep2 = VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(toPresent).pMemoryBarriers(mem2);
            KHRSynchronization2.vkCmdPipelineBarrier2KHR(cmd, dep2);

            if (VK10.vkEndCommandBuffer(cmd) != VK10.VK_SUCCESS) {
                throw new IllegalStateException("vkEndCommandBuffer(hdr present) failed");
            }
            enc.waitSemaphore(acquireSem, 0L, 65536L);
            enc.execute(cmd);
            enc.signalSemaphore(presentSem, 0L, 4096L);
        }
    }

    /** Lazily create the HDR UI-composite compute pipeline + its nearest/clamp sampler (first HDR present). */
    private void ensureHdrUiResources() {
        if (hdrCompositePipeline != null) {
            return;
        }
        RtContext ctx = RtContext.get();
        if (ctx == null || !ensureUiSampler(ctx)) {
            return;
        }
        hdrCompositePipeline = RtHdrCompositePipeline.create(ctx);
    }

    /** Ensure the shared nearest/clamp sampler used to sample SDR/overlay targets in the present compute. */
    private boolean ensureUiSampler(RtContext ctx) {
        if (hdrUiSampler != 0L) {
            return true;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSamplerCreateInfo sci = VkSamplerCreateInfo.calloc(stack).sType$Default()
                    .magFilter(VK10.VK_FILTER_NEAREST).minFilter(VK10.VK_FILTER_NEAREST)
                    .mipmapMode(VK10.VK_SAMPLER_MIPMAP_MODE_NEAREST)
                    .addressModeU(VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
            var p = stack.mallocLong(1);
            if (VK10.vkCreateSampler(ctx.vk(), sci, null, p) != VK10.VK_SUCCESS) {
                return false;
            }
            hdrUiSampler = p.get(0);
        }
        return true;
    }

    /**
     * Whether a non-RT frame (menu, title panorama, loading screen) should be SDR-&gt;PQ converted for
     * present instead of vanilla's raw SDR blit. True when the PQ swapchain is active but this frame did
     * not produce an HDR image ({@link #isHdrPresentActive()} false).
     */
    public boolean isPqSdrPresentActive() {
        return CausticaConfig.Rt.Hdr.enabled()
                && !isHdrPresentActive();
    }

    /**
     * Present a non-RT (menu/loading) frame to the PQ swapchain: convert the SDR main target (sRGB-encoded
     * rgba8, GENERAL layout, already holding the composited panorama + UI) to PQ-encoded at paper white via
     * a compute pass into {@link #sdrPresentImage}, then blit that into the swapchain. Mirrors
     * {@link #presentHdr} barrier-for-barrier; returns false (keep vanilla SDR blit) if resources are
     * unavailable.
     */
    public boolean presentSdrToPq(VulkanCommandEncoder enc, long swapchainImage, int swapW, int swapH,
            long sdrMainView, long acquireSem, long presentSem) {
        if (sdrMainView == 0L || failed) {
            return false;
        }
        RtContext ctx = RtContext.get();
        if (ctx == null || !ensureUiSampler(ctx)) {
            return false;
        }
        if (sdrPresentPipeline == null) {
            sdrPresentPipeline = RtSdrPresentPipeline.create(ctx);
        }
        if (sdrPresentImage == null || sdrPresentImage.width != swapW || sdrPresentImage.height != swapH) {
            if (sdrPresentImage != null) {
                ctx.waitIdle();
                sdrPresentPipeline.invalidateBindings();
                sdrPresentImage.destroy();
            }
            sdrPresentImage = ctx.createDedicatedStorageImage(swapW, swapH, VK10.VK_FORMAT_R16G16B16A16_SFLOAT,
                    RtContext.MEMORY_PRIORITY_CRITICAL, "RT SDR->PQ present image " + swapW + "x" + swapH);
        }
        RtImage dst = sdrPresentImage;
        int copyW = Math.min(swapW, dst.width);
        int copyH = Math.min(swapH, dst.height);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandBuffer cmd = enc.allocateAndBeginTransientCommandBuffer();

            // Make the prior GUI/overlay writes to the SDR main target visible to the compute sample.
            VkMemoryBarrier2.Buffer pre = VkMemoryBarrier2.calloc(1, stack).sType$Default();
            pre.get(0).srcStageMask(65536L).srcAccessMask(65536L).dstStageMask(2048L).dstAccessMask(98304L);
            VkDependencyInfo preDep = VkDependencyInfo.calloc(stack).sType$Default().pMemoryBarriers(pre);
            KHRSynchronization2.vkCmdPipelineBarrier2KHR(cmd, preDep);

            sdrPresentPipeline.setImages(dst.view, sdrMainView, hdrUiSampler);
            sdrPresentPipeline.dispatch(cmd, dst.width, dst.height, CausticaConfig.Rt.Hdr.paperWhiteNits());

            // Swapchain UNDEFINED -> TRANSFER_DST, plus make the compute write visible to the blit read.
            VkImageMemoryBarrier2.Buffer toDst = VkImageMemoryBarrier2.calloc(1, stack).sType$Default();
            toDst.get(0).srcStageMask(0L).srcAccessMask(0L).dstStageMask(4096L).dstAccessMask(4096L)
                    .oldLayout(VK10.VK_IMAGE_LAYOUT_UNDEFINED).newLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                    .srcQueueFamilyIndex(-1).dstQueueFamilyIndex(-1).image(swapchainImage);
            toDst.get(0).subresourceRange().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
            VkMemoryBarrier2.Buffer srcVis = VkMemoryBarrier2.calloc(1, stack).sType$Default();
            srcVis.get(0).srcStageMask(65536L).srcAccessMask(65536L).dstStageMask(4096L).dstAccessMask(2048L);
            VkDependencyInfo dep1 = VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(toDst).pMemoryBarriers(srcVis);
            KHRSynchronization2.vkCmdPipelineBarrier2KHR(cmd, dep1);

            // Blit converted PQ image (GENERAL) -> swapchain (TRANSFER_DST), Y-flipped like vanilla.
            VkImageBlit.Buffer region = VkImageBlit.calloc(1, stack);
            region.get(0).srcSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(0).baseArrayLayer(0).layerCount(1);
            region.get(0).dstSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(0).baseArrayLayer(0).layerCount(1);
            region.get(0).srcOffsets(1).set(copyW, copyH, 1); // srcOffsets[0] = (0,0,0) from calloc
            region.get(0).dstOffsets(0).set(0, copyH, 0);
            region.get(0).dstOffsets(1).set(copyW, 0, 1);
            VK10.vkCmdBlitImage(cmd, dst.image, VK10.VK_IMAGE_LAYOUT_GENERAL, swapchainImage,
                    VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region, VK10.VK_FILTER_NEAREST);

            // Swapchain TRANSFER_DST -> PRESENT_SRC_KHR (1000001002).
            VkImageMemoryBarrier2.Buffer toPresent = VkImageMemoryBarrier2.calloc(1, stack).sType$Default();
            toPresent.get(0).srcStageMask(4096L).srcAccessMask(4096L).dstStageMask(65536L).dstAccessMask(0L)
                    .oldLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL).newLayout(1000001002)
                    .srcQueueFamilyIndex(-1).dstQueueFamilyIndex(-1).image(swapchainImage);
            toPresent.get(0).subresourceRange().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
            VkMemoryBarrier2.Buffer mem2 = VkMemoryBarrier2.calloc(1, stack).sType$Default();
            mem2.get(0).srcStageMask(4096L).srcAccessMask(2048L).dstStageMask(65536L).dstAccessMask(98304L);
            VkDependencyInfo dep2 = VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(toPresent).pMemoryBarriers(mem2);
            KHRSynchronization2.vkCmdPipelineBarrier2KHR(cmd, dep2);

            if (VK10.vkEndCommandBuffer(cmd) != VK10.VK_SUCCESS) {
                throw new IllegalStateException("vkEndCommandBuffer(sdr present) failed");
            }
            enc.waitSemaphore(acquireSem, 0L, 65536L);
            enc.execute(cmd);
            enc.signalSemaphore(presentSem, 0L, 4096L);
        }
        return true;
    }

    /**
     * Linear-filtered blit of the full render-res image into the full display-res image. Used as the
     * non-RR / fallback upscale so display mapping always sees a display-res RT image; a no-op stretch when
     * the two are the same size (RR disabled -> render == display).
     */
    private static void blitUpscale(VkCommandBuffer cmd, MemoryStack stack, RtImage src, RtImage dst) {
        VkImageBlit.Buffer region = VkImageBlit.calloc(1, stack);
        region.get(0).srcSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(0).baseArrayLayer(0).layerCount(1);
        region.get(0).dstSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(0).baseArrayLayer(0).layerCount(1);
        region.get(0).srcOffsets(1).set(src.width, src.height, 1); // srcOffsets[0] zeroed by calloc
        region.get(0).dstOffsets(1).set(dst.width, dst.height, 1);
        VK10.vkCmdBlitImage(cmd, src.image, VK10.VK_IMAGE_LAYOUT_GENERAL,
                dst.image, VK10.VK_IMAGE_LAYOUT_GENERAL, region, VK10.VK_FILTER_LINEAR);
    }

    /**
     * DLSS Frame Generation quality: capture a copy of {@code main} (the main render target) into
     * {@link #fgHudlessImage} for {@link #fgInterpolate} to feed DLSSG as the "hudless" resource. Call from
     * {@code GameRendererMixin} right after {@code GuiRenderer.render()} but BEFORE
     * {@link RtUiOverlay#compositeIfUsed()} — at that point, when the UI overlay redirect is active, {@code
     * main} still has no combined UI baked in (world overlays, hand/screen effects and GUI went to the
     * overlay target instead). No-op (and {@link #fgInterpolate} passes 0/0/0 for hudless, same as always)
     * unless both FG and the UI overlay redirect are active — capturing this without the redirect would just
     * copy the ALREADY-composited backbuffer, which is useless as a distinct hudless input.
     */
    public void captureFgHudless(RenderTarget main) {
        if (!RtFramePresenter.INSTANCE.isActive() || RtDlssFg.liteMode()
                || !RtUiOverlay.enabled() || main == null || main.getColorTexture() == null) {
            return;
        }
        RtContext ctx = RtContext.currentOrNull();
        if (ctx == null) {
            return;
        }
        long srcImage;
        try {
            srcImage = vkImage(main.getColorTexture());
        } catch (IllegalStateException e) {
            return; // not a Vulkan-backed texture (shouldn't happen on this backend)
        }
        if (fgHudlessImage == null || fgHudlessImage.width != main.width || fgHudlessImage.height != main.height) {
            if (fgHudlessImage != null) {
                ctx.waitIdle();
                fgHudlessImage.destroy();
            }
            fgHudlessImage = ctx.createDedicatedStorageImage(main.width, main.height, VK10.VK_FORMAT_R8G8B8A8_UNORM,
                    RtContext.MEMORY_PRIORITY_CRITICAL, "FG hudless capture " + main.width + "x" + main.height);
        }
        var encoder = (VulkanCommandEncoder) ((CommandEncoderAccessor) RenderSystem.getDevice().createCommandEncoder()).caustica$getBackend();
        VkCommandBuffer cmd = encoder.allocateAndBeginTransientCommandBuffer();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Make writes into `main` visible to the copy (the combined UI has not touched `main` yet this
            // frame — it went to the UI overlay target instead).
            VulkanCommandEncoder.memoryBarrier(cmd, stack);
            VK10.vkCmdCopyImage(cmd, srcImage, VK10.VK_IMAGE_LAYOUT_GENERAL,
                    fgHudlessImage.image, VK10.VK_IMAGE_LAYOUT_GENERAL, copyRegion(stack, main.width, main.height));
            VulkanCommandEncoder.memoryBarrier(cmd, stack);
        }
        if (VK10.vkEndCommandBuffer(cmd) != VK10.VK_SUCCESS) {
            throw new IllegalStateException("vkEndCommandBuffer(fg hudless capture) failed");
        }
        encoder.execute(cmd);
    }

    /**
     * HDR counterpart of {@link #captureFgHudless} — copies {@code src} (this frame's {@code hdrDisplayImage},
     * before the combined UI overlay is blended in) into {@link #fgHdrHudlessImage} for {@link
     * #fgInterpolate}'s HDR path to feed DLSSG as the "hudless" resource. A plain copy, not a format
     * conversion: both images are
     * already PQ-encoded (the display-ready EOTF-encoded [0,1] signal DLSS-FG's programming guide requires),
     * so no encode step is needed. Called from {@link #presentHdr} using its already-open {@code cmd}/
     * {@code stack}, right before that method's own combined-UI composite dispatch overwrites
     * {@code hdrDisplayImage} in place — same "capture before the UI gets baked back in" timing as the SDR
     * version, just within a single method instead of split across a mixin hook.
     */
    private void captureFgHdrHudless(VkCommandBuffer cmd, MemoryStack stack, RtImage src) {
        if (RtDlssFg.liteMode()) {
            return;
        }
        RtContext ctx = RtContext.currentOrNull();
        if (ctx == null) {
            return;
        }
        if (fgHdrHudlessImage == null || fgHdrHudlessImage.width != src.width || fgHdrHudlessImage.height != src.height) {
            if (fgHdrHudlessImage != null) {
                ctx.waitIdle();
                fgHdrHudlessImage.destroy();
            }
            fgHdrHudlessImage = ctx.createDedicatedStorageImage(src.width, src.height, VK10.VK_FORMAT_R16G16B16A16_SFLOAT,
                    RtContext.MEMORY_PRIORITY_CRITICAL, "FG HDR hudless capture (PQ) " + src.width + "x" + src.height);
        }
        // Make composite()'s writes to hdrDisplayImage (an earlier submit this frame) visible to this copy;
        // the copy's write is then made visible to the UI-composite dispatch that follows (and to DLSSG's
        // read, in a later command buffer) by the same idiom.
        VulkanCommandEncoder.memoryBarrier(cmd, stack);
        VK10.vkCmdCopyImage(cmd, src.image, VK10.VK_IMAGE_LAYOUT_GENERAL,
                fgHdrHudlessImage.image, VK10.VK_IMAGE_LAYOUT_GENERAL, copyRegion(stack, src.width, src.height));
        VulkanCommandEncoder.memoryBarrier(cmd, stack);
    }

    /**
     * DLSS Frame Generation: record the DLSSG evaluate for generated frame {@code index} of {@code count}
     * (backbuffer = the final frame; depth and motion = the physical first interface) into Minecraft's
     * command encoder, returning the interpolated output image (backbuffer size) for {@link RtFramePresenter}
     * to blit into a generated swapchain image. On {@code index == 1} it ensures the feature (created in its
     * own synchronous submit), the per-index output images, and the jitter-free reprojection matrices.
     * Returns {@code null} (caller falls back to duplicating the real frame for this one frame, no session
     * impact) when there's simply no captured RT frame to interpolate from right now — routine and expected
     * on menu/loading/transition frames, since {@link RtFramePresenter#isActive} only gates on being in a
     * world, not on RT having actually produced a frame this tick. Out of GPU memory during feature setup
     * skips extra presents while creation is blocked. Throws for other failures that should
     * never happen once RT is actively producing frames (DLSSG feature creation failing, an out-of-range
     * index, the evaluate itself failing) — the caller treats those as fatal and disables FG for the
     * session, same as any other FG present-record failure, rather than silently degrading to duplicated
     * (non-interpolated) frames forever with no visible sign anything is wrong. Jitter-free camera
     * transforms include rotation, projection changes and the same translation as the motion guides.
     *
     * <p>{@code hdrBackbuffer} selects the HDR path. Per the DLSS-FG programming guide's HDR section, scRGB is
     * explicitly unsupported as a DLSS-FG input ("not suitable as inputs to DLSS-FG" — it wants a
     * display-ready, EOTF-encoded [0,1] signal, recommending HDR10/ST.2084) — since the renderer's whole HDR
     * pipeline is natively PQ-encoded, every image fed to {@code RtDlssFg.evaluate} in HDR mode is already in
     * that format with no extra conversion needed: the backbuffer is the raw {@code backbufferView}/
     * {@code backbufferImage} the caller passed in ({@link #hdrBackbufferView()}, already PQ + UI-composited
     * by {@link #presentHdr}); the hudless resource is {@link #fgHdrHudlessImage} (copied by {@link
     * #presentHdr} <em>before</em> its own UI composite ran, mirroring {@link #captureFgHudless}'s pre-UI
     * timing); and DLSSG's own (also PQ-encoded) output is returned as-is, since the swapchain itself is
     * PQ-native and can blit it directly. The UI resource itself needs no HDR-specific handling — it's the
     * same combined {@link RtUiOverlay} texture used by both present paths (only the *compositing* math that
     * consumes it differs, done separately by {@code presentHdr}/{@code RtUiOverlay}, not here).
     */
    public RtImage fgInterpolate(VulkanCommandEncoder enc, long backbufferView, long backbufferImage,
            int backbufferWidth, int backbufferHeight, int index, int count, boolean hdrBackbuffer) {
        FirstInterfaceImages firstInterface = fgFirstInterfaceFrame;
        if (failed || firstInterface == null || !frameCaptured) {
            return null;
        }
        RtContext ctx = RtContext.currentOrNull();
        if (ctx == null) {
            return null;
        }
        final int fmt = hdrBackbuffer ? VK10.VK_FORMAT_R16G16B16A16_SFLOAT : VK10.VK_FORMAT_R8G8B8A8_UNORM;
        boolean useMirrorMotion = fgMirrorMotionFrame != null;
        RtImage motion = useMirrorMotion ? fgMirrorMotionFrame : firstInterface.motion();
        if (index == 1) {
            Minecraft mc = Minecraft.getInstance();
            boolean hasScreen = (mc.gui != null && mc.gui.screen() != null) || mc.isPaused();
            boolean windowActive = mc.isWindowActive();
            if (hasScreen != lastFgHadScreen || windowActive != lastFgWindowActive) {
                fgReset = true;
                lastFgHadScreen = hasScreen;
                lastFgWindowActive = windowActive;
            }
            if (fgUsedMirrorMotion != useMirrorMotion) fgReset = true;
            fgUsedMirrorMotion = useMirrorMotion;
            if (!ensureFgFeature(ctx, backbufferWidth, backbufferHeight, renderW, renderH, fmt)) {
                if (RtDlssFg.INSTANCE.setupBlockedByMemory()) return null;
                throw new IllegalStateException("DLSSG feature not ready (ensureFgFeature failed)");
            }
            ensureFgInterp(ctx, count, backbufferWidth, backbufferHeight, fmt);
            // updateMotion already advanced mvPrevProjView for the next frame. mvPushMatrix retains
            // this frame's actual previous VP; include the same camera delta as the motion guides.
            fgCamera.prepare(frameProjection, mvCurProjView, mvPushMatrix,
                    mvCamDeltaX, mvCamDeltaY, mvCamDeltaZ);
        }
        if (index < 1 || index > fgInterp.length || fgInterp[index - 1] == null) {
            throw new IllegalStateException(
                    "fgInterpolate index " + index + " out of range for fgInterp[" + fgInterp.length + "]");
        }
        RtImage out = fgInterp[index - 1];
        // Only feed hudless/ui when they exist, match this frame's backbuffer size, AND (for UI) were
        // actually cleared/populated this frame — feeding an uncleared prior frame's overlay injects stale
        // menu/HUD pixels into generated frames while the real frame has none.
        boolean useUiRecomp = !RtDlssFg.liteMode();
        RtImage hudlessSrc = hdrBackbuffer ? fgHdrHudlessImage : fgHudlessImage;
        boolean hudlessReady = useUiRecomp && hudlessSrc != null
                && hudlessSrc.width == backbufferWidth && hudlessSrc.height == backbufferHeight;
        long hudlessView = hudlessReady ? hudlessSrc.view : 0L;
        long hudlessImg = hudlessReady ? hudlessSrc.image : 0L;
        int hudlessFmt = hdrBackbuffer ? VK10.VK_FORMAT_R16G16B16A16_SFLOAT : VK10.VK_FORMAT_R8G8B8A8_UNORM;
        boolean uiReady = useUiRecomp && RtUiOverlay.wasClearedThisFrame()
                && RtUiOverlay.overlayWidth() == backbufferWidth && RtUiOverlay.overlayHeight() == backbufferHeight
                && RtUiOverlay.overlayColorView() != 0L && RtUiOverlay.overlayColorImage() != 0L;
        long uiView = uiReady ? RtUiOverlay.overlayColorView() : 0L;
        long uiImg = uiReady ? RtUiOverlay.overlayColorImage() : 0L;

        VkCommandBuffer cmd = enc.allocateAndBeginTransientCommandBuffer();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Ensure prior writes to backbuffer, guides, hudless, and UI overlay are visible before DLSSG reads.
            VulkanCommandEncoder.memoryBarrier(cmd, stack);
        }
        boolean ok = RtDlssFg.INSTANCE.evaluate(cmd.address(),
                backbufferView, backbufferImage, fmt,
                firstInterface.depth().view, firstInterface.depth().image, VK10.VK_FORMAT_R32_SFLOAT,
                motion.view, motion.image, VK10.VK_FORMAT_R16G16_SFLOAT,
                hudlessView, hudlessImg, hudlessReady ? hudlessFmt : 0,
                uiView, uiImg, uiReady ? VK10.VK_FORMAT_R8G8B8A8_UNORM : 0,
                out.view, out.image, fmt,
                backbufferWidth, backbufferHeight, renderW, renderH, count, index, 1.0f, 1.0f,
                true /* depthInverted (reversed-Z) */, hdrBackbuffer /* colorBuffersHDR */,
                true /* cameraMotionIncluded (in mvecs) */, fgReset,
                fgGuideJitterX, fgGuideJitterY,
                fgCamera.viewToClip, fgCamera.clipToView, fgCamera.clipToPrev, fgCamera.prevToClip);
        if (VK10.vkEndCommandBuffer(cmd) != VK10.VK_SUCCESS) {
            throw new IllegalStateException("vkEndCommandBuffer(fg interpolate) failed");
        }
        fgReset = false;
        if (!ok) {
            throw new IllegalStateException("ngxshim_evaluate_dlssg failed (RtDlssFg.evaluate returned false)");
        }
        enc.execute(cmd);
        return out;
    }

    private boolean ensureFgFeature(RtContext ctx, int w, int h, int rw, int rh, int fmt) {
        if (RtDlssFg.INSTANCE.featureReadyFor(w, h, rw, rh, fmt)) {
            return true;
        }
        // Create the feature in its own submit + wait (not folded into MC's frame submit).
        ctx.submitSync(c -> RtDlssFg.INSTANCE.ensureFeature(c.address(), w, h, rw, rh, fmt));
        fgReset = true; // fresh feature has no temporal history
        return RtDlssFg.INSTANCE.featureReadyFor(w, h, rw, rh, fmt);
    }

    private void releaseFgImagesAfterIdle() {
        if (fgHudlessImage != null) {
            fgHudlessImage.destroy();
            fgHudlessImage = null;
        }
        if (fgHdrHudlessImage != null) {
            fgHdrHudlessImage.destroy();
            fgHdrHudlessImage = null;
        }
        for (RtImage image : fgInterp) {
            if (image != null) image.destroy();
        }
        fgInterp = new RtImage[0];
        fgInterpW = -1;
        fgInterpH = -1;
        fgInterpFormat = Integer.MIN_VALUE;
        fgReset = true;
    }

    private void ensureFgInterp(RtContext ctx, int count, int w, int h, int fmt) {
        if (fgInterp.length == count && fgInterpW == w && fgInterpH == h && fgInterpFormat == fmt
                && (count == 0 || fgInterp[0] != null)) {
            return;
        }
        boolean hadLive = false;
        for (RtImage img : fgInterp) {
            if (img != null) {
                hadLive = true;
                break;
            }
        }
        if (hadLive) {
            ctx.waitIdle();
        }
        for (RtImage img : fgInterp) {
            if (img != null) {
                img.destroy();
            }
        }
        fgInterp = new RtImage[count];
        for (int i = 0; i < count; i++) {
            fgInterp[i] = ctx.createDedicatedStorageImage(w, h, fmt, RtContext.MEMORY_PRIORITY_CRITICAL,
                    "FG interp " + i + " " + w + "x" + h);
        }
        fgInterpW = w;
        fgInterpH = h;
        fgInterpFormat = fmt;
    }
}
