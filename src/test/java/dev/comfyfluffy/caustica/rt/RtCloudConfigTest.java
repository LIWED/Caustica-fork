package dev.comfyfluffy.caustica.rt;

import com.electronwill.nightconfig.core.CommentedConfig;
import dev.comfyfluffy.caustica.CausticaConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RtCloudConfigTest {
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
