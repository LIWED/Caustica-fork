package dev.comfyfluffy.caustica.client.compat;

import dev.comfyfluffy.caustica.CausticaConfig;
import dev.comfyfluffy.caustica.client.RtSettingsScreen;
import net.caffeinemc.mods.sodium.api.config.ConfigEntryPoint;
import net.caffeinemc.mods.sodium.api.config.structure.ConfigBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** Loaded only through Sodium's config API. Keep the parent and its pending edits intact. */
public final class SodiumConfigEntryPoint implements ConfigEntryPoint {
    @Override
    public void registerConfigLate(ConfigBuilder builder) {
        if (!CausticaConfig.Rt.ENABLED.value()) return;

        builder.registerOwnModOptions().addPage(builder.createExternalPage()
                .setName(Component.translatable("caustica.options.rt.header"))
                .setScreenConsumer(parent -> Minecraft.getInstance().gui.setScreen(new RtSettingsScreen(parent))));
    }
}
