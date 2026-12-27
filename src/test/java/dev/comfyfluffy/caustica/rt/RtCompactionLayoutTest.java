package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies Pass B2 wavefront compaction buffer offsets match segment.slang and Vulkan alignment rules. */
class RtCompactionLayoutTest {

    @Test
    void headerAndWorklistOffsetsAreAlignedAndNonOverlapping() {
        int[][] sizes = {
                {1, 1},
                {1280, 720},
                {1365, 769},
                {1707, 960},
                {1920, 1080},
                {2560, 1440},
                {3840, 2160}
        };
        for (int[] wh : sizes) {
            long pixels = (long) wh[0] * (long) wh[1];
            long headerOffset = RtComposite.compactHeaderOffset(pixels);
            long listStride = RtComposite.compactListStride(pixels);
            long totalBytes = RtComposite.primaryHitBufferTotalBytes(pixels);

            // Must match segment.slang compactHeaderAddr / compactListAddr verbatim.
            long slangHeaderOffset = ((pixels * 48L) + 63L) & ~63L;
            long slangListStride = ((pixels * 4L) + 63L) & ~63L;
            assertEquals(slangHeaderOffset, headerOffset, wh[0] + "x" + wh[1]);
            assertEquals(slangListStride, listStride, wh[0] + "x" + wh[1]);

            assertTrue(headerOffset >= pixels * 48L);
            assertEquals(0L, headerOffset % 64L, "header must be 64B aligned");
            assertEquals(0L, listStride % 64L, "worklist stride must be 64B aligned");
            assertEquals(0L, (headerOffset + RtComposite.COMPACT_CMD_BOUNCE_OFFSET) % 4L);
            assertEquals(0L, (headerOffset + RtComposite.COMPACT_CMD_SKY_OFFSET) % 4L);
            assertEquals(0L, (headerOffset + RtComposite.COMPACT_CMD_COMPLEX_OFFSET) % 4L);
            assertEquals(0L, (headerOffset + RtComposite.COMPACT_CMD_WATER_GLINT_OFFSET) % 4L);
            assertEquals(48L, RtComposite.COMPACT_CMD_WATER_GLINT_OFFSET);
            assertTrue(RtComposite.COMPACT_HEADER_BYTES >= RtComposite.COMPACT_CMD_WATER_GLINT_OFFSET + 16L);

            long bounceList = headerOffset + RtComposite.COMPACT_HEADER_BYTES;
            long skyList = bounceList + listStride;
            long complexList = skyList + listStride;
            assertTrue(listStride >= pixels * 4L);
            assertEquals(complexList + listStride, totalBytes);
        }
    }

    @Test
    void compactionFlagDoesNotCollideWithDiagFlags() {
        // diagFlags currently occupies bits 0..4 in worldPush.lightGridDims.w.
        assertEquals(0, RtComposite.COMPACT_INDIRECT_FLAG & 0x1F);
        assertEquals(1 << 30, RtComposite.COMPACT_INDIRECT_FLAG);
    }
}
