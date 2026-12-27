package dev.comfyfluffy.caustica.rt.pipeline;

import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float4;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RtCloudGridCacheTest {
    private static RtCloudGridCache.Key key(float time, float speed, float sunY, float rain, float coverage,
                                             float camera, boolean shafts) {
        var v = new Float4(0, 0, 0, 0);
        return new RtCloudGridCache.Key(camera, 0, 1 << 9, 2, 298, 64, rain, 0, 0, 0,
                RtCloudGridCache.windTime(time,speed), new Float4(0,0,coverage,speed),
                v, v, v, v, new Float4(0,sunY,0,1), v, 1, shafts);
    }

    @Test void reuseRequiresSubmittedAdjacentFrameAndFullInputEquality() {
        var cache = new RtCloudGridCache();
        var base = key(1,2,.8f,0,1,0,false);
        assertFalse(cache.begin(base,true));
        assertFalse(cache.begin(base,true)); // previous recording never reached execute
        cache.submitted();
        assertTrue(cache.begin(base,true));
        cache.submitted();
        assertFalse(cache.begin(base,false));
        cache.submitted();
        cache.clear();
        assertFalse(cache.begin(base,true));
        for (var changed : new RtCloudGridCache.Key[]{
                key(Math.nextUp(1f),2,.8f,0,1,0,false), key(1,2,Math.nextUp(.8f),0,1,0,false),
                key(1,2,.8f,.01f,1,0,false), key(1,2,.8f,0,.99f,0,false),
                key(1,2,.8f,0,1,1,false), key(1,2,.8f,0,1,0,true)}) {
            cache.begin(base,true);
            cache.submitted();
            assertFalse(cache.begin(changed,true));
        }
    }

    @Test void zeroSpeedCancelsOnlyWindTime() {
        assertEquals(key(1,0,.8f,0,1,0,false), key(1000,0,.8f,0,1,0,false));
        assertNotEquals(key(1,0,.8f,0,1,0,false), key(1000,0,.8f,0,1,0,true));
    }
}
