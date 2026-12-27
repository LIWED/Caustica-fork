package dev.comfyfluffy.caustica.client;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.network.chat.Component;

/** A scrollable pane of native option controls, without OptionsList's fixed 310 px rows. */
final class RtSettingsList extends ContainerObjectSelectionList<RtSettingsList.Row> {
    static final int ROW = 24;

    RtSettingsList(Minecraft client, int x, int top, int width, int height) {
        super(client, width, height, top, ROW);
        centerListVertically = false;
        setX(x);
    }

    @Override public int getRowWidth() { return getWidth() - 20; }
    @Override protected int scrollBarX() { return getX() + getWidth() - 7; }

    void row(AbstractWidget... widgets) {
        addEntry(new Row(List.of(widgets)));
    }

    void reveal(int index) {
        if (getRowTop(index) < getY() || getRowBottom(index) > getY() + getHeight())
            scrollToEntry(children().get(index));
    }

    void flush() {
        for (Row entry : children()) {
            for (var widget : entry.children()) {
                if (widget instanceof OptionInstance.OptionInstanceSliderButton<?> slider) slider.applyUnsavedValue();
            }
        }
    }

    void clearRows() {
        setFocused(null);
        setSelected(null);
        clearEntries();
        setScrollAmount(0);
    }

    static final class Row extends ContainerObjectSelectionList.Entry<Row> {
        private final List<AbstractWidget> widgets;

        Row(List<AbstractWidget> widgets) { this.widgets = widgets; }
        @Override public List<AbstractWidget> children() { return widgets; }
        @Override public List<AbstractWidget> narratables() { return widgets; }

        @Override
        public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered, float delta) {
            int x = getX();
            for (var widget : widgets) {
                widget.setPosition(x, getY() + (getHeight() - widget.getHeight()) / 2);
                widget.extractRenderState(graphics, mouseX, mouseY, delta);
                x += widget.getWidth() + 4;
            }
        }
    }
}
