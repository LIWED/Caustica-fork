package dev.comfyfluffy.caustica.rt.pipeline;

import dev.comfyfluffy.caustica.rt.gen.WorldPushData;
import dev.comfyfluffy.caustica.rt.gen.WorldPushData.Float4;

/**
 * Only the four deterministic world grids may be reused. The sky and view
 * integrals consume a new sampling phase and history every frame.
 */
final class RtCloudGridCache {
    // Mirror the inputs of cloudWeatherTexel, lowCloudLightTexel,
    // cloudShadowTexel and cloudOpeningTexel. Compare values, never hashes.
    record Key(float x, float z, int flags, float layers, float base, float sea,
               float rain, float thunder, float rainOffset, float thunderOffset, float time,
               Float4 anchor, Float4 shape, Float4 style, Float4 tower, Float4 shadow,
               Float4 sun, Float4 light, float lowSunActive, boolean openings) {
        static Key from(WorldPushData p, boolean openings) {
            return new Key(p.camOffset().x(), p.camOffset().z(), p.flags() & 0xff000200,
                    p.cloudTuning().x(), p.weatherColor().w(), p.airVolume().z(),
                    p.weather().x(), p.weather().y(), p.cloudClimate().x(), p.cloudClimate().y(),
                    windTime(p.weather().w(), p.cloudAnchor().w()),
                    p.cloudAnchor(), p.cloudShape(), p.cloudStyle(), p.cloudTower(), p.cloudShadow(),
                    p.sunDir(), p.lightDir(), p.cloudLowLight().w(), openings);
        }
    }

    static float windTime(float seconds, float speed) {
        return speed == 0 ? 0 : seconds;
    }

    private Key previous;
    private Key recording;

    boolean begin(Key next, boolean continuous) {
        boolean reuse = continuous && next.equals(previous);
        previous = null; // Recording may be abandoned before encoder.execute.
        recording = next;
        return reuse;
    }

    void submitted() {
        previous = recording;
        recording = null;
    }

    void clear() {
        previous = recording = null;
    }
}
