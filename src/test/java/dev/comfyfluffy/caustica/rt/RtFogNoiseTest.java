package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float4;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtFogNoiseTest {
    private static double value(Float4 wave, double x, double y, double z) {
        return Math.cos(wave.x()*x+wave.y()*y+wave.z()*z+wave.w());
    }

    @Test
    void terrainRebaseLeavesTheSameWorldPointUnchanged() {
        for(int anchor:new int[]{0,16384,-16384,29_999_000,-29_999_000}) {
            var a=RtFogNoise.waves(1_000_000.25,48,1,anchor,64,anchor);
            var b=RtFogNoise.waves(1_000_000.25,48,1,anchor+32,80,anchor-16);
            for(int i=0;i<3;i++) assertEquals(value(a[i],20,5,30),value(b[i],-12,-11,46),2e-6);
        }
    }

    @Test
    void noHourlyWrapAndLongRunningWorldsKeepSmallTimeSteps() {
        for(double time:new double[]{3600,7200,1_000_000_000}) {
            var a=RtFogNoise.waves(time-.001,48,1,100,64,100);
            var b=RtFogNoise.waves(time+.001,48,1,100,64,100);
            for(int i=0;i<3;i++) assertTrue(Math.abs(value(a[i],1,1,1)-value(b[i],1,1,1))<.0002);
        }
    }

    @Test
    void zeroSpeedFreezesTheSpatialPattern() {
        assertArrayEquals(RtFogNoise.waves(0,48,0,100,64,-200),
                RtFogNoise.waves(1_000_000_000,48,0,100,64,-200));
    }
}
