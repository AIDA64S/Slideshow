package org.teacon.slides.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.apache.commons.lang3.StringUtils;
import org.teacon.slides.config.Config;
import org.teacon.slides.texture.SlideDecodeService;

import java.util.function.IntConsumer;

public final class ConfigScreen extends Screen {
    private static final int SQUARE_SIZE = 20;
    private static final int TEXT_HEIGHT = 8;
    private static final int TEXT_PADDING = 6;
    private static final int TEXT_FIELD_PADDING = 4;
    private static final int ARGB_WHITE = 0xFFFFFFFF;
    private static final int ARGB_RED = 0xFFFF0000;
    private static final int MAX_HOST_LENGTH = Config.MAX_HOST_LENGTH;
    private static final int MAX_PORT_LENGTH = 5;
    private static final int BUTTON_WIDTH = 60;
    private static final int BUTTON_HEIGHT = TEXT_HEIGHT + TEXT_PADDING;

    private static final Component CONFIG_TEXT = Component.translatable("gui.slide_show.config");
    private static final Component PROXY_SWITCH = Component.translatable("gui.slide_show.config.proxy_switch");
    private static final Component PROXY_SWITCH_ON = Component.translatable("gui.slide_show.config.proxy_switch_on");
    private static final Component PROXY_SWITCH_OFF = Component.translatable("gui.slide_show.config.proxy_switch_off");
    private static final Component CONFIG_HOST = Component.translatable("gui.slide_show.config.host");
    private static final Component CONFIG_PORT = Component.translatable("gui.slide_show.config.port");
    private static final Component CONFIG_VIEW_DISTANCE = Component.translatable("gui.slide_show.config.view_distance");
    private static final Component CONFIG_ASYNC_THREADS = Component.translatable("gui.slide_show.config.async_decode_threads");
    private static final Component CONFIG_ASYNC_MEMORY = Component.translatable("gui.slide_show.config.async_decode_memory");
    private static final Component CONFIG_MAX_TEXTURE_SIZE = Component.translatable("gui.slide_show.config.max_texture_size");
    private static final Component CONFIG_MAX_GIF_SIZE = Component.translatable("gui.slide_show.config.max_gif_size");

    private final Screen parent;
    private boolean proxySwitch;
    private String host;
    private int port;
    private int viewDistance;
    private int asyncDecodeThreads;
    private int asyncDecodeMemoryMB;
    private int maxTextureSize;
    private int maxGifSize;
    private boolean isChanged;

    public ConfigScreen(Screen parent) {
        super(Component.literal(""));
        this.parent = parent;
        Config.Values values = Config.values();
        this.proxySwitch = values.proxySwitch();
        this.host = values.host();
        this.port = values.port();
        this.viewDistance = values.viewDistance();
        this.asyncDecodeThreads = values.asyncDecodeThreads();
        this.asyncDecodeMemoryMB = values.asyncDecodeMemoryMB();
        this.maxTextureSize = values.maxTextureSize();
        this.maxGifSize = values.maxGifSize();
        this.isChanged = false;
    }

    private static int rowY(int row) {
        return (SQUARE_SIZE + TEXT_FIELD_PADDING) * row + SQUARE_SIZE;
    }

    @Override
    protected void init() {
        addRenderableWidget(createToggleButton());
        addRenderableWidget(createHostField());
        addRenderableWidget(createIntegerField(3, CONFIG_PORT, this.port, "8080", MAX_PORT_LENGTH, Config.MIN_PORT, Config.MAX_PORT, value -> this.port = value));
        addRenderableWidget(createIntegerField(4, CONFIG_VIEW_DISTANCE, this.viewDistance, "256", 3, 1, Config.MAX_VIEW_DISTANCE, value -> this.viewDistance = value));
        addRenderableWidget(createIntegerField(5, CONFIG_ASYNC_THREADS, this.asyncDecodeThreads, "2", 2, Config.MIN_ASYNC_DECODE_THREADS, Config.MAX_ASYNC_DECODE_THREADS, value -> this.asyncDecodeThreads = value));
        addRenderableWidget(createIntegerField(6, CONFIG_ASYNC_MEMORY, this.asyncDecodeMemoryMB, "128", 4, Config.MIN_ASYNC_DECODE_MEMORY_MB, Config.MAX_ASYNC_DECODE_MEMORY_MB, value -> this.asyncDecodeMemoryMB = value));
        addRenderableWidget(createIntegerField(7, CONFIG_MAX_TEXTURE_SIZE, this.maxTextureSize, "4096", 4, Config.MIN_MAX_TEXTURE_SIZE, Config.MAX_MAX_TEXTURE_SIZE, value -> this.maxTextureSize = value));
        addRenderableWidget(createIntegerField(8, CONFIG_MAX_GIF_SIZE, this.maxGifSize, "1024", 4, Config.MIN_MAX_GIF_SIZE, Config.MAX_MAX_GIF_SIZE, value -> this.maxGifSize = value));
    }

    private Button createToggleButton() {
        return Button.builder(this.proxySwitch ? PROXY_SWITCH_ON : PROXY_SWITCH_OFF, button -> {
            this.proxySwitch = !this.proxySwitch;
            button.setMessage(this.proxySwitch ? PROXY_SWITCH_ON : PROXY_SWITCH_OFF);
            this.isChanged = true;
        }).pos(this.width - SQUARE_SIZE - BUTTON_WIDTH, rowY(1)).size(BUTTON_WIDTH, BUTTON_HEIGHT).build();
    }

    private EditBox createHostField() {
        final EditBox field = new EditBox(this.font, width - (SQUARE_SIZE * 10) - BUTTON_WIDTH, rowY(2), BUTTON_WIDTH - TEXT_PADDING + (SQUARE_SIZE * 9), SQUARE_SIZE, CONFIG_HOST);
        field.setValue(this.host);
        field.setResponder(text -> {
            field.setSuggestion(StringUtils.isEmpty(text) ? "localhost" : "");
            if (StringUtils.isNotBlank(text) && text.length() <= MAX_HOST_LENGTH) {
                this.host = text;
                field.setTextColor(ARGB_WHITE);
                this.isChanged = true;
            } else {
                field.setTextColor(ARGB_RED);
            }
        });
        return field;
    }

    private EditBox createIntegerField(int row, Component title, int initialValue, String suggestion, int maxLength, int minValue, int maxValue, IntConsumer setter) {
        final EditBox field = new EditBox(this.font, width - (SQUARE_SIZE * 10) - BUTTON_WIDTH, rowY(row), BUTTON_WIDTH - TEXT_PADDING + (SQUARE_SIZE * 9), SQUARE_SIZE, title);
        field.setValue(String.valueOf(initialValue));
        field.setResponder(text -> {
            field.setSuggestion(StringUtils.isEmpty(text) ? suggestion : "");
            try {
                if (text.length() <= maxLength) {
                    int value = Integer.parseInt(text);
                    if (value >= minValue && value <= maxValue) {
                        setter.accept(value);
                        field.setTextColor(ARGB_WHITE);
                        this.isChanged = true;
                        return;
                    }
                }
            } catch (NumberFormatException ignored) {
            }
            field.setTextColor(ARGB_RED);
        });
        return field;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui) {
        gui.text(this.font, CONFIG_TEXT, (this.width - this.font.width(CONFIG_TEXT)) / 2, TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, PROXY_SWITCH, SQUARE_SIZE, rowY(1) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_HOST, SQUARE_SIZE, rowY(2) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_PORT, SQUARE_SIZE, rowY(3) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_VIEW_DISTANCE, SQUARE_SIZE, rowY(4) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_ASYNC_THREADS, SQUARE_SIZE, rowY(5) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_ASYNC_MEMORY, SQUARE_SIZE, rowY(6) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_MAX_TEXTURE_SIZE, SQUARE_SIZE, rowY(7) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_MAX_GIF_SIZE, SQUARE_SIZE, rowY(8) + TEXT_PADDING, ARGB_WHITE, true);
        super.extractRenderState(gui);
    }

    @Override
    public void onClose() {
        this.minecraft.setScreenAndShow(parent);
        Config.Values values = this.isChanged ? new Config.Values(this.proxySwitch, this.host, this.port, this.viewDistance, this.asyncDecodeThreads, this.asyncDecodeMemoryMB, this.maxTextureSize, this.maxGifSize) : null;
        Config.commitAsync(this.isChanged, values, SlideDecodeService::onConfigChanged);
    }
}
