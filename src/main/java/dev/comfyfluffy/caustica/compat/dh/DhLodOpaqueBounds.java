package dev.comfyfluffy.caustica.compat.dh;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.seibel.distanthorizons.common.render.blaze.wrappers.buffer.BlazeVertexBufferWrapper;
import com.seibel.distanthorizons.core.config.Config;
import com.seibel.distanthorizons.core.render.RenderParams;
import com.seibel.distanthorizons.core.dataObjects.render.bufferBuilding.LodBufferContainer;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import com.seibel.distanthorizons.core.util.math.DhVec3d;
import com.seibel.distanthorizons.core.util.objects.SortedArraySet;
import com.seibel.distanthorizons.core.wrapperInterfaces.render.objects.IVertexBufferWrapper;
import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.rt.RtGpuFrameTimings;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import org.lwjgl.vulkan.VkMultiDrawIndexedInfoEXT;

/**
 * Records contiguous per-direction quad intervals and axis plane bounds for uploaded DH opaque
 * buffers, gathers G1-A interval statistics, and performs conservative G1-B backface culling
 * at draw submission without mutating vertex/index buffers or RT BLAS geometry.
 */
public final class DhLodOpaqueBounds {
    static final int BYTES_PER_VERTEX = 16;
    static final int VERTICES_PER_QUAD = 4;
    static final int BYTES_PER_QUAD = BYTES_PER_VERTEX * VERTICES_PER_QUAD;
    static final int INDICES_PER_QUAD = 6;
    static final int DIR_COUNT = 6;
    static final int MAX_VISIBLE_RUNS = 3;
    // Direction order matches EDhDirection.faceIndex: 0=DOWN, 1=UP, 2=NORTH, 3=SOUTH, 4=WEST, 5=EAST.
    private static final Segment[] EMPTY_SEGMENTS = new Segment[0];
    private static final BufferBounds EMPTY_BUFFER = new BufferBounds(0, true, EMPTY_SEGMENTS);
    private static final long STATS_LOG_INTERVAL_NS = 5_000_000_000L;
    private static final boolean STATS_ENABLED =
            Boolean.parseBoolean(System.getProperty("caustica.dh.g1aStats", "false"));
    private static final boolean G1B_STATS_ENABLED =
            Boolean.parseBoolean(System.getProperty("caustica.dh.g1bStats", "false")) || STATS_ENABLED;
    private static final CullMode CULL_MODE = parseCullMode(System.getProperty("caustica.dh.g1bMode", "multi"));
    private static final boolean SHOULD_TRACK = STATS_ENABLED || CULL_MODE != CullMode.OFF;

    private static final Object LOCK = new Object();
    private static final IdentityHashMap<LodBufferContainer, ContainerBounds> CONTAINER_BOUNDS = new IdentityHashMap<>();
    private static final Set<LodBufferContainer> CLOSED_CONTAINERS = Collections.newSetFromMap(new WeakHashMap<>());
    private static final StatsWindow STATS = new StatsWindow();
    private static final G1bStatsWindow G1B_STATS = new G1bStatsWindow();
    private static final IntBuffer MULTI_DRAW_INFO = ByteBuffer
            .allocateDirect(DIR_COUNT * 12)
            .order(ByteOrder.nativeOrder())
            .asIntBuffer();
    private static final int[] RUN_FIRST_QUADS = new int[DIR_COUNT];
    private static final int[] RUN_QUAD_COUNTS = new int[DIR_COUNT];
    private static final int[] RUN_FIRST_INDICES = new int[DIR_COUNT];
    private static final int[] RUN_INDEX_COUNTS = new int[DIR_COUNT];

    private static ContainerBounds[] scratchBounds = new ContainerBounds[256];
    private static Object[] activeContainers = new Object[256];
    private static ContainerBounds[] activeContainerBounds = new ContainerBounds[256];
    private static int activeContainerCount;
    private static int activeScanIndex;
    private static Object cachedContainer;
    private static ContainerBounds cachedBounds;
    private static boolean activeOpaquePass;
    private static boolean activeCurved;
    private static double activeCamX;
    private static double activeCamY;
    private static double activeCamZ;
    private static long activeBeginNs;
    private static int frameOrigDraws;
    private static int frameSubDraws;
    private static int frameSkippedDraws;
    private static int frameMultiCmds;
    private static int frameUntracked;
    private static int frameUnsafe;
    private static long frameOrigIndices;
    private static long frameSubIndices;
    private static long frameDrawEvalNs;
    private static GpuDevice cachedDevice;
    private static int cachedMaxMultiDrawCount;

    enum CullMode {
        OFF,
        TRIM1,
        MULTI,
        MULTI_SPLIT
    }

    private DhLodOpaqueBounds() {}

    static boolean statsEnabled() {
        return STATS_ENABLED;
    }

    static CullMode cullMode() {
        return CULL_MODE;
    }

    static CullMode parseCullMode(String raw) {
        if (raw == null) return CullMode.MULTI;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "off", "false", "disabled", "0" -> CullMode.OFF;
            case "trim1", "single" -> CullMode.TRIM1;
            case "multi_split", "multisplit", "split" -> CullMode.MULTI_SPLIT;
            case "auto", "multi", "" -> CullMode.MULTI;
            default -> {
                CausticaMod.LOGGER.warn("[DH G1-B] Unknown -Dcaustica.dh.g1bMode='{}', using 'multi'", raw);
                yield CullMode.MULTI;
            }
        };
    }

    /** Contiguous quad slice [startQuad, endQuad) sharing one EDhDirection face index and plane slab. */
    record Segment(int dir, int startQuad, int endQuad, int minPlane, int maxPlane) {
        int quadCount() {
            return endQuad - startQuad;
        }
    }

    /** Validated per-VBO directional segment layout; unsafe buffers fall back to full draw. */
    record BufferBounds(int quadCount, boolean safe, Segment[] segments) {}

    /** Cached per-container bounds matching LodBufferContainer.vboOpaqueWrappers indices. */
    record ContainerBounds(long pos, int minX, int minY, int minZ, BufferBounds[] buffers) {}

    /** Interval evaluation summary for a single opaque VBO against one camera position. */
    record EvalResult(int totalQuads, int keepStartQuad, int keepEndQuad, int singleDrawTrimQuads,
                      int allBackQuads, int visibleRunCount, boolean drawSkipped, boolean unsafeFallback) {
        int totalIndices() {
            return totalQuads * INDICES_PER_QUAD;
        }

        int singleDrawTrimIndices() {
            return singleDrawTrimQuads * INDICES_PER_QUAD;
        }

        int allBackIndices() {
            return allBackQuads * INDICES_PER_QUAD;
        }
    }

    /** Conservative margin covering micro-offsets (0.01), float32 camera truncation, and sliver snapping. */
    static double positionMargin(double camCoord) {
        return Math.max(0.5, Math.abs(camCoord) * 1e-4);
    }

    /**
     * Scans one DH opaque vertex ByteBuffer once on the upload worker thread, verifying planar vertex
     * layout, monotonic direction order (0..5), and exact front-facing winding of both quad triangles.
     */
    static BufferBounds analyzeOpaqueBuffer(ByteBuffer raw) {
        if (raw == null) return new BufferBounds(0, false, null);
        ByteBuffer buf = raw.duplicate().order(ByteOrder.nativeOrder());
        int start = buf.position();
        int remaining = buf.remaining();
        if (remaining == 0) return EMPTY_BUFFER;
        if ((remaining & (BYTES_PER_QUAD - 1)) != 0) {
            return new BufferBounds(remaining / BYTES_PER_QUAD, false, null);
        }

        int quadCount = remaining / BYTES_PER_QUAD;
        Segment[] segments = new Segment[DIR_COUNT];
        int segCount = 0;
        int curDir = -1;
        int segStart = 0;
        int segMinPlane = Integer.MAX_VALUE;
        int segMaxPlane = Integer.MIN_VALUE;

        for (int q = 0; q < quadCount; q++) {
            int o0 = start + q * BYTES_PER_QUAD;
            int d0 = Byte.toUnsignedInt(buf.get(o0 + 13));
            int d1 = Byte.toUnsignedInt(buf.get(o0 + 16 + 13));
            int d2 = Byte.toUnsignedInt(buf.get(o0 + 32 + 13));
            int d3 = Byte.toUnsignedInt(buf.get(o0 + 48 + 13));
            if (d0 >= DIR_COUNT || d0 != d1 || d0 != d2 || d0 != d3 || d0 < curDir) {
                return new BufferBounds(quadCount, false, null);
            }

            int plane = verifiedPlane(buf, o0, d0);
            if (plane < 0) {
                return new BufferBounds(quadCount, false, null);
            }

            if (d0 != curDir) {
                if (curDir >= 0) {
                    segments[segCount++] = new Segment(curDir, segStart, q, segMinPlane, segMaxPlane);
                }
                curDir = d0;
                segStart = q;
                segMinPlane = plane;
                segMaxPlane = plane;
            } else {
                if (plane < segMinPlane) segMinPlane = plane;
                if (plane > segMaxPlane) segMaxPlane = plane;
            }
        }
        segments[segCount++] = new Segment(curDir, segStart, quadCount, segMinPlane, segMaxPlane);
        return new BufferBounds(quadCount, true, Arrays.copyOf(segments, segCount));
    }

    /**
     * Verifies all 4 vertices share the same axis plane coordinate and both indexed triangles
     * ([0,1,2] and [2,3,0]) have positive cross product with EDhDirection.normal[dir].
     * Returns the unsigned 16-bit local plane coordinate or -1 if invalid.
     */
    private static int verifiedPlane(ByteBuffer buf, int o0, int dir) {
        int x0 = Short.toUnsignedInt(buf.getShort(o0));
        int y0 = Short.toUnsignedInt(buf.getShort(o0 + 2));
        int z0 = Short.toUnsignedInt(buf.getShort(o0 + 4));

        int o1 = o0 + 16;
        int x1 = Short.toUnsignedInt(buf.getShort(o1));
        int y1 = Short.toUnsignedInt(buf.getShort(o1 + 2));
        int z1 = Short.toUnsignedInt(buf.getShort(o1 + 4));

        int o2 = o0 + 32;
        int x2 = Short.toUnsignedInt(buf.getShort(o2));
        int y2 = Short.toUnsignedInt(buf.getShort(o2 + 2));
        int z2 = Short.toUnsignedInt(buf.getShort(o2 + 4));

        int o3 = o0 + 48;
        int x3 = Short.toUnsignedInt(buf.getShort(o3));
        int y3 = Short.toUnsignedInt(buf.getShort(o3 + 2));
        int z3 = Short.toUnsignedInt(buf.getShort(o3 + 4));

        int sign = (dir & 1) == 0 ? -1 : 1;
        long u0;
        long v0;
        long u1;
        long v1;
        long u2;
        long v2;
        long u3;
        long v3;
        int plane;
        switch (dir >> 1) {
            case 0 -> { // Y axis: DOWN(0)/UP(1), cyclic tangent (Z, X)
                if (y0 != y1 || y0 != y2 || y0 != y3) return -1;
                plane = y0;
                u0 = z0; v0 = x0;
                u1 = z1; v1 = x1;
                u2 = z2; v2 = x2;
                u3 = z3; v3 = x3;
            }
            case 1 -> { // Z axis: NORTH(2)/SOUTH(3), cyclic tangent (X, Y)
                if (z0 != z1 || z0 != z2 || z0 != z3) return -1;
                plane = z0;
                u0 = x0; v0 = y0;
                u1 = x1; v1 = y1;
                u2 = x2; v2 = y2;
                u3 = x3; v3 = y3;
            }
            case 2 -> { // X axis: WEST(4)/EAST(5), cyclic tangent (Y, Z)
                if (x0 != x1 || x0 != x2 || x0 != x3) return -1;
                plane = x0;
                u0 = y0; v0 = z0;
                u1 = y1; v1 = z1;
                u2 = y2; v2 = z2;
                u3 = y3; v3 = z3;
            }
            default -> {
                return -1;
            }
        }
        long du1 = u1 - u0;
        long dv1 = v1 - v0;
        long du2 = u2 - u0;
        long dv2 = v2 - v0;
        long du3 = u3 - u0;
        long dv3 = v3 - v0;
        long cross0 = (du1 * dv2 - dv1 * du2) * sign;
        long cross1 = (du2 * dv3 - dv2 * du3) * sign;
        return (cross0 > 0L && cross1 > 0L) ? plane : -1;
    }

    /** True iff the camera lies strictly behind every quad in the directional slab. */
    static boolean isSegmentBackFacing(Segment seg, int minX, int minY, int minZ,
                                         double camX, double camY, double camZ) {
        int minCorner;
        double cam;
        switch (seg.dir >> 1) {
            case 0 -> { minCorner = minY; cam = camY; }
            case 1 -> { minCorner = minZ; cam = camZ; }
            default -> { minCorner = minX; cam = camX; }
        }
        double eps = positionMargin(cam);
        if ((seg.dir & 1) != 0) {
            // Positive normal (+Y/+Z/+X): back-facing when camera is strictly below minPlane.
            return cam < (double) minCorner + seg.minPlane - eps;
        }
        // Negative normal (-Y/-Z/-X): back-facing when camera is strictly above maxPlane.
        return cam > (double) minCorner + seg.maxPlane + eps;
    }

    /** Evaluates O(<=6) directional segment visibility for one opaque VBO. */
    static EvalResult evaluateBuffer(BufferBounds bounds, int minX, int minY, int minZ,
                                     double camX, double camY, double camZ) {
        return evaluateBuffer(bounds, minX, minY, minZ, camX, camY, camZ, null, null);
    }

    static EvalResult evaluateBuffer(BufferBounds bounds, int minX, int minY, int minZ,
                                     double camX, double camY, double camZ,
                                     long[] perDirTotalQuads, long[] perDirBackQuads) {
        if (bounds == null || !bounds.safe) {
            int q = bounds == null ? 0 : bounds.quadCount;
            return new EvalResult(q, 0, q, 0, 0, q > 0 ? 1 : 0, false, true);
        }
        Segment[] segs = bounds.segments;
        int n = segs.length;
        if (n == 0 || bounds.quadCount == 0) {
            return new EvalResult(0, 0, 0, 0, 0, 0, true, false);
        }

        int backMask = 0;
        int allBackQuads = 0;
        int visibleRuns = 0;
        boolean prevVisible = false;
        for (int i = 0; i < n; i++) {
            Segment s = segs[i];
            int q = s.quadCount();
            if (perDirTotalQuads != null) perDirTotalQuads[s.dir] += q;
            if (isSegmentBackFacing(s, minX, minY, minZ, camX, camY, camZ)) {
                backMask |= 1 << i;
                allBackQuads += q;
                if (perDirBackQuads != null) perDirBackQuads[s.dir] += q;
                prevVisible = false;
            } else {
                if (!prevVisible) visibleRuns++;
                prevVisible = true;
            }
        }

        int firstVisible = 0;
        while (firstVisible < n && (backMask & (1 << firstVisible)) != 0) {
            firstVisible++;
        }
        if (firstVisible >= n) {
            return new EvalResult(bounds.quadCount, 0, 0, bounds.quadCount, allBackQuads, 0, true, false);
        }
        int lastVisible = n - 1;
        while (lastVisible > firstVisible && (backMask & (1 << lastVisible)) != 0) {
            lastVisible--;
        }
        int keepStart = segs[firstVisible].startQuad;
        int keepEnd = segs[lastVisible].endQuad;
        int trimQuads = bounds.quadCount - (keepEnd - keepStart);
        return new EvalResult(bounds.quadCount, keepStart, keepEnd, trimQuads, allBackQuads, visibleRuns, false, false);
    }

    /**
     * Computes exact contiguous visible index runs [outFirstIndices[i], outIndexCounts[i]) for a
     * single validated VBO buffer against the camera position. Returns:
     * <ul>
     *   <li>{@code 0}: every segment is conservatively back-facing (skip draw)</li>
     *   <li>{@code 1..DIR_COUNT}: trimmed visible index ranges</li>
     *   <li>{@code -1}: unsafe/null bounds or invalid state (fallback to full unculled draw)</li>
     * </ul>
     */
    static int computeVisibleRuns(BufferBounds bounds, int expectedIndexCount, int minX, int minY, int minZ,
                                  double camX, double camY, double camZ, CullMode mode,
                                  int maxMultiDrawCount, int[] outFirstIndices, int[] outIndexCounts) {
        if (mode == CullMode.OFF || bounds == null || !bounds.safe
                || bounds.quadCount * INDICES_PER_QUAD != expectedIndexCount) {
            return -1;
        }
        Segment[] segs = bounds.segments;
        int n = segs.length;
        if (n == 0 || bounds.quadCount == 0) {
            return 0;
        }

        int runCount = 0;
        boolean inRun = false;
        int runStartQ = 0;
        int runEndQ = 0;
        for (int i = 0; i < n; i++) {
            Segment s = segs[i];
            boolean back = isSegmentBackFacing(s, minX, minY, minZ, camX, camY, camZ);
            if (!back) {
                if (!inRun) {
                    runStartQ = s.startQuad;
                    runEndQ = s.endQuad;
                    inRun = true;
                } else if (s.startQuad == runEndQ) {
                    runEndQ = s.endQuad;
                } else {
                    RUN_FIRST_QUADS[runCount] = runStartQ;
                    RUN_QUAD_COUNTS[runCount] = runEndQ - runStartQ;
                    runCount++;
                    runStartQ = s.startQuad;
                    runEndQ = s.endQuad;
                }
            } else if (inRun) {
                RUN_FIRST_QUADS[runCount] = runStartQ;
                RUN_QUAD_COUNTS[runCount] = runEndQ - runStartQ;
                runCount++;
                inRun = false;
            }
        }
        if (inRun) {
            RUN_FIRST_QUADS[runCount] = runStartQ;
            RUN_QUAD_COUNTS[runCount] = runEndQ - runStartQ;
            runCount++;
        }
        if (runCount == 0) {
            return 0;
        }

        boolean collapseToTrim1 = mode == CullMode.TRIM1
                || (mode == CullMode.MULTI && runCount > 1 && runCount > maxMultiDrawCount);
        if (collapseToTrim1 && runCount > 1) {
            int firstQ = RUN_FIRST_QUADS[0];
            int endQ = RUN_FIRST_QUADS[runCount - 1] + RUN_QUAD_COUNTS[runCount - 1];
            RUN_FIRST_QUADS[0] = firstQ;
            RUN_QUAD_COUNTS[0] = endQ - firstQ;
            runCount = 1;
        }

        for (int r = 0; r < runCount; r++) {
            int firstIdx = RUN_FIRST_QUADS[r] * INDICES_PER_QUAD;
            int idxCnt = RUN_QUAD_COUNTS[r] * INDICES_PER_QUAD;
            if (firstIdx < 0 || idxCnt <= 0 || firstIdx + idxCnt > expectedIndexCount) {
                return -1;
            }
            outFirstIndices[r] = firstIdx;
            outIndexCounts[r] = idxCnt;
        }
        return runCount;
    }

    /** Analyses opaque vertex ByteBuffers on the async build worker before GPU upload. */
    public static BufferBounds[] analyzeBeforeUpload(ArrayList<ByteBuffer> opaque) {
        if (!SHOULD_TRACK || opaque == null || opaque.isEmpty()) return null;
        BufferBounds[] analyzed = new BufferBounds[opaque.size()];
        for (int i = 0; i < analyzed.length; i++) {
            analyzed[i] = analyzeOpaqueBuffer(opaque.get(i));
        }
        return analyzed;
    }

    /** Associates pre-analyzed opaque bounds with the container once upload finishes. */
    public static void attach(BufferBounds[] analyzed, CompletableFuture<LodBufferContainer> future) {
        if (!SHOULD_TRACK || analyzed == null || future == null) return;
        future.whenComplete((container, error) -> {
            if (error != null || container == null || container.minCornerBlockPos == null) return;
            var corner = container.minCornerBlockPos;
            var entry = new ContainerBounds(container.pos, corner.getX(), corner.getY(), corner.getZ(), analyzed);
            synchronized (LOCK) {
                if (!CLOSED_CONTAINERS.contains(container)) {
                    CONTAINER_BOUNDS.put(container, entry);
                }
            }
        });
    }

    /** Releases container bounds on LodBufferContainer.close(). */
    public static void closed(LodBufferContainer container) {
        if (container == null || !SHOULD_TRACK) return;
        synchronized (LOCK) {
            CONTAINER_BOUNDS.remove(container);
            CLOSED_CONTAINERS.add(container);
        }
    }

    /** Prepares per-frame G1-B container bounds and fallback checks before the opaque DH draw loop. */
    public static void beginOpaqueRender(RenderParams params, SortedArraySet<LodBufferContainer> buffers) {
        resetActivePass();
        if (CULL_MODE == CullMode.OFF) {
            if (STATS_ENABLED) recordRenderStats(params, buffers);
            return;
        }
        if (params == null || params.exactCameraPosition == null || buffers == null || buffers.size() == 0) {
            return;
        }
        long startNs = G1B_STATS_ENABLED ? System.nanoTime() : 0L;
        float earthCurve = Config.Client.Advanced.Graphics.Experimental.earthCurveRatio.get();
        boolean curved = Math.abs(earthCurve) > 1.0f;
        activeCurved = curved;
        activeCamX = params.exactCameraPosition.x;
        activeCamY = params.exactCameraPosition.y;
        activeCamZ = params.exactCameraPosition.z;
        if (curved) {
            activeBeginNs = startNs;
            return;
        }

        int count = buffers.size();
        synchronized (LOCK) {
            if (activeContainers.length < count) {
                int nextCap = Math.max(count, activeContainers.length * 2);
                activeContainers = new Object[nextCap];
                activeContainerBounds = new ContainerBounds[nextCap];
            }
            for (int i = 0; i < count; i++) {
                LodBufferContainer c = buffers.get(i);
                activeContainers[i] = c;
                activeContainerBounds[i] = c == null ? null : CONTAINER_BOUNDS.get(c);
            }
            activeContainerCount = count;
        }
        activeOpaquePass = true;
        activeBeginNs = startNs;
    }

    /** Attempts conservative G1-B culled draw submission; returns false to execute unculled original. */
    public static boolean tryDrawOpaqueCulled(RenderPass renderPass, int indexCount,
                                              LodBufferContainer container, BlazeVertexBufferWrapper vbo) {
        if (!activeOpaquePass || CULL_MODE == CullMode.OFF) {
            return false;
        }
        if (renderPass == null || indexCount <= 0 || container == null || vbo == null) {
            if (G1B_STATS_ENABLED) recordFallbackStats(indexCount, true);
            return false;
        }

        long evalStart = G1B_STATS_ENABLED ? System.nanoTime() : 0L;
        ContainerBounds cb = resolveActiveContainerBounds(container);
        int w = findVboIndex(container.vboOpaqueWrappers, vbo);
        if (cb == null || w < 0 || w >= cb.buffers.length) {
            if (G1B_STATS_ENABLED) {
                frameDrawEvalNs += System.nanoTime() - evalStart;
                recordFallbackStats(indexCount, true);
            }
            return false;
        }

        BufferBounds bb = cb.buffers[w];
        int maxMulti = CULL_MODE == CullMode.MULTI
                ? maxMultiDrawCount()
                : (CULL_MODE == CullMode.MULTI_SPLIT ? DIR_COUNT : 1);
        int runCount = computeVisibleRuns(bb, indexCount, cb.minX, cb.minY, cb.minZ,
                activeCamX, activeCamY, activeCamZ, CULL_MODE, maxMulti,
                RUN_FIRST_INDICES, RUN_INDEX_COUNTS);
        if (G1B_STATS_ENABLED) frameDrawEvalNs += System.nanoTime() - evalStart;

        if (runCount < 0) {
            if (G1B_STATS_ENABLED) recordFallbackStats(indexCount, false);
            return false;
        }
        if (runCount == 0) {
            if (G1B_STATS_ENABLED) {
                frameOrigDraws++;
                frameSkippedDraws++;
                frameOrigIndices += indexCount;
            }
            return true;
        }
        if (runCount == 1 && RUN_FIRST_INDICES[0] == 0 && RUN_INDEX_COUNTS[0] == indexCount) {
            if (G1B_STATS_ENABLED) {
                frameOrigDraws++;
                frameSubDraws++;
                frameOrigIndices += indexCount;
                frameSubIndices += indexCount;
            }
            return false;
        }

        if (runCount == 1) {
            int first = RUN_FIRST_INDICES[0];
            int count = RUN_INDEX_COUNTS[0];
            renderPass.drawIndexed(count, 1, first, 0, 0);
            DhSurfaceCapture.recordDraw();
            RtGpuFrameTimings.INSTANCE.recordDistantDraw(count, true);
            if (G1B_STATS_ENABLED) {
                frameOrigDraws++;
                frameSubDraws++;
                frameOrigIndices += indexCount;
                frameSubIndices += count;
            }
            return true;
        }

        if (CULL_MODE == CullMode.MULTI) {
            int totalSubmitted = 0;
            for (int r = 0; r < runCount; r++) {
                int base = r * 3;
                int first = RUN_FIRST_INDICES[r];
                int count = RUN_INDEX_COUNTS[r];
                MULTI_DRAW_INFO.put(base, first);
                MULTI_DRAW_INFO.put(base + 1, count);
                MULTI_DRAW_INFO.put(base + 2, 0);
                totalSubmitted += count;
            }
            renderPass.multiDrawIndexed(MULTI_DRAW_INFO, 1, 0, runCount);
            DhSurfaceCapture.recordDraw();
            RtGpuFrameTimings.INSTANCE.recordDistantDraw(totalSubmitted, true);
            if (G1B_STATS_ENABLED) {
                frameOrigDraws++;
                frameSubDraws++;
                frameMultiCmds++;
                frameOrigIndices += indexCount;
                frameSubIndices += totalSubmitted;
            }
            return true;
        }

        // Mode.MULTI_SPLIT: sequential drawIndexed calls within the already-bound VBO/IBO state.
        int totalSubmitted = 0;
        for (int r = 0; r < runCount; r++) {
            int count = RUN_INDEX_COUNTS[r];
            renderPass.drawIndexed(count, 1, RUN_FIRST_INDICES[r], 0, 0);
            RtGpuFrameTimings.INSTANCE.recordDistantDraw(count, true);
            totalSubmitted += count;
        }
        DhSurfaceCapture.recordDraw();
        if (G1B_STATS_ENABLED) {
            frameOrigDraws++;
            frameSubDraws += runCount;
            frameOrigIndices += indexCount;
            frameSubIndices += totalSubmitted;
        }
        return true;
    }

    /** Releases per-frame container references and aggregates G1-B telemetry at pass end. */
    public static void endOpaqueRender() {
        if (CULL_MODE != CullMode.OFF && G1B_STATS_ENABLED && (activeOpaquePass || activeCurved)) {
            long totalCpuNs = activeBeginNs > 0L ? (System.nanoTime() - activeBeginNs) : frameDrawEvalNs;
            G1B_STATS.addFrame(CULL_MODE, maxMultiDrawCount() >= MAX_VISIBLE_RUNS, activeCurved,
                    frameOrigDraws, frameSubDraws, frameSkippedDraws, frameMultiCmds,
                    frameUntracked, frameUnsafe, frameOrigIndices, frameSubIndices,
                    frameDrawEvalNs, totalCpuNs, System.nanoTime());
        }
        resetActivePass();
    }

    private static void resetActivePass() {
        if (activeContainerCount > 0) {
            Arrays.fill(activeContainers, 0, activeContainerCount, null);
            Arrays.fill(activeContainerBounds, 0, activeContainerCount, null);
        }
        activeContainerCount = 0;
        activeScanIndex = 0;
        cachedContainer = null;
        cachedBounds = null;
        activeOpaquePass = false;
        activeCurved = false;
        activeBeginNs = 0L;
        frameOrigDraws = 0;
        frameSubDraws = 0;
        frameSkippedDraws = 0;
        frameMultiCmds = 0;
        frameUntracked = 0;
        frameUnsafe = 0;
        frameOrigIndices = 0L;
        frameSubIndices = 0L;
        frameDrawEvalNs = 0L;
    }

    private static ContainerBounds resolveActiveContainerBounds(LodBufferContainer container) {
        if (container == cachedContainer) {
            return cachedBounds;
        }
        ContainerBounds found = null;
        boolean matched = false;
        int n = activeContainerCount;
        for (int i = activeScanIndex; i < n; i++) {
            if (activeContainers[i] == container) {
                found = activeContainerBounds[i];
                activeScanIndex = i + 1;
                matched = true;
                break;
            }
        }
        if (!matched) {
            for (int i = 0; i < Math.min(activeScanIndex, n); i++) {
                if (activeContainers[i] == container) {
                    found = activeContainerBounds[i];
                    break;
                }
            }
        }
        cachedContainer = container;
        cachedBounds = found;
        return found;
    }

    private static int findVboIndex(IVertexBufferWrapper[] wrappers, BlazeVertexBufferWrapper target) {
        if (wrappers == null) return -1;
        for (int i = 0; i < wrappers.length; i++) {
            if (wrappers[i] == target) return i;
        }
        return -1;
    }

    private static void recordFallbackStats(int indexCount, boolean untracked) {
        frameOrigDraws++;
        frameSubDraws++;
        if (untracked) frameUntracked++;
        else frameUnsafe++;
        frameOrigIndices += indexCount;
        frameSubIndices += indexCount;
    }

    private static int maxMultiDrawCount() {
        try {
            GpuDevice device = RenderSystem.getDevice();
            if (device == null) return 1;
            if (device == cachedDevice) return cachedMaxMultiDrawCount;
            DeviceInfo info = device.getDeviceInfo();
            int supportedMax = 1;
            if (info != null && info.features().multiDrawDirectInterleaved()
                    && VkMultiDrawIndexedInfoEXT.SIZEOF == 12
                    && VkMultiDrawIndexedInfoEXT.FIRSTINDEX == 0
                    && VkMultiDrawIndexedInfoEXT.INDEXCOUNT == 4
                    && VkMultiDrawIndexedInfoEXT.VERTEXOFFSET == 8) {
                supportedMax = Math.max(1, info.limits().maxMultiDrawDirectInterleavedDrawCount());
            }
            cachedDevice = device;
            cachedMaxMultiDrawCount = supportedMax;
            CausticaMod.LOGGER.info("[DH G1-B] mode={} multiDrawSupported={} maxMultiDrawCount={}",
                    CULL_MODE.name().toLowerCase(Locale.ROOT), supportedMax >= MAX_VISIBLE_RUNS, supportedMax);
            return supportedMax;
        } catch (RuntimeException | LinkageError ignored) {
            return 1;
        }
    }

    /**
     * Computes frame-level G1-A interval culling potential on the render thread without altering any
     * DH draw submission.
     */
    public static void recordRenderStats(RenderParams params, SortedArraySet<LodBufferContainer> buffers) {
        if (!STATS_ENABLED || params == null || buffers == null || buffers.size() == 0) return;
        long startNs = System.nanoTime();
        DhVec3d cam = params.exactCameraPosition;
        if (cam == null) return;
        float earthCurve = Config.Client.Advanced.Graphics.Experimental.earthCurveRatio.get();
        boolean curvedFallback = Math.abs(earthCurve) > 1.0f;
        int count = buffers.size();

        ContainerBounds[] resolved;
        synchronized (LOCK) {
            if (scratchBounds.length < count) {
                scratchBounds = new ContainerBounds[Math.max(count, scratchBounds.length * 2)];
            }
            resolved = scratchBounds;
            for (int i = 0; i < count; i++) {
                LodBufferContainer c = buffers.get(i);
                resolved[i] = c == null ? null : CONTAINER_BOUNDS.get(c);
            }
        }

        double camX = cam.x;
        double camY = cam.y;
        double camZ = cam.z;
        int frameDraws = 0;
        int frameUntrackedDraws = 0;
        int frameUnsafeDraws = 0;
        int frameDrawsSkipped = 0;
        int frameVisibleRuns = 0;
        int frameMaxRuns = 0;
        long frameIndices = 0;
        long frameTrim1Indices = 0;
        long frameMultiIndices = 0;
        int lodMin = Integer.MAX_VALUE;
        int lodMax = Integer.MIN_VALUE;

        for (int i = 0; i < count; i++) {
            LodBufferContainer container = buffers.get(i);
            if (container == null || container.vboOpaqueWrappers == null) continue;
            byte detail = DhSectionPos.getDetailLevel(container.pos);
            if (detail < lodMin) lodMin = detail;
            if (detail > lodMax) lodMax = detail;

            ContainerBounds cb = resolved[i];
            IVertexBufferWrapper[] wrappers = container.vboOpaqueWrappers;
            for (int w = 0; w < wrappers.length; w++) {
                IVertexBufferWrapper wrapper = wrappers[w];
                if (!(wrapper instanceof BlazeVertexBufferWrapper blaze)
                        || !blaze.uploaded || blaze.vertexCount == 0
                        || blaze.vertexGpuBuffer == null || blaze.vertexGpuBuffer.isClosed()
                        || blaze.indexCount <= 0) {
                    continue;
                }
                frameDraws++;
                frameIndices += blaze.indexCount;
                if (curvedFallback || cb == null || w >= cb.buffers.length) {
                    if (cb == null || w >= cb.buffers.length) frameUntrackedDraws++;
                    frameVisibleRuns++;
                    if (frameMaxRuns < 1) frameMaxRuns = 1;
                    continue;
                }
                BufferBounds bb = cb.buffers[w];
                if (bb == null || !bb.safe) {
                    frameUnsafeDraws++;
                    frameVisibleRuns++;
                    if (frameMaxRuns < 1) frameMaxRuns = 1;
                    continue;
                }
                EvalResult eval = evaluateBuffer(bb, cb.minX, cb.minY, cb.minZ,
                        camX, camY, camZ, STATS.dirTotalQuads, STATS.dirBackQuads);
                frameTrim1Indices += eval.singleDrawTrimIndices();
                frameMultiIndices += eval.allBackIndices();
                frameVisibleRuns += eval.visibleRunCount();
                if (eval.visibleRunCount() > frameMaxRuns) frameMaxRuns = eval.visibleRunCount();
                if (eval.drawSkipped) frameDrawsSkipped++;
            }
        }

        long elapsedNs = System.nanoTime() - startNs;
        STATS.addFrame(count, frameDraws, frameIndices, frameTrim1Indices, frameMultiIndices,
                frameDrawsSkipped, frameVisibleRuns, frameMaxRuns, frameUntrackedDraws, frameUnsafeDraws, curvedFallback,
                lodMin == Integer.MAX_VALUE ? -1 : lodMin - 6, lodMax == Integer.MIN_VALUE ? -1 : lodMax - 6,
                camX, camY, camZ, elapsedNs, startNs);
    }

    private static final class StatsWindow {
        long windowStartNs;
        long frames;
        long curvedFrames;
        long containers;
        long draws;
        long drawsSkipped;
        long visibleRuns;
        int maxRunsPerVbo;
        long untrackedDraws;
        long unsafeDraws;
        long totalIndices;
        long trim1Indices;
        long multiIndices;
        long evalCpuNs;
        int minLod = Integer.MAX_VALUE;
        int maxLod = Integer.MIN_VALUE;
        double lastCamX, lastCamY, lastCamZ;
        final long[] dirTotalQuads = new long[DIR_COUNT];
        final long[] dirBackQuads = new long[DIR_COUNT];

        void addFrame(int frameContainers, int frameDraws, long frameIndices,
                      long frameTrim1Indices, long frameMultiIndices, int frameDrawsSkipped,
                      int frameVisibleRuns, int frameMaxRuns, int frameUntracked, int frameUnsafe,
                      boolean curvedFallback, int minLodSeen, int maxLodSeen,
                      double camX, double camY, double camZ, long frameEvalNs, long nowNs) {
            if (windowStartNs == 0L) windowStartNs = nowNs;
            frames++;
            if (curvedFallback) curvedFrames++;
            containers += frameContainers;
            draws += frameDraws;
            drawsSkipped += frameDrawsSkipped;
            visibleRuns += frameVisibleRuns;
            if (frameMaxRuns > maxRunsPerVbo) maxRunsPerVbo = frameMaxRuns;
            untrackedDraws += frameUntracked;
            unsafeDraws += frameUnsafe;
            totalIndices += frameIndices;
            trim1Indices += frameTrim1Indices;
            multiIndices += frameMultiIndices;
            evalCpuNs += frameEvalNs;
            if (minLodSeen >= 0 && minLodSeen < minLod) minLod = minLodSeen;
            if (maxLodSeen >= 0 && maxLodSeen > maxLod) maxLod = maxLodSeen;
            lastCamX = camX;
            lastCamY = camY;
            lastCamZ = camZ;

            if (nowNs - windowStartNs >= STATS_LOG_INTERVAL_NS && frames > 0) {
                logAndReset(nowNs);
            }
        }

        private void logAndReset(long nowNs) {
            double f = frames;
            double idxMean = totalIndices / f;
            double trim1Mean = trim1Indices / f;
            double multiMean = multiIndices / f;
            double trim1Pct = totalIndices > 0 ? (100.0 * trim1Indices / totalIndices) : 0.0;
            double multiPct = totalIndices > 0 ? (100.0 * multiIndices / totalIndices) : 0.0;
            long nonSkipped = draws - drawsSkipped;
            double runsPerActiveVbo = nonSkipped > 0 ? ((double) visibleRuns / nonSkipped) : 0.0;
            StringBuilder perDir = new StringBuilder();
            String[] labels = {"D", "U", "N", "S", "W", "E"};
            long totalQuads = 0;
            for (long q : dirTotalQuads) totalQuads += q;
            for (int d = 0; d < DIR_COUNT; d++) {
                if (d > 0) perDir.append(',');
                double share = totalQuads > 0 ? (100.0 * dirTotalQuads[d] / totalQuads) : 0.0;
                double back = dirTotalQuads[d] > 0 ? (100.0 * dirBackQuads[d] / dirTotalQuads[d]) : 0.0;
                perDir.append(String.format(Locale.ROOT, "%s:%.1f%%/back%.1f%%", labels[d], share, back));
            }
            CausticaMod.LOGGER.info(String.format(Locale.ROOT,
                    "[DH G1-A] frames=%d containersMean=%.1f drawsMean=%.1f skipDrawsMean=%.1f "
                            + "indicesMean=%.0f trim1Mean=%.0f (%.2f%%) multiCullMean=%.0f (%.2f%%) "
                            + "multiRunsPerVbo=%.2f (max %d) untracked=%d unsafe=%d curved=%d lod=%d..%d cam=(%.1f,%.1f,%.1f) "
                            + "evalCpuUs=%.1f dir=[%s]",
                    frames, containers / f, draws / f, drawsSkipped / f,
                    idxMean, trim1Mean, trim1Pct, multiMean, multiPct,
                    runsPerActiveVbo, maxRunsPerVbo, untrackedDraws, unsafeDraws, curvedFrames,
                    minLod == Integer.MAX_VALUE ? -1 : minLod, maxLod == Integer.MIN_VALUE ? -1 : maxLod,
                    lastCamX, lastCamY, lastCamZ,
                    (evalCpuNs / f) / 1_000.0, perDir));
            windowStartNs = nowNs;
            frames = 0;
            curvedFrames = 0;
            containers = 0;
            draws = 0;
            drawsSkipped = 0;
            visibleRuns = 0;
            maxRunsPerVbo = 0;
            untrackedDraws = 0;
            unsafeDraws = 0;
            totalIndices = 0;
            trim1Indices = 0;
            multiIndices = 0;
            evalCpuNs = 0;
            minLod = Integer.MAX_VALUE;
            maxLod = Integer.MIN_VALUE;
            Arrays.fill(dirTotalQuads, 0L);
            Arrays.fill(dirBackQuads, 0L);
        }
    }

    private static final class G1bStatsWindow {
        long windowStartNs;
        long frames;
        long curvedFrames;
        long origDraws;
        long subDraws;
        long skippedDraws;
        long multiCmds;
        long untracked;
        long unsafe;
        long origIndices;
        long subIndices;
        long evalNs;
        long totalNs;

        void addFrame(CullMode mode, boolean multiDrawHardware, boolean curved,
                      int fOrigDraws, int fSubDraws, int fSkippedDraws, int fMultiCmds,
                      int fUntracked, int fUnsafe, long fOrigIndices, long fSubIndices,
                      long fEvalNs, long fTotalNs, long nowNs) {
            if (windowStartNs == 0L) windowStartNs = nowNs;
            frames++;
            if (curved) curvedFrames++;
            origDraws += fOrigDraws;
            subDraws += fSubDraws;
            skippedDraws += fSkippedDraws;
            multiCmds += fMultiCmds;
            untracked += fUntracked;
            unsafe += fUnsafe;
            origIndices += fOrigIndices;
            subIndices += fSubIndices;
            evalNs += fEvalNs;
            totalNs += fTotalNs;

            if (nowNs - windowStartNs >= STATS_LOG_INTERVAL_NS && frames > 0) {
                double f = frames;
                long savedIndices = Math.max(0L, origIndices - subIndices);
                double savedPct = origIndices > 0 ? (100.0 * savedIndices / origIndices) : 0.0;
                CausticaMod.LOGGER.info(String.format(Locale.ROOT,
                        "[DH G1-B] mode=%s multiDrawHw=%s frames=%d curved=%d origDrawsMean=%.1f subDrawsMean=%.1f "
                                + "skippedMean=%.1f multiCmdsMean=%.1f untracked=%d unsafe=%d "
                                + "origIdxMean=%.0f subIdxMean=%.0f saved=%.2f%% evalUs=%.1f totalPassSetupUs=%.1f",
                        mode.name().toLowerCase(Locale.ROOT), multiDrawHardware, frames, curvedFrames,
                        origDraws / f, subDraws / f, skippedDraws / f, multiCmds / f, untracked, unsafe,
                        origIndices / f, subIndices / f, savedPct, (evalNs / f) / 1_000.0, (totalNs / f) / 1_000.0));
                windowStartNs = nowNs;
                frames = 0;
                curvedFrames = 0;
                origDraws = 0;
                subDraws = 0;
                skippedDraws = 0;
                multiCmds = 0;
                untracked = 0;
                unsafe = 0;
                origIndices = 0;
                subIndices = 0;
                evalNs = 0;
                totalNs = 0;
            }
        }
    }
}
