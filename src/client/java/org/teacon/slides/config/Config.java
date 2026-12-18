package org.teacon.slides.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import org.apache.http.HttpHost;
import org.teacon.slides.Slideshow;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class Config {
    public static final int MAX_HOST_LENGTH = 256;
    public static final int MIN_PORT = 1024;
    public static final int MAX_PORT = 65535;
    public static final int MAX_VIEW_DISTANCE = 512;
    public static final int MIN_ASYNC_DECODE_THREADS = 1;
    public static final int MAX_ASYNC_DECODE_THREADS = 16;
    public static final int MIN_ASYNC_DECODE_MEMORY_MB = 8;
    public static final int MAX_ASYNC_DECODE_MEMORY_MB = 2048;
    public static final int MIN_MAX_TEXTURE_SIZE = 64;
    public static final int MAX_MAX_TEXTURE_SIZE = 4096;
    public static final int MIN_MAX_GIF_SIZE = 64;
    public static final int MAX_MAX_GIF_SIZE = 4096;

    private static final String PROXY_SWITCH = "proxySwitch";
    private static final String HOST = "host";
    private static final String PORT = "port";
    private static final String VIEW_DISTANCE = "slideshowViewDistance";
    private static final String ASYNC_DECODE_THREADS = "asyncDecodeThreads";
    private static final String ASYNC_DECODE_MEMORY_MB = "asyncDecodeMemoryMB";
    private static final String MAX_TEXTURE_SIZE = "maxTextureSize";
    private static final String MAX_GIF_SIZE = "maxGifSize";
    private static final Values DEFAULT_VALUES = new Values(false, "localhost", 8080, 256, 2, 128, 4096, 1024);
    private static volatile Snapshot SNAPSHOT = new Snapshot(DEFAULT_VALUES, null);
    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("slideshow.json");
    private static final ExecutorService CONFIG_IO_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "SlideShow-Config-IO");
        thread.setDaemon(true);
        return thread;
    });

    public static Values values() {
        return SNAPSHOT.values();
    }

    public static int getViewDistance() {
        return SNAPSHOT.values().viewDistance();
    }

    public static @Nullable HttpHost getPROXY() {
        return SNAPSHOT.proxy();
    }

    public static int getAsyncDecodeThreads() {
        return SNAPSHOT.values().asyncDecodeThreads();
    }

    public static int getAsyncDecodeMemoryMB() {
        return SNAPSHOT.values().asyncDecodeMemoryMB();
    }

    public static int getMaxTextureSize() {
        return SNAPSHOT.values().maxTextureSize();
    }

    public static int getMaxGifSize() {
        return SNAPSHOT.values().maxGifSize();
    }

    public static void refreshProperties() {
        Slideshow.LOGGER.info("Refreshed Slideshow mod config");
        JsonObject jsonConfig = null;
        try {
            if (Files.exists(CONFIG_PATH)) {
                jsonConfig = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            } else {
                saveToFile(SNAPSHOT.values());
            }
        } catch (Exception e) {
            Slideshow.LOGGER.warn("Failed to read configuration file, recreating defaults", e);
            saveToFile(SNAPSHOT.values());
        }
        Values values = jsonConfig == null ? SNAPSHOT.values() : parseConfig(jsonConfig, SNAPSHOT.values());
        publish(values);
        Slideshow.LOGGER.info("Multithreaded decoding loaded: threads={}, memory={}MB, maxTextureSize={}, maxGifSize={}",
                values.asyncDecodeThreads(), values.asyncDecodeMemoryMB(), values.maxTextureSize(), values.maxGifSize());
    }

    private static Values parseConfig(JsonObject jsonConfig, Values current) {
        boolean proxySwitch = current.proxySwitch();
        try {
            proxySwitch = jsonConfig.get(PROXY_SWITCH).getAsBoolean();
        } catch (Exception ignored) {
        }
        String host = current.host();
        try {
            String value = jsonConfig.get(HOST).getAsString().trim();
            if (!value.isEmpty() && value.length() <= MAX_HOST_LENGTH) {
                host = value;
            }
        } catch (Exception ignored) {
        }
        int port = current.port();
        try {
            int value = jsonConfig.get(PORT).getAsInt();
            if (value >= MIN_PORT && value <= MAX_PORT) {
                port = value;
            }
        } catch (Exception ignored) {
        }
        int viewDistance = current.viewDistance();
        try {
            int value = jsonConfig.get(VIEW_DISTANCE).getAsInt();
            if (value > 0 && value <= MAX_VIEW_DISTANCE) {
                viewDistance = value;
            }
        } catch (Exception ignored) {
        }
        int asyncDecodeThreads = current.asyncDecodeThreads();
        try {
            int value = jsonConfig.get(ASYNC_DECODE_THREADS).getAsInt();
            if (value >= MIN_ASYNC_DECODE_THREADS && value <= MAX_ASYNC_DECODE_THREADS) {
                asyncDecodeThreads = value;
            }
        } catch (Exception ignored) {
        }
        int asyncDecodeMemoryMB = current.asyncDecodeMemoryMB();
        try {
            int value = jsonConfig.get(ASYNC_DECODE_MEMORY_MB).getAsInt();
            if (value >= MIN_ASYNC_DECODE_MEMORY_MB && value <= MAX_ASYNC_DECODE_MEMORY_MB) {
                asyncDecodeMemoryMB = value;
            }
        } catch (Exception ignored) {
        }
        int maxTextureSize = current.maxTextureSize();
        try {
            int value = jsonConfig.get(MAX_TEXTURE_SIZE).getAsInt();
            if (value >= MIN_MAX_TEXTURE_SIZE && value <= MAX_MAX_TEXTURE_SIZE) {
                maxTextureSize = value;
            }
        } catch (Exception ignored) {
        }
        int maxGifSize = current.maxGifSize();
        try {
            int value = jsonConfig.get(MAX_GIF_SIZE).getAsInt();
            if (value >= MIN_MAX_GIF_SIZE && value <= MAX_MAX_GIF_SIZE) {
                maxGifSize = value;
            }
        } catch (Exception ignored) {
        }
        return new Values(proxySwitch, host, port, viewDistance, asyncDecodeThreads, asyncDecodeMemoryMB, maxTextureSize, maxGifSize);
    }

    private static void publish(Values values) {
        HttpHost proxy = null;
        if (values.proxySwitch() && !values.host().isBlank()) {
            try {
                proxy = new HttpHost(values.host(), values.port());
            } catch (IllegalArgumentException e) {
                Slideshow.LOGGER.warn("Invalid proxy configuration: {}:{}", values.host(), values.port(), e);
            }
        }
        SNAPSHOT = new Snapshot(values, proxy);
        if (proxy != null) {
            Slideshow.LOGGER.info("Proxy loaded");
            Slideshow.LOGGER.info(HOST + ": {}", values.host());
            Slideshow.LOGGER.info(PORT + ": {}", values.port());
        }
    }

    private static JsonObject buildConfigJson(Values values) {
        final JsonObject jsonConfig = new JsonObject();
        jsonConfig.addProperty(PROXY_SWITCH, values.proxySwitch());
        jsonConfig.addProperty(HOST, values.host());
        jsonConfig.addProperty(PORT, values.port());
        jsonConfig.addProperty(VIEW_DISTANCE, values.viewDistance());
        jsonConfig.addProperty(ASYNC_DECODE_THREADS, values.asyncDecodeThreads());
        jsonConfig.addProperty(ASYNC_DECODE_MEMORY_MB, values.asyncDecodeMemoryMB());
        jsonConfig.addProperty(MAX_TEXTURE_SIZE, values.maxTextureSize());
        jsonConfig.addProperty(MAX_GIF_SIZE, values.maxGifSize());
        return jsonConfig;
    }

    public static void commitAsync(boolean save, @Nullable Values newValues, Runnable onComplete) {
        CONFIG_IO_EXECUTOR.execute(() -> {
            if (save) {
                saveToFile(newValues != null ? newValues : SNAPSHOT.values());
            }
            refreshProperties();
            onComplete.run();
        });
    }

    private static void saveToFile(Values values) {
        final JsonObject jsonConfig = buildConfigJson(values);
        Path temp = null;
        try {
            Path parent = CONFIG_PATH.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
                temp = Files.createTempFile(parent, "slideshow-", ".json.tmp");
            } else {
                temp = Files.createTempFile("slideshow-", ".json.tmp");
            }
            Files.writeString(temp, PRETTY_GSON.toJson(jsonConfig), StandardCharsets.UTF_8);
            try {
                Files.move(temp, CONFIG_PATH, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, CONFIG_PATH, StandardCopyOption.REPLACE_EXISTING);
            }
            Slideshow.LOGGER.info("Wrote Slideshow mod config to file");
        } catch (IOException e) {
            Slideshow.LOGGER.error("Configuration file write exception", e);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                }
            }
        }
    }

    public record Values(boolean proxySwitch, String host, int port, int viewDistance, int asyncDecodeThreads,
                         int asyncDecodeMemoryMB, int maxTextureSize, int maxGifSize) {
        public Values {
            host = host.trim();
        }
    }

    private record Snapshot(Values values, @Nullable HttpHost proxy) {
    }
}
