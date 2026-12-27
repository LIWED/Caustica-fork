package dev.comfyfluffy.caustica.rt.pipeline;

import dev.comfyfluffy.caustica.rt.gen.WorldPushData;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.BreakEntry;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.DynamicLight;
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
        long expectedSharcAddr = 0x1122_3344_5566_7788L;

        Float4 expectedHandPos = new Float4(1.25f, -2.5f, 3.75f, 22.0f);
        Float4 expectedHandColor = new Float4(1.5f, 2.25f, 3.0f, 0.08f);
        DynamicLight expectedDynamic = new DynamicLight(
                new Float4(4.5f, 1.25f, -6.75f, 18.7f),
                new Float4(2.0f, 1.6f, 0.9f, 0.10f));

        long expectedHpWaterAddr = 0x55AA_33CC_77EE_9911L;
        int expectedWaterWaveShape = 0x8000_0000 | 12500 | (15000 << 15);
        WorldPushData data = new WorldPushData(
                m, f3, 1, m, f3, 1, f2, 0, 8,
                f4, f4, f4, f4, f4, f4, f4, f4, f4, f4, f4, f4, f4, f4, f4,
                m, 0, 2, 1, 2, breaking,
                f4, f4, i4, 0, 8, 18, 2,
                f4, f4, f4, f4, f4,
                0L, f4, i4, f4,
                0L, 0L, f4, i4, 0L, 0L, f4,
                expectedPoolAddr, expectedPrimaryHitAddr, expectedCellPoolAddr, expectedSharcAddr,
                expectedHandPos, expectedHandColor,
                new Float4(1.65f, .86f, .62f, 192f), new Float4(1f, 1.6f, .72f, 0f),
                new Float4(2f, 1f, .42f, 0f), new Float4(192f, 1f, 1f, 1f),
                1, expectedWaterWaveShape, expectedHpWaterAddr, new DynamicLight[]{expectedDynamic},
                new Float4(10240f, 3f, 1.1f, 0.85f), new Float4(.6f, 1.25f, .75f, .9f),
                new Float4(1f, 1.1f, 1.2f, 1.3f), f4, f4, new Float4(8f, 4f, 2f, 1f),
                new Float4(1f, 0.8f, 1.2f, 1.4f), new Float4(-960, 32, 1, 0), new Float4(.4f,0f,1f,0f), new Float4(1.5f,1f,.5f,0f),
                new Float4(.5f,1f,2f,3f));

        ByteBuffer buf = ByteBuffer.allocateDirect(WorldPushData.BYTE_SIZE).order(ByteOrder.nativeOrder());
        data.write(buf);
        assertEquals(1744, WorldPushData.BYTE_SIZE);
        assertEquals(.5f, buf.getFloat(1728));
        assertEquals(3f, buf.getFloat(1740));
        assertEquals(2, buf.getInt(484));
        assertEquals(1, buf.getInt(488));
        assertEquals(2, buf.getInt(492));
        assertEquals(18, buf.getInt(680));
        assertEquals(2, buf.getInt(684));
        assertEquals(.4f, buf.getFloat(1696));
        assertEquals(1.5f, buf.getFloat(1712));
        assertEquals(-960f, buf.getFloat(1680));
        assertEquals(1f, buf.getFloat(1688));
        assertEquals(16, WorldPushData.DYNAMIC_LIGHTS_CAPACITY);
        assertEquals(1, buf.getInt(1040));
        assertEquals(expectedWaterWaveShape, buf.getInt(1044));
        assertEquals(expectedHpWaterAddr, buf.getLong(1048));
        assertEquals(4.5f, buf.getFloat(1056));
        assertEquals(1.25f, buf.getFloat(1060));
        assertEquals(-6.75f, buf.getFloat(1064));
        assertEquals(18.7f, buf.getFloat(1068));
        assertEquals(2.0f, buf.getFloat(1072));
        assertEquals(1.6f, buf.getFloat(1076));
        assertEquals(0.9f, buf.getFloat(1080));
        assertEquals(0.10f, buf.getFloat(1084));
        assertEquals(1f, buf.getFloat(1664));
        assertEquals(1.4f, buf.getFloat(1676));
        assertEquals(1.3f, buf.getFloat(1612));
        assertEquals(8f, buf.getFloat(1648));
        assertEquals(1f, buf.getFloat(1660));
        assertEquals(10240f, buf.getFloat(1568));
        assertEquals(3f, buf.getFloat(1572));
        assertEquals(.85f, buf.getFloat(1580));
        assertEquals(.6f, buf.getFloat(1584));
        assertEquals(.9f, buf.getFloat(1596));
        assertEquals(192f, buf.getFloat(1024));
        assertEquals(.42f, buf.getFloat(1016));
        assertEquals(1.65f, buf.getFloat(976));
        assertEquals(192f, buf.getFloat(988));
        assertEquals(1f, buf.getFloat(992));
        assertEquals(.72f, buf.getFloat(1000));
        assertEquals(expectedPoolAddr, buf.getLong(912));
        assertEquals(expectedPrimaryHitAddr, buf.getLong(920));
        assertEquals(expectedCellPoolAddr, buf.getLong(928));
        assertEquals(expectedSharcAddr, buf.getLong(936));
        assertEquals(expectedHandPos.x(), buf.getFloat(944));
        assertEquals(expectedHandPos.y(), buf.getFloat(948));
        assertEquals(expectedHandPos.z(), buf.getFloat(952));
        assertEquals(expectedHandPos.w(), buf.getFloat(956));
        assertEquals(expectedHandColor.x(), buf.getFloat(960));
        assertEquals(expectedHandColor.y(), buf.getFloat(964));
        assertEquals(expectedHandColor.z(), buf.getFloat(968));
        assertEquals(expectedHandColor.w(), buf.getFloat(972));
    }
}
