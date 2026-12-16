package org.teacon.slides.cache;

import org.apache.http.client.cache.InputLimit;
import org.apache.http.client.cache.Resource;
import org.apache.http.client.cache.ResourceFactory;
import org.teacon.slides.Slideshow;

import javax.annotation.Nullable;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Locale;

final class CacheResourceFactory implements ResourceFactory {
    static final String TEMP_SUFFIX = ".tmp";
    private static final String TEMP_PREFIX = "slideshow-";
    private static final int BUFFER_SIZE = 8192;
    private static final int WEBP_HEADER_SIZE = 12;

    private record BodyInfo(String hash, long length, boolean limitReached) {
    }

    private final Path parentPath;

    CacheResourceFactory(Path parentPath) {
        this.parentPath = parentPath.toAbsolutePath().normalize();
    }

    @Override
    public Resource generate(String key, InputStream in, InputLimit limit) throws IOException {
        Path temp = Files.createTempFile(this.parentPath, TEMP_PREFIX, TEMP_SUFFIX);
        BodyInfo body = null;
        try {
            body = writeBody(in, limit, temp);
            if (body.limitReached()) {
                return FileCacheResource.owned(temp, body.length());
            }
            Path converted = tryConvertWebp(temp);
            if (converted != null) {
                return FileCacheResource.shared(converted, Files.size(converted));
            }
            Path target = moveIntoPlace(temp, body.hash(), detectExtension(temp));
            return FileCacheResource.shared(target, body.length());
        } finally {
            if (body == null || !body.limitReached()) {
                Files.deleteIfExists(temp);
            }
        }
    }

    private static BodyInfo writeBody(InputStream in, InputLimit limit, Path temp) throws IOException {
        MessageDigest digest = sha1();
        long length = 0L;
        boolean limitReached = false;
        try (OutputStream out = Files.newOutputStream(temp)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                digest.update(buffer, 0, read);
                length += read;
                if (limit != null && length > limit.getValue()) {
                    limit.reached();
                    limitReached = true;
                    break;
                }
            }
        }
        return new BodyInfo(HexFormat.of().formatHex(digest.digest()), length, limitReached);
    }

    @Override
    public Resource copy(String key, Resource old) throws IOException {
        if (old instanceof FileCacheResource fileResource && !fileResource.isOwned()) {
            return FileCacheResource.shared(fileResource.path(), fileResource.length());
        }
        try (InputStream in = old.getInputStream()) {
            return generate(key, in, null);
        }
    }

    @Nullable
    private Path tryConvertWebp(Path file) throws IOException {
        byte[] header;
        try (InputStream in = Files.newInputStream(file)) {
            header = in.readNBytes(WEBP_HEADER_SIZE);
        }
        if (WebpToPng.isWebP(header)) {
            byte[] raw = Files.readAllBytes(file);
            byte[] png = WebpToPng.webpToPng(raw);
            if (png != raw && png.length > 0) {
                return storePng(this.parentPath, png);
            }
        }
        return null;
    }

    private static Path storePng(Path parentPath, byte[] bytes) throws IOException {
        MessageDigest digest = sha1();
        digest.update(bytes);
        String hash = HexFormat.of().formatHex(digest.digest());
        Path target = parentPath.resolve(hash + ".png");
        if (Files.exists(target)) {
            return target;
        }
        Path temp = Files.createTempFile(parentPath, TEMP_PREFIX, TEMP_SUFFIX);
        try {
            Files.write(temp, bytes);
            return moveIntoPlace(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static MessageDigest sha1() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path moveIntoPlace(Path temp, String hash, @Nullable String extension) throws IOException {
        return moveIntoPlace(temp, temp.getParent().resolve(extension == null ? hash : hash + "." + extension));
    }

    private static Path moveIntoPlace(Path temp, Path target) throws IOException {
        if (!Files.exists(target)) {
            try {
                Files.move(temp, target);
            } catch (FileAlreadyExistsException ignored) {
            } catch (IOException e) {
                if (!Files.exists(target)) {
                    throw e;
                }
            }
        }
        return target;
    }

    @Nullable
    private static String detectExtension(Path file) {
        try (ImageInputStream imageStream = ImageIO.createImageInputStream(file.toFile())) {
            if (imageStream == null) {
                return null;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(imageStream);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                ImageReaderSpi provider = reader.getOriginatingProvider();
                String[] suffixes = provider == null ? null : provider.getFileSuffixes();
                return suffixes != null && suffixes.length > 0 ? suffixes[0].toLowerCase(Locale.ENGLISH) : null;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            Slideshow.LOGGER.debug("Failed to detect image format for cache file.", e);
            return null;
        }
    }
}
