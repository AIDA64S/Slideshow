package org.teacon.slides.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.apache.commons.lang3.StringUtils;
import org.teacon.slides.config.Config;
import org.teacon.slides.texture.SlideDecodeService;

public final class ConfigScreen extends Screen {
    private final Screen parent;

    private static final int SQUARE_SIZE = 20;
    private static final int TEXT_HEIGHT = 8;
    private static final int TEXT_PADDING = 6;
    private static final int TEXT_FIELD_PADDING = 4;
    private static final int ARGB_WHITE = 0xFFFFFFFF;
    private static final int ARGB_RED = 0xFFFF0000;
    private static final int MAX_HOST_LENGTH = 256;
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
    private static final Component ASYNC_DECODE = Component.translatable("gui.slide_show.config.async_decode");
    private static final Component ASYNC_DECODE_ON = Component.translatable("gui.slide_show.config.async_decode_on");
    private static final Component ASYNC_DECODE_OFF = Component.translatable("gui.slide_show.config.async_decode_off");
    private static final Component CONFIG_ASYNC_THREADS = Component.translatable("gui.slide_show.config.async_decode_threads");
    private static final Component CONFIG_ASYNC_MEMORY = Component.translatable("gui.slide_show.config.async_decode_memory");
    private static final Component CONFIG_ASYNC_THRESHOLD = Component.translatable("gui.slide_show.config.async_decode_threshold");
    private static final Component CONFIG_MAX_TEXTURE_SIZE = Component.translatable("gui.slide_show.config.max_texture_size");
    private static final Component GPU_MIPMAP = Component.translatable("gui.slide_show.config.gpu_mipmap");
    private static final Component GPU_MIPMAP_ON = Component.translatable("gui.slide_show.config.gpu_mipmap_on");
    private static final Component GPU_MIPMAP_OFF = Component.translatable("gui.slide_show.config.gpu_mipmap_off");

    private boolean proxySwitch;
    private String host;
    private int port;
    private int viewDistance;
    private boolean asyncDecode;
    private int asyncDecodeThreads;
    private int asyncDecodeMemoryMB;
    private int asyncDecodeThresholdPixels;
    private int maxTextureSize;
    private boolean gpuMipmapGeneration;
    private boolean isChanged;

    public ConfigScreen(Screen parent) {
        super(Component.literal(""));
        this.parent = parent;
        this.proxySwitch = Config.isProxySwitch();
        this.host = Config.getHost();
        this.port = Config.getPort();
        this.viewDistance = Config.getViewDistance();
        this.asyncDecode = Config.isAsyncDecodeEnabled();
        this.asyncDecodeThreads = Config.getAsyncDecodeThreads();
        this.asyncDecodeMemoryMB = Config.getAsyncDecodeMemoryMB();
        this.asyncDecodeThresholdPixels = Config.getAsyncDecodeThresholdPixels();
        this.maxTextureSize = Config.getMaxTextureSize();
        this.gpuMipmapGeneration = Config.isGpuMipmapGenerationEnabled();
        this.isChanged = false;
    }

    private static int rowY(int row) {
        return (SQUARE_SIZE + TEXT_FIELD_PADDING) * row + SQUARE_SIZE;
    }

    @Override
    protected void init() {
        final Button buttonProxySwitch = Button.builder(this.proxySwitch ? PROXY_SWITCH_ON : PROXY_SWITCH_OFF, button -> {
            this.proxySwitch = !this.proxySwitch;
            button.setMessage(this.proxySwitch ? PROXY_SWITCH_ON : PROXY_SWITCH_OFF);
            this.isChanged = true;
        }).pos(this.width - SQUARE_SIZE - BUTTON_WIDTH, rowY(1)).size(BUTTON_WIDTH, BUTTON_HEIGHT).build();

        final EditBox textFieldHost = new EditBox(this.font, width - (SQUARE_SIZE * 10) - BUTTON_WIDTH, rowY(2), BUTTON_WIDTH - TEXT_PADDING + (SQUARE_SIZE * 9), SQUARE_SIZE, CONFIG_HOST);
        textFieldHost.setValue(this.host);
        textFieldHost.setResponder(text -> {
            if (StringUtils.isEmpty(text)) {
                textFieldHost.setSuggestion("localhost");
            } else {
                textFieldHost.setSuggestion("");
            }
            if (StringUtils.isNotBlank(text) && text.length() <= MAX_HOST_LENGTH) {
                this.host = text;
                textFieldHost.setTextColor(ARGB_WHITE);
                this.isChanged = true;
            } else {
                textFieldHost.setTextColor(ARGB_RED);
            }
        });

        final EditBox textFieldPort = new EditBox(this.font, width - (SQUARE_SIZE * 10) - BUTTON_WIDTH, rowY(3), BUTTON_WIDTH - TEXT_PADDING + (SQUARE_SIZE * 9), SQUARE_SIZE, CONFIG_PORT);
        textFieldPort.setValue(String.valueOf(this.port));
        textFieldPort.setResponder(text -> {
            if (StringUtils.isEmpty(text)) {
                textFieldPort.setSuggestion("8080");
            } else {
                textFieldPort.setSuggestion("");
            }
            try {
                if (text.length() >= 4 && text.length() <= MAX_PORT_LENGTH) {
                    final int temp = Integer.parseInt(text);
                    if (temp >= 1024 && temp <= 65535) {
                        this.port = temp;
                        textFieldPort.setTextColor(ARGB_WHITE);
                        this.isChanged = true;
                    } else {
                        textFieldPort.setTextColor(ARGB_RED);
                    }
                } else {
                    textFieldPort.setTextColor(ARGB_RED);
                }
            } catch (Exception ignored) {
                textFieldPort.setTextColor(ARGB_RED);
            }
        });

        final EditBox sliderViewDistance = new EditBox(this.font, width - (SQUARE_SIZE * 10) - BUTTON_WIDTH, rowY(4), BUTTON_WIDTH - TEXT_PADDING + (SQUARE_SIZE * 9), SQUARE_SIZE, CONFIG_VIEW_DISTANCE);
        sliderViewDistance.setValue(String.valueOf(this.viewDistance));
        sliderViewDistance.setResponder(text -> {
            if (StringUtils.isEmpty(text)) {
                sliderViewDistance.setSuggestion("256");
            } else {
                sliderViewDistance.setSuggestion("");
            }
            try {
                if (text.length() <= 3) {
                    final int temp = Integer.parseInt(text);
                    if (temp > 0 && temp <= Config.MAX_VIEW_DISTANCE) {
                        this.viewDistance = temp;
                        sliderViewDistance.setTextColor(ARGB_WHITE);
                        this.isChanged = true;
                    } else {
                        sliderViewDistance.setTextColor(ARGB_RED);
                    }
                } else {
                    sliderViewDistance.setTextColor(ARGB_RED);
                }
            } catch (Exception e) {
                sliderViewDistance.setTextColor(ARGB_RED);
            }
        });

        final Button buttonAsyncDecode = Button.builder(this.asyncDecode ? ASYNC_DECODE_ON : ASYNC_DECODE_OFF, button -> {
            this.asyncDecode = !this.asyncDecode;
            button.setMessage(this.asyncDecode ? ASYNC_DECODE_ON : ASYNC_DECODE_OFF);
            this.isChanged = true;
        }).pos(this.width - SQUARE_SIZE - BUTTON_WIDTH, rowY(5)).size(BUTTON_WIDTH, BUTTON_HEIGHT).build();

        final EditBox textFieldThreads = new EditBox(this.font, width - (SQUARE_SIZE * 10) - BUTTON_WIDTH, rowY(6), BUTTON_WIDTH - TEXT_PADDING + (SQUARE_SIZE * 9), SQUARE_SIZE, CONFIG_ASYNC_THREADS);
        textFieldThreads.setValue(String.valueOf(this.asyncDecodeThreads));
        textFieldThreads.setResponder(text -> {
            if (StringUtils.isEmpty(text)) {
                textFieldThreads.setSuggestion("2");
            } else {
                textFieldThreads.setSuggestion("");
            }
            try {
                if (text.length() <= 2) {
                    final int temp = Integer.parseInt(text);
                    if (temp >= Config.MIN_ASYNC_DECODE_THREADS && temp <= Config.MAX_ASYNC_DECODE_THREADS) {
                        this.asyncDecodeThreads = temp;
                        textFieldThreads.setTextColor(ARGB_WHITE);
                        this.isChanged = true;
                    } else {
                        textFieldThreads.setTextColor(ARGB_RED);
                    }
                } else {
                    textFieldThreads.setTextColor(ARGB_RED);
                }
            } catch (Exception e) {
                textFieldThreads.setTextColor(ARGB_RED);
            }
        });

        final EditBox textFieldMemory = new EditBox(this.font, width - (SQUARE_SIZE * 10) - BUTTON_WIDTH, rowY(7), BUTTON_WIDTH - TEXT_PADDING + (SQUARE_SIZE * 9), SQUARE_SIZE, CONFIG_ASYNC_MEMORY);
        textFieldMemory.setValue(String.valueOf(this.asyncDecodeMemoryMB));
        textFieldMemory.setResponder(text -> {
            if (StringUtils.isEmpty(text)) {
                textFieldMemory.setSuggestion("128");
            } else {
                textFieldMemory.setSuggestion("");
            }
            try {
                if (text.length() <= 4) {
                    final int temp = Integer.parseInt(text);
                    if (temp >= Config.MIN_ASYNC_DECODE_MEMORY_MB && temp <= Config.MAX_ASYNC_DECODE_MEMORY_MB) {
                        this.asyncDecodeMemoryMB = temp;
                        textFieldMemory.setTextColor(ARGB_WHITE);
                        this.isChanged = true;
                    } else {
                        textFieldMemory.setTextColor(ARGB_RED);
                    }
                } else {
                    textFieldMemory.setTextColor(ARGB_RED);
                }
            } catch (Exception e) {
                textFieldMemory.setTextColor(ARGB_RED);
            }
        });

        final EditBox textFieldThreshold = new EditBox(this.font, width - (SQUARE_SIZE * 10) - BUTTON_WIDTH, rowY(8), BUTTON_WIDTH - TEXT_PADDING + (SQUARE_SIZE * 9), SQUARE_SIZE, CONFIG_ASYNC_THRESHOLD);
        textFieldThreshold.setValue(String.valueOf(this.asyncDecodeThresholdPixels));
        textFieldThreshold.setResponder(text -> {
            if (StringUtils.isEmpty(text)) {
                textFieldThreshold.setSuggestion("262144");
            } else {
                textFieldThreshold.setSuggestion("");
            }
            try {
                if (text.length() <= 8) {
                    final int temp = Integer.parseInt(text);
                    if (temp >= 0 && temp <= Config.MAX_ASYNC_DECODE_THRESHOLD_PIXELS) {
                        this.asyncDecodeThresholdPixels = temp;
                        textFieldThreshold.setTextColor(ARGB_WHITE);
                        this.isChanged = true;
                    } else {
                        textFieldThreshold.setTextColor(ARGB_RED);
                    }
                } else {
                    textFieldThreshold.setTextColor(ARGB_RED);
                }
            } catch (Exception e) {
                textFieldThreshold.setTextColor(ARGB_RED);
            }
        });

        final EditBox textFieldMaxTextureSize = new EditBox(this.font, width - (SQUARE_SIZE * 10) - BUTTON_WIDTH, rowY(9), BUTTON_WIDTH - TEXT_PADDING + (SQUARE_SIZE * 9), SQUARE_SIZE, CONFIG_MAX_TEXTURE_SIZE);
        textFieldMaxTextureSize.setValue(String.valueOf(this.maxTextureSize));
        textFieldMaxTextureSize.setResponder(text -> {
            if (StringUtils.isEmpty(text)) {
                textFieldMaxTextureSize.setSuggestion("4096");
            } else {
                textFieldMaxTextureSize.setSuggestion("");
            }
            try {
                if (text.length() <= 4) {
                    final int temp = Integer.parseInt(text);
                    if (temp >= Config.MIN_MAX_TEXTURE_SIZE && temp <= Config.MAX_MAX_TEXTURE_SIZE) {
                        this.maxTextureSize = temp;
                        textFieldMaxTextureSize.setTextColor(ARGB_WHITE);
                        this.isChanged = true;
                    } else {
                        textFieldMaxTextureSize.setTextColor(ARGB_RED);
                    }
                } else {
                    textFieldMaxTextureSize.setTextColor(ARGB_RED);
                }
            } catch (Exception e) {
                textFieldMaxTextureSize.setTextColor(ARGB_RED);
            }
        });

        final Button buttonGpuMipmap = Button.builder(this.gpuMipmapGeneration ? GPU_MIPMAP_ON : GPU_MIPMAP_OFF, button -> {
            this.gpuMipmapGeneration = !this.gpuMipmapGeneration;
            button.setMessage(this.gpuMipmapGeneration ? GPU_MIPMAP_ON : GPU_MIPMAP_OFF);
            this.isChanged = true;
        }).pos(this.width - SQUARE_SIZE - BUTTON_WIDTH, rowY(10)).size(BUTTON_WIDTH, BUTTON_HEIGHT).build();

        addRenderableWidget(buttonProxySwitch);
        addRenderableWidget(textFieldHost);
        addRenderableWidget(textFieldPort);
        addRenderableWidget(sliderViewDistance);
        addRenderableWidget(buttonAsyncDecode);
        addRenderableWidget(textFieldThreads);
        addRenderableWidget(textFieldMemory);
        addRenderableWidget(textFieldThreshold);
        addRenderableWidget(textFieldMaxTextureSize);
        addRenderableWidget(buttonGpuMipmap);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor gui) {
        gui.text(this.font, CONFIG_TEXT, (this.width - this.font.width(CONFIG_TEXT)) / 2, TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, PROXY_SWITCH, SQUARE_SIZE, rowY(1) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_HOST, SQUARE_SIZE, rowY(2) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_PORT, SQUARE_SIZE, rowY(3) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_VIEW_DISTANCE, SQUARE_SIZE, rowY(4) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, ASYNC_DECODE, SQUARE_SIZE, rowY(5) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_ASYNC_THREADS, SQUARE_SIZE, rowY(6) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_ASYNC_MEMORY, SQUARE_SIZE, rowY(7) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_ASYNC_THRESHOLD, SQUARE_SIZE, rowY(8) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, CONFIG_MAX_TEXTURE_SIZE, SQUARE_SIZE, rowY(9) + TEXT_PADDING, ARGB_WHITE, true);
        gui.text(this.font, GPU_MIPMAP, SQUARE_SIZE, rowY(10) + TEXT_PADDING, ARGB_WHITE, true);
        super.extractRenderState(gui);
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreenAndShow(parent);
            if (this.isChanged) {
                Config.setProxySwitch(this.proxySwitch);
                Config.setHost(this.host);
                Config.setPort(this.port);
                Config.setViewDistance(this.viewDistance);
                Config.setAsyncDecodeEnabled(this.asyncDecode);
                Config.setAsyncDecodeThreads(this.asyncDecodeThreads);
                Config.setAsyncDecodeMemoryMB(this.asyncDecodeMemoryMB);
                Config.setAsyncDecodeThresholdPixels(this.asyncDecodeThresholdPixels);
                Config.setMaxTextureSize(this.maxTextureSize);
                Config.setGpuMipmapGenerationEnabled(this.gpuMipmapGeneration);
                Config.saveToFile();
            }
            Config.refreshProperties();
            SlideDecodeService.onConfigChanged();
        }
    }
}
