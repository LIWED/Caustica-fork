package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float4;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtCloudLightingTest {
    private static Float4 light(float y, int layer, float warmth, int phase) {
        float x = (float) Math.sqrt(1.0 - y*y);
        return RtCloudLighting.layer(new Float4(-x,y,0,0), new Float4(x,-y,0,phase), 192, layer, warmth);
    }

    @Test void elevatedCloudsRetainSunAndNightTracksMoonPhase() {
        assertEquals(0f, light(-0.032f, 0, 1, 0).w());
        Float4 high = light(-0.032f, 2, 1, 0);
        assertEquals(1f, high.w());
        assertTrue(high.x() > high.z());
        assertTrue(light(-1, 0, 1, 0).z() > 6 * light(-1, 0, 1, 4).z());
    }

    @Test void tintAffectsOnlyLowSun() {
        assertEquals(light(.8f, 0, 0, 0), light(.8f, 0, 2, 0));
        assertEquals(light(-.8f, 0, 0, 0), light(-.8f, 0, 2, 0));
        Float4 warm = light(.08f, 0, 1, 0);
        Float4 natural = light(.08f, 0, 0, 0);
        assertTrue(warm.x() > natural.x() && warm.z() < natural.z());
    }

    @Test void directionChangesOnlyInDarkness() {
        for (int i=0; i<3; i++) {
            Float4 prev = light(-.2f, i, 1, 0);
            for (int n=-1999; n<=2000; n++) {
                Float4 cur = light(n * .0001f, i, 1, 0);
                assertTrue(cur.x() >= 0 && cur.y() >= 0 && cur.z() >= 0 && cur.x() < 32);
                if (prev.w() != cur.w()) assertTrue(prev.z() + cur.x() < .001f);
                prev = cur;
            }
        }
    }
}
