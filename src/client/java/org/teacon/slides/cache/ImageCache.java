package org.teacon.slides.cache;

import org.apache.http.HttpHeaders;
import org.apache.http.HttpHost;
import org.apache.http.client.ClientProtocolException;
import org.apache.http.client.cache.CacheResponseStatus;
import org.apache.http.client.cache.HttpCacheContext;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.cache.CacheConfig;
import org.apache.http.impl.client.cache.CachingHttpClients;
import org.teacon.slides.Slideshow;
import org.teacon.slides.config.Config;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public final class ImageCache {
    private static final Path LOCAL_CACHE_PATH = Paths.get("slideshow");
    private static final long MAX_CACHE_OBJECT_SIZE = 128L * 1024 * 1024;
    private static final long MAX_CACHE_SIZE = 512L * 1024 * 1024;
    private static final long MAX_PREALLOCATED_BYTES = 16L * 1024 * 1024;
    private static final int IO_THREADS = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors()));
    private static final CacheConfig CONFIG =
            CacheConfig.custom().setMaxObjectSize(MAX_CACHE_OBJECT_SIZE).setSharedCache(false).build();
    private static final String DEFAULT_REFERER = "https://github.com/AIDA64S/Slideshow";
    private static final String DEFAULT_USER_AGENT = "Mozilla/5.0 (Windows NT 6.1; WOW64) AppleWebKit/537.11 (KHTML, " +
            "like Gecko) Chrome/23.0.1271.95 Safari/537.11";

    private static volatile @Nullable ImageCache sInstance;
    private static final AtomicInteger THREAD_INDEX = new AtomicInteger();
    private static volatile @Nullable String sAcceptHeader;

    private static final class Backend {
        final Path dir;
        final CacheStorage storage;
        @Nullable CloseableHttpClient client;
        @Nullable HttpHost proxy;
        final List<CloseableHttpClient> retiredClients = new ArrayList<>();

        Backend(Path dir, CacheStorage storage) {
            this.dir = dir;
            this.storage = storage;
        }

        void closeRetiredClients() {
            for (var retired : this.retiredClients) {
                try {
                    retired.close();
                } catch (IOException e) {
                    Slideshow.LOGGER.debug("Failed to close retired HTTP client.", e);
                }
            }
            this.retiredClients.clear();
        }
    }

    private final ExecutorService ioExecutor;
    private final CompletableFuture<Backend> backendFuture;

    public static ImageCache getInstance() {
        var result = sInstance;
        if (result == null) {
            synchronized (ImageCache.class) {
                result = sInstance;
                if (result == null) {
                    sInstance = (result = new ImageCache(LOCAL_CACHE_PATH));
                }
            }
        }
        return result;
    }

    public static void shutdown() {
        var instance = sInstance;
        if (instance != null) {
            sInstance = null;
            instance.close();
        }
    }

    private ImageCache(Path dir) {
        this.ioExecutor = Executors.newFixedThreadPool(IO_THREADS, runnable -> {
            var thread = new Thread(runnable, "SlideShow-IO-" + THREAD_INDEX.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        this.backendFuture = CompletableFuture.supplyAsync(() -> createBackend(dir), this.ioExecutor);
    }

    private Backend createBackend(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new CompletionException(e);
        }
        return new Backend(dir, new CacheStorage(dir, this.ioExecutor, MAX_CACHE_SIZE));
    }

    private CloseableHttpClient clientFor(Backend backend) throws IOException {
        HttpHost desiredProxy = Config.isProxySwitch() ? Config.getPROXY() : null;
        synchronized (backend) {
            if (backend.client == null || !Objects.equals(backend.proxy, desiredProxy)) {
                var builder = CachingHttpClients.custom()
                        .setCacheConfig(CONFIG)
                        .setHttpCacheStorage(backend.storage)
                        .setResourceFactory(new CacheResourceFactory(backend.dir));
                if (desiredProxy != null) {
                    builder.setProxy(desiredProxy);
                }
                var oldClient = backend.client;
                backend.client = builder.build();
                backend.proxy = desiredProxy;
                if (oldClient != null) {
                    backend.retiredClients.add(oldClient);
                }
            }
            return backend.client;
        }
    }

    @Nonnull
    public CompletableFuture<byte[]> getResource(@Nonnull URI location) {
        return this.backendFuture.thenApplyAsync(backend -> fetch(backend, location), this.ioExecutor);
    }

    private byte[] fetch(Backend backend, URI location) {
        var context = HttpCacheContext.create();
        try (CloseableHttpResponse response = createResponse(clientFor(backend), location, context)) {
            return WebpToPng.webpToPng(readEntityBytes(response, location));
        } catch (ClientProtocolException e) {
            Slideshow.LOGGER.warn("Detected invalid client protocol.", e);
            throw new CompletionException(e);
        } catch (IOException e) {
            Slideshow.LOGGER.warn("Failed to read image resource {}.", location, e);
            var status = context.getCacheResponseStatus();
            if (status == CacheResponseStatus.CACHE_HIT || status == CacheResponseStatus.VALIDATED) {
                backend.storage.purgeMissingFiles();
            }
            throw new CompletionException(e);
        }
    }

    private static byte[] readEntityBytes(CloseableHttpResponse response, URI location) throws IOException {
        var entity = response.getEntity();
        if (entity == null) {
            throw new IOException("Empty response from " + location);
        }
        long length = entity.getContentLength();
        int initialCapacity = length > 0L && length <= MAX_PREALLOCATED_BYTES ? (int) length : 8192;
        try (var out = new ByteArrayOutputStream(initialCapacity);
             InputStream in = entity.getContent()) {
            in.transferTo(out);
            return out.toByteArray();
        }
    }

    private CloseableHttpResponse createResponse(CloseableHttpClient client, URI location,
                                                 HttpCacheContext context) throws IOException {
        var request = new HttpGet(location);
        request.addHeader(HttpHeaders.REFERER, DEFAULT_REFERER);
        request.addHeader(HttpHeaders.USER_AGENT, DEFAULT_USER_AGENT);
        request.addHeader(HttpHeaders.ACCEPT, acceptHeader());
        request.addHeader(HttpHeaders.CACHE_CONTROL, "must-revalidate");
        return client.execute(request, context);
    }

    private static String acceptHeader() {
        var value = sAcceptHeader;
        if (value == null) {
            sAcceptHeader = value = String.join(", ", ImageIO.getReaderMIMETypes());
        }
        return value;
    }

    private void close() {
        if (this.backendFuture.isDone()) {
            if (!this.backendFuture.isCompletedExceptionally()) {
                closeBackend(this.backendFuture.join());
            }
            this.ioExecutor.shutdown();
            return;
        }
        this.backendFuture.whenCompleteAsync((backend, error) -> {
            try {
                if (backend != null) {
                    closeBackend(backend);
                }
            } finally {
                this.ioExecutor.shutdown();
            }
        }, this.ioExecutor).exceptionally(error -> null);
    }

    private static void closeBackend(Backend backend) {
        backend.storage.flush();
        synchronized (backend) {
            if (backend.client != null) {
                try {
                    backend.client.close();
                } catch (IOException e) {
                    Slideshow.LOGGER.warn("Failed to close HTTP client.", e);
                }
                backend.client = null;
            }
            backend.closeRetiredClients();
        }
    }
}
