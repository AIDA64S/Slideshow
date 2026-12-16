package org.teacon.slides.cache;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Streams;
import com.google.gson.*;
import org.apache.http.Header;
import org.apache.http.StatusLine;
import org.apache.http.client.cache.HttpCacheEntry;
import org.apache.http.client.cache.HttpCacheStorage;
import org.apache.http.client.cache.HttpCacheUpdateCallback;
import org.apache.http.client.cache.Resource;
import org.apache.http.client.utils.DateUtils;
import org.apache.http.message.BasicLineParser;
import org.teacon.slides.Slideshow;

import javax.annotation.Nullable;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

final class CacheStorage implements HttpCacheStorage {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final long SAVE_DELAY_SECONDS = 5L;
    private static final long PENDING_DELETE_GRACE_NANOS = TimeUnit.SECONDS.toNanos(5L);

    private record Snapshot(long version, Map<String, Entry> entries) {
    }

    private record Entry(Path path, HttpCacheEntry cacheEntry) {
    }

    private static final class FileReference {
        int count;
        final long bytes;

        FileReference(long bytes) {
            this.bytes = bytes;
        }
    }

    private final Path parentPath;
    private final Path keyFilePath;
    private final Executor saveExecutor;
    private final long maxTotalBytes;

    private final Map<String, Entry> entries = new LinkedHashMap<>(16, 0.75F, true);
    private final Map<Path, FileReference> fileReferences = new HashMap<>();
    private final Map<Path, Long> pendingDeletions = new HashMap<>();
    private long totalBytes;

    private final Object saveLock = new Object();
    private long changeVersion;
    private long savedVersion;
    private final AtomicBoolean saveScheduled = new AtomicBoolean();

    CacheStorage(Path parentPath, Executor saveExecutor, long maxTotalBytes) {
        this.parentPath = parentPath.toAbsolutePath().normalize();
        this.keyFilePath = this.parentPath.resolve("storage-keys.json");
        this.saveExecutor = saveExecutor;
        this.maxTotalBytes = maxTotalBytes;
        boolean safeToClean = !Files.exists(this.keyFilePath) || this.load();
        if (safeToClean) {
            this.cleanupOrphanFiles();
        }
        this.evictIfNeeded(null);
    }

    private JsonObject toJson(Map<String, Entry> snapshot) {
        JsonObject root = new JsonObject();
        for (Map.Entry<String, Entry> mapEntry : snapshot.entrySet()) {
            Entry stored = mapEntry.getValue();
            HttpCacheEntry cacheEntry = stored.cacheEntry;
            JsonObject child = new JsonObject();
            child.addProperty("request_date", DateUtils.formatDate(cacheEntry.getRequestDate()));
            child.addProperty("response_date", DateUtils.formatDate(cacheEntry.getResponseDate()));
            child.addProperty("status_line", cacheEntry.getStatusLine().toString());
            JsonArray headers = new JsonArray();
            for (Header header : cacheEntry.getAllHeaders()) {
                headers.add(header.toString());
            }
            child.add("headers", headers);
            child.addProperty("resource", storedResourceName(stored.path));
            JsonObject variantMap = new JsonObject();
            for (Map.Entry<String, String> variantEntry : cacheEntry.getVariantMap().entrySet()) {
                variantMap.addProperty(variantEntry.getKey(), variantEntry.getValue());
            }
            child.add("variant_map", variantMap);
            root.add(mapEntry.getKey(), child);
        }
        return root;
    }

    private String storedResourceName(@Nullable Path filePath) {
        if (filePath == null) {
            return "";
        }
        try {
            return filePath.startsWith(this.parentPath)
                    ? this.parentPath.relativize(filePath).toString()
                    : filePath.toString();
        } catch (IllegalArgumentException e) {
            return filePath.toString();
        }
    }

    private Path resolveStoredPath(Path stored) {
        if (stored.isAbsolute()) {
            return stored.normalize();
        }
        Path resolved = this.parentPath.resolve(stored).normalize();
        if (Files.isRegularFile(resolved)) {
            return resolved;
        }
        Path direct = stored.toAbsolutePath().normalize();
        return Files.isRegularFile(direct) ? direct : resolved;
    }

    private boolean load() {
        JsonObject root;
        try (BufferedReader reader = Files.newBufferedReader(this.keyFilePath, StandardCharsets.UTF_8)) {
            root = GSON.fromJson(reader, JsonObject.class);
        } catch (Exception e) {
            Slideshow.LOGGER.error("Failed to load cache storage. ", e);
            return false;
        }
        if (root == null) {
            return false;
        }
        for (Map.Entry<String, JsonElement> mapEntry : root.entrySet()) {
            try {
                Entry loaded = this.loadEntry(mapEntry.getValue().getAsJsonObject());
                if (loaded != null) {
                    this.entries.put(mapEntry.getKey(), loaded);
                    this.retainReference(loaded.path, loaded.cacheEntry.getResource().length());
                }
            } catch (Exception e) {
                Slideshow.LOGGER.debug("Skipping invalid cache entry: {}", mapEntry.getKey(), e);
            }
        }
        return true;
    }

    @Nullable
    private Entry loadEntry(JsonObject child) throws IOException {
        String resourceName = child.get("resource").getAsString();
        if (resourceName.isEmpty()) {
            return null;
        }
        Path filePath = resolveStoredPath(Paths.get(resourceName));
        if (!Files.isRegularFile(filePath)) {
            return null;
        }
        Date requestDate = DateUtils.parseDate(child.get("request_date").getAsString());
        Date responseDate = DateUtils.parseDate(child.get("response_date").getAsString());
        StatusLine statusLine = BasicLineParser.parseStatusLine(child.get("status_line").getAsString(), null);
        Header[] headers = loadHeaders(child);
        Map<String, String> variantMap = loadVariantMap(child);
        long length = Files.size(filePath);
        Resource resource = FileCacheResource.shared(filePath, length);
        HttpCacheEntry cacheEntry = new HttpCacheEntry(requestDate, responseDate, statusLine, headers, resource, variantMap);
        return new Entry(filePath, cacheEntry);
    }

    private static Map<String, String> loadVariantMap(JsonObject child) {
        ImmutableMap.Builder<String, String> builder = ImmutableMap.builder();
        JsonObject map = child.has("variant_map") ? child.get("variant_map").getAsJsonObject() : new JsonObject();
        for (Map.Entry<String, JsonElement> entry : map.entrySet()) {
            builder.put(entry.getKey(), entry.getValue().getAsString());
        }
        return builder.build();
    }

    private static Header[] loadHeaders(JsonObject child) {
        JsonArray list = child.has("headers") ? child.get("headers").getAsJsonArray() : new JsonArray();
        return Streams.stream(list).map(e -> BasicLineParser.parseHeader(e.getAsString(), null)).toArray(Header[]::new);
    }

    private Snapshot snapshot() {
        synchronized (this.entries) {
            return new Snapshot(this.changeVersion, new LinkedHashMap<>(this.entries));
        }
    }

    private void writeSnapshot(Snapshot snapshot) {
        if (snapshot.version() == this.savedVersion) {
            return;
        }
        if (this.writeJson(this.toJson(snapshot.entries()))) {
            this.savedVersion = snapshot.version();
        }
    }

    private void save() {
        synchronized (this.saveLock) {
            Snapshot snapshot = this.snapshot();
            this.writeSnapshot(snapshot);
            this.processPendingDeletions(false);
            boolean changedAgain;
            synchronized (this.entries) {
                changedAgain = this.changeVersion != snapshot.version();
                this.saveScheduled.set(false);
            }
            if (changedAgain) {
                this.scheduleSave();
            }
        }
    }

    void flush() {
        synchronized (this.saveLock) {
            this.writeSnapshot(this.snapshot());
            this.processPendingDeletions(true);
        }
    }

    private boolean writeJson(JsonObject root) {
        Path temp = null;
        try {
            temp = Files.createTempFile(this.parentPath, "storage-keys-", CacheResourceFactory.TEMP_SUFFIX);
            try (BufferedWriter writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                GSON.toJson(root, writer);
            }
            this.replaceKeyFile(temp);
            return true;
        } catch (Exception e) {
            Slideshow.LOGGER.error("Failed to save cache storage. ", e);
            return false;
        } finally {
            deleteTemp(temp);
        }
    }

    private void replaceKeyFile(Path temp) throws IOException {
        try {
            Files.move(temp, this.keyFilePath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, this.keyFilePath, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteTemp(@Nullable Path temp) {
        if (temp == null) {
            return;
        }
        try {
            Files.deleteIfExists(temp);
        } catch (IOException ignored) {
        }
    }

    private void scheduleSave() {
        if (this.saveScheduled.compareAndSet(false, true)) {
            Executor delayed = CompletableFuture.delayedExecutor(SAVE_DELAY_SECONDS, TimeUnit.SECONDS,
                    command -> {
                        try {
                            this.saveExecutor.execute(command);
                        } catch (RejectedExecutionException ignored) {
                        }
                    });
            CompletableFuture.runAsync(this::save, delayed);
        }
    }

    private void markDirty() {
        synchronized (this.entries) {
            this.changeVersion++;
        }
        this.scheduleSave();
    }

    private void cleanupOrphanFiles() {
        Set<Path> referenced;
        synchronized (this.entries) {
            referenced = new HashSet<>(this.fileReferences.keySet());
        }
        try (Stream<Path> files = Files.list(this.parentPath)) {
            files.forEach(path -> {
                if (!Files.isDirectory(path)
                        && !path.equals(this.keyFilePath)
                        && !referenced.contains(path)) {
                    deleteFile(path);
                }
            });
        } catch (IOException e) {
            Slideshow.LOGGER.warn("Failed to scan cache directory for orphan files. ", e);
        }
    }

    @Nullable
    private static Path pathOf(@Nullable HttpCacheEntry entry) {
        Resource resource = entry == null ? null : entry.getResource();
        return resource instanceof FileCacheResource fileResource
                ? fileResource.path().toAbsolutePath().normalize() : null;
    }

    private static long resourceBytes(HttpCacheEntry entry) {
        Resource resource = entry.getResource();
        return resource != null ? resource.length() : 0L;
    }

    private void retainReference(@Nullable Path path, long bytes) {
        if (path == null) {
            return;
        }
        this.pendingDeletions.remove(path);
        FileReference reference = this.fileReferences.get(path);
        if (reference == null) {
            reference = new FileReference(bytes);
            this.fileReferences.put(path, reference);
            this.totalBytes += bytes;
        }
        reference.count++;
    }

    @Nullable
    private Path releaseReference(@Nullable Path path) {
        if (path == null) {
            return null;
        }
        FileReference reference = this.fileReferences.get(path);
        if (reference == null || --reference.count > 0) {
            return null;
        }
        this.fileReferences.remove(path);
        this.totalBytes = Math.max(0L, this.totalBytes - reference.bytes);
        return path;
    }

    private void queueDeletion(@Nullable Path path) {
        if (path != null) {
            this.pendingDeletions.putIfAbsent(path, System.nanoTime());
        }
    }

    private void processPendingDeletions(boolean force) {
        synchronized (this.entries) {
            long now = System.nanoTime();
            Iterator<Map.Entry<Path, Long>> iterator = this.pendingDeletions.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<Path, Long> pending = iterator.next();
                if (force || now - pending.getValue() >= PENDING_DELETE_GRACE_NANOS) {
                    iterator.remove();
                    deleteFile(pending.getKey());
                }
            }
        }
    }

    private void evictIfNeeded(@Nullable String protectedUrl) {
        if (this.maxTotalBytes <= 0L) {
            return;
        }
        boolean changed = false;
        synchronized (this.entries) {
            if (this.totalBytes <= this.maxTotalBytes) {
                return;
            }
            Iterator<Map.Entry<String, Entry>> iterator = this.entries.entrySet().iterator();
            while (iterator.hasNext() && this.totalBytes > this.maxTotalBytes) {
                Map.Entry<String, Entry> candidate = iterator.next();
                if (candidate.getKey().equals(protectedUrl)) {
                    continue;
                }
                iterator.remove();
                this.queueDeletion(this.releaseReference(candidate.getValue().path));
                changed = true;
            }
        }
        if (changed) {
            this.markDirty();
        }
    }

    void purgeMissingFiles() {
        boolean changed = false;
        synchronized (this.entries) {
            Iterator<Map.Entry<String, Entry>> iterator = this.entries.entrySet().iterator();
            while (iterator.hasNext()) {
                Entry entry = iterator.next().getValue();
                if (entry.path != null && !Files.isRegularFile(entry.path)) {
                    iterator.remove();
                    this.queueDeletion(this.releaseReference(entry.path));
                    changed = true;
                }
            }
        }
        if (changed) {
            this.markDirty();
        }
    }

    private static void deleteFile(@Nullable Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            Slideshow.LOGGER.debug("Failed to delete cache file {}", path, e);
        }
    }

    @Nullable
    @Override
    public HttpCacheEntry getEntry(String url) {
        synchronized (this.entries) {
            Entry entry = this.entries.get(url);
            return entry == null ? null : entry.cacheEntry;
        }
    }

    @Override
    public void putEntry(String url, HttpCacheEntry entry) {
        Path newPath = pathOf(entry);
        long newBytes = resourceBytes(entry);
        synchronized (this.entries) {
            Entry previous = this.entries.put(url, new Entry(newPath, entry));
            this.retainReference(newPath, newBytes);
            if (previous != null) {
                this.queueDeletion(this.releaseReference(previous.path));
            }
        }
        this.markDirty();
        this.evictIfNeeded(url);
    }

    @Override
    public void removeEntry(String url) {
        boolean removed;
        synchronized (this.entries) {
            Entry previous = this.entries.remove(url);
            removed = previous != null;
            if (removed) {
                this.queueDeletion(this.releaseReference(previous.path));
            }
        }
        if (removed) {
            this.markDirty();
        }
    }

    @Override
    public void updateEntry(String url, HttpCacheUpdateCallback cb) throws IOException {
        boolean changed = false;
        synchronized (this.entries) {
            Entry previous = this.entries.get(url);
            HttpCacheEntry existing = previous != null ? previous.cacheEntry : null;
            HttpCacheEntry updated = cb.update(existing);
            if (updated == null) {
                if (previous != null) {
                    this.entries.remove(url);
                    this.queueDeletion(this.releaseReference(previous.path));
                    changed = true;
                }
            } else if (updated != existing) {
                Path newPath = pathOf(updated);
                this.entries.put(url, new Entry(newPath, updated));
                this.retainReference(newPath, resourceBytes(updated));
                if (previous != null) {
                    this.queueDeletion(this.releaseReference(previous.path));
                }
                changed = true;
            }
        }
        if (changed) {
            this.markDirty();
            this.evictIfNeeded(url);
        }
    }
}
