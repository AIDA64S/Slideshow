package org.teacon.slides.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import org.apache.http.HttpHost;
import org.teacon.slides.Slideshow;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class Config {
    private static volatile boolean proxySwitch = false;
    private static volatile String host = "localhost";
    private static volatile int port = 8080;
    private static volatile int viewDistance = 256;
    private static volatile boolean asyncDecode = false;
    private static volatile int asyncDecodeThreads = 2;
    private static volatile int asyncDecodeMemoryMB = 128;
    private static volatile int asyncDecodeThresholdPixels = 512 * 512;
    private static volatile int maxTextureSize = 4096;
    private static volatile boolean gpuMipmapGeneration = false;
    private static volatile HttpHost PROXY;

    private static final String PROXY_SWITCH = "proxySwitch";
    private static final String HOST = "host";
    private static final String PORT = "port";
    private static final String VIEW_DISTANCE = "slideshowViewDistance";
    private static final String ASYNC_DECODE = "asyncDecode";
    private static final String ASYNC_DECODE_THREADS = "asyncDecodeThreads";
    private static final String ASYNC_DECODE_MEMORY_MB = "asyncDecodeMemoryMB";
    private static final String ASYNC_DECODE_THRESHOLD_PIXELS = "asyncDecodeThresholdPixels";
    private static final String MAX_TEXTURE_SIZE = "maxTextureSize";
    private static final String GPU_MIPMAP_GENERATION = "gpuMipmapGeneration";

    public static final int MAX_HOST_LENGTH = 256;
    public static final int MIN_PORT = 1024;
    public static final int MAX_PORT = 65535;
    public static final int MAX_VIEW_DISTANCE = 512;
    public static final int MIN_ASYNC_DECODE_THREADS = 1;
    public static final int MAX_ASYNC_DECODE_THREADS = 16;
    public static final int MIN_ASYNC_DECODE_MEMORY_MB = 8;
    public static final int MAX_ASYNC_DECODE_MEMORY_MB = 2048;
    public static final int MAX_ASYNC_DECODE_THRESHOLD_PIXELS = 4096 * 4096;
    public static final int MIN_MAX_TEXTURE_SIZE = 64;
    public static final int MAX_MAX_TEXTURE_SIZE = 4096;

    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = Minecraft.getInstance().gameDirectory.toPath()
            .resolve("config").resolve("slideshow.json");

    public static boolean isProxySwitch() {
        return proxySwitch;
    }

    public static int getViewDistance() {
        return viewDistance;
    }

    public static String getHost() {
        return host;
    }

    public static int getPort() {
        return port;
    }

    public static HttpHost getPROXY() {
        return PROXY;
    }

    public static boolean isAsyncDecodeEnabled() {
        return asyncDecode;
    }

    public static int getAsyncDecodeThreads() {
        return asyncDecodeThreads;
    }

    public static int getAsyncDecodeMemoryMB() {
        return asyncDecodeMemoryMB;
    }

    public static int getAsyncDecodeThresholdPixels() {
        return asyncDecodeThresholdPixels;
    }

    public static int getMaxTextureSize() {
        return maxTextureSize;
    }

    public static boolean isGpuMipmapGenerationEnabled() {
        return gpuMipmapGeneration;
    }

    public static void setProxySwitch(boolean proxySwitch) {
        Config.proxySwitch = proxySwitch;
    }

    public static void setHost(String host) {
        Config.host = host.trim();
    }

    public static void setPort(int port) {
        Config.port = port;
    }

    public static void setViewDistance(int viewDistance) {
        Config.viewDistance = viewDistance;
    }

    public static void setAsyncDecodeEnabled(boolean asyncDecode) {
        Config.asyncDecode = asyncDecode;
    }

    public static void setAsyncDecodeThreads(int asyncDecodeThreads) {
        Config.asyncDecodeThreads = asyncDecodeThreads;
    }

    public static void setAsyncDecodeMemoryMB(int asyncDecodeMemoryMB) {
        Config.asyncDecodeMemoryMB = asyncDecodeMemoryMB;
    }

    public static void setAsyncDecodeThresholdPixels(int asyncDecodeThresholdPixels) {
        Config.asyncDecodeThresholdPixels = asyncDecodeThresholdPixels;
    }

    public static void setMaxTextureSize(int maxTextureSize) {
        Config.maxTextureSize = maxTextureSize;
    }

    public static void setGpuMipmapGenerationEnabled(boolean gpuMipmapGeneration) {
        Config.gpuMipmapGeneration = gpuMipmapGeneration;
    }

    public static void refreshProperties() {
        Slideshow.LOGGER.info("Refreshed Slideshow mod config");
        JsonObject jsonConfig = null;
        try {
            if (Files.exists(CONFIG_PATH)) {
                jsonConfig = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8))
                        .getAsJsonObject();
            } else {
                saveToFile();
            }
        } catch (Exception e) {
            Slideshow.LOGGER.warn("Failed to read configuration file, recreating defaults", e);
            saveToFile();
        }
        if (jsonConfig != null) {
            applyConfig(jsonConfig);
        }
        updateProxy();
        if (asyncDecode) {
            Slideshow.LOGGER.info("Experimental multithreaded decoding loaded: threads={}, memory={}MB, threshold={}px, maxTextureSize={}",
                    asyncDecodeThreads, asyncDecodeMemoryMB, asyncDecodeThresholdPixels, maxTextureSize);
        }
        if (gpuMipmapGeneration) {
            Slideshow.LOGGER.info("Experimental GPU mipmap generation enabled");
        }
    }

    private static void applyConfig(JsonObject jsonConfig) {
        try {
            proxySwitch = jsonConfig.get(PROXY_SWITCH).getAsBoolean();
        } catch (Exception ignored) {
        }
        try {
            String value = jsonConfig.get(HOST).getAsString().trim();
            if (!value.isEmpty() && value.length() <= MAX_HOST_LENGTH) {
                host = value;
            }
        } catch (Exception ignored) {
        }
        try {
            int value = jsonConfig.get(PORT).getAsInt();
            if (value >= MIN_PORT && value <= MAX_PORT) {
                port = value;
            }
        } catch (Exception ignored) {
        }
        try {
            int value = jsonConfig.get(VIEW_DISTANCE).getAsInt();
            if (value > 0 && value <= MAX_VIEW_DISTANCE) {
                viewDistance = value;
            }
        } catch (Exception ignored) {
        }
        try {
            asyncDecode = jsonConfig.get(ASYNC_DECODE).getAsBoolean();
        } catch (Exception ignored) {
        }
        try {
            int value = jsonConfig.get(ASYNC_DECODE_THREADS).getAsInt();
            if (value >= MIN_ASYNC_DECODE_THREADS && value <= MAX_ASYNC_DECODE_THREADS) {
                asyncDecodeThreads = value;
            }
        } catch (Exception ignored) {
        }
        try {
            int value = jsonConfig.get(ASYNC_DECODE_MEMORY_MB).getAsInt();
            if (value >= MIN_ASYNC_DECODE_MEMORY_MB && value <= MAX_ASYNC_DECODE_MEMORY_MB) {
                asyncDecodeMemoryMB = value;
            }
        } catch (Exception ignored) {
        }
        try {
            int value = jsonConfig.get(ASYNC_DECODE_THRESHOLD_PIXELS).getAsInt();
            if (value >= 0 && value <= MAX_ASYNC_DECODE_THRESHOLD_PIXELS) {
                asyncDecodeThresholdPixels = value;
            }
        } catch (Exception ignored) {
        }
        try {
            int value = jsonConfig.get(MAX_TEXTURE_SIZE).getAsInt();
            if (value >= MIN_MAX_TEXTURE_SIZE && value <= MAX_MAX_TEXTURE_SIZE) {
                maxTextureSize = value;
            }
        } catch (Exception ignored) {
        }
        try {
            gpuMipmapGeneration = jsonConfig.get(GPU_MIPMAP_GENERATION).getAsBoolean();
        } catch (Exception ignored) {
        }
    }

    private static void updateProxy() {
        if (!proxySwitch || host == null || host.isBlank()) {
            PROXY = null;
            return;
        }
        try {
            PROXY = new HttpHost(host, port);
            Slideshow.LOGGER.info("Proxy loaded");
            Slideshow.LOGGER.info(HOST + ": {}", host);
            Slideshow.LOGGER.info(PORT + ": {}", port);
        } catch (IllegalArgumentException e) {
            PROXY = null;
            Slideshow.LOGGER.warn("Invalid proxy configuration: {}:{}", host, port, e);
        }
    }

    private static JsonObject buildConfigJson() {
        final JsonObject jsonConfig = new JsonObject();
        jsonConfig.addProperty(PROXY_SWITCH, proxySwitch);
        jsonConfig.addProperty(HOST, host);
        jsonConfig.addProperty(PORT, port);
        jsonConfig.addProperty(VIEW_DISTANCE, viewDistance);
        jsonConfig.addProperty(ASYNC_DECODE, asyncDecode);
        jsonConfig.addProperty(ASYNC_DECODE_THREADS, asyncDecodeThreads);
        jsonConfig.addProperty(ASYNC_DECODE_MEMORY_MB, asyncDecodeMemoryMB);
        jsonConfig.addProperty(ASYNC_DECODE_THRESHOLD_PIXELS, asyncDecodeThresholdPixels);
        jsonConfig.addProperty(MAX_TEXTURE_SIZE, maxTextureSize);
        jsonConfig.addProperty(GPU_MIPMAP_GENERATION, gpuMipmapGeneration);
        return jsonConfig;
    }

    public static void saveToFile() {
        final JsonObject jsonConfig = buildConfigJson();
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
}
