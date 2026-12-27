package dev.comfyfluffy.caustica.client.compat;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.comfyfluffy.caustica.compat.sodium.SodiumMixinPlugin;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.tasks.ChunkBuilderMeshingTask;
import net.minecraft.client.multiplayer.ClientLevel;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SodiumTerrainCompatibilityTest {
    @Test
    void classpathPresenceAloneDoesNotEnableSodiumHooks() throws IOException {
        String config = "caustica-sodium.mixins.json";
        assertTrue(resource("fabric.mod.json").getAsJsonArray("mixins").asList()
                .stream().anyMatch(name -> name.getAsString().equals(config)));
        var hooks = resource(config);
        assertFalse(hooks.get("required").getAsBoolean());
        assertEquals(SodiumMixinPlugin.class.getName(), hooks.get("plugin").getAsString());
        // JUnit has Sodium classes for compilation but no Sodium mod registered with Fabric.
        assertFalse(new SodiumMixinPlugin().shouldApplyMixin(RenderSectionManager.class.getName(),
                hooks.get("package").getAsString() + ".RenderSectionManagerMixin"));
    }

    @Test
    void pinnedSodiumBuildHasSectionHooksAndRecoveryMethod() throws ReflectiveOperationException {
        var manager = RenderSectionManager.class;
        assertEquals(ClientLevel.class, manager.getDeclaredField("level").getType());
        manager.getDeclaredMethod("prepareFrame", Vector3dc.class);
        manager.getDeclaredMethod("onSectionRemoved", int.class, int.class, int.class);
        manager.getDeclaredMethod("scheduleRebuild", int.class, int.class, int.class, boolean.class);
        assertEquals(ChunkBuilderMeshingTask.class, manager.getDeclaredMethod("createRebuildTask",
                RenderSection.class, int.class, boolean.class, long.class).getReturnType());
    }

    private JsonObject resource(String name) throws IOException {
        try (var stream = getClass().getResourceAsStream("/" + name)) {
            assertNotNull(stream, name);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
