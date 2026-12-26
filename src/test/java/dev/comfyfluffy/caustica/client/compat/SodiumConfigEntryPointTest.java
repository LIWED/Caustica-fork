package dev.comfyfluffy.caustica.client.compat;

import com.google.gson.JsonParser;
import dev.comfyfluffy.caustica.CausticaConfig;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.caffeinemc.mods.sodium.client.config.ConfigManager.ModMetadata;
import net.caffeinemc.mods.sodium.client.config.builder.ConfigBuilderImpl;
import net.caffeinemc.mods.sodium.client.config.structure.ExternalPage;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SodiumConfigEntryPointTest {
    @Test
    void fabricLeavesSodiumOptionalAndRegistersOneProvider() throws Exception {
        try (var input = getClass().getResourceAsStream("/fabric.mod.json")) {
            assertNotNull(input);
            var mod = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            assertFalse(mod.getAsJsonObject("depends").has("sodium"));
            var providers = mod.getAsJsonObject("entrypoints").getAsJsonArray("sodium:config_api_user");
            assertNotNull(providers, "Missing Sodium config entry point");
            assertEquals(1, providers.size());
            assertEquals(SodiumConfigEntryPoint.class.getName(), providers.get(0).getAsString());
        }
    }

    @Test
    void onlyRayTracingRegistersTheExternalDirectory() {
        var enabled = CausticaConfig.Rt.ENABLED;
        boolean original = enabled.value();
        try {
            var entry = new SodiumConfigEntryPoint();
            var disabledBuilder = builder();
            enabled.set(false);
            entry.registerConfigLate(disabledBuilder);
            assertTrue(disabledBuilder.build().isEmpty());

            var builder = builder();
            enabled.set(true);
            entry.registerConfigLate(builder);
            var mods = builder.build();
            assertEquals(1, mods.size());
            var mod = mods.iterator().next();
            assertEquals("caustica", mod.configId());
            assertEquals(1, mod.pages().size());
            var page = assertInstanceOf(ExternalPage.class, mod.pages().getFirst());
            assertEquals(Component.translatable("caustica.options.rt.header"), page.name());
            assertNotNull(page.currentScreenConsumer());
        } finally {
            enabled.set(original);
        }
    }

    private static ConfigBuilderImpl builder() {
        return new ConfigBuilderImpl(id -> new ModMetadata("Caustica", "test"), "caustica");
    }
}
