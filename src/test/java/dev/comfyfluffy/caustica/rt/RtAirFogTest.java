package dev.comfyfluffy.caustica.rt;

import com.electronwill.nightconfig.core.CommentedConfig;
import dev.comfyfluffy.caustica.CausticaConfig;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtAirFogTest {
    private static RtAirFog.Settings settings(float strength, float base, int visibility, boolean layer) {
        return new RtAirFog.Settings(strength, base, visibility, 1.0f, 0.18f, 0.65f, 0.45f,
                1.5f, 1.5f, layer, 1.0f);
    }

    private static final RtAirFog.Settings DEFAULT = settings(1, 1, 768, true);

    @Test
    void qualityClampsAndPersistsWithoutChangingAtmosphere() {
        var quality = CausticaConfig.Rt.Composite.AIR_FOG_QUALITY;
        var warmth = CausticaConfig.Rt.Composite.SHAFT_WARMTH;
        var reach = CausticaConfig.Rt.Composite.SHAFT_DISTANCE;
        int previous = quality.value();
        float originalWarmth = warmth.value();
        int originalReach = reach.value();
        try {
            assertEquals(1, quality.defaultValue());
            warmth.set(0.8f);
            reach.set(224);
            for (int requested : new int[]{-1, 0, 1, 2, 3}) {
                quality.set(requested);
                var config = CommentedConfig.inMemory();
                quality.writeToFile(config);
                warmth.writeToFile(config);
                reach.writeToFile(config);
                assertEquals(Integer.valueOf(Math.clamp(requested, 0, 2)), config.get("composite.air-fog-quality"));
                assertEquals(Integer.valueOf(224), config.get("composite.shaft-distance"));
                assertEquals(0.8f, config.<Number>get("composite.shaft-warmth").floatValue(), 1e-6);
            }
        } finally {
            quality.set(previous);
            warmth.set(originalWarmth);
            reach.set(originalReach);
        }
    }

    @Test
    void indirectPuffQualityDefaultsToHighAndPersistsIndependentlyOfFogVisibility() {
        var quality = CausticaConfig.Rt.Composite.AIR_FOG_INDIRECT_QUALITY;
        var patches = CausticaConfig.Rt.Composite.AIR_FOG_PATCHES;
        int previousQuality = quality.value();
        boolean previousPatches = patches.value();
        try {
            assertEquals(1, quality.defaultValue());
            assertEquals("caustica.rt.airFogIndirectQuality", quality.key());
            patches.set(false);
            quality.set(0);
            var config = CommentedConfig.inMemory();
            quality.writeToFile(config);
            patches.writeToFile(config);
            assertEquals(Integer.valueOf(0), config.get("composite.air-fog-indirect-quality"));
            assertEquals(Boolean.FALSE, config.get("composite.air-fog-patches"));
            quality.set(null);
            assertEquals(1, quality.value());
        } finally {
            quality.set(previousQuality);
            patches.set(previousPatches);
        }
    }

    @Test
    void dawnDuskNoonAndNightHaveIndependentWeights() {
        assertEquals(1.0f, RtAirFog.evaluate(DEFAULT, 1, 0.08f, 0, 0).effectiveScale(), 1e-6);
        assertEquals(0.65f, RtAirFog.evaluate(DEFAULT, -1, 0.08f, 0, 0).effectiveScale(), 1e-6);
        assertEquals(0.18f, RtAirFog.evaluate(DEFAULT, 0, 0.86f, 0, 0).effectiveScale(), 1e-6);
        assertEquals(0.45f, RtAirFog.evaluate(DEFAULT, 0, -1, 0, 0).effectiveScale(), 1e-6);
    }

    @Test
    void completeCelestialCycleIsContinuousAndStaysWithinConfiguredRange() {
        float previous = 0.18f;
        for (int i = 0; i <= 24000; i++) {
            double angle = 2 * Math.PI * i / 24000;
            var profile = RtAirFog.evaluate(DEFAULT, (float) -Math.sin(angle),
                    (float) (0.866 * Math.cos(angle)), 0, 0);
            assertTrue(profile.effectiveScale() >= 0.18f - 1e-6 && profile.effectiveScale() <= 1.0f + 1e-6);
            assertTrue(Math.abs(profile.effectiveScale() - previous) < 0.002f);
            previous = profile.effectiveScale();
        }
    }

    @Test
    void bothDensityControlsAndVisibilityAffectBothLayers() {
        var reference = RtAirFog.evaluate(DEFAULT, 1, 0.08f, 0, 0);
        var scaled = RtAirFog.evaluate(settings(0.5f, 3, 768, true), 1, 0.08f, 0, 0);
        assertEquals(reference.baseDensity() * 1.5f, scaled.baseDensity(), 1e-8);
        assertEquals(reference.layerDensity() * 1.5f, scaled.layerDensity(), 1e-8);
        assertEquals(1.5f, scaled.effectiveScale(), 1e-6);
        var twiceVisible = RtAirFog.evaluate(settings(1, 1, 1536, true), 1, 0.08f, 0, 0);
        assertEquals(reference.baseDensity() / 2, twiceVisible.baseDensity(), 1e-8);
        assertEquals(reference.layerDensity() / 2, twiceVisible.layerDensity(), 1e-8);
        assertEquals(0.05, Math.exp(-reference.baseDensity() * 768), 1e-7);
    }

    @Test
    void zeroDensityIsACompleteGateAndLayerTogglePreservesFarHaze() {
        for (var setting : new RtAirFog.Settings[]{settings(0, 1, 768, true), settings(1, 0, 768, true)}) {
            var profile = RtAirFog.evaluate(setting, 1, 0.08f, 1, 1);
            assertEquals(0, profile.baseDensity());
            assertEquals(0, profile.layerDensity());
            assertEquals(0, profile.effectiveScale());
        }
        var on = RtAirFog.evaluate(DEFAULT, 1, 0.08f, 0, 0);
        var off = RtAirFog.evaluate(settings(1, 1, 768, false), 1, 0.08f, 0, 0);
        assertEquals(on.baseDensity(), off.baseDensity());
        assertEquals(0, off.layerDensity());
    }

    @Test
    void rainAndThunderThickenBothLayersIncludingDaytime() {
        var clear = RtAirFog.evaluate(DEFAULT, 0, 0.86f, 0, 0);
        var rain = RtAirFog.evaluate(DEFAULT, 0, 0.86f, 1, 0);
        var storm = RtAirFog.evaluate(DEFAULT, 0, 0.86f, 1, 1);
        assertTrue(clear.baseDensity() < rain.baseDensity() && rain.baseDensity() < storm.baseDensity());
        assertTrue(clear.layerDensity() < rain.layerDensity() && rain.layerDensity() < storm.layerDensity());
        var dawn = RtAirFog.evaluate(DEFAULT, 1, 0.08f, 0, 0);
        assertTrue(dawn.layerDensity() > 50 * clear.layerDensity());
    }

    @Test
    void joiningRainStartsWetButWorldChangesAndNullDoNotCarryWeather() {
        RtAirFog fog = new RtAirFog();
        Object world = new Object();
        assertEquals(RtAirFog.evaluate(DEFAULT, 0, 0.86f, 1, 1),
                fog.update(world, 100, 0, 0.86f, 1, 1, DEFAULT));
        assertEquals(RtAirFog.evaluate(DEFAULT, 0, 0.86f, 0, 0),
                fog.update(new Object(), 100, 0, 0.86f, 0, 0, DEFAULT));
        fog.update(world, 100, 0, 0.86f, 1, 1, DEFAULT);
        fog.update(null, 0, 0, 0.86f, 0, 0, DEFAULT);
        assertEquals(RtAirFog.evaluate(DEFAULT, 0, 0.86f, 0, 0),
                fog.update(world, 100, 0, 0.86f, 0, 0, DEFAULT));
    }

    @Test
    void pausedFramesDoNotAdvanceWeatherAndRainClearsGradually() {
        RtAirFog fog = new RtAirFog();
        Object world = new Object();
        var wet = fog.update(world, 0, 0, 0.86f, 1, 0, DEFAULT);
        for (int i = 0; i < 1000; i++) {
            assertEquals(wet, fog.update(world, 0, 0, 0.86f, 0, 0, DEFAULT));
        }
        var clearing = fog.update(world, 900, 0, 0.86f, 0, 0, DEFAULT);
        var clear = RtAirFog.evaluate(DEFAULT, 0, 0.86f, 0, 0);
        assertTrue(clearing.baseDensity() > clear.baseDensity());
        assertTrue(clearing.baseDensity() < wet.baseDensity());
        assertEquals(1.0 / Math.E, (clearing.baseDensity() - clear.baseDensity())
                / (wet.baseDensity() - clear.baseDensity()), 1e-6);
    }

    @Test
    void weatherEvolutionDependsOnElapsedGameTimeAndNotFrameCount() {
        Object world = new Object();
        RtAirFog fine = new RtAirFog(), coarse = new RtAirFog();
        fine.update(world, 0, 0, 0.86f, 0, 0, DEFAULT);
        coarse.update(world, 0, 0, 0.86f, 0, 0, DEFAULT);
        RtAirFog.Profile actual = null;
        for (int tick = 1; tick <= 80; tick++) {
            actual = fine.update(world, tick, 0, 0.86f, 1, 1, DEFAULT);
            assertEquals(actual, fine.update(world, tick, 0, 0.86f, 1, 1, DEFAULT));
        }
        var expected = coarse.update(world, 80, 0, 0.86f, 1, 1, DEFAULT);
        assertEquals(expected.baseDensity(), actual.baseDensity(), 1e-8);
        assertEquals(expected.layerDensity(), actual.layerDensity(), 1e-8);
        assertEquals(actual, fine.update(world, 79, 0, 0.86f, 0, 0, DEFAULT));
        assertEquals(actual, fine.update(world, 80, 0, 0.86f, 0, 0, DEFAULT));
    }
}
