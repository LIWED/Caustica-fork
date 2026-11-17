package dev.comfyfluffy.caustica.compat.dh;

import java.util.BitSet;
import java.util.Arrays;
import java.util.HashMap;
import java.nio.IntBuffer;

/** Opaque intervals shared by every source column in a cell. Gaps remain empty. */
public final class LodShadowVolume {
    public static final int SOURCE_WIDTH = 64;
    public static final int GROUP_WIDTH = 8;
    public static final int INTERVALS = 2;
    public static final int MAX_Y = 4095;
    static final int MAX_SPAN_DEPTH = 16;
    static final int REFLECTION_BOTTOM = 1 << 28;
    static final int REFLECTION_SIDE = 1 << 29;
    private static final int[] NO_REFLECTION = new int[0];

    @FunctionalInterface
    public interface Column {
        void fill(int x, int z, BitSet opaque);
    }

    @FunctionalInterface
    public interface ReflectionMaterial {
        int surface(int x, int z, int bottom, int top);
    }

    private final int[] intervals;
    private final int[] materials;
    private final int bottom;
    private final int top;

    private LodShadowVolume(int[] intervals, int[] materials, int bottom, int top) {
        this.intervals = intervals;
        this.materials = materials;
        this.bottom = bottom;
        this.top = top;
    }

    public static LodShadowVolume sample(int cellWidth, Column source) {
        return sample(cellWidth, source, null);
    }

    public static LodShadowVolume sample(int cellWidth, Column source, ReflectionMaterial material) {
        if (cellWidth != 1 && cellWidth != 2 && cellWidth != 4) throw new IllegalArgumentException("Invalid DH column scale");
        int width = SOURCE_WIDTH / cellWidth;
        int[] intervals = new int[width * width * INTERVALS];
        int[] materials = material != null && cellWidth == 1 ? new int[intervals.length] : NO_REFLECTION;
        var common = new BitSet(MAX_Y);
        var column = new BitSet(MAX_Y);
        int bottom = MAX_Y;
        int top = 0;
        for (int x = 0; x < width; x++) {
            for (int z = 0; z < width; z++) {
                common.set(0, MAX_Y);
                for (int dx = 0; dx < cellWidth && !common.isEmpty(); dx++) {
                    for (int dz = 0; dz < cellWidth && !common.isEmpty(); dz++) {
                        column.clear();
                        source.fill(x * cellWidth + dx, z * cellWidth + dz, column);
                        common.and(column);
                    }
                }
                int offset = (x * width + z) * INTERVALS;
                int highest = 0;
                for (int low = common.nextSetBit(0); low >= 0;) {
                    int high = common.nextClearBit(low);
                    highest = (high << 16) | low;
                    retain(intervals, offset, low, high);
                    low = common.nextSetBit(high);
                }
                // Keep the longest ground span and the exposed top. A short crown otherwise
                // loses both slots to underground layers with no role in the canopy shadow.
                if (highest != 0 && intervals[offset] != highest && intervals[offset + 1] != highest) {
                    intervals[offset + 1] = highest;
                }
                for (int i = 0; i < INTERVALS; i++) {
                    int span = intervals[offset + i];
                    if (span == 0) continue;
                    bottom = Math.min(bottom, span & 0xffff);
                    top = Math.max(top, span >>> 16);
                    if (materials.length != 0) {
                        materials[offset + i] = material.surface(x, z, span & 0xffff, span >>> 16);
                    }
                }
            }
        }
        return new LodShadowVolume(intervals, materials, bottom < top ? bottom : 0, top);
    }

    private static void retain(int[] intervals, int offset, int low, int high) {
        // Rank by span height, preferring the upper span on a tie.
        int rank = ((high - low) << 16) | high;
        int candidate = (high << 16) | low;
        for (int i = 0; i < INTERVALS; i++) {
            int existing = intervals[offset + i];
            int existingHigh = existing >>> 16;
            int existingRank = ((existingHigh - (existing & 0xffff)) << 16) | existingHigh;
            if (rank > existingRank) {
                intervals[offset + i] = candidate;
                candidate = existing;
                rank = existingRank;
            }
        }
    }

    public int bottom() { return bottom; }
    public int top() { return top; }
    public int wordCount() { return intervals.length; }
    public int word(int index) { return intervals[index]; }

    public static final class Packed {
        private final int width, top;
        private final int[] payload, reflection;

        private Packed(int width, int top, int[] payload, int[] reflection) {
            this.width = width;
            this.top = top;
            this.payload = payload;
            this.reflection = reflection;
        }

        public int width() { return width; }
        public int top() { return top; }
        public int words() { return payload.length; }
        public void write(IntBuffer out) { out.put(payload); }
        public int reflectionWords() { return reflection.length; }
        public void writeReflection(IntBuffer out) { out.put(reflection); }
    }

    /** Retain the upper 16 blocks of each interval and upper bounds for 8x8 groups. */
    public Packed pack() {
        int width = (int) Math.sqrt(intervals.length / INTERVALS);
        int groups = width / GROUP_WIDTH;
        int[] output = new int[groups * groups + width * width];
        int[] cells = new int[GROUP_WIDTH * GROUP_WIDTH];
        int[] palette = new int[16];
        int[] indices = new int[8];
        int offset = groups * groups;
        for (int gx = 0; gx < groups; gx++) {
            for (int gz = 0; gz < groups; gz++) {
                int maximum = 0;
                for (int x = 0; x < GROUP_WIDTH; x++) {
                    for (int z = 0; z < GROUP_WIDTH; z++) {
                        int cell = (gx * GROUP_WIDTH + x) * width + gz * GROUP_WIDTH + z;
                        int a = intervals[cell * INTERVALS], b = intervals[cell * INTERVALS + 1];
                        cells[x * GROUP_WIDTH + z] = packSpan(a) | (packSpan(b) << 16);
                        maximum = Math.max(maximum, Math.max(a >>> 16, b >>> 16));
                    }
                }
                if (maximum == 0) continue;
                int count = encodePalette(cells, palette, indices);
                // Descriptor stores the local word offset, its encoding and the group's height ceiling.
                int encoding = count > palette.length ? 0 : count == 1 ? 1 : 2;
                output[gx * groups + gz] = (offset << 16) | (encoding << 12) | maximum;
                if (encoding == 0) {
                    System.arraycopy(cells, 0, output, offset, cells.length);
                    offset += cells.length;
                } else if (encoding == 1) {
                    output[offset++] = palette[0];
                } else {
                    System.arraycopy(indices, 0, output, offset, indices.length);
                    System.arraycopy(palette, 0, output, offset + indices.length, count);
                    offset += indices.length + count;
                }
            }
        }
        return new Packed(width, top, Arrays.copyOf(output, offset), packReflection());
    }

    private int[] packReflection() {
        if (materials.length == 0) return NO_REFLECTION;
        var paletteIndices = new HashMap<Integer, Integer>();
        paletteIndices.put(0, 0);
        int[] palette = new int[materials.length + 1];
        int[] indices = new int[materials.length];
        for (int i = 0; i < materials.length; i++) {
            int surface = materials[i];
            Integer index = paletteIndices.get(surface);
            if (index == null) {
                index = paletteIndices.size();
                paletteIndices.put(surface, index);
                palette[index] = surface;
            }
            indices[i] = index;
        }
        int colours = paletteIndices.size();
        if (colours == 1) return NO_REFLECTION;
        int bits = colours <= 4 ? 2 : colours <= 16 ? 4 : colours <= 256 ? 8 : 16;
        int perWord = Integer.SIZE / bits;
        int indexWords = materials.length / perWord;
        if (indexWords + colours >= materials.length) {
            int[] raw = new int[1 + materials.length];
            raw[0] = Integer.SIZE;
            System.arraycopy(materials, 0, raw, 1, materials.length);
            return raw;
        }
        int[] packed = new int[1 + indexWords + colours];
        packed[0] = bits;
        for (int i = 0; i < indices.length; i++) {
            packed[1 + i / perWord] |= indices[i] << (bits * (i % perWord));
        }
        System.arraycopy(palette, 0, packed, 1 + indexWords, colours);
        return packed;
    }

    private static int encodePalette(int[] cells, int[] palette, int[] indices) {
        int count = 0;
        Arrays.fill(indices, 0);
        for (int i = 0; i < cells.length; i++) {
            int index = 0;
            while (index < count && palette[index] != cells[i]) index++;
            if (index == count) {
                if (count == palette.length) return count + 1;
                palette[count++] = cells[i];
            }
            indices[i >>> 3] |= index << ((i & 7) * 4);
        }
        return count;
    }

    private static int packSpan(int interval) {
        if (interval == 0) return 0;
        int high = interval >>> 16;
        int thickness = Math.min(high - (interval & 0xffff), MAX_SPAN_DEPTH);
        return (high << 4) | (thickness - 1);
    }
}
