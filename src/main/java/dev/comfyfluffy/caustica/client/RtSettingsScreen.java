package dev.comfyfluffy.caustica.client;

import dev.comfyfluffy.caustica.CausticaConfig;
import dev.comfyfluffy.caustica.CausticaConfig.Rt.Composite;
import dev.comfyfluffy.caustica.client.RtVideoOptions.Control;
import dev.comfyfluffy.caustica.client.RtVideoOptions.Page;
import dev.comfyfluffy.caustica.client.RtVideoOptions.Section;
import dev.comfyfluffy.caustica.rt.RtOpticalGuideStatus;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One screen with two independently scrolling panes. Only the visible controls are live. */
public final class RtSettingsScreen extends Screen {
    private static final Logger LOGGER = LoggerFactory.getLogger("Caustica");
    private static final String KEY = "caustica.options.rt.";
    private static final List<Page> TOPICS = RtVideoOptions.CATEGORIES.stream()
            .flatMap(group -> Arrays.stream(group.pages())).toList();
    // In-memory UI preferences only. Do not serialize navigation into the renderer configuration.
    private static final Map<String, Double> SCROLL = new HashMap<>();
    private static final Set<String> OPEN = new HashSet<>();
    private static Page selected = TOPICS.getFirst();
    private static double sidebarScroll;
    static {
        for (Page topic : TOPICS) OPEN.add(topic.sections()[0].id());
        OPEN.add("guides");
    }

    private final Screen parent;
    private final Map<Page, Button> tabs = new HashMap<>();
    private final EnumMap<RtOpticalGuideStatus.Guide, StringWidget> guideRows =
            new EnumMap<>(RtOpticalGuideStatus.Guide.class);
    private final EnumMap<RtOpticalGuideStatus.Guide, RtOpticalGuideStatus.State> shownGuideStates =
            new EnumMap<>(RtOpticalGuideStatus.Guide.class);
    private RtSettingsList sidebar, content;
    private EditBox search;
    private String query = "";
    private Component feedback;
    private int messageTicks;
    private int lastWaterMode;
    private int left, right, panelWidth;
    private boolean changingTopic;

    public RtSettingsScreen(Screen parent) {
        super(Component.translatable(KEY + "menu"));
        this.parent = parent;
    }

    private static MutableComponent text(String id, Object... args) {
        return Component.translatable(KEY + id, args);
    }

    @Override
    protected void init() {
        tabs.clear();
        int widthUsed = Math.min(width - 8, 690);
        left = (width - widthUsed) / 2;
        int navWidth = Math.clamp(widthUsed / 4, 106, 156);
        right = left + navWidth + 4;
        panelWidth = widthUsed - navWidth - 4;
        int viewport = Math.max(35, height - 77);
        sidebar = addRenderableWidget(new RtSettingsList(minecraft, left, 32, navWidth, viewport));
        content = addRenderableWidget(new RtSettingsList(minecraft, right, 32, panelWidth, viewport));
        for (Page topic : TOPICS) {
            var button = Button.builder(text("page." + topic.id()), b -> navigate(topic, null))
                    .width(sidebar.getRowWidth()).build();
            tabs.put(topic, button);
            sidebar.row(button);
        }
        sidebar.setScrollAmount(sidebarScroll);
        int searchWidth = Math.min(198, panelWidth / 2);
        search = addRenderableWidget(new EditBox(font, right + panelWidth - searchWidth - 9, 6,
                searchWidth, 20, text("menuSearch")));
        search.setMaxLength(64);
        search.setHint(text("menuSearch").copy().withStyle(ChatFormatting.GRAY));
        search.setValue(query);
        search.setResponder(value -> {
            if (changingTopic) return;
            remember();
            query = value;
            rebuildContent(null);
        });
        int resetWidth = Math.min(widthUsed - 100, Math.max(168, font.width(text("resetAll")) + 22));
        addRenderableWidget(new ResetButton(left + 6, height - 25, resetWidth, null));
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                .bounds(left + widthUsed - 90, height - 25, 84, 20).build());
        rebuildContent(null);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(left, 32, right - 4, height - 45, 0x6B101B26);
        graphics.fill(right, 32, right + panelWidth, height - 45, 0x54121B28);
        graphics.centeredText(font, "Caustica", (left + right - 4) / 2, 12, 0xFF95DDFF);
        Component label = query.isBlank() ? text("page." + selected.id()) : text("menuResults");
        graphics.text(font, font.plainSubstrByWidth(label.getString(), search.getX() - right - 13),
                right + 7, 12, 0xFFFFFFFF);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        Component notice = messageTicks > 0 ? feedback : text("resetHint");
        graphics.fill(left, height - 44, right + panelWidth, height - 27, 0x7F101B26);
        graphics.centeredText(font, notice, width / 2, height - 39, 0xFFE4E4E4);
    }

    private void remember() {
        if (content == null) return;
        content.flush();
        if (query.isBlank()) SCROLL.put(selected.id(), content.scrollAmount());
        sidebarScroll = sidebar.scrollAmount();
    }

    private void navigate(Page topic, String section) {
        remember();
        selected = topic;
        if (section != null) OPEN.add(section);
        changingTopic = true;
        search.setValue("");
        query = "";
        changingTopic = false;
        rebuildContent(section);
        sidebar.reveal(TOPICS.indexOf(topic));
    }

    private void rebuildContent(String target) {
        content.clearRows();
        guideRows.clear();
        shownGuideStates.clear();
        lastWaterMode = Composite.WATER_SYSTEM.value();
        String filter = query.strip().toLowerCase(Locale.ROOT);
        boolean searching = !filter.isEmpty();
        for (Page topic : TOPICS) {
            boolean current = !searching && topic == selected;
            tabs.get(topic).setMessage(text("page." + topic.id()).copy()
                    .withStyle(current ? ChatFormatting.AQUA : ChatFormatting.WHITE));
        }
        double scroll = searching ? 0 : SCROLL.getOrDefault(selected.id(), 0.0);
        int rowWidth = content.getRowWidth();
        int columns = rowWidth >= 306 ? 2 : 1;
        int cellWidth = (rowWidth - 4 * (columns - 1)) / columns;
        for (Page topic : searching ? TOPICS : List.of(selected)) {
            for (Section section : topic.sections()) {
                String id = section.id();
                if (id.equals(target)) scroll = content.children().size() * RtSettingsList.ROW;
                if (!searching && section.controls().length > 0
                        && Arrays.stream(section.controls()).noneMatch(this::applicable)) continue;
                boolean expanded = searching || OPEN.contains(id);
                var visible = new ArrayList<AbstractWidget>();
                if (expanded) {
                    for (Control control : section.controls()) {
                        boolean available = applicable(control);
                        if (!available && !searching) continue;
                        var option = control.option();
                        if (searching && !matches(option, control, filter)) continue;
                        AbstractWidget widget = option.createButton(minecraft.options, 0, 0, cellWidth);
                        if (!available) {
                            widget.active = false;
                            widget.setTooltip(Tooltip.create(text("waterModeRequired")));
                        }
                        visible.add(widget);
                    }
                }
                if (searching && visible.isEmpty()) continue;
                var name = text("section." + id);
                if (searching) {
                    content.row(Button.builder(text("resultGroup", text("page." + topic.id()), name),
                            b -> navigate(topic, id)).width(rowWidth).build());
                } else {
                    int resetWidth = expanded && section.controls().length > 0 ? 46 : 0;
                    var toggle = Button.builder(Component.literal(expanded ? "−  " : "+  ").append(name)
                            .withStyle(expanded ? ChatFormatting.YELLOW : ChatFormatting.WHITE), b -> {
                        remember();
                        if (!OPEN.remove(id)) OPEN.add(id);
                        rebuildContent(null);
                    }).width(resetWidth == 0 ? rowWidth : rowWidth - resetWidth - 4).build();
                    if (resetWidth > 0) content.row(toggle, new ResetButton(0, 0, resetWidth, section));
                    else content.row(toggle);
                }
                if (!expanded) continue;
                for (int i = 0; i < visible.size(); i += columns) {
                    if (columns == 2 && i + 1 < visible.size()) content.row(visible.get(i), visible.get(i + 1));
                    else content.row(visible.get(i));
                }
                if (!searching) {
                    if (id.equals("guides")) addGuideStatus();
                    if (id.equals("breaks")) link("fog","fogBasic","volumetricLight");
                    if (id.equals("beams")) link("clouds","breaks","shaftCloudContrast");
                    if (id.equals("underwater")) link("fog","beams","volumetricAbsorption");
                    if (id.equals("rain")) link("clouds","evolution","clearingSeconds");
                }
            }
        }
        if (content.children().isEmpty()) content.row(new StringWidget(rowWidth, 20, text("noResults"), font));
        content.setScrollAmount(scroll);
    }

    private static boolean matches(OptionInstance<?> option, Control control, String filter) {
        return option.toString().toLowerCase(Locale.ROOT).contains(filter)
                || control.settings().stream().anyMatch(s -> s.tomlPath().toLowerCase(Locale.ROOT).contains(filter));
    }

    private boolean applicable(Control control) {
        var setting = control.settings().getFirst();
        if (setting == Composite.WATER_V05_RIPPLES || setting == Composite.WATER_V05_CAUSTICS)
            return lastWaterMode == Composite.WATER_V05;
        if (setting == Composite.WATER_HEIGHT_CACHE || setting == Composite.HPWATER_FOAM)
            return lastWaterMode == Composite.WATER_HP;
        if (setting == Composite.WATER_GLITTER) return lastWaterMode != Composite.WATER_V05;
        if (setting == Composite.HPWATER_CAUSTIC_MODE || setting == Composite.HPWATER_RIPPLE_STRENGTH
                || setting == Composite.HPWATER_CAUSTIC_STRENGTH || setting == Composite.HPWATER_CAUSTIC_DEPTH
                || setting == Composite.HPWATER_DISPERSION) return lastWaterMode != Composite.WATER_CLASSIC;
        return true;
    }

    private void link(String topic, String section, String option) {
        Page destination = TOPICS.stream().filter(p -> p.id().equals(topic)).findFirst().orElseThrow();
        content.row(Button.builder(text("jumpTo", text("page." + topic), text(option)).withStyle(ChatFormatting.AQUA),
                b -> navigate(destination, section)).width(content.getRowWidth()).build());
    }

    @Override public void tick() {
        if (messageTicks > 0) messageTicks--;
        if (lastWaterMode != Composite.WATER_SYSTEM.value()) {
            remember();
            rebuildContent(null);
        }
        if (!guideRows.isEmpty()) updateGuideStatus();
    }

    private final class ResetButton extends Button.Plain {
        private final Section section;

        ResetButton(int x, int y, int width, Section section) {
            super(x, y, width, 20, text(section == null ? "resetAll" : "resetGroup").withStyle(ChatFormatting.GOLD),
                    b -> {}, DEFAULT_NARRATION);
            this.section = section;
            setTooltip(Tooltip.create(section == null ? text("resetAllTip")
                    : text("resetGroupTip", text("section." + section.id()))));
        }

        @Override public void onPress(InputWithModifiers input) {
            if (!(input instanceof MouseButtonEvent click && isValidClickButton(click.buttonInfo()) && click.hasShiftDown())) {
                notifyReset(text("resetBlocked").withStyle(ChatFormatting.YELLOW));
                return;
            }
            remember();
            if (section == null) CausticaConfig.resetDefaults();
            else for (var control : section.controls()) control.settings().forEach(CausticaConfig.RuntimeSetting::reset);
            rebuildContent(null);
            if (saveSettings()) {
                notifyReset((section == null ? text("resetSuccess") : text("resetGroupSuccess", text("section." + section.id())))
                        .withStyle(ChatFormatting.GREEN));
            } else {
                notifyReset(text("resetSaveFailed").withStyle(ChatFormatting.RED));
            }
        }
    }

    private boolean saveSettings() {
        try {
            CausticaConfig.save();
            return true;
        } catch (RuntimeException error) {
            LOGGER.error("Could not save Caustica settings to {}", CausticaConfig.configPath(), error);
            return false;
        }
    }

    private void notifyReset(Component notice) {
        feedback = notice;
        messageTicks = 100;
    }

    @Override public void repositionElements() {
        remember();
        super.repositionElements();
    }

    @Override public void removed() {
        remember();
        saveSettings();
        super.removed();
    }

    @Override public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    private void addGuideStatus() {
        for (RtOpticalGuideStatus.Guide guide : RtOpticalGuideStatus.Guide.values()) {
            StringWidget row = new StringWidget(content.getRowWidth(), 20, Component.empty(), font);
            guideRows.put(guide, row);
            content.row(row);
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
