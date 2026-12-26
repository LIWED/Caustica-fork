package dev.comfyfluffy.caustica.client;

import dev.comfyfluffy.caustica.CausticaConfig;
import dev.comfyfluffy.caustica.rt.RtOpticalGuideStatus;
import java.util.ArrayList;
import java.util.EnumMap;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.OptionsList;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.network.chat.Component;

/** Native two-column directory and option pages. A null page denotes the directory. */
public final class RtSettingsScreen extends OptionsSubScreen {
    private final RtVideoOptions.Page page;
    private double directoryScroll;
    private final EnumMap<RtOpticalGuideStatus.Guide, StringWidget> guideRows =
            new EnumMap<>(RtOpticalGuideStatus.Guide.class);
    private final EnumMap<RtOpticalGuideStatus.Guide, RtOpticalGuideStatus.State> shownGuideStates =
            new EnumMap<>(RtOpticalGuideStatus.Guide.class);

    public RtSettingsScreen(Screen parent) {
        this(parent, null);
    }

    private RtSettingsScreen(Screen parent, RtVideoOptions.Page page) {
        super(parent, Minecraft.getInstance().options, page == null
                ? Component.translatable("caustica.options.rt.header") : title(page));
        this.page = page;
    }

    private static Component title(RtVideoOptions.Page page) {
        return Component.translatable("caustica.options.rt.page." + page.id());
    }

    @Override
    protected void addOptions() {
        guideRows.clear();
        shownGuideStates.clear();
        if (page == null) {
            for (var category : RtVideoOptions.CATEGORIES) {
                list.addHeader(Component.translatable("caustica.options.rt.category." + category.id()));
                var buttons = new ArrayList<AbstractWidget>();
                for (var child : category.pages()) {
                    var summary = Component.empty();
                    for (var section : child.sections()) {
                        if (!summary.getSiblings().isEmpty()) summary.append("\n");
                        summary.append(Component.translatable(section.titleKey()));
                    }
                    buttons.add(Button.builder(title(child), button -> {
                        directoryScroll = list.scrollAmount();
                        minecraft.gui.setScreen(new RtSettingsScreen(this, child));
                    }).width(150).tooltip(Tooltip.create(summary)).build());
                }
                list.addSmall(buttons);
            }
            list.setScrollAmount(directoryScroll);
            return;
        }
        for (var section : page.sections()) {
            list.addHeader(Component.translatable(section.titleKey()));
            list.addSmall(section.options());
        }
        if (page.id().equals("debug")) addGuideStatus(list);
    }

    @Override
    public void tick() {
        super.tick();
        if (!guideRows.isEmpty()) updateGuideStatus();
    }

    @Override
    public void removed() {
        if (page != null && list != null) {
            list.applyUnsavedChanges();
            CausticaConfig.save();
        }
        super.removed();
    }

    private void addGuideStatus(OptionsList list) {
        list.addHeader(Component.translatable("caustica.options.rt.guideStatus.header"));
        for (RtOpticalGuideStatus.Guide guide : RtOpticalGuideStatus.Guide.values()) {
            StringWidget row = new StringWidget(list.getRowWidth(), 20, Component.empty(), minecraft.font);
            row.setMaxWidth(list.getRowWidth());
            guideRows.put(guide, row);
            list.addBig(row);
        }
        updateGuideStatus();
    }

    private void updateGuideStatus() {
        var guideMenu = RtOpticalGuideStatus.menu(minecraft.level != null);
        guideRows.forEach((guide, row) -> {
            RtOpticalGuideStatus.State state = guideMenu.state(guide);
            if (shownGuideStates.put(guide, state) == state) return;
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
}
