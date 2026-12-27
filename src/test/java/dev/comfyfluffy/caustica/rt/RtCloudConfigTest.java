package dev.comfyfluffy.caustica.rt;

import com.electronwill.nightconfig.core.CommentedConfig;
import dev.comfyfluffy.caustica.CausticaConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RtCloudConfigTest {
    @Test
    void softnessAndWeatherAreIndependentOfModelChoice() {
        CausticaConfig.ensureRegistered();
        var softness = CausticaConfig.Rt.Composite.CLOUD_SOFTNESS;
        var weather = CausticaConfig.Rt.Composite.CLOUD_WEATHER;
        float old = softness.value();
        boolean enabled = weather.value();
        int model = CausticaConfig.Rt.Composite.CLOUD_MODEL.value();
        try {
            assertTrue(CausticaConfig.settings().containsAll(java.util.List.of(softness, weather)));
            assertEquals(1f, softness.defaultValue());
            for (float value : new float[] {-1,0,.35f,1,1.5f,2,3}) {
                softness.set(value);
                weather.set(value > 0);
                var config = CommentedConfig.inMemory();
                softness.writeToFile(config);
                weather.writeToFile(config);
                Number saved = config.get("composite.cloud-softness");
                assertEquals(Math.clamp(value,0f,2f), saved.floatValue(), .00001f);
                assertEquals(Boolean.valueOf(value>0), config.get("composite.cloud-weather"));
                assertEquals(model,CausticaConfig.Rt.Composite.CLOUD_MODEL.value());
            }
        } finally {
            softness.set(old);
            weather.set(enabled);
        }
    }

    @Test
    void volumeModelSelectionIsIndependentOfWeatherFamily() {
        CausticaConfig.ensureRegistered();
        var shape = CausticaConfig.Rt.Composite.CLOUD_MODEL;
        int saved = shape.value();
        int family = CausticaConfig.Rt.Composite.CLOUD_TYPE.value();
        try {
            assertTrue(CausticaConfig.settings().contains(shape));
            assertEquals(1, shape.defaultValue().intValue());
            for (int i = -1; i <= 5; ++i) {
                shape.set(i);
                var file = CommentedConfig.inMemory();
                shape.writeToFile(file);
                assertEquals(Math.clamp(i, 0, 4), file.getInt("composite.cloud-model"));
                assertEquals(family, CausticaConfig.Rt.Composite.CLOUD_TYPE.value());
            }
        } finally {
            shape.set(saved);
        }
    }

    @Test
    void independentVolumeControlsRoundTrip() {
        CausticaConfig.ensureRegistered();
        var light = CausticaConfig.Rt.Composite.CLOUD_LIGHT_VOLUME;
        var far = CausticaConfig.Rt.Composite.CLOUD_FAR_DETAIL;
        var edges = CausticaConfig.Rt.Composite.CLOUD_SCULPTED_EDGES;
        var groups = CausticaConfig.Rt.Composite.CLOUD_GROUPS;
        var tower = CausticaConfig.Rt.Composite.CLOUD_VOXEL_TOWER;
        var multiple = CausticaConfig.Rt.Composite.CLOUD_MULTIPLE_TOWERS;
        var skip = CausticaConfig.Rt.Composite.CLOUD_DISTANCE_SKIP;
        boolean oldMultiple = multiple.value(), oldSkip = skip.value();
        boolean oldGroups = groups.value(), oldTower = tower.value();
        boolean oldLight = light.value(), oldFar = far.value(), oldEdges = edges.value();
        try {
            assertTrue(CausticaConfig.settings().containsAll(java.util.List.of(light, far, edges, groups, tower, multiple, skip)));
            for (int i = 0; i < 128; i++) {
                light.set((i & 1) != 0);
                far.set((i & 2) != 0);
                var file = CommentedConfig.inMemory();
                light.writeToFile(file);
                far.writeToFile(file);
                edges.set((i & 4) != 0);
                edges.writeToFile(file);
                groups.set((i & 8) != 0);
                tower.set((i & 16) != 0);
                groups.writeToFile(file);
                tower.writeToFile(file);
                multiple.set((i & 32) != 0);
                skip.set((i & 64) != 0);
                multiple.writeToFile(file);
                skip.writeToFile(file);
                assertEquals(Boolean.valueOf((i & 32) != 0), file.get("composite.cloud-multiple-towers"));
                assertEquals(Boolean.valueOf((i & 64) != 0), file.get("composite.cloud-distance-skip"));
                assertEquals(Boolean.valueOf((i & 8) != 0), file.get("composite.cloud-groups"));
                assertEquals(Boolean.valueOf((i & 16) != 0), file.get("composite.cloud-voxel-tower"));
                assertEquals(Boolean.valueOf((i & 4) != 0), file.get("composite.cloud-sculpted-edges"));
                assertEquals(Boolean.valueOf((i & 1) != 0), file.get("composite.cloud-light-volume"));
                assertEquals(Boolean.valueOf((i & 2) != 0), file.get("composite.cloud-far-detail"));
            }
        } finally {
            light.set(oldLight);
            multiple.set(oldMultiple);
            skip.set(oldSkip);
            groups.set(oldGroups);
            tower.set(oldTower);
            far.set(oldFar);
            edges.set(oldEdges);
        }
    }

    @Test
    void rainColumnStyleIsIndependentOfStrength() {
        CausticaConfig.ensureRegistered();
        var parallel = CausticaConfig.Rt.Composite.PARALLEL_RAIN_COLUMNS;
        boolean saved = parallel.value();
        float gain = CausticaConfig.Rt.Composite.RAIN_BREAK_RAYS.value();
        try {
            assertTrue(parallel.defaultValue());
            assertTrue(CausticaConfig.settings().contains(parallel));
            parallel.set(false);
            var file = CommentedConfig.inMemory();
            parallel.writeToFile(file);
            assertEquals(Boolean.FALSE, file.get("composite.parallel-rain-columns"));
            assertEquals(gain, CausticaConfig.Rt.Composite.RAIN_BREAK_RAYS.value());
        } finally {
            parallel.set(saved);
        }
    }

    @Test
    void layeredCloudControlsPersistWithoutChangingLayerCount() {
        CausticaConfig.ensureRegistered();
        int layers = CausticaConfig.Rt.Composite.CLOUD_LAYERS.value();
        var controls = java.util.List.of(CausticaConfig.Rt.Composite.CLOUD_STRATOCUMULUS,
                CausticaConfig.Rt.Composite.CLOUD_UPPER, CausticaConfig.Rt.Composite.CLOUD_LAYER_WEATHER);
        String[] keys = {"cloud-stratocumulus", "cloud-upper", "cloud-layer-weather"};
        assertTrue(CausticaConfig.settings().containsAll(controls));
        for (int i = 0; i < controls.size(); i++) {
            var option = controls.get(i);
            boolean saved = option.value();
            try {
                assertTrue(option.defaultValue());
                var file = CommentedConfig.inMemory();
                option.set(false);
                option.writeToFile(file);
                assertEquals(Boolean.FALSE, file.get("composite." + keys[i]));
                assertEquals(layers, CausticaConfig.Rt.Composite.CLOUD_LAYERS.value());
            } finally {
                option.set(saved);
            }
        }
    }

    @Test
    void profilesCanBeDisabledWithoutChangingLighting() {
        CausticaConfig.ensureRegistered();
        var profiles = CausticaConfig.Rt.Composite.CLOUD_PROFILES;
        boolean saved = profiles.value();
        boolean hp = CausticaConfig.Rt.Composite.CLOUD_PHI_FWD.value();
        boolean boundary = CausticaConfig.Rt.Composite.CLOUD_BOUNDARY.value();
        try {
            assertTrue(profiles.defaultValue());
            assertTrue(CausticaConfig.settings().contains(profiles));
            var file = CommentedConfig.inMemory();
            profiles.set(false);
            profiles.writeToFile(file);
            assertEquals(Boolean.FALSE, file.get("composite.cloud-profiles"));
            assertEquals(hp, CausticaConfig.Rt.Composite.CLOUD_PHI_FWD.value());
            assertEquals(boundary, CausticaConfig.Rt.Composite.CLOUD_BOUNDARY.value());
        } finally {
            profiles.set(saved);
        }
    }

    @Test
    void boundaryLightingCanReturnToPhiFwdAlone() {
        CausticaConfig.ensureRegistered();
        var boundary = CausticaConfig.Rt.Composite.CLOUD_BOUNDARY;
        var hp = CausticaConfig.Rt.Composite.CLOUD_PHI_FWD;
        boolean previous = boundary.value(), wasEnabled = hp.value();
        try {
            assertTrue(boundary.defaultValue());
            assertTrue(CausticaConfig.settings().contains(boundary));
            var file = CommentedConfig.inMemory();
            hp.set(true);
            boundary.set(false);
            boundary.writeToFile(file);
            assertEquals(Boolean.FALSE, file.get("composite.cloud-boundary"));
            assertTrue(hp.value());
        } finally {
            boundary.set(previous);
            hp.set(wasEnabled);
        }
    }

    @Test
    void phiFwdTogglePersistsIndependentlyOfDiffuseStrength() {
        CausticaConfig.ensureRegistered();
        var hp = CausticaConfig.Rt.Composite.CLOUD_PHI_FWD;
        boolean saved = hp.value();
        float strength = CausticaConfig.Rt.Composite.CLOUD_DIFFUSE.value();
        try {
            assertTrue(hp.defaultValue());
            assertTrue(CausticaConfig.settings().contains(hp));
            var file = CommentedConfig.inMemory();
            hp.set(false);
            hp.writeToFile(file);
            assertEquals(Boolean.FALSE, file.get("composite.cloud-phi-fwd"));
            assertEquals(strength, CausticaConfig.Rt.Composite.CLOUD_DIFFUSE.value());
        } finally {
            hp.set(saved);
        }
    }

    @Test
    void shadowCacheDefaultsOnAndCanBeDisabledIndependently() {
        CausticaConfig.ensureRegistered();
        var cache = CausticaConfig.Rt.Composite.CLOUD_SHADOW_CACHE;
        boolean save = cache.value();
        try {
            assertTrue(cache.defaultValue());
            assertTrue(CausticaConfig.settings().contains(cache));
            var file = CommentedConfig.inMemory();
            cache.set(false);
            cache.writeToFile(file);
            assertEquals(Boolean.FALSE, file.get("composite.cloud-shadow-cache"));
        } finally {
            cache.set(save);
        }
    }

    @Test
    void viewDistanceAndFamilyPersistIndependently() {
        var distance = CausticaConfig.Rt.Composite.CLOUD_DISTANCE;
        var type = CausticaConfig.Rt.Composite.CLOUD_TYPE;
        var altitude = CausticaConfig.Rt.Composite.CLOUD_HEIGHT_OFFSET;
        int oldDistance = distance.value(), oldType = type.value(), oldAltitude = altitude.value();
        try {
            assertEquals(10240, distance.defaultValue().intValue());
            assertEquals(0, type.defaultValue().intValue());
            distance.set(1);
            assertEquals(512, distance.value());
            distance.set(Integer.MAX_VALUE);
            altitude.set(-32);
            for (int family = 0; family <= 4; family++) {
                type.set(family);
                CommentedConfig config = CommentedConfig.inMemory();
                distance.writeToFile(config);
                type.writeToFile(config);
                altitude.writeToFile(config);
                assertEquals(family, config.getInt("composite.cloud-type"));
                assertEquals(16384, config.getInt("composite.cloud-distance"));
                assertEquals(-32, config.getInt("composite.cloud-height-offset"));
            }
        } finally {
            distance.set(oldDistance);
            type.set(oldType);
            altitude.set(oldAltitude);
        }
    }

    @Test
    void cloudControlsCanBeDisabledAndRestored() {
        CausticaConfig.ensureRegistered();
        for (var option : java.util.List.of(CausticaConfig.Rt.Composite.CLOUD_TOWERS,
                CausticaConfig.Rt.Composite.CLOUD_FRACTUS, CausticaConfig.Rt.Composite.CLOUD_SHEAR,
                CausticaConfig.Rt.Composite.CLOUD_RELIEF, CausticaConfig.Rt.Composite.CLOUD_MIDDLE,
                CausticaConfig.Rt.Composite.CLOUD_CIRRUS,
                CausticaConfig.Rt.Composite.CLOUD_DIFFUSE,
                CausticaConfig.Rt.Composite.CLOUD_SILVER,
                CausticaConfig.Rt.Composite.CLOUD_WARMTH,
                CausticaConfig.Rt.Composite.SKY_BLUE,
                CausticaConfig.Rt.Composite.CLOUD_SHADOW_STRENGTH,
                CausticaConfig.Rt.Composite.CLOUD_LAYER_SHADOW,
                CausticaConfig.Rt.Composite.CLOUD_GAP_RAYS)) {
            float old = option.value();
            try {
                assertTrue(CausticaConfig.settings().contains(option));
                option.set(-1f);
                assertEquals(0f, option.value());
                option.set(3f);
                assertEquals(2f, option.value());
                option.set(null);
                assertEquals(1f, option.value());
            } finally {
                option.set(old);
            }
        }
    }

    @Test
    void optionalCirrusRoundTripsWithoutChangingTheExistingDefault() {
        var layers = CausticaConfig.Rt.Composite.CLOUD_LAYERS;
        int saved = layers.value();
        try {
            assertEquals(2, layers.defaultValue().intValue());
            for (int n = 1; n <= 3; n++) {
                layers.set(n);
                CommentedConfig target = CommentedConfig.inMemory();
                layers.writeToFile(target);
                assertEquals(n, target.getInt("composite.cloud-layers"));
            }
        } finally {
            layers.set(saved);
        }
    }

    @Test
    void defaultPreservesPlanarAndHistoricalMasterKey() {
        var mode = CausticaConfig.Rt.Composite.CLOUD_MODE;
        assertEquals("planar", mode.defaultValue());
        assertEquals("caustica.rt.cloudMode", mode.key());
        assertEquals("composite.cloud-mode", mode.tomlPath());
        assertEquals("composite.planar-clouds", CausticaConfig.Rt.Composite.PLANAR_CLOUDS.tomlPath());
    }

    @Test
    void unknownOrMissingModesFallBackWithoutEnablingVolume() {
        var mode = CausticaConfig.Rt.Composite.CLOUD_MODE;
        String original = mode.get();
        try {
            for (String value : new String[]{null, "", "legacy", "volumetric", "true", "PLANAR"}) {
                mode.set(value);
                assertEquals("planar", mode.get(), "unsafe mode: " + value);
            }
            mode.set(" VOLUME ");
            assertEquals("volume", mode.get());
        } finally {
            mode.set(original);
        }
    }

    @Test
    void modeAndVisibilityRemainIndependentWhenPersisted() {
        var mode = CausticaConfig.Rt.Composite.CLOUD_MODE;
        var master = CausticaConfig.Rt.Composite.PLANAR_CLOUDS;
        String oldMode = mode.get();
        boolean oldMaster = master.get();
        try {
            master.set(false);
            mode.set("volume");
            assertFalse(master.get());
            CommentedConfig target = CommentedConfig.inMemory();
            mode.writeToFile(target);
            master.writeToFile(target);
            assertEquals("volume", target.get("composite.cloud-mode"));
            assertEquals(Boolean.FALSE, target.get("composite.planar-clouds"));
            mode.set("planar");
            assertFalse(master.get());
        } finally {
            mode.set(oldMode);
            master.set(oldMaster);
        }
    }

    @Test
    void startupRegistrationIncludesModeBeforeAnyRendererUsesIt() {
        CausticaConfig.ensureRegistered();
        assertTrue(CausticaConfig.settings().contains(CausticaConfig.Rt.Composite.CLOUD_MODE));
    }
}
