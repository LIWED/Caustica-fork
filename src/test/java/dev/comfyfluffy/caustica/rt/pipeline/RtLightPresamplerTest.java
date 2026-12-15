package dev.comfyfluffy.caustica.rt.pipeline;

import dev.comfyfluffy.caustica.rt.gen.WorldPushData;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.BreakEntry;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float2;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float3;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float4;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Int4;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class RtLightPresamplerTest {
    @Test
    void poolConstantsMatchSixtyFourByteCacheLinesAndShaderPoolSize() {
        assertEquals(8192, RtLightPresampler.POOL_SIZE);
        assertEquals(8192L * 64L, RtLightPresampler.POOL_BYTES);
        assertEquals(256, RtLightPresampler.CELL_POOL_SIZE);
        assertEquals(1024L, RtLightPresampler.CELL_POOL_BYTES);
        assertEquals(4096, RtLightPresampler.MAX_POOLED_CELLS);
    }

    @Test
    void generatedWorldPushDataSerializesLightGlobalPoolAddressAtTail() {
        BreakEntry[] breaking = new BreakEntry[WorldPushData.BREAKING_CAPACITY];
        for (int i = 0; i < breaking.length; i++) {
            breaking[i] = new BreakEntry(new Int4(0, 0, 0, 0));
        }
        var m = new org.joml.Matrix4f().identity();
        Float2 f2 = new Float2(0f, 0f);
        Float3 f3 = new Float3(0f, 0f, 0f);
        Float4 f4 = new Float4(0f, 0f, 0f, 0f);
        Int4 i4 = new Int4(0, 0, 0, 0);
        long expectedPoolAddr = 0x1234_5678_9ABC_DEF0L;
        long expectedPrimaryHitAddr = 0x0FED_CBA9_8765_4321L;
        long expectedCellPoolAddr = 0x2468_ACE0_1357_9BDFL;

        WorldPushData data = new WorldPushData(
                m, f3, 1, m, f3, 1, f2, 0, 8,
                f4, f4, f4, f4, f4, f4, f4, f4, f4, f4, f4, f4, f4, f4, f4,
                m, 0, breaking,
                f4, f4, i4, 0, 8,
                f4, f4, f4, f4, f4,
                0L, f4, i4, f4,
                0L, 0L, f4, i4, 0L, 0L, f4,
                expectedPoolAddr, expectedPrimaryHitAddr, expectedCellPoolAddr,
                new Float4(1.65f, .86f, .62f, 192f), new Float4(1f, 1.6f, .72f, 0f),
                new Float4(2f, 1f, .42f, 0f), new Float4(192f, 1f, 1f, 1f));

        ByteBuffer buf = ByteBuffer.allocateDirect(WorldPushData.BYTE_SIZE).order(ByteOrder.nativeOrder());
        data.write(buf);
        assertEquals(1008, WorldPushData.BYTE_SIZE);
        assertEquals(192f, buf.getFloat(992));
        assertEquals(.42f, buf.getFloat(984));
        assertEquals(1.65f, buf.getFloat(944));
        assertEquals(192f, buf.getFloat(956));
        assertEquals(1f, buf.getFloat(960));
        assertEquals(.72f, buf.getFloat(968));
        assertEquals(expectedPoolAddr, buf.getLong(912));
        assertEquals(expectedPrimaryHitAddr, buf.getLong(920));
        assertEquals(expectedCellPoolAddr, buf.getLong(928));
    }
}
