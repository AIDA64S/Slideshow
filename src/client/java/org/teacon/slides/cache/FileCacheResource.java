package org.teacon.slides.cache;

import org.apache.http.client.cache.Resource;

import java.io.IOException;
import java.io.InputStream;
import java.io.Serial;
import java.nio.file.Files;
import java.nio.file.Path;

final class FileCacheResource implements Resource {
    @Serial
    private static final long serialVersionUID = 1L;

    private final Path path;
    private final long length;
    private final boolean deleteOnDispose;

    private FileCacheResource(Path path, long length, boolean deleteOnDispose) {
        this.path = path;
        this.length = length;
        this.deleteOnDispose = deleteOnDispose;
    }

    /**
     * A reference to an immutable, content-addressed cache file managed by {@link CacheStorage}.
     * Disposing this handle must not delete the shared file.
     */
    static FileCacheResource shared(Path path, long length) {
        return new FileCacheResource(path, length, false);
    }

    /**
     * A temporary file owned by this resource (used for oversized streaming responses).
     */
    static FileCacheResource owned(Path path, long length) {
        return new FileCacheResource(path, length, true);
    }

    Path path() {
        return this.path;
    }

    boolean isOwned() {
        return this.deleteOnDispose;
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return Files.newInputStream(this.path);
    }

    @Override
    public long length() {
        return this.length;
    }

    @Override
    public void dispose() {
        if (this.deleteOnDispose) {
            try {
                Files.deleteIfExists(this.path);
            } catch (IOException ignored) {
            }
        }
    }
}
