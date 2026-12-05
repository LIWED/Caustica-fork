package dev.comfyfluffy.caustica.mixin;

import dev.comfyfluffy.caustica.CausticaConfig;
import dev.comfyfluffy.caustica.client.RtVideoOptions;
import dev.comfyfluffy.caustica.rt.RtOpticalGuideStatus;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.OptionsList;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Surfaces the runtime-tunable RT settings inside the vanilla Video Settings screen when the RT renderer is
 * enabled. Two changes, both gated on {@link CausticaConfig.Rt#ENABLED}:
 *
 * <ul>
 *   <li>The Quality section drops the vanilla options the path tracer supersedes (Ambient Occlusion and
 *       Entity Shadows are computed by RT global illumination / RT shadows).</li>
 *   <li>A trailing "Ray Tracing" section adds the {@link RtVideoOptions} controls.</li>
 * </ul>
 *
 * When RT is disabled the screen is left exactly as vanilla built it.
 */
@Mixin(VideoSettingsScreen.class)
public abstract class VideoSettingsScreenMixin {
    @Shadow
    private static OptionInstance<?>[] qualityOptions(Options options) {
        throw new AssertionError("mixin stub");
    }

    private static final Component CAUSTICA$RT_HEADER = Component.translatable("caustica.options.rt.header");
    @Unique private final EnumMap<RtOpticalGuideStatus.Guide, StringWidget> caustica$guideRows =
            new EnumMap<>(RtOpticalGuideStatus.Guide.class);
    @Unique private final EnumMap<RtOpticalGuideStatus.Guide, RtOpticalGuideStatus.State> caustica$shownGuideStates =
            new EnumMap<>(RtOpticalGuideStatus.Guide.class);

    @Redirect(
        method = "addOptions",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/options/VideoSettingsScreen;qualityOptions(Lnet/minecraft/client/Options;)[Lnet/minecraft/client/OptionInstance;"))
    private OptionInstance<?>[] caustica$filterQualityOptions(Options options) {
        OptionInstance<?>[] base = qualityOptions(options);
        if (!CausticaConfig.Rt.ENABLED.value()) {
            return base;
        }
        List<OptionInstance<?>> kept = new ArrayList<>(base.length);
        for (OptionInstance<?> option : base) {
            // Path-traced GI + RT shadows make these vanilla raster controls inert under RT.
            if (option == options.ambientOcclusion() || option == options.entityShadows()) {
                continue;
            }
            kept.add(option);
        }
        return kept.toArray(OptionInstance<?>[]::new);
    }

    @Inject(method = "addOptions", at = @At("HEAD"))
    private void caustica$addRtOptions(CallbackInfo ci) {
        caustica$guideRows.clear();
        caustica$shownGuideStates.clear();
        if (!CausticaConfig.Rt.ENABLED.value()) {
            return;
        }
        OptionsList list = ((OptionsSubScreenAccessor) (Object) this).getList();
        if (list == null) {
            return;
        }
        list.addHeader(CAUSTICA$RT_HEADER);
        for (RtVideoOptions.Section section : RtVideoOptions.runtimeSections()) {
            list.addHeader(Component.translatable(section.titleKey()));
            list.addSmall(section.options());
            if (RtVideoOptions.PSR_DIAGNOSTICS.equals(section.titleKey())) {
                caustica$addGuideStatus(list);
            }
        }
    }

    @Unique
    private void caustica$addGuideStatus(OptionsList list) {
        list.addHeader(Component.translatable("caustica.options.rt.guideStatus.header"));
        for (RtOpticalGuideStatus.Guide guide : RtOpticalGuideStatus.Guide.values()) {
            StringWidget row = new StringWidget(list.getRowWidth(), 20, Component.empty(), Minecraft.getInstance().font);
            row.setMaxWidth(list.getRowWidth());
            caustica$guideRows.put(guide, row);
            list.addBig(row);
        }
        caustica$updateGuideStatus();
    }

    @Unique
    private void caustica$updateGuideStatus() {
        var guideMenu = RtOpticalGuideStatus.menu(Minecraft.getInstance().level != null);
        caustica$guideRows.forEach((guide, row) -> {
            RtOpticalGuideStatus.State state = guideMenu.state(guide);
            if (caustica$shownGuideStates.put(guide, state) == state) return;
            boolean allowed = state == RtOpticalGuideStatus.State.ALLOWED || state == RtOpticalGuideStatus.State.MASK_SUBMITTED;
            ChatFormatting color = allowed ? ChatFormatting.GREEN
                    : state == RtOpticalGuideStatus.State.OFF ? ChatFormatting.GRAY : ChatFormatting.YELLOW;
            Component status = Component.translatable(state.translationKey()).withStyle(color);
            Component message = Component.translatable("caustica.options.rt.guideStatus.entry",
                    Component.translatable(guide.titleKey()), status);
            row.setMessage(message);
            Component tooltip = allowed ? message.copy().append("\n")
                    .append(Component.translatable("caustica.options.rt.guideStatus.pixelScope")) : message;
            row.setTooltip(Tooltip.create(tooltip));
        });
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void caustica$updateRtGuideRows(CallbackInfo ci) {
        caustica$updateGuideStatus();
    }

    @Inject(method = "removed", at = @At("TAIL"))
    private void caustica$saveConfig(CallbackInfo ci) {
        // Persist any RT settings the player changed in this screen to the TOML config.
        CausticaConfig.save();
    }
}
