package dev.comfyfluffy.caustica.client;

import com.google.gson.JsonParser;
import dev.comfyfluffy.caustica.CausticaConfig.Rt.Composite;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class RtVideoOptionsTest {
    @Test
    void directoryHasUniquePagesAndLocalizedSections() throws IOException {
        var keys = new HashSet<String>();
        for (var group : RtVideoOptions.CATEGORIES) {
            assertTrue(keys.add("caustica.options.rt.category." + group.id()));
            assertTrue(group.pages().length > 0);
            for (var page : group.pages()) {
                assertTrue(keys.add("caustica.options.rt.page." + page.id()));
                assertTrue(page.sections().length > 0);
                for (var section : page.sections()) keys.add(section.titleKey());
            }
        }
        assertTrue(keys.contains("caustica.options.rt.page.debug"));
        for (String id : List.of("menu", "waterHeightCache", "waterIndirect", "water05Caustics", "water05Ripples", "ambientLight", "directLight", "indirectLight", "emissiveLight")) {
            keys.add("caustica.options.rt." + id);
            keys.add("caustica.options.rt." + id + ".tooltip");
        }
        for (int id = 0; id <= 2; id++) {
            keys.add("caustica.options.rt.waterSystem." + id);
            keys.add("caustica.options.rt.waterIndirect." + id);
            keys.add("caustica.options.rt.water05Caustics." + id);
        }
        for (String lang : List.of("zh_cn", "en_us")) {
            try (var input = getClass().getResourceAsStream("/assets/caustica/lang/" + lang + ".json")) {
                assertNotNull(input);
                var json = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
                for (String key : keys) {
                    assertTrue(json.has(key), lang + " " + key);
                    assertFalse(json.get(key).getAsString().isBlank(), key);
                }
            }
        }
    }

    @Test
    void waterSystemsKeepExistingIdsAndAllowLiveSwitching() {
        var setting = Composite.WATER_SYSTEM;
        assertEquals(1, setting.defaultValue().intValue());
        assertEquals(0, Composite.WATER_INDIRECT.defaultValue().intValue());
        assertEquals("composite.water-system", setting.tomlPath());
        assertEquals(0, Composite.WATER_V05_CAUSTICS.defaultValue().intValue());
        assertFalse(Composite.WATER_V05_RIPPLES.defaultValue());
        int original = setting.value();
        try {
            for (int id : new int[]{1, 2, 0, 2, 1}) {
                setting.set(id);
                assertEquals(id, setting.value());
            }
        } finally {
            setting.set(original);
        }
    }

    @Test
    void separateBrightnessControlsHaveNeutralDefaultsAndBoundedValues() {
        var paths = new HashSet<String>();
        for (var scale : List.of(Composite.AMBIENT_LIGHT, Composite.DIRECT_LIGHT,
                Composite.INDIRECT_LIGHT, Composite.EMISSIVE_LIGHT)) {
            assertTrue(paths.add(scale.tomlPath()));
            assertEquals(1.0f, scale.defaultValue().floatValue());
            float original = scale.value();
            try {
                scale.set(-1f);
                assertEquals(0f, scale.value());
                scale.set(3.5f);
                assertEquals(3f, scale.value());
            } finally {
                scale.set(original);
            }
        }
    }
}
