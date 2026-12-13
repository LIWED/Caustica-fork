package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float4;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtFogNoiseTest {
    private static double value(Float4 wave, double x, double y, double z) {
        return wave.x()*x+wave.y()*y+wave.z()*z+wave.w();
    }

    private static double domainDifference(double a, double b) {
        return Math.abs(Math.IEEEremainder(a-b,512.0));
    }

    @Test
    void terrainRebaseLeavesTheSameWorldPointUnchanged() {
        for(int anchor:new int[]{0,16384,-16384,29_999_000,-29_999_000}) {
            var a=RtFogNoise.waves(1_000_000.25,48,1,anchor,64,anchor);
            var b=RtFogNoise.waves(1_000_000.25,48,1,anchor+32,80,anchor-16);
            for(int i=0;i<3;i++) assertTrue(domainDifference(value(a[i],20,5,30),value(b[i],-12,-11,46))<5e-5);
        }
    }

    @Test
    void noHourlyWrapAndLongRunningWorldsKeepSmallTimeSteps() {
        for(double time:new double[]{3600,7200,1_000_000_000}) {
            var a=RtFogNoise.waves(time-.001,48,1,100,64,100);
            var b=RtFogNoise.waves(time+.001,48,1,100,64,100);
            for(int i=0;i<3;i++) assertTrue(domainDifference(value(a[i],1,1,1),value(b[i],1,1,1))<.0002);
        }
    }

    @Test
    void zeroSpeedFreezesTheSpatialPattern() {
        assertArrayEquals(RtFogNoise.waves(0,48,0,100,64,-200),
                RtFogNoise.waves(1_000_000_000,48,0,100,64,-200));
    }

    @Test
    void bankDensityIsBoundedAndIndependentOfFarVisibilityAndStaticLayer() {
        for(int visibility:new int[]{128,768,4096}) {
            for(boolean low:new boolean[]{false,true}) {
                var settings=new RtAirFog.Settings(.93f,.39f,visibility,1.24f,0,.65f,.1f,1.95f,1.5f,low,1);
                var profile=RtAirFog.evaluate(settings,-1,.08f,0,0);
                for(float thickness:new float[]{2,16,128}) {
                    float peak=RtFogNoise.patchPeak(profile.effectiveScale(),thickness);
                    float expected = thickness == 2 ? .093f : thickness == 16 ? .062f : .031f;
                    assertEquals(expected * profile.effectiveScale(), peak, 1e-6);
                }
            }
        }
    }

    @Test
    void zeroClimateAndInvalidValuesCannotGeneratePatches() {
        for(float scale:new float[]{0,-1,Float.NaN,Float.POSITIVE_INFINITY})
            assertEquals(0,RtFogNoise.patchPeak(scale,16));
        for(float thickness:new float[]{0,-1,Float.NaN,Float.POSITIVE_INFINITY})
            assertEquals(0,RtFogNoise.patchPeak(1,thickness));
        var noon=new RtAirFog.Settings(.93f,.39f,768,1.24f,0,.65f,.1f,1.95f,1.5f,true,1);
        assertEquals(0,RtFogNoise.patchPeak(RtAirFog.evaluate(noon,0,.86f,0,0).effectiveScale(),16));
    }
}
