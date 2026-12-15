package org.teacon.slides.cache;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Streams;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.apache.http.Header;
import org.apache.http.client.cache.HttpCacheEntry;
import org.apache.http.client.cache.HttpCacheStorage;
import org.apache.http.client.cache.HttpCacheUpdateCallback;
import org.apache.http.client.utils.DateUtils;
import org.apache.http.message.BasicLineParser;
import org.teacon.slides.Slideshow;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

final class CacheStorage implements HttpCacheStorage {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final long SAVE_DELAY_SECONDS = 5L;

    private record Snapshot(long version, Map<String, Entry> entries) {
    }

    private static final class Entry {
        final Path path;
        final HttpCacheEntry cacheEntry;
        long lastAccess;

        Entry(Path path, HttpCacheEntry cacheEntry, long lastAccess) {
            this.path = path;
            this.cacheEntry = cacheEntry;
            this.lastAccess = lastAccess;
        }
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

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<Path, FileReference> fileReferences = new HashMap<>();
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
        var root = new JsonObject();
        for (var mapEntry : snapshot.entrySet()) {
            var stored = mapEntry.getValue();
            var cacheEntry = stored.cacheEntry;
            var child = new JsonObject();
            child.addProperty("request_date", DateUtils.formatDate(cacheEntry.getRequestDate()));
            child.addProperty("response_date", DateUtils.formatDate(cacheEntry.getResponseDate()));
            child.addProperty("status_line", cacheEntry.getStatusLine().toString());
            var headers = new JsonArray();
            for (var header : cacheEntry.getAllHeaders()) {
                headers.add(header.toString());
            }
            child.add("headers", headers);
            child.addProperty("resource", storedResourceName(stored.path));
            var variantMap = new JsonObject();
            for (var variantEntry : cacheEntry.getVariantMap().entrySet()) {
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
        try (var reader = Files.newBufferedReader(this.keyFilePath, StandardCharsets.UTF_8)) {
            root = GSON.fromJson(reader, JsonObject.class);
        } catch (Exception e) {
            Slideshow.LOGGER.error("Failed to load cache storage. ", e);
            return false;
        }
        if (root == null) {
            return false;
        }
        for (var mapEntry : root.entrySet()) {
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
        var resourceName = child.get("resource").getAsString();
        if (resourceName.isEmpty()) {
            return null;
        }
        var filePath = resolveStoredPath(Paths.get(resourceName));
        if (!Files.isRegularFile(filePath)) {
            return null;
        }
        var requestDate = DateUtils.parseDate(child.get("request_date").getAsString());
        var responseDate = DateUtils.parseDate(child.get("response_date").getAsString());
        var statusLine = BasicLineParser.parseStatusLine(child.get("status_line").getAsString(), null);
        var headers = loadHeaders(child);
        var variantMap = loadVariantMap(child);
        long length = Files.size(filePath);
        var resource = new FileCacheResource(filePath, length);
        var cacheEntry = new HttpCacheEntry(requestDate, responseDate, statusLine, headers, resource, variantMap);
        long lastAccess = Files.getLastModifiedTime(filePath).toMillis();
        return new Entry(filePath, cacheEntry, lastAccess);
    }

    private static Map<String, String> loadVariantMap(JsonObject child) {
        var builder = ImmutableMap.<String, String>builder();
        var map = child.has("variant_map") ? child.get("variant_map").getAsJsonObject() : new JsonObject();
        for (var entry : map.entrySet()) {
            builder.put(entry.getKey(), entry.getValue().getAsString());
        }
        return builder.build();
    }

    private static Header[] loadHeaders(JsonObject child) {
        var list = child.has("headers") ? child.get("headers").getAsJsonArray() : new JsonArray();
        return Streams.stream(list).map(e -> BasicLineParser.parseHeader(e.getAsString(), null)).toArray(Header[]::new);
    }

    private Snapshot snapshot() {
        synchronized (this.entries) {
            return new Snapshot(this.changeVersion, new LinkedHashMap<>(this.entries));
        }
    }

    private boolean writeSnapshot(Snapshot snapshot) {
        if (snapshot.version() == this.savedVersion) {
            return false;
        }
        if (this.writeJson(this.toJson(snapshot.entries()))) {
            this.savedVersion = snapshot.version();
            return true;
        }
        return false;
    }

    private void save() {
        synchronized (this.saveLock) {
            var snapshot = this.snapshot();
            this.writeSnapshot(snapshot);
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
        }
    }

    private boolean writeJson(JsonObject root) {
        Path temp = null;
        try {
            temp = Files.createTempFile(this.parentPath, "storage-keys-", CacheResourceFactory.TEMP_SUFFIX);
            try (var writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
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
            var delayed = CompletableFuture.delayedExecutor(SAVE_DELAY_SECONDS, TimeUnit.SECONDS,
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
        try (var files = Files.list(this.parentPath)) {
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
        var resource = entry == null ? null : entry.getResource();
        return resource instanceof FileCacheResource fileResource
                ? fileResource.path().toAbsolutePath().normalize() : null;
    }

    private static long resourceBytes(HttpCacheEntry entry) {
        var resource = entry.getResource();
        return resource != null ? resource.length() : 0L;
    }

    private void retainReference(@Nullable Path path, long bytes) {
        if (path == null) {
            return;
        }
        var reference = this.fileReferences.get(path);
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
        var reference = this.fileReferences.get(path);
        if (reference == null || --reference.count > 0) {
            return null;
        }
        this.fileReferences.remove(path);
        this.totalBytes = Math.max(0L, this.totalBytes - reference.bytes);
        return path;
    }

    private void evictIfNeeded(@Nullable String protectedUrl) {
        if (this.maxTotalBytes <= 0L) {
            return;
        }
        List<Path> toDelete = new ArrayList<>();
        boolean changed = false;
        synchronized (this.entries) {
            if (this.totalBytes <= this.maxTotalBytes) {
                return;
            }
            var candidates = new ArrayList<>(this.entries.entrySet());
            candidates.sort(Comparator.comparingLong(e -> e.getValue().lastAccess));
            for (var candidate : candidates) {
                if (this.totalBytes <= this.maxTotalBytes) {
                    break;
                }
                if (candidate.getKey().equals(protectedUrl)) {
                    continue;
                }
                Entry removed = this.entries.remove(candidate.getKey());
                if (removed != null) {
                    Path released = this.releaseReference(removed.path);
                    if (released != null) {
                        toDelete.add(released);
                    }
                    changed = true;
                }
            }
        }
        toDelete.forEach(CacheStorage::deleteFile);
        if (changed) {
            this.markDirty();
        }
    }

    void purgeMissingFiles() {
        List<Path> toDelete = new ArrayList<>();
        boolean changed = false;
        synchronized (this.entries) {
            var iterator = this.entries.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next().getValue();
                if (entry.path != null && !Files.isRegularFile(entry.path)) {
                    iterator.remove();
                    Path released = this.releaseReference(entry.path);
                    if (released != null) {
                        toDelete.add(released);
                    }
                    changed = true;
                }
            }
        }
        toDelete.forEach(CacheStorage::deleteFile);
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
            var entry = this.entries.get(url);
            if (entry == null) {
                return null;
            }
            entry.lastAccess = System.currentTimeMillis();
            return entry.cacheEntry;
        }
    }

    @Override
    public void putEntry(String url, HttpCacheEntry entry) throws IOException {
        Path newPath = pathOf(entry);
        long newBytes = resourceBytes(entry);
        Path toDelete;
        synchronized (this.entries) {
            Entry previous = this.entries.put(url, new Entry(newPath, entry, System.currentTimeMillis()));
            this.retainReference(newPath, newBytes);
            toDelete = previous != null ? this.releaseReference(previous.path) : null;
        }
        deleteFile(toDelete);
        this.markDirty();
        this.evictIfNeeded(url);
    }

    @Override
    public void removeEntry(String url) {
        Path toDelete;
        synchronized (this.entries) {
            Entry previous = this.entries.remove(url);
            toDelete = previous != null ? this.releaseReference(previous.path) : null;
        }
        if (toDelete != null) {
            deleteFile(toDelete);
            this.markDirty();
        }
    }

    @Override
    public void updateEntry(String url, HttpCacheUpdateCallback cb) throws IOException {
        Path toDelete = null;
        boolean changed = false;
        synchronized (this.entries) {
            Entry previous = this.entries.get(url);
            HttpCacheEntry existing = previous != null ? previous.cacheEntry : null;
            HttpCacheEntry updated = cb.update(existing);
            if (updated == null) {
                if (previous != null) {
                    this.entries.remove(url);
                    toDelete = this.releaseReference(previous.path);
                    changed = true;
                }
            } else if (updated != existing) {
                Path newPath = pathOf(updated);
                this.entries.put(url, new Entry(newPath, updated, System.currentTimeMillis()));
                this.retainReference(newPath, resourceBytes(updated));
                if (previous != null) {
                    toDelete = this.releaseReference(previous.path);
                }
                changed = true;
            }
        }
        deleteFile(toDelete);
        if (changed) {
            this.markDirty();
            this.evictIfNeeded(url);
        }
    }
}
