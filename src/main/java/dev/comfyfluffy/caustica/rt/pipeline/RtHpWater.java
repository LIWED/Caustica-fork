package dev.comfyfluffy.caustica.rt.pipeline;

import dev.comfyfluffy.caustica.rt.RtContext;
import dev.comfyfluffy.caustica.rt.RtDebugLabels;
import dev.comfyfluffy.caustica.rt.accel.RtBuffer;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkMemoryBarrier;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;
import java.util.List;

import static dev.comfyfluffy.caustica.rt.RtContext.check;
import static org.lwjgl.vulkan.KHRRayTracingPipeline.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Self-contained GPU fluid wave simulation and 2-cascade RGB photon-splatting caustics subsystem
 * adapted from AshenOneArt/HPWater for Caustica's Vulkan Ray Tracing pipeline.
 *
 * <p>Lazily allocates ~14.3 MiB of device-local buffers ONLY when the HPWater water system is
 * selected; switching back to Classic Spectrum skips all passes and immediately releases memory
 * once idle/destroyed.
 */
public final class RtHpWater {
    public static final int WAVE_RES = 256;
    public static final int WAVE_TEXELS = WAVE_RES * WAVE_RES;
    public static final float WAVE_TEXEL_SIZE = 0.25f; // 4 texels per block => 64x64 block simulation box
    public static final float WAVE_BOX_SIZE = WAVE_RES * WAVE_TEXEL_SIZE;

    public static final int CASCADE_RES = 1024;
    public static final int ATLAS_WIDTH = CASCADE_RES * 2; // 2048: Cascade 0 [0..1023], Cascade 1 [1024..2047]
    public static final int ATLAS_HEIGHT = CASCADE_RES;
    public static final float CASCADE0_HALF_EXTENT = 16.0f; // 32x32 m @ 3.125 cm/texel
    public static final float CASCADE1_HALF_EXTENT = 32.0f; // 64x64 m @ 6.25 cm/texel (2.25x denser lacy webs)
    public static final float CASCADE0_FORWARD_BIAS = 4.0f; // keeps underwater foreground near feet in pure Cascade 0
    public static final float CASCADE1_FORWARD_BIAS = 14.0f;
    public static final float CAUSTIC_RAY_ELEVATION = 96.0f;

    public static final int MAX_EMITTERS = 32;
    public static final float WAVE_SPEED_MPS = 4.2f; // c*dt/dx = 4.2*(1/60)/0.25 = 0.28 < 0.707 (CFL stable)
    public static final float WAVE_FIXED_DT = 1.0f / 60.0f;
    public static final float WAVE_DAMPING = 0.015f;
    public static final float AMBIENT_WAVE_SCALE = 1.0f;

    static final int FLAG_ACTIVE = 1;
    static final int FLAG_CAUSTICS = 2;
    static final int FLAG_PHYSICAL_RGB = 4;
    static final int FLAG_RAIN_ACTIVE = 8;
    static final int FLAG_CAUSTICS_FALLBACK = 16;

    static final int VISIBILITY_SLOTS = 4;
    static final long VISIBILITY_STRIDE = 16L;
    private static final long VISIBILITY_BYTES = VISIBILITY_SLOTS * VISIBILITY_STRIDE;
    static final int WATER_SEEN_GRACE_FRAMES = 12;
    static final int CAUSTIC_WARMUP_FRAMES = 6;
    /** Minimum optically visible sunlit underwater caustic pixels (~7x7 patch, 0.004% of 1485x818) to run photon caustics. */
    static final int CAUSTIC_VIS_PIXEL_THRESHOLD = 48;

    static final float DRY_SENTINEL = -32768.0f; // exact negative finite fp16 sentinel (< -1e4)
    static final int CONFIG_BYTES = 240;
    static final int HEIGHT_SIZE = 256;
    static final long HEIGHT_BYTES = (long)HEIGHT_SIZE * HEIGHT_SIZE * 2 * Float.BYTES;
    private RtBuffer heightGrid;
    private boolean frameHeights;

    public boolean heightsActiveThisFrame() { return frameActive && frameHeights; }

    /** HpWaterConfig tail. Optical visibility remains writable when the shared height grid is off. */
    static void putFrameResources(ByteBuffer config, long heightAddress, int originX, int originZ,
                                  long visibilityAddress) {
        if (config.position() != 208) throw new IllegalStateException("Unexpected HPWater header layout");
        config.putLong(heightAddress).putInt(originX).putInt(originZ);
        config.putLong(visibilityAddress).putLong(0L);
    }

    static int heightOrigin(double camera, int rebase) {
        return (int)Math.floor((camera - rebase) * 2.0) - HEIGHT_SIZE / 2;
    }
    private static final long EMITTER_BYTES = (long) MAX_EMITTERS * 16L;
    private static final long WAVE_BYTES = (long) WAVE_TEXELS * 4L;
    private static final long CAUSTIC_ACCUM_BYTES = (long) ATLAS_WIDTH * ATLAS_HEIGHT * 4L;
    private static final long CAUSTIC_AUX_BYTES = (long) ATLAS_WIDTH * ATLAS_HEIGHT * 4L;
    static final int MIP_TOTAL_ELEMENTS =
            (ATLAS_WIDTH * ATLAS_HEIGHT)
                    + ((ATLAS_WIDTH >> 1) * (ATLAS_HEIGHT >> 1))
                    + ((ATLAS_WIDTH >> 2) * (ATLAS_HEIGHT >> 2))
                    + ((ATLAS_WIDTH >> 3) * (ATLAS_HEIGHT >> 3));
    private static final long CAUSTIC_MIP_BYTES = (long) MIP_TOTAL_ELEMENTS * 8L;

    private static final int WAVE_PUSH_BYTES = 72;
    private static final int FILTER_PUSH_BYTES = 16;
    private static final int MIP_PUSH_BYTES = 16;

    private static final String WAVE_SHADER = "/caustica/rt/hpwater_wave.comp.spv";
    private static final String FILTER_SHADER = "/caustica/rt/hpwater_caustic_filter.comp.spv";
    private static final String MIP_SHADER = "/caustica/rt/hpwater_caustic_mip.comp.spv";

    private RtContext ctx;
    private RtBuffer configBuf;
    private RtBuffer emitterBuf;
    private RtBuffer obstacleBuf;
    private final RtBuffer[] obstacleUpload = new RtBuffer[2];
    private final RtBuffer[] waveBufs = new RtBuffer[3];
    private RtBuffer causticAccumR;
    private RtBuffer causticAccumG;
    private RtBuffer causticAccumB;
    private RtBuffer causticAux;
    private RtBuffer causticMip;
    private RtBuffer visibilityBuf;

    private long wavePipelineLayout;
    private long wavePipeline;
    private long filterPipelineLayout;
    private long filterPipeline;
    private long mipPipelineLayout;
    private long mipPipeline;

    // CPU-side simulation state
    private int currWaveIdx = 0;
    private int prevWaveIdx = 1;
    private int nextWaveIdx = 2;
    // Exact world-texel origin (simTexelX, simTexelZ) at which each ring buffer was written.
    // Tracking per-buffer origins guarantees uCurr and uPrev ALWAYS sample the identical world
    // position under arbitrary horizontal flight & 0/1/2-substep frames (zero advection blow-up).
    private final int[] bufOriginX = new int[3];
    private final int[] bufOriginZ = new int[3];
    private boolean initialized;
    private boolean needsWaveClear = true;
    private Object lastWorldKey;
    private int simTexelX;
    private int simTexelZ;
    private int lastWaterHintY = 62;
    private boolean hasWaterHint;
    private long lastObstacleFrame = Long.MIN_VALUE;
    private long lastStepNanos;
    private float stepAccumulator;
    // Per-frame GPU optical water-visibility ring tracking (skips photon caustics on dry scenes).
    private long visibilitySlotCounter;
    private int visibilityValidDepth;
    private int waterSeenGraceFrames;
    private int causticWarmupFrames = CAUSTIC_WARMUP_FRAMES;
    private boolean lastCausticsEligible;
    private boolean lastBoxHadWater = true;
    private boolean prevBoxHadWater = true;

    private final float[] obstacleCpu = new float[WAVE_TEXELS];
    private final float[] shoreDistCpu = new float[WAVE_TEXELS];
    private final int[] obstaclePackedCpu = new int[WAVE_TEXELS];
    private final float[] emitterData = new float[MAX_EMITTERS * 4];
    private int emitterCount;

    // Per-frame planned dispatch state between prepare() and dispatch()
    private boolean frameActive;
    private boolean frameCaustics;
    private int rippleStepsLeft;

    // Keep a decaying wake after the last actual disturbance, measured in
    // integrated steps so a slow frame or pause cannot erase a live wave.
    static final int WAKE_STEPS = 600;
    static int wakeSteps(int remaining, int steps, int emitters, boolean reset, float strength) {
        if (reset || strength <= .001f) return 0;
        if (emitters != 0) return WAKE_STEPS;
        return Math.max(0, remaining - steps);
    }

    public boolean hasRipples() {
        return frameActive && rippleStepsLeft > 0;
    }

    static boolean hasCausticDriver(boolean wind, int wake, float rain) {
        return wind || wake > 0 || rain > 0.01f;
    }

    private boolean framePhysicalRgb;
    private int frameSubsteps;
    private boolean frameClearWave;
    private boolean frameUploadObstacles;
    private int frameObstacleSlot;
    private final int[] stepPrevIdx = new int[2];
    private final int[] stepCurrIdx = new int[2];
    private final int[] stepNextIdx = new int[2];
    private final int[] stepCurrShiftX = new int[2];
    private final int[] stepCurrShiftZ = new int[2];
    private final int[] stepPrevShiftX = new int[2];
    private final int[] stepPrevShiftZ = new int[2];

    // Entity wake velocity tracking
    private double prevPlayerX, prevPlayerY, prevPlayerZ;
    private boolean hasPrevPlayer;
    private final Int2ObjectOpenHashMap<double[]> prevEntityPos = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<double[]> nextEntityPos = new Int2ObjectOpenHashMap<>();

    public record SunBasis(
            float rightX, float rightY, float rightZ,
            float upX, float upY, float upZ,
            float dirX, float dirY, float dirZ,
            float c0X, float c0Y, float c0Z,
            float c1X, float c1Y, float c1Z) {}

    record CausticGateResult(boolean runPhotonCaustics, boolean useAnalyticFallback,
                             int nextGraceFrames, int nextWarmupFrames) {}

    /** Returns true when enough sunlit underwater caustic pixels are optically visible to justify photon splatting. */
    static boolean isCausticVisibilityTriggered(int visibleCausticPixels) {
        return visibleCausticPixels >= CAUSTIC_VIS_PIXEL_THRESHOLD;
    }

    /**
     * Decide whether to dispatch full 2-cascade photon caustics this frame or gate them off with
     * seamless analytic RGB fallback on dry scenes (zero water optically visible).
     */
    static CausticGateResult evaluateCausticGating(boolean causticsEligible,
                                                   boolean submerged,
                                                   boolean gpuWaterVisible,
                                                   boolean forceWarmup,
                                                   int prevGraceFrames,
                                                   int prevWarmupFrames) {
        int warmup = forceWarmup ? CAUSTIC_WARMUP_FRAMES : Math.max(0, prevWarmupFrames - 1);
        int grace = (submerged || gpuWaterVisible)
                ? WATER_SEEN_GRACE_FRAMES
                : Math.max(0, prevGraceFrames - 1);
        if (!causticsEligible) {
            return new CausticGateResult(false, false, grace, warmup);
        }
        boolean runPhotons = submerged || gpuWaterVisible || grace > 0 || warmup > 0;
        return new CausticGateResult(runPhotons, !runPhotons, grace, warmup);
    }

    /** Dimensionless CFL stability parameter (c * dt / dx)^2; must stay strictly below 0.5 for 2D stability. */
    static float cflSquared(float speedMps, float dtSec, float dxMeters) {
        float alpha = (speedMps * dtSec) / dxMeters;
        return alpha * alpha;
    }

    /** Compute texel-snapped orthonormal sun basis for Cascade 0 and Cascade 1 in terrain-rebased space. */
    static SunBasis computeSunBasis(double lightDirX, double lightDirY, double lightDirZ,
                                    double target0X, double target0Y, double target0Z,
                                    double target1X, double target1Y, double target1Z,
                                    int rebaseX, int rebaseY, int rebaseZ,
                                    float halfExtent0, float halfExtent1, int cascadeRes) {
        double len = Math.sqrt(lightDirX * lightDirX + lightDirY * lightDirY + lightDirZ * lightDirZ);
        double dx = len > 1e-6 ? lightDirX / len : 0.0;
        double dy = len > 1e-6 ? lightDirY / len : 1.0;
        double dz = len > 1e-6 ? lightDirZ / len : 0.0;

        // World up reference with pole fallback.
        double refX = 0.0, refY = 1.0, refZ = 0.0;
        if (Math.abs(dy) > 0.995) {
            refY = 0.0;
            refZ = 1.0;
        }
        // right = normalize(cross(ref, sunDir))
        double rx = refY * dz - refZ * dy;
        double ry = refZ * dx - refX * dz;
        double rz = refX * dy - refY * dx;
        double rLen = Math.sqrt(rx * rx + ry * ry + rz * rz);
        rx /= rLen;
        ry /= rLen;
        rz /= rLen;

        // up = normalize(cross(sunDir, right))
        double ux = dy * rz - dz * ry;
        double uy = dz * rx - dx * rz;
        double uz = dx * ry - dy * rx;
        double uLen = Math.sqrt(ux * ux + uy * uy + uz * uz);
        ux /= uLen;
        uy /= uLen;
        uz /= uLen;

        double t0U = target0X * rx + target0Y * ry + target0Z * rz;
        double t0V = target0X * ux + target0Y * uy + target0Z * uz;
        double t0W = target0X * dx + target0Y * dy + target0Z * dz;
        double tex0 = (2.0 * halfExtent0) / cascadeRes;
        double s0U = Math.floor(t0U / tex0) * tex0;
        double s0V = Math.floor(t0V / tex0) * tex0;
        double c0WorldX = rx * s0U + ux * s0V + dx * t0W;
        double c0WorldY = ry * s0U + uy * s0V + dy * t0W;
        double c0WorldZ = rz * s0U + uz * s0V + dz * t0W;

        double t1U = target1X * rx + target1Y * ry + target1Z * rz;
        double t1V = target1X * ux + target1Y * uy + target1Z * uz;
        double t1W = target1X * dx + target1Y * dy + target1Z * dz;
        double tex1 = (2.0 * halfExtent1) / cascadeRes;
        double s1U = Math.floor(t1U / tex1) * tex1;
        double s1V = Math.floor(t1V / tex1) * tex1;
        double c1WorldX = rx * s1U + ux * s1V + dx * t1W;
        double c1WorldY = ry * s1U + uy * s1V + dy * t1W;
        double c1WorldZ = rz * s1U + uz * s1V + dz * t1W;

        return new SunBasis(
                (float) rx, (float) ry, (float) rz,
                (float) ux, (float) uy, (float) uz,
                (float) dx, (float) dy, (float) dz,
                (float) (c0WorldX - rebaseX), (float) (c0WorldY - rebaseY), (float) (c0WorldZ - rebaseZ),
                (float) (c1WorldX - rebaseX), (float) (c1WorldY - rebaseY), (float) (c1WorldZ - rebaseZ));
    }

    /** Convenience overload anchoring both cascades on a single point (used by unit tests). */
    static SunBasis computeSunBasis(double lightDirX, double lightDirY, double lightDirZ,
                                    double camX, double camY, double camZ,
                                    int rebaseX, int rebaseY, int rebaseZ,
                                    float halfExtent0, float halfExtent1, int cascadeRes) {
        return computeSunBasis(lightDirX, lightDirY, lightDirZ,
                camX, camY, camZ, camX, camY, camZ,
                rebaseX, rebaseY, rebaseZ, halfExtent0, halfExtent1, cascadeRes);
    }

    /** Pack two floats into IEEE-754 half2 matching Slang unpackHalf2(uint) (lo16 = x, hi16 = y). */
    static int packHalf2(float x, float y) {
        int lo = Float.floatToFloat16(x) & 0xFFFF;
        int hi = Float.floatToFloat16(y) & 0xFFFF;
        return lo | (hi << 16);
    }

    /**
     * Compute isotropic 2D shoreline distance (in blocks) to nearest dry/obstacle cell or >0.75 block
     * water height step via a fast 2-pass Chamfer transform (O(N), ~0.15 ms on 256x256).
     */
    static void computeShoreDistanceField(float[] waterY, float[] outDistBlocks, int res, float texelSize) {
        final float maxDist = 16.0f;
        final float diagStep = texelSize * 1.41421356f;
        boolean anyFluid = false;
        for (int i = 0, len = res * res; i < len; i++) {
            if (waterY[i] > -1.0e4f) {
                anyFluid = true;
                break;
            }
        }
        // When flying high above the tracking band (zero fluid cells found), never write 0.0
        // across the grid — otherwise the 64x64 box would read as solid foam from the sky.
        if (!anyFluid) {
            Arrays.fill(outDistBlocks, 0, res * res, maxDist);
            return;
        }
        for (int z = 0; z < res; z++) {
            int row = z * res;
            for (int x = 0; x < res; x++) {
                float y = waterY[row + x];
                if (y <= -1.0e4f) {
                    outDistBlocks[row + x] = 0.0f;
                } else {
                    boolean stepEdge = (x > 0 && Math.abs(waterY[row + x - 1] - y) > 0.75f && waterY[row + x - 1] > -1.0e4f)
                            || (x + 1 < res && Math.abs(waterY[row + x + 1] - y) > 0.75f && waterY[row + x + 1] > -1.0e4f)
                            || (z > 0 && Math.abs(waterY[row - res + x] - y) > 0.75f && waterY[row - res + x] > -1.0e4f)
                            || (z + 1 < res && Math.abs(waterY[row + res + x] - y) > 0.75f && waterY[row + res + x] > -1.0e4f);
                    outDistBlocks[row + x] = stepEdge ? texelSize : maxDist;
                }
            }
        }
        // Forward sweep (top-left -> bottom-right)
        for (int z = 0; z < res; z++) {
            int row = z * res;
            for (int x = 0; x < res; x++) {
                float d = outDistBlocks[row + x];
                if (d <= 0.0f) continue;
                if (x > 0) d = Math.min(d, outDistBlocks[row + x - 1] + texelSize);
                if (z > 0) {
                    int prevRow = row - res;
                    d = Math.min(d, outDistBlocks[prevRow + x] + texelSize);
                    if (x > 0) d = Math.min(d, outDistBlocks[prevRow + x - 1] + diagStep);
                    if (x + 1 < res) d = Math.min(d, outDistBlocks[prevRow + x + 1] + diagStep);
                }
                outDistBlocks[row + x] = d;
            }
        }
        // Backward sweep (bottom-right -> top-left)
        for (int z = res - 1; z >= 0; z--) {
            int row = z * res;
            for (int x = res - 1; x >= 0; x--) {
                float d = outDistBlocks[row + x];
                if (d <= 0.0f) continue;
                if (x + 1 < res) d = Math.min(d, outDistBlocks[row + x + 1] + texelSize);
                if (z + 1 < res) {
                    int nextRow = row + res;
                    d = Math.min(d, outDistBlocks[nextRow + x] + texelSize);
                    if (x > 0) d = Math.min(d, outDistBlocks[nextRow + x - 1] + diagStep);
                    if (x + 1 < res) d = Math.min(d, outDistBlocks[nextRow + x + 1] + diagStep);
                }
                outDistBlocks[row + x] = d;
            }
        }
    }

    /** Compute world-locked shift deltas when writing nextIdx at (targetX, targetZ) from (currIdx, prevIdx). */
    static int[] planSubstepShifts(int targetX, int targetZ,
                                   int currOriginX, int currOriginZ,
                                   int prevOriginX, int prevOriginZ) {
        return new int[]{
                targetX - currOriginX,
                targetZ - currOriginZ,
                targetX - prevOriginX,
                targetZ - prevOriginZ
        };
    }

    /** Ensure GPU resources exist and return the config BDA for WorldPushData (0 when inactive). */
    public long ensureConfigAddress(RtContext context) {
        ensureResources(context);
        return configBuf.deviceAddress;
    }

    /** Reset simulation history (e.g., when switching off HPWater or changing dimensions). */
    public void invalidate() {
        needsWaveClear = true;
        initialized = false;
        hasWaterHint = false;
        lastWorldKey = null;
        hasPrevPlayer = false;
        prevEntityPos.clear();
        stepAccumulator = 0f;
        lastStepNanos = 0L;
        frameActive = false;
        frameCaustics = false;
        rippleStepsLeft = 0;
        frameSubsteps = 0;
        emitterCount = 0;
        visibilityValidDepth = 0;
        waterSeenGraceFrames = 0;
        causticWarmupFrames = CAUSTIC_WARMUP_FRAMES;
        lastCausticsEligible = false;
        lastBoxHadWater = true;
        prevBoxHadWater = true;
    }

    /** Keep lookups and visibility writes alive during analytic fallback so photons can wake up. */
    public boolean causticLookupEnabled() {
        return frameActive && lastCausticsEligible;
    }

    public boolean causticsActiveThisFrame() {
        return frameActive && frameCaustics;
    }

    /**
     * Prepare CPU obstacle map, interactive wave emitters, and sun-aligned caustic config header
     * before WorldPush is flushed. Must be paired with {@link #dispatchWave} and (when sunlit)
     * {@link #prepareCaustics} + {@link RtPipeline#dispatchHpWaterCaustics} + {@link #filterAndBuildMips}.
     */
    public void prepare(RtContext context, VkCommandBuffer cmd, ClientLevel level,
                        double camX, double camY, double camZ,
                        float lookX, float lookZ,
                        int rebaseX, int rebaseY, int rebaseZ,
                        long frameCounter, float waveTime,
                        float lightDirX, float lightDirY, float lightDirZ, float dayFactor,
                        boolean waterWavesEnabled, boolean submerged,
                        float rippleStrength, float causticStrength,
                        float dispersionStrength, float causticFadeDepth, float foamStrength,
                        boolean physicalRgbMode, float waterFogStrength, float rainIntensity, boolean requestHeights) {
        ensureResources(context);
        frameActive = true;

        boolean worldChanged = level != lastWorldKey;
        int targetTexelX = Math.floorDiv((int) Math.floor(camX * 4.0), 1) - (WAVE_RES / 2);
        int targetTexelZ = Math.floorDiv((int) Math.floor(camZ * 4.0), 1) - (WAVE_RES / 2);

        int shiftX = initialized && !worldChanged ? (targetTexelX - simTexelX) : 0;
        int shiftZ = initialized && !worldChanged ? (targetTexelZ - simTexelZ) : 0;
        boolean teleported = !initialized || worldChanged
                || Math.abs(shiftX) >= (WAVE_RES / 2) || Math.abs(shiftZ) >= (WAVE_RES / 2);

        simTexelX = targetTexelX;
        simTexelZ = targetTexelZ;
        if (teleported) {
            shiftX = 0;
            shiftZ = 0;
            needsWaveClear = true;
            hasPrevPlayer = false;
            prevEntityPos.clear();
            stepAccumulator = 0f;
            lastStepNanos = System.nanoTime();
            visibilityValidDepth = 0;
            lastBoxHadWater = true;
            prevBoxHadWater = true;
        }
        lastWorldKey = level;
        initialized = true;

        // Refresh obstacle water-height grid when the player moves, on teleport, or every 8 frames.
        boolean moved = shiftX != 0 || shiftZ != 0;
        frameUploadObstacles = level != null && (teleported || moved || (frameCounter - lastObstacleFrame) >= 8L);
        if (frameUploadObstacles) {
            fillObstacleMap(level, simTexelX, simTexelZ, (int) Math.floor(camY));
            if (!prevBoxHadWater && lastBoxHadWater) {
                needsWaveClear = true;
            }
            prevBoxHadWater = lastBoxHadWater;
            computeShoreDistanceField(obstacleCpu, shoreDistCpu, WAVE_RES, WAVE_TEXEL_SIZE);
            for (int i = 0; i < WAVE_TEXELS; i++) {
                obstaclePackedCpu[i] = packHalf2(obstacleCpu[i], shoreDistCpu[i]);
            }
            lastObstacleFrame = frameCounter;
            frameObstacleSlot = (int) (frameCounter & 1L);
            RtBuffer staging = obstacleUpload[frameObstacleSlot];
            ByteBuffer dst = MemoryUtil.memByteBuffer(staging.mapped, (int) WAVE_BYTES);
            dst.asIntBuffer().put(obstaclePackedCpu);
            staging.flush(0L, WAVE_BYTES);
        }

        // Read back the completed (2-frames-ago) GPU optical caustic pixel counter before clearing
        // this frame's write slot. Guarantees zero GPU-CPU race while gating dry/non-caustic scenes cleanly.
        boolean gpuWaterVisible = false;
        if (visibilityBuf != null && visibilityValidDepth >= 2) {
            int readSlot = (int) ((visibilitySlotCounter - 2L) & (VISIBILITY_SLOTS - 1));
            long readOffset = readSlot * VISIBILITY_STRIDE;
            visibilityBuf.invalidate(readOffset, 4L);
            gpuWaterVisible = isCausticVisibilityTriggered(
                    MemoryUtil.memGetInt(visibilityBuf.mapped + readOffset));
        }
        int writeSlot = (int) (visibilitySlotCounter & (VISIBILITY_SLOTS - 1));
        long writeOffset = writeSlot * VISIBILITY_STRIDE;

        // Fixed 1/60s simulation substep budgeting (1-2 substeps per render frame, never stalls).
        long nowNanos = System.nanoTime();
        float dtSec = lastStepNanos == 0L ? WAVE_FIXED_DT
                : Math.clamp((nowNanos - lastStepNanos) * 1.0e-9f, 0.0f, 0.05f);
        lastStepNanos = nowNanos;
        stepAccumulator = Math.min(stepAccumulator + dtSec, WAVE_FIXED_DT * 2.5f);
        int substeps = 0;
        while (stepAccumulator >= WAVE_FIXED_DT && substeps < 2) {
            stepAccumulator -= WAVE_FIXED_DT;
            substeps++;
        }
        if (substeps == 0 && (moved || needsWaveClear)) {
            substeps = 1;
        }
        if (rippleStrength <= 0.001f && !needsWaveClear) {
            substeps = 0;
            if (moved) {
                needsWaveClear = true;
            }
        }
        // Skip the 2D wave PDE when the 64x64 local box is completely dry and no water is visible.
        boolean boxHasWater = level == null || lastBoxHadWater;
        if (!boxHasWater && !submerged && !gpuWaterVisible && waterSeenGraceFrames <= 0 && !needsWaveClear) {
            substeps = 0;
        }

        // Collect interactive wave emitters (player, nearby swimming mobs/boats/items/bobbers, rain).
        emitterCount = 0;
        if (level != null && substeps > 0 && !needsWaveClear && rippleStrength > 0.001f) {
            collectEmitters(level, simTexelX, simTexelZ, waveTime, rainIntensity, frameCounter);
        }

        int previousWake = rippleStepsLeft;
        rippleStepsLeft = wakeSteps(previousWake, substeps, emitterCount, needsWaveClear, rippleStrength);
        if (rippleStepsLeft == 0) {
            // Still detect emitters on future ticks, but never integrate an empty grid.
            substeps = 0;
            if (previousWake > 0) needsWaveClear = true;
        }
        // Plan exact per-substep ring indices and per-buffer world-origin shifts so uCurr and uPrev
        // ALWAYS read the identical world texel regardless of continuous flight speed or substep count.
        frameClearWave = needsWaveClear;
        int motionPrevIdx;
        int motionPrevTexelX;
        int motionPrevTexelZ;
        if (frameClearWave) {
            frameSubsteps = 0;
            currWaveIdx = 0;
            prevWaveIdx = 1;
            nextWaveIdx = 2;
            for (int i = 0; i < 3; i++) {
                bufOriginX[i] = simTexelX;
                bufOriginZ[i] = simTexelZ;
            }
            motionPrevIdx = currWaveIdx;
            motionPrevTexelX = simTexelX;
            motionPrevTexelZ = simTexelZ;
        } else {
            frameSubsteps = substeps;
            int renderPrevIdx = currWaveIdx;
            int renderPrevOriginX = bufOriginX[renderPrevIdx];
            int renderPrevOriginZ = bufOriginZ[renderPrevIdx];
            for (int s = 0; s < frameSubsteps; s++) {
                int[] shifts = planSubstepShifts(simTexelX, simTexelZ,
                        bufOriginX[currWaveIdx], bufOriginZ[currWaveIdx],
                        bufOriginX[prevWaveIdx], bufOriginZ[prevWaveIdx]);
                stepPrevIdx[s] = prevWaveIdx;
                stepCurrIdx[s] = currWaveIdx;
                stepNextIdx[s] = nextWaveIdx;
                stepCurrShiftX[s] = shifts[0];
                stepCurrShiftZ[s] = shifts[1];
                stepPrevShiftX[s] = shifts[2];
                stepPrevShiftZ[s] = shifts[3];
                bufOriginX[nextWaveIdx] = simTexelX;
                bufOriginZ[nextWaveIdx] = simTexelZ;

                int oldPrev = prevWaveIdx;
                prevWaveIdx = currWaveIdx;
                currWaveIdx = nextWaveIdx;
                nextWaveIdx = oldPrev;
            }
            if (frameSubsteps <= 0) {
                motionPrevIdx = currWaveIdx;
                motionPrevTexelX = bufOriginX[currWaveIdx];
                motionPrevTexelZ = bufOriginZ[currWaveIdx];
            } else {
                // renderPrevIdx stays untouched in the 3-buffer ring across 1 or 2 substeps.
                motionPrevIdx = renderPrevIdx;
                motionPrevTexelX = renderPrevOriginX;
                motionPrevTexelZ = renderPrevOriginZ;
            }
        }
        needsWaveClear = false;

        boolean sunlit = dayFactor > 0.0f && lightDirY > 0.06f;
        // Decouple HPWater caustics from ambient Dynamic Water Waves so interactive ripples (player,
        // boat, mobs, items, raindrops) STILL cast crisp physical caustics when ambient waves are off.
        boolean hasWaveDriver = hasCausticDriver(waterWavesEnabled, rippleStepsLeft, rainIntensity);
        boolean causticsEligible = sunlit && causticStrength > 0.001f && hasWaveDriver;
        boolean forceWarmup = teleported || (causticsEligible && !lastCausticsEligible);
        CausticGateResult gate = evaluateCausticGating(
                causticsEligible, submerged, gpuWaterVisible, forceWarmup,
                waterSeenGraceFrames, causticWarmupFrames);
        lastCausticsEligible = causticsEligible;
        waterSeenGraceFrames = gate.nextGraceFrames();
        causticWarmupFrames = gate.nextWarmupFrames();
        frameCaustics = gate.runPhotonCaustics();
        boolean frameCausticsFallback = gate.useAnalyticFallback();
        framePhysicalRgb = physicalRgbMode;

        frameHeights = requestHeights && (waterWavesEnabled || hasRipples());
        if (frameHeights && heightGrid == null) {
            heightGrid = ctx.createBuffer(HEIGHT_BYTES, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                    false, "hpwater shared mesh heights");
        }

        // Anchor caustic cascades on the actual water plane (not floating camera Y) plus forward look
        // bias so flying high above a bay keeps both cascades centered right over the viewed water.
        double waterAnchorY = (hasWaterHint && Math.abs(camY - lastWaterHintY) <= 64.0)
                ? (lastWaterHintY + 0.85) : camY;
        double lookLen = Math.hypot(lookX, lookZ);
        double fwdX = lookLen > 1e-4 ? (lookX / lookLen) : 0.0;
        double fwdZ = lookLen > 1e-4 ? (lookZ / lookLen) : 0.0;
        SunBasis basis = computeSunBasis(lightDirX, lightDirY, lightDirZ,
                camX + fwdX * CASCADE0_FORWARD_BIAS, waterAnchorY, camZ + fwdZ * CASCADE0_FORWARD_BIAS,
                camX + fwdX * CASCADE1_FORWARD_BIAS, waterAnchorY, camZ + fwdZ * CASCADE1_FORWARD_BIAS,
                rebaseX, rebaseY, rebaseZ,
                CASCADE0_HALF_EXTENT, CASCADE1_HALF_EXTENT, CASCADE_RES);

        int flags = FLAG_ACTIVE
                | (frameCaustics ? FLAG_CAUSTICS : 0)
                | (framePhysicalRgb ? FLAG_PHYSICAL_RGB : 0)
                | (rainIntensity > 0.01f ? FLAG_RAIN_ACTIVE : 0)
                | (frameCausticsFallback ? FLAG_CAUSTICS_FALLBACK : 0);

        float scatterDensity = Math.clamp(waterFogStrength * 0.35f, 0.0f, 1.0f);

        try (MemoryStack stack = MemoryStack.stackPush();
             RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "HPWater upload config")) {
            VkMemoryBarrier.Buffer pre = VkMemoryBarrier.calloc(1, stack);
            pre.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd,
                    VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_TRANSFER_BIT, 0, pre, null, null);

            if (frameUploadObstacles) {
                VkBufferCopy.Buffer copy = VkBufferCopy.calloc(1, stack);
                copy.get(0).srcOffset(0L).dstOffset(0L).size(WAVE_BYTES);
                vkCmdCopyBuffer(cmd, obstacleUpload[frameObstacleSlot].handle, obstacleBuf.handle, copy);
            }
            if (frameClearWave) {
                vkCmdFillBuffer(cmd, waveBufs[0].handle, 0L, WAVE_BYTES, 0);
                vkCmdFillBuffer(cmd, waveBufs[1].handle, 0L, WAVE_BYTES, 0);
                vkCmdFillBuffer(cmd, waveBufs[2].handle, 0L, WAVE_BYTES, 0);
            }
            if (emitterCount > 0) {
                ByteBuffer eb = stack.malloc(emitterCount * 16);
                for (int i = 0; i < emitterCount * 4; i++) {
                    eb.putFloat(emitterData[i]);
                }
                eb.flip();
                vkCmdUpdateBuffer(cmd, emitterBuf.handle, 0L, eb);
            }

            vkCmdFillBuffer(cmd, visibilityBuf.handle, writeOffset, 4L, 0);

            // Write 240-byte HpWaterConfig header matching hpwater_types.slang verbatim.
            ByteBuffer cfg = stack.malloc(CONFIG_BYTES);
            cfg.putLong(hasRipples() ? waveBufs[currWaveIdx].deviceAddress : 0L);
            cfg.putLong(hasRipples() ? waveBufs[motionPrevIdx].deviceAddress : 0L);
            cfg.putFloat((float) (motionPrevTexelX * (double) WAVE_TEXEL_SIZE - rebaseX));
            cfg.putFloat((float) (motionPrevTexelZ * (double) WAVE_TEXEL_SIZE - rebaseZ));
            cfg.putLong(obstacleBuf.deviceAddress);
            cfg.putLong(causticAccumR.deviceAddress);
            cfg.putLong(causticAccumG.deviceAddress);
            cfg.putLong(causticAccumB.deviceAddress);
            cfg.putLong(causticMip.deviceAddress);
            cfg.putLong(causticAux.deviceAddress);
            cfg.putLong(emitterBuf.deviceAddress);

            // simOrigin (80..95)
            cfg.putFloat((float) (bufOriginX[currWaveIdx] * (double) WAVE_TEXEL_SIZE - rebaseX));
            cfg.putFloat((float) (bufOriginZ[currWaveIdx] * (double) WAVE_TEXEL_SIZE - rebaseZ));
            cfg.putFloat(WAVE_TEXEL_SIZE);
            cfg.putFloat(1.0f / WAVE_BOX_SIZE);
            // simParams (96..111): ripple, caustic, dispersion, shoreFoam
            float envelope = Math.min(1f, rippleStepsLeft / 120f);
            cfg.putFloat(Math.clamp(rippleStrength, 0.0f, 2.0f) * envelope);
            cfg.putFloat(Math.clamp(causticStrength, 0.0f, 2.0f));
            cfg.putFloat(Math.clamp(dispersionStrength, 0.0f, 2.0f));
            cfg.putFloat(Math.clamp(foamStrength, 0.0f, 2.0f));
            // meta (112..127)
            cfg.putInt(flags);
            cfg.putInt(WAVE_RES);
            cfg.putInt(CASCADE_RES);
            cfg.putInt((int) frameCounter);
            // sunRight (128..143)
            cfg.putFloat(basis.rightX()).putFloat(basis.rightY()).putFloat(basis.rightZ()).putFloat(CASCADE0_HALF_EXTENT);
            // sunUp (144..159)
            cfg.putFloat(basis.upX()).putFloat(basis.upY()).putFloat(basis.upZ()).putFloat(CASCADE1_HALF_EXTENT);
            // sunDir (160..175)
            cfg.putFloat(basis.dirX()).putFloat(basis.dirY()).putFloat(basis.dirZ()).putFloat(CAUSTIC_RAY_ELEVATION);
            // cascade0Center (176..191)
            cfg.putFloat(basis.c0X()).putFloat(basis.c0Y()).putFloat(basis.c0Z()).putFloat(scatterDensity);
            // cascade1Center (192..207): w = user-configurable caustic depth fade distance (blocks)
            cfg.putFloat(basis.c1X()).putFloat(basis.c1Y()).putFloat(basis.c1Z())
                    .putFloat(Math.clamp(causticFadeDepth, 12.0f, 96.0f));
            putFrameResources(cfg, frameHeights ? heightGrid.deviceAddress : 0L,
                    heightOrigin(camX, rebaseX), heightOrigin(camZ, rebaseZ),
                    visibilityBuf.deviceAddress + writeOffset);
            cfg.flip();
            vkCmdUpdateBuffer(cmd, configBuf.handle, 0L, cfg);
            visibilitySlotCounter++;
            if (visibilityValidDepth < VISIBILITY_SLOTS) {
                visibilityValidDepth++;
            }

            VkMemoryBarrier.Buffer post = VkMemoryBarrier.calloc(1, stack);
            post.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR,
                    0, post, null, null);
        }
    }

    /** Execute 1-2 fixed-step 2D Wave Equation compute substeps. */
    public void dispatchWave(VkCommandBuffer cmd) {
        if (!frameActive || ctx == null || wavePipeline == 0L || frameClearWave || frameSubsteps <= 0) {
            return;
        }
        float c2dt2 = cflSquared(WAVE_SPEED_MPS, WAVE_FIXED_DT, WAVE_TEXEL_SIZE);
        try (MemoryStack stack = MemoryStack.stackPush();
             RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "HPWater wave PDE")) {
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, wavePipeline);
            ByteBuffer push = stack.malloc(WAVE_PUSH_BYTES);
            for (int step = 0; step < frameSubsteps; step++) {
                push.clear();
                push.putLong(waveBufs[stepPrevIdx[step]].deviceAddress);
                push.putLong(waveBufs[stepCurrIdx[step]].deviceAddress);
                push.putLong(waveBufs[stepNextIdx[step]].deviceAddress);
                push.putLong(obstacleBuf.deviceAddress);
                push.putLong(emitterBuf.deviceAddress);
                push.putInt(stepCurrShiftX[step]);
                push.putInt(stepCurrShiftZ[step]);
                push.putInt(step == 0 ? emitterCount : 0);
                push.putFloat(c2dt2);
                push.putFloat(WAVE_DAMPING);
                push.putInt(0);
                push.putInt(stepPrevShiftX[step]);
                push.putInt(stepPrevShiftZ[step]);
                push.flip();

                vkCmdPushConstants(cmd, wavePipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, push);
                vkCmdDispatch(cmd, WAVE_RES / 8, WAVE_RES / 8, 1);

                VkMemoryBarrier.Buffer barrier = VkMemoryBarrier.calloc(1, stack);
                barrier.get(0).sType$Default()
                        .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                        .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
                vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                        VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR,
                        0, barrier, null, null);
            }
        }
    }

    /** Clear photon accumulators before {@link RtPipeline#dispatchHpWaterCaustics}. */
    public void prepareCaustics(VkCommandBuffer cmd) {
        if (!causticsActiveThisFrame() || ctx == null) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush();
             RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "HPWater clear caustics")) {
            vkCmdFillBuffer(cmd, causticAccumG.handle, 0L, CAUSTIC_ACCUM_BYTES, 0);
            if (framePhysicalRgb) {
                vkCmdFillBuffer(cmd, causticAccumR.handle, 0L, CAUSTIC_ACCUM_BYTES, 0);
                vkCmdFillBuffer(cmd, causticAccumB.handle, 0L, CAUSTIC_ACCUM_BYTES, 0);
            }
            VkMemoryBarrier.Buffer barrier = VkMemoryBarrier.calloc(1, stack);
            barrier.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, barrier, null, null);
        }
    }

    /** Run HPWater 3x3 LDS A-trous edge-preserving filter and build Mips 1..3 for depth blur. */
    public void filterAndBuildMips(VkCommandBuffer cmd) {
        if (!causticsActiveThisFrame() || ctx == null || filterPipeline == 0L || mipPipeline == 0L) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush();
             RtDebugLabels.Scope ignored = RtDebugLabels.scope(ctx, cmd, "HPWater caustic filter & mips")) {
            VkMemoryBarrier.Buffer barrier = VkMemoryBarrier.calloc(1, stack);
            barrier.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, barrier, null, null);

            // Pass 1: 16x16 LDS 3x3 adaptive luminance-weighted A-trous denoise -> causticMip Mip 0
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, filterPipeline);
            ByteBuffer fPush = stack.malloc(FILTER_PUSH_BYTES);
            fPush.putLong(0, configBuf.deviceAddress);
            fPush.putFloat(8, 4.2f);
            fPush.putInt(12, 0);
            vkCmdPushConstants(cmd, filterPipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, fPush);
            vkCmdDispatch(cmd, ATLAS_WIDTH / 16, ATLAS_HEIGHT / 16, 1);

            // Pass 2: Build Mips 1, 2, 3 per cascade independently
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, mipPipeline);
            ByteBuffer mPush = stack.malloc(MIP_PUSH_BYTES);
            for (int srcMip = 0; srcMip < 3; srcMip++) {
                vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                        VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, barrier, null, null);
                int dstMip = srcMip + 1;
                int dstW = ATLAS_WIDTH >> dstMip;
                int dstH = ATLAS_HEIGHT >> dstMip;
                mPush.putLong(0, configBuf.deviceAddress);
                mPush.putInt(8, srcMip);
                mPush.putInt(12, 0);
                vkCmdPushConstants(cmd, mipPipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, mPush);
                vkCmdDispatch(cmd, (dstW + 7) / 8, (dstH + 7) / 8, 1);
            }

            VkMemoryBarrier.Buffer after = VkMemoryBarrier.calloc(1, stack);
            after.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    0, after, null, null);
        }
    }

    /** Make RT shader writes to the per-frame optical water visibility slot visible to host readback. */
    public void recordVisibilityBarrier(VkCommandBuffer cmd) {
        if (!frameActive || ctx == null || visibilityBuf == null) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkMemoryBarrier.Buffer barrier = VkMemoryBarrier.calloc(1, stack);
            barrier.get(0).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_HOST_READ_BIT);
            vkCmdPipelineBarrier(cmd,
                    VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR,
                    VK_PIPELINE_STAGE_HOST_BIT,
                    0, barrier, null, null);
        }
    }

    /** Release all GPU buffers and pipelines. */
    public void destroy() {
        if (ctx != null) {
            VkDevice vk = ctx.vk();
            if (wavePipeline != 0L) { vkDestroyPipeline(vk, wavePipeline, null); wavePipeline = 0L; }
            if (wavePipelineLayout != 0L) { vkDestroyPipelineLayout(vk, wavePipelineLayout, null); wavePipelineLayout = 0L; }
            if (filterPipeline != 0L) { vkDestroyPipeline(vk, filterPipeline, null); filterPipeline = 0L; }
            if (filterPipelineLayout != 0L) { vkDestroyPipelineLayout(vk, filterPipelineLayout, null); filterPipelineLayout = 0L; }
            if (mipPipeline != 0L) { vkDestroyPipeline(vk, mipPipeline, null); mipPipeline = 0L; }
            if (mipPipelineLayout != 0L) { vkDestroyPipelineLayout(vk, mipPipelineLayout, null); mipPipelineLayout = 0L; }
        }
        if (configBuf != null) { configBuf.destroy(); configBuf = null; }
        if (heightGrid != null) { heightGrid.destroy(); heightGrid = null; }
        if (emitterBuf != null) { emitterBuf.destroy(); emitterBuf = null; }
        if (obstacleBuf != null) { obstacleBuf.destroy(); obstacleBuf = null; }
        for (int i = 0; i < obstacleUpload.length; i++) {
            if (obstacleUpload[i] != null) { obstacleUpload[i].destroy(); obstacleUpload[i] = null; }
        }
        for (int i = 0; i < waveBufs.length; i++) {
            if (waveBufs[i] != null) { waveBufs[i].destroy(); waveBufs[i] = null; }
        }
        if (causticAccumR != null) { causticAccumR.destroy(); causticAccumR = null; }
        if (causticAccumG != null) { causticAccumG.destroy(); causticAccumG = null; }
        if (causticAccumB != null) { causticAccumB.destroy(); causticAccumB = null; }
        if (causticAux != null) { causticAux.destroy(); causticAux = null; }
        if (causticMip != null) { causticMip.destroy(); causticMip = null; }
        if (visibilityBuf != null) { visibilityBuf.destroy(); visibilityBuf = null; }
        invalidate();
        ctx = null;
    }

    // ---- CPU Obstacle Extraction (64x64 blocks -> 256x256 quarter-block water/obstacle heightmap) ----

    private void fillObstacleMap(ClientLevel level, int originTexelX, int originTexelZ, int camBlockY) {
        Arrays.fill(obstacleCpu, DRY_SENTINEL);
        int minBx = Math.floorDiv(originTexelX, 4);
        int maxBx = Math.floorDiv(originTexelX + WAVE_RES - 1, 4);
        int minBz = Math.floorDiv(originTexelZ, 4);
        int maxBz = Math.floorDiv(originTexelZ + WAVE_RES - 1, 4);

        int minY = level.getMinY();
        int maxY = minY + level.getHeight() - 1;
        // Keep tracking water surfaces even when flying high above a lake/ocean (up to 64 blocks).
        int anchorY = (hasWaterHint && Math.abs(camBlockY - lastWaterHintY) <= 64) ? lastWaterHintY : camBlockY;
        int searchTop = Math.min(maxY, Math.max(camBlockY, anchorY) + 12);
        int searchBot = Math.max(minY, Math.min(camBlockY, anchorY) - 20);

        Long2ObjectOpenHashMap<LevelChunk> chunkCache = new Long2ObjectOpenHashMap<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos abovePos = new BlockPos.MutableBlockPos();
        int foundWaterSumY = 0;
        int foundWaterCount = 0;

        for (int bz = minBz; bz <= maxBz; bz++) {
            int cz = bz >> 4;
            int tzStart = Math.max(0, (bz << 2) - originTexelZ);
            int tzEnd = Math.min(WAVE_RES - 1, ((bz << 2) + 3) - originTexelZ);
            for (int bx = minBx; bx <= maxBx; bx++) {
                int cx = bx >> 4;
                long cKey = ((long) cx << 32) | (cz & 0xffffffffL);
                LevelChunk chunk = chunkCache.get(cKey);
                if (chunk == null && !chunkCache.containsKey(cKey)) {
                    chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                    chunkCache.put(cKey, chunk);
                }
                if (chunk == null) continue;

                int waterY = findLocalWaterSurfaceY(chunk, bx, bz, lastWaterHintY, searchBot, searchTop, pos, abovePos);
                if (waterY == Integer.MIN_VALUE) continue;

                foundWaterSumY += waterY;
                foundWaterCount++;
                pos.set(bx, waterY, bz);
                BlockState state = chunk.getBlockState(pos);
                FluidState fluid = state.getFluidState();
                float surfaceY = waterY + fluid.getOwnHeight();

                int txStart = Math.max(0, (bx << 2) - originTexelX);
                int txEnd = Math.min(WAVE_RES - 1, ((bx << 2) + 3) - originTexelX);

                VoxelShape shape = state.getCollisionShape(level, pos);
                if (shape.isEmpty()) {
                    for (int tz = tzStart; tz <= tzEnd; tz++) {
                        int row = tz * WAVE_RES;
                        for (int tx = txStart; tx <= txEnd; tx++) {
                            obstacleCpu[row + tx] = surfaceY;
                        }
                    }
                } else {
                    // Waterlogged fence, iron bar, stone wall, slab, or stair: mark occupied sub-texels as solid obstacles.
                    List<AABB> boxes = shape.toAabbs();
                    for (int tz = tzStart; tz <= tzEnd; tz++) {
                        double localZ = (((originTexelZ + tz) & 3) + 0.5) * 0.25;
                        int row = tz * WAVE_RES;
                        for (int tx = txStart; tx <= txEnd; tx++) {
                            double localX = (((originTexelX + tx) & 3) + 0.5) * 0.25;
                            boolean blocked = false;
                            for (int i = 0, n = boxes.size(); i < n; i++) {
                                AABB b = boxes.get(i);
                                if (b.maxY > 0.25 && localX >= b.minX && localX <= b.maxX
                                        && localZ >= b.minZ && localZ <= b.maxZ) {
                                    blocked = true;
                                    break;
                                }
                            }
                            obstacleCpu[row + tx] = blocked ? DRY_SENTINEL : surfaceY;
                        }
                    }
                }
            }
        }
        lastBoxHadWater = foundWaterCount > 0;
        if (foundWaterCount > 0) {
            lastWaterHintY = Math.round((float) foundWaterSumY / foundWaterCount);
            hasWaterHint = true;
        }
    }

    private static int findLocalWaterSurfaceY(LevelChunk chunk, int bx, int bz, int hintY,
                                              int minY, int maxY,
                                              BlockPos.MutableBlockPos pos, BlockPos.MutableBlockPos abovePos) {
        // O(1) fast path: check hintY and immediate +-1 neighbors first (covers 98% of oceans/lakes/pools).
        for (int dy = 0; dy <= 1; dy++) {
            int y = hintY + dy;
            if (y >= minY && y <= maxY && isWaterSurface(chunk, bx, y, bz, pos, abovePos)) return y;
            if (dy > 0) {
                y = hintY - dy;
                if (y >= minY && y <= maxY && isWaterSurface(chunk, bx, y, bz, pos, abovePos)) return y;
            }
        }
        // Fallback: find closest water surface to hintY inside vertical band.
        int bestY = Integer.MIN_VALUE;
        int bestDist = Integer.MAX_VALUE;
        for (int y = maxY; y >= minY; y--) {
            if (isWaterSurface(chunk, bx, y, bz, pos, abovePos)) {
                int d = Math.abs(y - hintY);
                if (d < bestDist) {
                    bestDist = d;
                    bestY = y;
                }
            }
        }
        return bestY;
    }

    private static boolean isWaterSurface(LevelChunk chunk, int bx, int y, int bz,
                                          BlockPos.MutableBlockPos pos, BlockPos.MutableBlockPos abovePos) {
        FluidState f = chunk.getBlockState(pos.set(bx, y, bz)).getFluidState();
        if (f.isEmpty()) return false;
        return chunk.getBlockState(abovePos.set(bx, y + 1, bz)).getFluidState().isEmpty();
    }

    // ---- Interactive Wave Emitters (player, nearby entities, rain) ----

    // The obstacle height is quantized to half precision on the GPU, but
    // this CPU test reads the original height. Do not treat a hovering camera
    // or a fully submerged player as a persistent surface-wave source.
    static boolean touchesWaterSurface(double bottom, double top, float surface, boolean spectator) {
        return !spectator && bottom <= surface + 0.015 && top >= surface - 0.35;
    }

    private void collectEmitters(ClientLevel level, int originTexelX, int originTexelZ,
                                 float waveTime, float rainIntensity, long frameCounter) {
        Player player = Minecraft.getInstance().player;
        if (player != null) {
            double px = player.getX();
            double py = player.getY();
            double pz = player.getZ();
            float tx = (float) (px / WAVE_TEXEL_SIZE - originTexelX);
            float tz = (float) (pz / WAVE_TEXEL_SIZE - originTexelZ);
            float waterY = sampleObstacleWaterY(tx, tz);
            if (waterY > -1.0e4f) {
                AABB bb = player.getBoundingBox();
                boolean touchesSurface = touchesWaterSurface(bb.minY, bb.maxY, waterY, player.isSpectator());
                if (touchesSurface && hasPrevPlayer) {
                    double dx = px - prevPlayerX;
                    double dy = py - prevPlayerY;
                    double dz = pz - prevPlayerZ;
                    double horiz = Math.sqrt(dx * dx + dz * dz);
                    if (dy < -0.05) {
                        addEmitter(tx, tz, 4.6f, (float) Math.clamp(dy * 0.22, -0.055, -0.018));
                    } else if (horiz > 0.012) {
                        float dirX = (float) (dx / horiz);
                        float dirZ = (float) (dz / horiz);
                        float strength = (float) Math.clamp(horiz * 0.22, 0.012, 0.048);
                        // Bow crest ahead + wake trough behind produce a realistic Kelvin V-wake.
                        addEmitter(tx + dirX * 1.1f, tz + dirZ * 1.1f, 3.0f, strength);
                        addEmitter(tx - dirX * 1.1f, tz - dirZ * 1.1f, 3.4f, -strength * 0.72f);
                    } else {
                        // Subtle breathing/treading ripple when standing in water.
                        float breath = (float) Math.sin(waveTime * 3.6) * 0.0045f;
                        addEmitter(tx, tz, 2.6f, breath);
                    }
                }
            }
            prevPlayerX = px;
            prevPlayerY = py;
            prevPlayerZ = pz;
            hasPrevPlayer = !player.isSpectator();
        }

        // Nearby entities in water (mobs, boats, items, arrows, fishing bobbers, etc.)
        nextEntityPos.clear();
        double centerX = (originTexelX + WAVE_RES * 0.5) * WAVE_TEXEL_SIZE;
        double centerZ = (originTexelZ + WAVE_RES * 0.5) * WAVE_TEXEL_SIZE;
        for (Entity entity : level.entitiesForRendering()) {
            if (entity == player || entity.isRemoved() || entity.isSpectator()) continue;
            double ex = entity.getX();
            double ey = entity.getY();
            double ez = entity.getZ();
            if (Math.abs(ex - centerX) > 30.0 || Math.abs(ez - centerZ) > 30.0) continue;
            int id = entity.getId();
            double[] prev = prevEntityPos.get(id);
            nextEntityPos.put(id, new double[]{ex, ey, ez});
            if (emitterCount >= MAX_EMITTERS - 6) continue;

            float tx = (float) (ex / WAVE_TEXEL_SIZE - originTexelX);
            float tz = (float) (ez / WAVE_TEXEL_SIZE - originTexelZ);
            float waterY = sampleObstacleWaterY(tx, tz);
            if (waterY <= -1.0e4f) continue;

            AABB bb = entity.getBoundingBox();
            if (bb.minY > waterY + 0.25 || bb.maxY < waterY - 0.35) continue;

            float radius = Math.clamp(entity.getBbWidth() * 2.4f, 1.8f, 5.2f);
            if (prev != null) {
                double dx = ex - prev[0];
                double dy = ey - prev[1];
                double dz = ez - prev[2];
                double horiz = Math.sqrt(dx * dx + dz * dz);
                if (dy < -0.05) {
                    addEmitter(tx, tz, radius + 1.0f, (float) Math.clamp(dy * 0.20, -0.05, -0.015));
                } else if (horiz > 0.01) {
                    float boost = entity.getBbWidth() >= 1.2f ? 1.45f : 1.0f;
                    float amp = (float) Math.clamp(horiz * 0.18 * boost, 0.008, 0.045);
                    addEmitter(tx, tz, radius, amp);
                } else if (Math.abs(dy) > 0.002 && entity.getBbWidth() <= 0.45f) {
                    addEmitter(tx, tz, 1.8f, (float) Math.clamp(dy * 0.35, -0.014, 0.014));
                }
            }
        }
        prevEntityPos.clear();
        prevEntityPos.putAll(nextEntityPos);

        // Raindrop physical wave excitations (propagating rings that bounce off shorelines & pillars).
        if (rainIntensity > 0.02f && emitterCount < MAX_EMITTERS) {
            int drops = Math.min(Math.max(1, Math.round(rainIntensity * 6.0f)), MAX_EMITTERS - emitterCount);
            long seed = frameCounter * 0x9E3779B97F4A7C15L;
            for (int i = 0; i < drops; i++) {
                seed = mix64(seed + 0xBF58476D1CE4E5B9L);
                int rx = 28 + (int) Long.remainderUnsigned(seed, WAVE_RES - 56);
                seed = mix64(seed + 0x94D049BB133111EBL);
                int rz = 28 + (int) Long.remainderUnsigned(seed, WAVE_RES - 56);
                if (obstacleCpu[rz * WAVE_RES + rx] > -1.0e4f) {
                    addEmitter(rx + 0.5f, rz + 0.5f, 1.8f, -0.022f * Math.min(rainIntensity, 1.0f));
                }
            }
        }
    }

    private float sampleObstacleWaterY(float tx, float tz) {
        int ix = (int) Math.floor(tx);
        int iz = (int) Math.floor(tz);
        if (ix < 0 || ix >= WAVE_RES || iz < 0 || iz >= WAVE_RES) return DRY_SENTINEL;
        return obstacleCpu[iz * WAVE_RES + ix];
    }

    private void addEmitter(float tx, float tz, float radius, float intensity) {
        if (emitterCount >= MAX_EMITTERS) return;
        if (tx < 4f || tx >= WAVE_RES - 4f || tz < 4f || tz >= WAVE_RES - 4f) return;
        int base = emitterCount * 4;
        emitterData[base] = tx;
        emitterData[base + 1] = tz;
        emitterData[base + 2] = radius;
        emitterData[base + 3] = intensity;
        emitterCount++;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    // ---- Vulkan Buffer & Compute Pipeline Initialization ----

    private void ensureResources(RtContext context) {
        if (ctx != null && ctx != context) {
            throw new IllegalStateException("HPWater belongs to another device");
        }
        ctx = context;
        if (wavePipeline != 0L && filterPipeline != 0L && mipPipeline != 0L && configBuf != null) {
            return;
        }
        int storageUsage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT;
        if (configBuf == null) {
            configBuf = ctx.createBuffer(CONFIG_BYTES, storageUsage, false, "hpwater config");
        }
        if (emitterBuf == null) {
            emitterBuf = ctx.createBuffer(EMITTER_BYTES, storageUsage, false, "hpwater emitters");
        }
        if (obstacleBuf == null) {
            obstacleBuf = ctx.createBuffer(WAVE_BYTES, storageUsage, false, "hpwater obstacles");
        }
        for (int i = 0; i < obstacleUpload.length; i++) {
            if (obstacleUpload[i] == null) {
                obstacleUpload[i] = ctx.createUploadBuffer(WAVE_BYTES, "hpwater obstacle upload " + i);
            }
        }
        for (int i = 0; i < waveBufs.length; i++) {
            if (waveBufs[i] == null) {
                waveBufs[i] = ctx.createBuffer(WAVE_BYTES, storageUsage, false, "hpwater wave " + i);
                needsWaveClear = true;
            }
        }
        if (causticAccumR == null) {
            causticAccumR = ctx.createDedicatedDeviceBuffer(CAUSTIC_ACCUM_BYTES, storageUsage,
                    RtContext.MEMORY_PRIORITY_HIGH, "hpwater caustic accum R");
        }
        if (causticAccumG == null) {
            causticAccumG = ctx.createDedicatedDeviceBuffer(CAUSTIC_ACCUM_BYTES, storageUsage,
                    RtContext.MEMORY_PRIORITY_HIGH, "hpwater caustic accum G");
        }
        if (causticAccumB == null) {
            causticAccumB = ctx.createDedicatedDeviceBuffer(CAUSTIC_ACCUM_BYTES, storageUsage,
                    RtContext.MEMORY_PRIORITY_HIGH, "hpwater caustic accum B");
        }
        if (causticAux == null) {
            causticAux = ctx.createDedicatedDeviceBuffer(CAUSTIC_AUX_BYTES, storageUsage,
                    RtContext.MEMORY_PRIORITY_HIGH, "hpwater caustic aux");
        }
        if (causticMip == null) {
            causticMip = ctx.createDedicatedDeviceBuffer(CAUSTIC_MIP_BYTES, storageUsage,
                    RtContext.MEMORY_PRIORITY_HIGH, "hpwater caustic mips");
        }
        if (visibilityBuf == null) {
            visibilityBuf = ctx.createBuffer(VISIBILITY_BYTES, storageUsage, true, "hpwater visibility");
            MemoryUtil.memSet(visibilityBuf.mapped, 0, VISIBILITY_BYTES);
            visibilityBuf.flush(0L, VISIBILITY_BYTES);
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (wavePipeline == 0L) {
                long[] pair = createPushOnlyPipeline(ctx, stack, WAVE_SHADER, WAVE_PUSH_BYTES, "hpwater wave");
                wavePipelineLayout = pair[0];
                wavePipeline = pair[1];
            }
            if (filterPipeline == 0L) {
                long[] pair = createPushOnlyPipeline(ctx, stack, FILTER_SHADER, FILTER_PUSH_BYTES, "hpwater caustic filter");
                filterPipelineLayout = pair[0];
                filterPipeline = pair[1];
            }
            if (mipPipeline == 0L) {
                long[] pair = createPushOnlyPipeline(ctx, stack, MIP_SHADER, MIP_PUSH_BYTES, "hpwater caustic mip");
                mipPipelineLayout = pair[0];
                mipPipeline = pair[1];
            }
        }
    }

    private static long[] createPushOnlyPipeline(RtContext ctx, MemoryStack stack,
                                                 String resourcePath, int pushBytes, String name) {
        VkDevice vk = ctx.vk();
        VkPushConstantRange.Buffer range = VkPushConstantRange.calloc(1, stack)
                .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(pushBytes);
        LongBuffer out = stack.mallocLong(1);
        check(vkCreatePipelineLayout(vk, VkPipelineLayoutCreateInfo.calloc(stack)
                .sType$Default().pPushConstantRanges(range), null, out), "vkCreatePipelineLayout(" + name + ")");
        long layout = out.get(0);
        RtDebugLabels.name(ctx, VK_OBJECT_TYPE_PIPELINE_LAYOUT, layout, name + " layout");

        long module = loadModule(vk, stack, resourcePath);
        try {
            VkPipelineShaderStageCreateInfo stage = VkPipelineShaderStageCreateInfo.calloc(stack)
                    .sType$Default().stage(VK_SHADER_STAGE_COMPUTE_BIT)
                    .module(module).pName(stack.UTF8("main"));
            VkComputePipelineCreateInfo.Buffer cpci = VkComputePipelineCreateInfo.calloc(1, stack);
            cpci.get(0).sType$Default().stage(stage).layout(layout);
            check(vkCreateComputePipelines(vk, VK_NULL_HANDLE, cpci, null, out),
                    "vkCreateComputePipelines(" + name + ")");
            long pipeline = out.get(0);
            RtDebugLabels.name(ctx, VK_OBJECT_TYPE_PIPELINE, pipeline, name + " pipeline");
            return new long[]{layout, pipeline};
        } finally {
            vkDestroyShaderModule(vk, module, null);
        }
    }

    private static long loadModule(VkDevice vk, MemoryStack stack, String resourcePath) {
        byte[] bytes;
        try (InputStream in = RtHpWater.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IllegalStateException("Missing compiled shader resource: " + resourcePath);
            }
            bytes = in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load shader: " + resourcePath, e);
        }
        ByteBuffer code = MemoryUtil.memAlloc(bytes.length);
        try {
            code.put(bytes).flip();
            VkShaderModuleCreateInfo ci = VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(code);
            LongBuffer out = stack.mallocLong(1);
            check(vkCreateShaderModule(vk, ci, null, out), "vkCreateShaderModule(" + resourcePath + ")");
            return out.get(0);
        } finally {
            MemoryUtil.memFree(code);
        }
    }
}
