package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.compat.dh.LodMeshSource.Leaf;
import dev.comfyfluffy.caustica.compat.dh.LodMeshSource.ShadowLeaf;
import dev.comfyfluffy.caustica.compat.dh.LodShadowVolume;
import java.nio.IntBuffer;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RtLodShadowGridTest {
    @Test void reflectionMaterialsFollowTheSelectedIntervalsWithBlackAndAbsentColoursDistinct() {
        int lower = 0x30000000;
        int higher = 0x10abf81f;
        var volume = LodShadowVolume.sample(1, (x, z, bits) -> {
            if (x == 3 && z == 7) {
                bits.set(10, 14);
                bits.set(22, 24);
            }
        }, (x, z, bottom, top) -> bottom == 10 ? lower : higher).pack();
        var leaf = new ShadowLeaf(new Leaf(1, -64, -64, 128, 0, 64, false), volume);
        var layout = RtLodShadowGrid.layout(List.of(leaf), null, RtLodShadowGrid.MAX_BYTES);
        var out = IntBuffer.allocate(layout.words());
        layout.write(out);
        int[] words = out.array();
        assertNotEquals(0, words[3]);
        assertEquals(lower, reflectionMaterial(words, 0, 3 * 64 + 7, 0));
        assertEquals(higher, reflectionMaterial(words, 0, 3 * 64 + 7, 1));
        assertEquals(0, reflectionMaterial(words, 0, 3 * 64 + 8, 0));
    }

    @Test void reflectionDataUsesOnlyTheSpaceLeftAfterShadowPages() {
        var volume = LodShadowVolume.sample(1, (x, z, bits) -> bits.set(10, 12),
                (x, z, bottom, top) -> 0x307f003f).pack();
        var leaf = new ShadowLeaf(new Leaf(1, 64, -64, 0, 0, 64, false), volume);
        int byteLimit = (4 + 1 + 4 + volume.words()) * Integer.BYTES;
        var layout = RtLodShadowGrid.layout(List.of(leaf), null, byteLimit);
        assertNotNull(layout);
        assertEquals(byteLimit, layout.bytes());
        assertEquals(1, layout.tiles().size());
        assertEquals(0, layout.budgetSkipped());
        var out = IntBuffer.allocate(layout.words());
        layout.write(out);
        assertEquals(0, out.get(3));
        assertEquals(5, out.get(4));
    }

    private static int reflectionMaterial(int[] words, int section, int cell, int slot) {
        int address = words[words[3] + section];
        int bits = words[address];
        int index = cell * 2 + slot;
        if (bits == 32) return words[address + 1 + index];
        int perWord = 32 / bits;
        int palette = address + 1 + 8192 / perWord;
        int value = words[address + 1 + index / perWord] >>> (bits * (index % perWord));
        return words[palette + (value & ((1 << bits) - 1))];
    }

    @Test void crownSurvivesTwoLongerOpaqueGroundIntervals() {
        var volume = LodShadowVolume.sample(1, (x,z,bits) -> {
            if (x == 0 && z == 0) {
                bits.set(2, 30);
                bits.set(34, 49);
                bits.set(70, 73);
            }
        });
        assertEquals(73, volume.top(), "A short crown above the soil must shadow its surroundings");
        assertEquals((30 << 16) | 2, volume.word(0));
        assertEquals((73 << 16) | 70, volume.word(1));
    }

    @Test void pagesPreserveTheCurrentLeafCoordinatesAndDisjointOpaqueSpans() {
        var first = new ShadowLeaf(new Leaf(1, -128, -64, -64, 0, 64, false),
                LodShadowVolume.sample(1, (x, z, bits) -> {
                    if (x == 0 && z == 0) {
                        bits.set(1, 30);
                        bits.set(50, 54);
                    }
                }).pack());
        var second = new ShadowLeaf(new Leaf(2, 0, -64, -128, 1, 64, false),
                LodShadowVolume.sample(2, (x, z, bits) -> bits.set(4, 8)).pack());
        var layout = RtLodShadowGrid.layout(List.of(first, second), null, RtLodShadowGrid.MAX_BYTES);
        assertNotNull(layout);
        assertEquals(-128, layout.x());
        assertEquals(-64, layout.y());
        assertEquals(-128, layout.z());
        int[] data = new int[layout.words()];
        var out = IntBuffer.wrap(data);
        layout.write(out);
        assertEquals(data.length, out.position());
        assertArrayEquals(new int[]{4, 2, 54, 0}, java.util.Arrays.copyOf(data, 4));
        int page = data[5];
        assertEquals(12, page);
        assertArrayEquals(new int[]{0, 64, 0, 64}, java.util.Arrays.copyOfRange(data, page, page + 4));
        int descriptor = data[page + 4];
        assertEquals(54, descriptor & 0xfff);
        assertEquals(2, (descriptor >>> 12) & 3);
        int block = page + 4 + (descriptor >>> 16);
        assertEquals((54 << 20) | (3 << 16) | (30 << 4) | 15, data[block + 8]);
        assertEquals(0, data[block + 9]);
        assertEquals(data[8], data[11]);
        assertEquals(2, data[data[8] + 2]);
    }

    @Test void ambiguousAndEmptyCellsNeverPublishColumns() {
        var solid = LodShadowVolume.sample(1, (x, z, bits) -> bits.set(10, 12)).pack();
        var leaf = new ShadowLeaf(new Leaf(1, 0, -64, 0, 0, 64, false), solid);
        var overlap = new ShadowLeaf(new Leaf(2, 0, -64, 0, 1, 64, false), solid);
        var layout = RtLodShadowGrid.layout(List.of(leaf, overlap), null, RtLodShadowGrid.MAX_BYTES);
        assertNotNull(layout);
        assertEquals(0, layout.grid()[0]);
        assertNotEquals(0, layout.grid()[1]);
        assertNotEquals(0, layout.grid()[2]);
        assertNotEquals(0, layout.grid()[3]);
        assertNull(RtLodShadowGrid.layout(List.of(leaf, leaf), null, RtLodShadowGrid.MAX_BYTES));
        assertNull(RtLodShadowGrid.layout(List.of(), null, RtLodShadowGrid.MAX_BYTES));

        var shared = LodShadowVolume.sample(2, (x, z, bits) -> {
            if ((x & 1) == 0) bits.set(10, 12);
        }).pack();
        assertEquals(0, shared.top(), "An empty sub-column cannot shadow the whole cell");
    }

    @Test void overflowRetainsCurrentPagesWithinTheBudget() {
        var solid = LodShadowVolume.sample(1, (x, z, bits) -> bits.set(10, 12)).pack();
        assertEquals(128, solid.words(), "Each uniform 8x8 group needs one descriptor and one interval word");
        var a = new ShadowLeaf(new Leaf(1, 0, -64, 0, 0, 64, false), solid);
        var b = new ShadowLeaf(new Leaf(2, 64, -64, 0, 0, 64, false), solid);
        var accepted = RtLodShadowGrid.layout(List.of(b), null, RtLodShadowGrid.MAX_BYTES);
        var bReplacement = new ShadowLeaf(new Leaf(3, 64, -64, 0, 0, 64, false), solid);
        int onePage = (4 + 2 + 4 + solid.words()) * 4;
        var limited = RtLodShadowGrid.layout(List.of(a, bReplacement), accepted, onePage);
        assertNotNull(limited);
        assertEquals(onePage, limited.bytes());
        assertEquals(1, limited.budgetSkipped());
        assertEquals(List.of(bReplacement), limited.tiles().stream().map(RtLodShadowGrid.Tile::source).toList());
        assertEquals(0, limited.grid()[0]);
        assertNotEquals(0, limited.grid()[1]);
    }
}
