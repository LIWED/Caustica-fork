package dev.comfyfluffy.caustica.rt.terrain;

import dev.comfyfluffy.caustica.CausticaMod;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.IdentityHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Main-thread palette capture, one bounded worker, and immutable local fog-field publication. */
public final class RtFogExposure {
    public static final RtFogExposure INSTANCE = new RtFogExposure();
    private static final Object AIR = new Object();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "Caustica fog exposure");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicLong edits = new AtomicLong();
    private ClientLevel level;
    private volatile Bounds bounds;
    private RtFogExposureField.Field published;
    private CompletableFuture<RtFogExposureField.Field> pending;
    private ClientLevel pendingLevel;
    private long lastProbeTick = Long.MIN_VALUE, capturedEdits;
    private LevelChunk[] observedChunks;
    private Bounds observedBounds;
    private boolean retryCapture;
    private boolean warned;

    private record Bounds(int x, int y, int z) {
        boolean intersects(int x0, int y0, int z0, int x1, int y1, int z1) {
            return x1 >= x - 1 && x0 < x + RtFogExposureField.SIZE_X + 1
                    // A roof above the sampled height still changes the sky-height source below it.
                    && y1 >= y - 1
                    && z1 >= z - 1 && z0 < z + RtFogExposureField.SIZE_Z + 1;
        }
    }

    public void invalidate(int x0, int y0, int z0, int x1, int y1, int z1) {
        Bounds current = bounds;
        if (current != null && current.intersects(x0, y0, z0, x1, y1, z1)) edits.incrementAndGet();
    }

    public void clear() {
        level = null;
        pendingLevel = null;
        published = null;
        bounds = null;
        lastProbeTick = Long.MIN_VALUE;
        observedChunks = null;
        observedBounds = null;
        retryCapture = true;
    }

    public RtFogExposureField.Field update(ClientLevel currentLevel, int cameraX, int cameraY, int cameraZ,
                                           long tick, boolean enabled) {
        if (currentLevel != level) {
            level = currentLevel;
            published = null;
            bounds = null;
            pendingLevel = null;
            lastProbeTick = Long.MIN_VALUE;
            observedChunks = null;
            observedBounds = null;
            retryCapture = true;
        }
        if (pending != null && pending.isDone()) {
            try {
                var completed = pending.join();
                if (level != null && pendingLevel == level) published = completed;
            } catch (RuntimeException failure) {
                retryCapture = true;
                if (!warned) {
                    warned = true;
                    CausticaMod.LOGGER.warn("Local fog exposure unavailable; keeping analytic outdoor fog", failure);
                }
            }
            pending = null;
            pendingLevel = null;
        }
        if (!enabled || level == null) return null;
        // Never enqueue a second job, including across a world switch. Old results are discarded above.
        if (pending != null) return published;
        Bounds desired = new Bounds(Math.floorDiv(cameraX, 8) * 8 - 32,
                Math.floorDiv(cameraY, 8) * 8 - 16, Math.floorDiv(cameraZ, 8) * 8 - 32);
        boolean poll = lastProbeTick == Long.MIN_VALUE || tick < lastProbeTick || tick - lastProbeTick >= 20;
        boolean refresh = !desired.equals(bounds) || edits.get() != capturedEdits || (retryCapture && poll);
        if (poll || refresh) {
            lastProbeTick = tick;
            refresh |= chunksChanged(level, desired);
        }
        if (refresh) {
            bounds = desired;
            capturedEdits = edits.get();
            try {
                Snapshot snapshot = capture(level, desired);
                pendingLevel = level;
                pending = CompletableFuture.supplyAsync(() -> build(snapshot), worker);
                retryCapture = false;
            } catch (RuntimeException failure) {
                retryCapture = true;
                if (!warned) {
                    warned = true;
                    CausticaMod.LOGGER.warn("Local fog snapshot unavailable; keeping outdoor fog", failure);
                }
            }
        }
        return published;
    }

    // Cheap residency polling is not a snapshot rebuild. A static scene neither copies palettes nor
    // wakes the worker/uploads the GPU field every second; ordinary block edits arrive via invalidate.
    private boolean chunksChanged(ClientLevel level, Bounds desired) {
        int x0=(desired.x-1)>>4, x1=(desired.x+RtFogExposureField.SIZE_X)>>4;
        int z0=(desired.z-1)>>4, z1=(desired.z+RtFogExposureField.SIZE_Z)>>4;
        int count=(x1-x0+1)*(z1-z0+1), i=0;
        boolean changed=!desired.equals(observedBounds);
        if (observedChunks==null || observedChunks.length!=count) {
            observedChunks=new LevelChunk[count];
            changed=true;
        }
        for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) {
            LevelChunk chunk=level.getChunkSource().getChunk(x,z,ChunkStatus.FULL,false);
            changed |= observedChunks[i]!=chunk;
            observedChunks[i++]=chunk;
        }
        observedBounds=desired;
        return changed;
    }

    private static Snapshot capture(ClientLevel level, Bounds bounds) {
        int nx = RtFogExposureField.SIZE_X, ny = RtFogExposureField.SIZE_Y, nz = RtFogExposureField.SIZE_Z;
        Long2ObjectOpenHashMap<Object> sections = new Long2ObjectOpenHashMap<>();
        int[] heights = new int[nx * nz];
        java.util.Arrays.fill(heights, Integer.MAX_VALUE);
        for (int cz = (bounds.z - 1) >> 4; cz <= (bounds.z + nz) >> 4; cz++) {
            for (int cx = (bounds.x - 1) >> 4; cx <= (bounds.x + nx) >> 4; cx++) {
                LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                if (chunk == null) continue;
                var chunkSections = chunk.getSections();
                for (int cy = (bounds.y - 1) >> 4; cy <= (bounds.y + ny) >> 4; cy++) {
                    int section = chunk.getSectionIndexFromSectionY(cy);
                    Object copy = section < 0 || section >= chunkSections.length || chunkSections[section].hasOnlyAir()
                            ? AIR : chunkSections[section].getStates().copy();
                    sections.put(RtTerrain.sectionKey(cx, cy, cz), copy);
                }
                for (int z = Math.max(bounds.z, cz * 16); z < Math.min(bounds.z + nz, cz * 16 + 16); z++) {
                    for (int x = Math.max(bounds.x, cx * 16); x < Math.min(bounds.x + nx, cx * 16 + 16); x++) {
                        heights[x - bounds.x + (z - bounds.z) * nx] =
                                chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
                    }
                }
            }
        }
        return new Snapshot(bounds, sections, heights, level.getMinY(), level.getHeight());
    }

    private static RtFogExposureField.Field build(Snapshot snapshot) {
        int nx = RtFogExposureField.SIZE_X, ny = RtFogExposureField.SIZE_Y, nz = RtFogExposureField.SIZE_Z;
        byte[] barriers = new byte[nx * ny * nz];
        IdentityHashMap<VoxelShape, Byte> shapes = new IdentityHashMap<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = 0; y < ny; y++) for (int z = 0; z < nz; z++) for (int x = 0; x < nx; x++) {
            int i = x + z * nx + y * nx * nz;
            if (snapshot.heights[x + z * nx] == Integer.MAX_VALUE) {
                barriers[i] = RtFogExposureField.UNKNOWN | 7;
                continue;
            }
            pos.set(snapshot.bounds.x + x, snapshot.bounds.y + y, snapshot.bounds.z + z);
            BlockState state = snapshot.getBlockState(pos);
            if (state.isAir() || state.is(BlockTags.LEAVES)) continue;
            VoxelShape shape = state.getCollisionShape(snapshot, pos);
            barriers[i] = shapes.computeIfAbsent(shape, RtFogExposureField::blockedAxes);
        }
        return RtFogExposureField.build(snapshot.bounds.x, snapshot.bounds.y, snapshot.bounds.z,
                nx, ny, nz, barriers, snapshot.heights);
    }

    /** All fields are copied on the render thread; no live world object reaches the worker. */
    private record Snapshot(Bounds bounds, Long2ObjectOpenHashMap<Object> sections,
                            int[] heights, int minY, int height) implements BlockGetter {
        @Override @SuppressWarnings("unchecked")
        public BlockState getBlockState(BlockPos pos) {
            Object section = sections.get(RtTerrain.sectionKey(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
            if (section == null) return Blocks.BARRIER.defaultBlockState();
            if (section == AIR) return Blocks.AIR.defaultBlockState();
            return ((PalettedContainer<BlockState>) section).get(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
        }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public int getMinY() { return minY; }
        @Override public int getHeight() { return height; }
    }
}
