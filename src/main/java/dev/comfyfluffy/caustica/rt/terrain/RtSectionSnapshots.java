package dev.comfyfluffy.caustica.rt.terrain;

import dev.comfyfluffy.caustica.rt.RtFrameStats;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.DebugLevelSource;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.biome.Biome;

/**
 * Persistent, render-thread-only cache of per-section palette snapshots for RT tessellation, replacing
 * vanilla's per-pass {@link net.minecraft.client.renderer.chunk.RenderRegionCache}.
 *
 * <p>The vanilla cache dedupes {@code SectionCopy}s only within one dispatch pass, so during a streaming
 * fill a section's palette was re-copied ({@code SimpleBitStorage.copy}, the top CPU hotspot while
 * flying) by up to 27 neighbouring dispatches across passes — and every {@code SectionCopy} also cloned
 * the owning chunk's <em>entire</em> block-entity map, which the RT mesher never reads (block entities
 * render through {@code RtEntities}). Entries here are palette-only and live until the section is
 * edited (dirty hook), its column unloads or leaves the window, or LRU eviction — so a section is
 * copied once per load/edit instead of once per neighbouring dispatch.
 *
 * <p>A cached {@link PalettedContainer} copy is immutable after creation; concurrent reads from worker
 * threads (including one copy shared by several in-flight regions) are safe, matching how vanilla's
 * {@code SectionCopy} containers were already shared within a pass. Cache mutation stays on the render
 * thread.
 */
final class RtSectionSnapshots {
    // Bounds worst-case cache memory to ~16 MB (palette copies run ~2-4 KB). Dispatch is column-coherent
    // nearest-first, so the live working set (in-flight neighbourhoods) is far smaller than this.
    private static final int MAX_ENTRIES = 4096;
    private static final int MAX_RAIN_HEIGHT_CHUNKS = 512;
    private static final long COLUMN_KEY_MASK = (1L << 52) - 1L;
    /** Cache/region marker for a section with no copyable states (all air, unloaded, or out of range). */
    private static final Object AIR = new Object();

    private static final class CachedRainHeights {
        final LevelChunk chunk;
        final int[] heights;
        RainHeightPatch pending;

        CachedRainHeights(LevelChunk chunk, int[] heights) {
            this.chunk = chunk;
            this.heights = heights;
        }
    }

    private final Long2ObjectLinkedOpenHashMap<Object> cache = new Long2ObjectLinkedOpenHashMap<>();
    // Render-thread cache of immutable 16x16 rain-blocking height tables per chunk column;
    // invalidated whenever any section in the column is edited, unloaded, or cleared.
    private final Long2ObjectLinkedOpenHashMap<CachedRainHeights> rainHeightCache = new Long2ObjectLinkedOpenHashMap<>();

    /** Snapshot the 3×3×3 neighbourhood of a section, reusing cached palette copies (render thread). */
    Region createRegion(ClientLevel level, int scx, int scy, int scz) {
        Object[] sections = new Object[27];
        for (int z = -1; z <= 1; z++) {
            for (int y = -1; y <= 1; y++) {
                for (int x = -1; x <= 1; x++) {
                    sections[(x + 1) + (y + 1) * 3 + (z + 1) * 9] = section(level, scx + x, scy + y, scz + z);
                }
            }
        }
        int[][] rainHeightChunks = new int[9][];
        for (int z = -1; z <= 1; z++) {
            for (int x = -1; x <= 1; x++) {
                rainHeightChunks[(x + 1) + (z + 1) * 3] = rainHeightChunk(level, scx + x, scz + z);
            }
        }
        return new Region(level, scx - 1, scy - 1, scz - 1, sections, rainHeightChunks);
    }

    /** Drop all cached data on unload or when leaving the window. Render thread. */
    void invalidate(long sectionKey) {
        cache.remove(sectionKey);
        rainHeightCache.remove(sectionKey & COLUMN_KEY_MASK);
    }

    void invalidateEdit(long sectionKey, DirtySectionBatch edits) {
        cache.remove(sectionKey);
        long column = sectionKey & COLUMN_KEY_MASK;
        CachedRainHeights cached = rainHeightCache.get(column);
        if (cached == null) return;
        RainHeightPatch patch = edits.rainPatch(column);
        if (patch == null || patch.size() == 256) {
            rainHeightCache.remove(column);
        } else if (cached.pending == null) {
            cached.pending = patch;
        } else {
            // Several drains can precede a dispatch when the worker queue is full.
            cached.pending.include(patch);
        }
    }

    void clear() {
        cache.clear();
        rainHeightCache.clear();
    }

    private int[] rainHeightChunk(ClientLevel level, int cx, int cz) {
        LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
        if (chunk == null || chunk instanceof EmptyLevelChunk) {
            return null;
        }
        long colKey = RtTerrain.sectionKey(cx, 0, cz) & COLUMN_KEY_MASK;
        CachedRainHeights cached = rainHeightCache.getAndMoveToLast(colKey);
        if (cached != null && cached.chunk != chunk) cached = null;
        if (cached != null && cached.pending == null) return cached.heights;
        int[] heights;
        int baseX = cx << 4;
        int baseZ = cz << 4;
        BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();
        if (cached != null) {
            heights = cached.pending.refresh(cached.heights, (lx, lz) ->
                    RtRainExposure.columnRainHeight(chunk, level, baseX + lx, baseZ + lz, scratch));
            RtFrameStats.FRAME.count("rainColumnsScanned", cached.pending.size());
            RtFrameStats.FRAME.count("rainColumnsReused", 256 - cached.pending.size());
        } else {
            heights = new int[256];
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    heights[lx + (lz << 4)] = RtRainExposure.columnRainHeight(
                            chunk, level, baseX + lx, baseZ + lz, scratch);
                }
            }
            RtFrameStats.FRAME.count("rainColumnsScanned", 256);
        }
        rainHeightCache.putAndMoveToLast(colKey, new CachedRainHeights(chunk, heights));
        if (rainHeightCache.size() > MAX_RAIN_HEIGHT_CHUNKS) {
            rainHeightCache.removeFirst();
        }
        return heights;
    }

    private Object section(ClientLevel level, int scx, int scy, int scz) {
        long key = RtTerrain.sectionKey(scx, scy, scz);
        Object cached = cache.getAndMoveToLast(key);
        if (cached != null) {
            return cached;
        }
        Object copy = copySection(level, scx, scy, scz);
        cache.putAndMoveToLast(key, copy);
        if (cache.size() > MAX_ENTRIES) {
            cache.removeFirst();
        }
        return copy;
    }

    private static Object copySection(ClientLevel level, int scx, int scy, int scz) {
        LevelChunk chunk = level.getChunk(scx, scz);
        if (chunk instanceof EmptyLevelChunk) {
            return AIR;
        }
        LevelChunkSection[] sections = chunk.getSections();
        int index = chunk.getSectionIndexFromSectionY(scy);
        if (index < 0 || index >= sections.length) {
            return AIR;
        }
        LevelChunkSection section = sections[index];
        if (section.hasOnlyAir()) {
            return AIR;
        }
        RtFrameStats.FRAME.count("sectionCopies", 1);
        return section.getStates().copy();
    }

    /**
     * The immutable 3×3×3 view a tessellation job reads. Mirrors vanilla's
     * {@code RenderSectionRegion} except that {@link #getBlockEntity} always returns null: the RT
     * mesher never queries block entities (they render through {@code RtEntities}), which is what lets
     * the snapshot skip {@code SectionCopy}'s per-copy clone of the whole chunk's block-entity map.
     */
    static final class Region implements BlockAndTintGetter {
        private final ClientLevel level;
        private final int minSectionX;
        private final int minSectionY;
        private final int minSectionZ;
        private final Object[] sections; // PalettedContainer<BlockState> or AIR, x-then-y-then-z minor
        private final int[][] rainHeightChunks; // 3x3 immutable per-chunk 16x16 rain-blocking heights
        private final CardinalLighting cardinalLighting;
        private final LevelLightEngine lightEngine;
        private final boolean debug;
        private final boolean dryRegionAllowed;

        Region(ClientLevel level, int minSectionX, int minSectionY, int minSectionZ,
               Object[] sections, int[][] rainHeightChunks) {
            this.level = level;
            this.minSectionX = minSectionX;
            this.minSectionY = minSectionY;
            this.minSectionZ = minSectionZ;
            this.sections = sections;
            this.rainHeightChunks = rainHeightChunks;
            this.cardinalLighting = level.cardinalLighting();
            this.lightEngine = level.getLightEngine();
            this.debug = level.isDebug();
            this.dryRegionAllowed = RtRainExposure.dryRegionAllowed(level);
        }

        @Override
        @SuppressWarnings("unchecked")
        public BlockState getBlockState(BlockPos pos) {
            int x = pos.getX();
            int y = pos.getY();
            int z = pos.getZ();
            if (debug) {
                BlockState state = null;
                if (y == 60) {
                    state = Blocks.BARRIER.defaultBlockState();
                }
                if (y == 70) {
                    state = DebugLevelSource.getBlockStateFor(x, z);
                }
                return state == null ? Blocks.AIR.defaultBlockState() : state;
            }
            int index = (SectionPos.blockToSectionCoord(x) - minSectionX)
                    + (SectionPos.blockToSectionCoord(y) - minSectionY) * 3
                    + (SectionPos.blockToSectionCoord(z) - minSectionZ) * 9;
            Object section = sections[index];
            if (section == AIR) {
                return Blocks.AIR.defaultBlockState();
            }
            return ((PalettedContainer<BlockState>) section).get(x & 15, y & 15, z & 15);
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public CardinalLighting cardinalLighting() {
            return cardinalLighting;
        }

        @Override
        public LevelLightEngine getLightEngine() {
            return lightEngine;
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null; // never queried by the RT mesher — see class javadoc
        }

        @Override
        public int getBlockTint(BlockPos pos, ColorResolver resolver) {
            return level.getBlockTint(pos, resolver);
        }

        @Override
        public boolean hasBiomes() {
            return level.hasBiomes();
        }

        @Override
        public Holder<Biome> getBiomeFabric(BlockPos pos) {
            return level.getBiomeFabric(pos);
        }

        int rainFlagAt(BlockPos pos) {
            return RtRainExposure.biomeFlag(level.getPrecipitationAt(pos), dryRegionAllowed);
        }

        void rainExposureCorners(BlockPos pos, int[] sky, float[] out) {
            BlockPos.MutableBlockPos sample = new BlockPos.MutableBlockPos();
            sample.set(pos.getX(), pos.getY() + 1, pos.getZ());
            boolean submerged = !getFluidState(sample).isEmpty();
            RtRainExposure.groundCorners(pos.getY() + 1, submerged, sky, out,
                    (dx, dz) -> rainHeightAt(pos.getX() + dx, pos.getZ() + dz),
                    (dx, y, dz) -> {
                        sample.set(pos.getX() + dx, y, pos.getZ() + dz);
                        return getBlockState(sample).getCollisionShape(this, sample);
                    });
        }

        private int rainHeightAt(int x, int z) {
            int rx = (x >> 4) - minSectionX;
            int rz = (z >> 4) - minSectionZ;
            if (rx < 0 || rx > 2 || rz < 0 || rz > 2) {
                return Integer.MAX_VALUE;
            }
            int[] chunkHeights = rainHeightChunks[rx + rz * 3];
            return chunkHeights == null ? Integer.MAX_VALUE : chunkHeights[(x & 15) + ((z & 15) << 4)];
        }

        float rainExposureBeyondBlock(BlockPos pos, float localX, float localZ, int[] sky, float[] corners) {
            int dx = (int) Math.floor(localX);
            int dz = (int) Math.floor(localZ);
            BlockPos.MutableBlockPos tile = new BlockPos.MutableBlockPos(
                    pos.getX() + dx, pos.getY(), pos.getZ() + dz);
            rainExposureCorners(tile, sky, corners);
            return RtRainExposure.at(corners, localX - dx, localZ - dz);
        }

        void rainSideSamples(BlockPos pos, float nx, float nz, int[] sky) {
            BlockPos.MutableBlockPos sample = new BlockPos.MutableBlockPos();
            if (Math.abs(nx) >= Math.abs(nz)) {
                int outsideX = pos.getX() + (nx > 0.0f ? 1 : -1);
                for (int i = 0; i < 3; i++) {
                    int z = pos.getZ() + i - 1;
                    sample.set(outsideX, pos.getY(), z);
                    sky[i] = getFluidState(sample).isEmpty() && rainHeightAt(outsideX, z) <= pos.getY() ? 1 : 0;
                }
            } else {
                int outsideZ = pos.getZ() + (nz > 0.0f ? 1 : -1);
                for (int i = 0; i < 3; i++) {
                    int x = pos.getX() + i - 1;
                    sample.set(x, pos.getY(), outsideZ);
                    sky[i] = getFluidState(sample).isEmpty() && rainHeightAt(x, outsideZ) <= pos.getY() ? 1 : 0;
                }
            }
        }

        @Override
        public int getMinY() {
            return level.getMinY();
        }

        @Override
        public int getHeight() {
            return level.getHeight();
        }
    }
}
