package org.teacon.slides.cache;

import org.apache.http.HttpEntity;
import org.apache.http.HttpHeaders;
import org.apache.http.HttpHost;
import org.apache.http.client.ClientProtocolException;
import org.apache.http.client.cache.CacheResponseStatus;
import org.apache.http.client.cache.HttpCacheContext;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.cache.CacheConfig;
import org.apache.http.impl.client.cache.CachingHttpClientBuilder;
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
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ImageCache {
    private static final Path LOCAL_CACHE_PATH = Paths.get("slideshow");
    private static final long MAX_CACHE_OBJECT_SIZE = 128L * 1024 * 1024;
    private static final long MAX_CACHE_SIZE = 512L * 1024 * 1024;
    private static final long MAX_PREALLOCATED_BYTES = 16L * 1024 * 1024;
    private static final long SHUTDOWN_TIMEOUT_SECONDS = 5L;
    private static final int READ_BUFFER_SIZE = 8192;
    private static final int IO_THREADS = Math.clamp(Runtime.getRuntime().availableProcessors(), 2, 4);
    private static final CacheConfig CONFIG =
            CacheConfig.custom().setMaxObjectSize(MAX_CACHE_OBJECT_SIZE).setSharedCache(false).build();
    private static final String DEFAULT_REFERER = "https://github.com/AIDA64S/Slideshow";
    private static final String DEFAULT_USER_AGENT = "Mozilla/5.0 (Windows NT 6.1; WOW64) AppleWebKit/537.11 (KHTML, like Gecko) Chrome/23.0.1271.95 Safari/537.11";

    private static volatile @Nullable ImageCache sInstance;
    private static final AtomicInteger THREAD_INDEX = new AtomicInteger();
    private static final AtomicInteger CACHE_THREAD_INDEX = new AtomicInteger();
    private static volatile @Nullable String sAcceptHeader;

    private final ExecutorService ioExecutor;
    private final ExecutorService cacheExecutor;
    private final CompletableFuture<Backend> backendFuture;

    private ImageCache(Path dir) {
        this.ioExecutor = Executors.newFixedThreadPool(IO_THREADS, runnable -> {
            Thread thread = new Thread(runnable, "SlideShow-IO-" + THREAD_INDEX.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        this.cacheExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "SlideShow-Cache-" + CACHE_THREAD_INDEX.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        this.backendFuture = CompletableFuture.supplyAsync(() -> createBackend(dir), this.ioExecutor);
    }

    public static ImageCache getInstance() {
        ImageCache result = sInstance;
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
        ImageCache instance = sInstance;
        if (instance != null) {
            sInstance = null;
            instance.close();
        }
    }

    private Backend createBackend(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new CompletionException(e);
        }
        return new Backend(dir, new CacheStorage(dir, this.cacheExecutor, MAX_CACHE_SIZE));
    }

    private ClientLease clientFor(Backend backend) throws IOException {
        HttpHost desiredProxy = Config.getPROXY();
        synchronized (backend.lock) {
            if (backend.client == null || !Objects.equals(backend.proxy, desiredProxy)) {
                CachingHttpClientBuilder builder = CachingHttpClients.custom()
                        .setCacheConfig(CONFIG)
                        .setHttpCacheStorage(backend.storage)
                        .setResourceFactory(new CacheResourceFactory(backend.dir));
                if (desiredProxy != null) {
                    builder.setProxy(desiredProxy);
                }
                CloseableHttpClient newClient = builder.build();
                CloseableHttpClient oldClient = backend.client;
                backend.client = newClient;
                backend.proxy = desiredProxy;
                if (oldClient != null) {
                    if (backend.activeClients.getOrDefault(oldClient, 0) > 0) {
                        backend.retiredClients.add(oldClient);
                    } else {
                        closeClient(oldClient, false);
                    }
                }
            }
            CloseableHttpClient client = backend.client;
            backend.activeClients.merge(client, 1, Integer::sum);
            return new ClientLease(backend, client);
        }
    }

    private static void releaseClient(Backend backend, CloseableHttpClient client) {
        boolean closeRetired = false;
        synchronized (backend.lock) {
            int remaining = backend.activeClients.getOrDefault(client, 0) - 1;
            if (remaining > 0) {
                backend.activeClients.put(client, remaining);
            } else {
                backend.activeClients.remove(client);
                closeRetired = backend.retiredClients.remove(client);
            }
        }
        if (closeRetired) {
            closeClient(client, false);
        }
    }

    private static void closeClient(CloseableHttpClient client, boolean warnOnFailure) {
        try {
            client.close();
        } catch (IOException e) {
            if (warnOnFailure) {
                Slideshow.LOGGER.warn("Failed to close HTTP client.", e);
            } else {
                Slideshow.LOGGER.debug("Failed to close retired HTTP client.", e);
            }
        }
    }

    @Nonnull
    public CompletableFuture<byte[]> getResource(@Nonnull URI location) {
        return this.backendFuture.thenApplyAsync(backend -> fetch(backend, location), this.ioExecutor);
    }

    private byte[] fetch(Backend backend, URI location) {
        HttpCacheContext context = HttpCacheContext.create();
        try (ClientLease clientLease = clientFor(backend);
             CloseableHttpResponse response = createResponse(clientLease.client(), location, context)) {
            return readEntityBytes(response, location);
        } catch (ClientProtocolException e) {
            Slideshow.LOGGER.warn("Detected invalid client protocol.", e);
            throw new CompletionException(e);
        } catch (IOException e) {
            Slideshow.LOGGER.warn("Failed to read image resource {}.", location, e);
            CacheResponseStatus status = context.getCacheResponseStatus();
            if (status == CacheResponseStatus.CACHE_HIT || status == CacheResponseStatus.VALIDATED) {
                backend.storage.purgeMissingFiles();
            }
            throw new CompletionException(e);
        }
    }

    private static byte[] readEntityBytes(CloseableHttpResponse response, URI location) throws IOException {
        HttpEntity entity = response.getEntity();
        if (entity == null) {
            throw new IOException("Empty response from " + location);
        }
        long length = entity.getContentLength();
        if (length > MAX_CACHE_OBJECT_SIZE) {
            throw new IOException("Image response too large (" + length + " bytes) from " + location);
        }
        int initialCapacity = length > 0L && length <= MAX_PREALLOCATED_BYTES ? (int) length : READ_BUFFER_SIZE;
        InputStream content = entity.getContent();
        if (content == null) {
            throw new IOException("Empty response body from " + location);
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(initialCapacity);
             InputStream in = content) {
            byte[] buffer = new byte[READ_BUFFER_SIZE];
            long total = 0L;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_CACHE_OBJECT_SIZE) {
                    throw new IOException("Image response exceeds " + MAX_CACHE_OBJECT_SIZE
                            + " bytes from " + location);
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private CloseableHttpResponse createResponse(CloseableHttpClient client, URI location,
                                                 HttpCacheContext context) throws IOException {
        HttpGet request = new HttpGet(location);
        request.addHeader(HttpHeaders.REFERER, DEFAULT_REFERER);
        request.addHeader(HttpHeaders.USER_AGENT, DEFAULT_USER_AGENT);
        request.addHeader(HttpHeaders.ACCEPT, acceptHeader());
        request.addHeader(HttpHeaders.CACHE_CONTROL, "must-revalidate");
        return client.execute(request, context);
    }

    private static String acceptHeader() {
        String value = sAcceptHeader;
        if (value == null) {
            sAcceptHeader = value = String.join(", ", ImageIO.getReaderMIMETypes());
        }
        return value;
    }

    private void close() {
        CountDownLatch closed = new CountDownLatch(1);
        Runnable shutdownExecutors = () -> {
            this.ioExecutor.shutdown();
            this.cacheExecutor.shutdown();
            closed.countDown();
        };
        if (this.backendFuture.isDone()) {
            final Backend backend = this.backendFuture.isCompletedExceptionally()
                    ? null : this.backendFuture.join();
            try {
                this.cacheExecutor.execute(() -> {
                    try {
                        if (backend != null) {
                            closeBackend(backend);
                        }
                    } finally {
                        shutdownExecutors.run();
                    }
                });
            } catch (RejectedExecutionException e) {
                try {
                    if (backend != null) {
                        closeBackend(backend);
                    }
                } finally {
                    shutdownExecutors.run();
                }
            }
        } else {
            boolean scheduled = false;
            try {
                this.backendFuture.whenCompleteAsync((backend, error) -> {
                    try {
                        if (error == null && backend != null) {
                            closeBackend(backend);
                        }
                    } finally {
                        shutdownExecutors.run();
                    }
                }, this.cacheExecutor).exceptionally(_ -> {
                    shutdownExecutors.run();
                    return null;
                });
                scheduled = true;
            } catch (RejectedExecutionException ignored) {
            }
            if (!scheduled) {
                shutdownExecutors.run();
            }
        }
        try {
            if (!closed.await(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                Slideshow.LOGGER.warn("Timed out waiting for image cache to shut down.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void closeBackend(Backend backend) {
        backend.storage.flush();
        synchronized (backend.lock) {
            if (backend.client != null) {
                closeClient(backend.client, true);
                backend.client = null;
            }
            for (CloseableHttpClient retired : backend.retiredClients) {
                closeClient(retired, false);
            }
            backend.retiredClients.clear();
            backend.activeClients.clear();
        }
    }

    private static final class Backend {
        final Object lock = new Object();
        final Path dir;
        final CacheStorage storage;
        @Nullable
        CloseableHttpClient client;
        @Nullable
        HttpHost proxy;
        final List<CloseableHttpClient> retiredClients = new ArrayList<>();
        final IdentityHashMap<CloseableHttpClient, Integer> activeClients = new IdentityHashMap<>();

        Backend(Path dir, CacheStorage storage) {
            this.dir = dir;
            this.storage = storage;
        }
    }

    private static final class ClientLease implements AutoCloseable {
        private final Backend backend;
        private final CloseableHttpClient client;
        private boolean closed;

        ClientLease(Backend backend, CloseableHttpClient client) {
            this.backend = backend;
            this.client = client;
        }

        CloseableHttpClient client() {
            return this.client;
        }

        @Override
        public void close() {
            if (this.closed) {
                return;
            }
            this.closed = true;
            releaseClient(this.backend, this.client);
        }
    }
}
