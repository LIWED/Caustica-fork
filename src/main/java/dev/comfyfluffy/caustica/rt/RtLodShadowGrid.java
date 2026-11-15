package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.compat.dh.LodMeshSource.ShadowLeaf;
import com.mojang.blaze3d.vulkan.VulkanCommandEncoder;
import dev.comfyfluffy.caustica.rt.accel.RtBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;

import static org.lwjgl.vulkan.VK10.*;

/** Packed current-leaf DH opacity, independent of the triangle cut. */
final class RtLodShadowGrid {
    private static final int SECTION_WIDTH = 64;
    private static final int MAX_GRID_SIDE = 512;
    static final int MAX_BYTES = 12 * 1024 * 1024;
    static final int CAPACITY_STEP = 256 * 1024;
    private static final int HEADER = 4;
    private static final int TILE_HEADER = 4;

    record Tile(ShadowLeaf source, int x, int z, int shift) {}
    private record Footprint(int x, int z, int detail) {
        static Footprint of(ShadowLeaf item) {
            var leaf = item.leaf();
            return new Footprint(leaf.originX(), leaf.originZ(), leaf.detail());
        }
    }

    record Layout(int x, int y, int z, int width, int depth, int top, int[] grid, List<Tile> tiles, int words,
                  int budgetSkipped) {
        long bytes() { return (long) words * Integer.BYTES; }
        void write(IntBuffer out) {
            out.put(width).put(depth).put(top).put(0).put(grid);
            for (Tile tile : tiles) {
                var volume = tile.source.volume();
                out.put(tile.x).put(tile.z).put(tile.shift).put(volume.width());
                volume.write(out);
            }
        }
    }

    static Layout layout(List<ShadowLeaf> leaves, Layout previous, int byteLimit) {
        var opaque = new ArrayList<ShadowLeaf>();
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        long maxX = Long.MIN_VALUE, maxZ = Long.MIN_VALUE;
        int y = 0, top = 0, pageWords = 0;
        for (ShadowLeaf item : leaves) {
            if (item.volume().top() == 0) continue;
            var leaf = item.leaf();
            if (leaf.detail() > 9 || leaf.originX() % SECTION_WIDTH != 0 || leaf.originZ() % SECTION_WIDTH != 0) continue;
            if (opaque.isEmpty()) y = leaf.originY();
            if (leaf.originY() != y) return null;
            opaque.add(item);
            pageWords += TILE_HEADER + item.volume().words();
            int size = SECTION_WIDTH << leaf.detail();
            minX = Math.min(minX, leaf.originX());
            minZ = Math.min(minZ, leaf.originZ());
            maxX = Math.max(maxX, (long) leaf.originX() + size);
            maxZ = Math.max(maxZ, (long) leaf.originZ() + size);
            top = Math.max(top, item.volume().top());
        }
        if (opaque.isEmpty()) return null;
        long width = (maxX - minX) / SECTION_WIDTH, depth = (maxZ - minZ) / SECTION_WIDTH;
        if (width > MAX_GRID_SIDE || depth > MAX_GRID_SIDE) return null;

        int[] grid = new int[(int) (width * depth)];
        int words = HEADER + grid.length;
        if (words * Integer.BYTES >= byteLimit) return null;
        if ((words + pageWords) * (long) Integer.BYTES > byteLimit) {
            // Preserve accepted footprints first, but only current native data can supply a page.
            var previousFootprints = new HashSet<Footprint>();
            if (previous != null) for (Tile tile : previous.tiles()) previousFootprints.add(Footprint.of(tile.source));
            opaque.sort(Comparator.comparing((ShadowLeaf item) -> !previousFootprints.contains(Footprint.of(item)))
                    .thenComparingInt(item -> item.leaf().detail())
                    .thenComparingInt(item -> item.leaf().originX())
                    .thenComparingInt(item -> item.leaf().originZ())
                    .thenComparingLong(item -> item.leaf().token()));
        }
        // Mark ownership before applying the budget, so an omitted leaf cannot hide a conflict.
        for (ShadowLeaf item : opaque) {
            var leaf = item.leaf();
            int x = (leaf.originX() - minX) / SECTION_WIDTH;
            int z = (leaf.originZ() - minZ) / SECTION_WIDTH;
            int gridSize = 1 << leaf.detail();
            for (int dx = 0; dx < gridSize; dx++) {
                for (int dz = 0; dz < gridSize; dz++) {
                    int cell = (x + dx) * (int) depth + z + dz;
                    grid[cell] = grid[cell] == 0 ? -1 : -2;
                }
            }
        }
        var tiles = new ArrayList<Tile>(opaque.size());
        int skipped = 0;
        for (ShadowLeaf item : opaque) {
            var leaf = item.leaf();
            int x = (leaf.originX() - minX) / SECTION_WIDTH;
            int z = (leaf.originZ() - minZ) / SECTION_WIDTH;
            int gridSize = 1 << leaf.detail();
            int voxelShift = leaf.detail() + Integer.numberOfTrailingZeros(SECTION_WIDTH / item.volume().width());
            int size = TILE_HEADER + item.volume().words();
            if ((words + size) * (long) Integer.BYTES > byteLimit) {
                skipped++;
                continue;
            }
            boolean ownsCell = false;
            for (int dx = 0; dx < gridSize; dx++) {
                for (int dz = 0; dz < gridSize; dz++) {
                    int cell = (x + dx) * (int) depth + z + dz;
                    if (grid[cell] == -1) {
                        grid[cell] = words;
                        ownsCell = true;
                    }
                }
            }
            if (!ownsCell) continue;
            tiles.add(new Tile(item, x * SECTION_WIDTH, z * SECTION_WIDTH, voxelShift));
            words += size;
        }
        if (tiles.isEmpty()) return null;
        for (int i = 0; i < grid.length; i++) {
            if (grid[i] < 0) grid[i] = 0;
        }
        return new Layout(minX, y, minZ, (int) width, (int) depth, top, grid, List.copyOf(tiles), words, skipped);
    }

    static final class Slot {
        private RtBuffer staging, data;
        private Layout uploaded;

        long allocatedBytes() { return staging == null ? 0 : staging.size + data.size; }
        long capacity() { return data == null ? 0 : data.size; }

        long prepare(RtContext ctx, VkCommandBuffer cmd, Layout layout, long extraBudget) {
            if (layout == null) return 0;
            long required = layout.bytes();
            if (data == null || data.size < required) {
                long capacity = ((required + CAPACITY_STEP - 1) / CAPACITY_STEP) * CAPACITY_STEP;
                if (capacity * 2 - allocatedBytes() > extraBudget) return 0;
                destroy();
                try {
                    staging = ctx.createUploadBuffer(capacity, "DH column shadow upload");
                    data = ctx.createBuffer(capacity, VK_BUFFER_USAGE_TRANSFER_DST_BIT | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                            false, "DH column shadow grid");
                } catch (RuntimeException | Error failure) {
                    destroy();
                    throw failure;
                }
            }
            if (uploaded != layout) {
                var view = MemoryUtil.memByteBuffer(staging.mapped, Math.toIntExact(required))
                        .order(ByteOrder.nativeOrder()).asIntBuffer();
                layout.write(view);
                staging.flush(0, required);
                try (var stack = MemoryStack.stackPush()) {
                    var copy = VkBufferCopy.calloc(1, stack);
                    copy.get(0).size(required);
                    vkCmdCopyBuffer(cmd, staging.handle, data.handle, copy);
                    VulkanCommandEncoder.memoryBarrier(cmd, stack);
                }
                // The caller marks this layout only when the recording has been accepted.
            }
            return data.deviceAddress;
        }

        void submitted(Layout published) { if (published != null) uploaded = published; }

        void destroy() {
            if (staging != null) staging.destroy();
            if (data != null) data.destroy();
            staging = null;
            data = null;
            uploaded = null;
        }
    }
}
