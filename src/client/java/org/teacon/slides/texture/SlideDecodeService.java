package org.teacon.slides.texture;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Transparency;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.MipmapGenerator;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import org.teacon.slides.Slideshow;
import org.teacon.slides.cache.WebpToPng;
import org.teacon.slides.config.Config;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Coordinates off-thread image decoding.
 * CPU decoding happens on a bounded worker pool, while all GPU work stays on the render thread.
 * Requests wait for the off-heap memory budget instead of falling back to render-thread decoding.
 */
public final class SlideDecodeService {
    private static final AtomicLong RESERVED_BYTES = new AtomicLong();
    private static final AtomicInteger THREAD_INDEX = new AtomicInteger();
    private static final Object EXECUTOR_LOCK = new Object();
    private static volatile ThreadPoolExecutor sExecutor;
    private static final ExecutorService CLEANUP_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "SlideShow-Cleanup");
        thread.setDaemon(true);
        return thread;
    });

    private static final Object SCHEDULER_LOCK = new Object();
    private static final ArrayDeque<DecodeRequest> PENDING = new ArrayDeque<>();
    private static final Object UPLOAD_LOCK = new Object();
    private static final ArrayDeque<PendingUpload> UPLOADS = new ArrayDeque<>();
    private static final long UPLOAD_TIME_BUDGET_NANOS = 3_000_000L; // 3 ms per frame after the first upload

    private SlideDecodeService() {
    }

    public static CompletableFuture<TextureProvider> createTexture(byte[] data) {
        // Header parsing and memory estimation are deferred to the decode workers so this method
        // never blocks the calling thread (typically the network IO pool).
        Identifier identifier = SlideTextures.nextIdentifier();
        DecodeRequest request = new DecodeRequest(data, identifier, estimateUnknownBytes(data.length));
        request.result.whenComplete((_, _) -> {
            if (request.result.isCancelled()) {
                cancelRequest(request);
            }
        });
        synchronized (SCHEDULER_LOCK) {
            PENDING.addLast(request);
        }
        schedulePending();
        return request.result;
    }

    /**
     * Must be called on the render thread once per frame, after the main render pass is finished.
     * Uploads at most one texture and then continues while the small per-frame time budget allows it.
     */
    public static void processUploads() {
        long deadline = System.nanoTime() + UPLOAD_TIME_BUDGET_NANOS;
        while (true) {
            PendingUpload upload = null;
            PendingUpload cancelledUpload = null;
            synchronized (UPLOAD_LOCK) {
                if (!UPLOADS.isEmpty()) {
                    PendingUpload candidate = UPLOADS.pollFirst();
                    DecodeRequest request = candidate.request;
                    if (request.pendingUpload == candidate) {
                        request.pendingUpload = null;
                    }
                    if (request.cancelled) {
                        cancelledUpload = candidate;
                    } else {
                        upload = candidate;
                    }
                }
            }
            if (cancelledUpload != null) {
                cleanupAsync(cancelledUpload::cleanupPrepared);
                if (System.nanoTime() >= deadline) {
                    return;
                }
                continue;
            }
            if (upload == null) {
                return;
            }
            performUpload(upload);
            if (System.nanoTime() >= deadline) {
                return;
            }
        }
    }

    public static void onConfigChanged() {
        schedulePending();
    }

    private static void performUpload(PendingUpload upload) {
        DecodeRequest request = upload.request;
        TextureProvider provider = null;
        try {
            if (request.cancelled) {
                cleanupAsync(upload::cleanupPrepared);
                return;
            }
            if (upload.gif != null) {
                provider = uploadGif(upload.gif);
            } else {
                provider = uploadStatic(upload.staticImage);
                cleanupAsync(upload.staticImage::cleanup);
            }
            TextureProvider completedProvider = provider;
            if (!request.result.complete(completedProvider)) {
                provider.close();
            }
        } catch (Throwable t) {
            if (provider != null) {
                try {
                    provider.close();
                } catch (Throwable ignored) {
                }
            }
            cleanupAsync(upload::cleanupPrepared);
            request.result.completeExceptionally(unwrap(t));
        } finally {
            schedulePending();
        }
    }

    private static void enqueueUpload(DecodeRequest request, PendingUpload upload) {
        boolean queued = false;
        synchronized (UPLOAD_LOCK) {
            if (!request.cancelled) {
                request.pendingUpload = upload;
                UPLOADS.addLast(upload);
                queued = true;
            }
        }
        if (!queued) {
            upload.cleanupPrepared();
        }
    }

    private static void cancelRequest(DecodeRequest request) {
        request.cancelled = true;
        PendingUpload toClean = null;
        synchronized (UPLOAD_LOCK) {
            PendingUpload upload = request.pendingUpload;
            if (upload != null) {
                request.pendingUpload = null;
                if (UPLOADS.remove(upload)) {
                    toClean = upload;
                }
            }
        }
        if (toClean != null) {
            cleanupAsync(toClean::cleanupPrepared);
        }
        schedulePending();
    }

    private static void schedulePending() {
        synchronized (SCHEDULER_LOCK) {
            if (PENDING.isEmpty()) {
                return;
            }
            Iterator<DecodeRequest> iterator = PENDING.iterator();
            while (iterator.hasNext()) {
                DecodeRequest request = iterator.next();
                if (request.cancelled) {
                    iterator.remove();
                    continue;
                }
                MemoryReservation reserved = tryReserve(request.reservationBytes);
                if (reserved == null && request.reservationBytes > memoryLimitBytes()) {
                    reserved = tryReserveExclusive(request.reservationBytes);
                }
                if (reserved == null) {
                    continue;
                }
                final MemoryReservation reservation = reserved;
                if (execute(() -> runDecode(request, reservation))) {
                    iterator.remove();
                } else {
                    reservation.releaseInternal();
                    break;
                }
            }
        }
    }

    private static void runDecode(DecodeRequest request, MemoryReservation reservation) {
        boolean reservationHandled = false;
        try {
            if (request.cancelled) {
                return;
            }
            if (!request.parsed) {
                boolean gif = GIFDecoder.checkMagic(request.data);
                ImageHeaderParser.Dimensions dimensions = gif
                        ? ImageHeaderParser.readGif(request.data) : ImageHeaderParser.read(request.data);
                if (dimensions != null && (dimensions.width() > TextureProvider.MAX_TEXTURE_SIZE
                        || dimensions.height() > TextureProvider.MAX_TEXTURE_SIZE)) {
                    String message = "Image is too big: " + dimensions.width() + "x" + dimensions.height();
                    Slideshow.LOGGER.warn("Failed to generate texture: {}", message);
                    throw new IOException(message);
                }
                long requiredBytes = dimensions == null ? estimateUnknownBytes(request.data.length)
                        : gif ? estimateGifBytes(dimensions.width(), dimensions.height(), request.data.length)
                        : estimateStaticBytes(dimensions.width(), dimensions.height(), request.data.length);
                request.gif = gif;
                request.dimensions = dimensions;
                request.reservationBytes = requiredBytes;
                request.parsed = true;
                long additional = requiredBytes - reservation.bytes();
                if (additional > 0 && !reservation.tryGrow(additional)) {
                    // Memory is currently held by other decodes; wait in the pending queue with
                    // the accurate estimate instead of failing the request.
                    reservationHandled = true;
                    reservation.releaseInternal();
                    requeue(request);
                    return;
                }
            }
            if (request.gif) {
                PreparedGif prepared = prepareGif(request.data, request.dimensions,
                        request.identifier, reservation);
                reservationHandled = true;
                try {
                    if (request.cancelled) {
                        prepared.cleanup();
                        return;
                    }
                    enqueueUpload(request, PendingUpload.ofGif(request, prepared));
                } catch (Throwable t) {
                    prepared.cleanup();
                    throw t;
                }
            } else {
                PreparedStatic prepared = prepareStatic(request.data, request.dimensions,
                        request.identifier, reservation);
                reservationHandled = true;
                try {
                    if (request.cancelled) {
                        prepared.cleanup();
                        return;
                    }
                    enqueueUpload(request, PendingUpload.ofStatic(request, prepared));
                } catch (Throwable t) {
                    prepared.cleanup();
                    throw t;
                }
            }
        } catch (Throwable t) {
            request.result.completeExceptionally(unwrap(t));
        } finally {
            if (!reservationHandled) {
                reservation.releaseInternal();
            }
            schedulePending();
        }
    }

    private static void requeue(DecodeRequest request) {
        synchronized (SCHEDULER_LOCK) {
            if (!request.cancelled) {
                PENDING.addLast(request);
            }
        }
    }

    private static PreparedGif prepareGif(byte[] data, @Nullable ImageHeaderParser.Dimensions expected,
                                          Identifier identifier, MemoryReservation reservation) {
        NativeImage image = null;
        try {
            GIFDecoder decoder = new GIFDecoder(ByteBuffer.wrap(data), new LZWDecoder());
            int width = decoder.getScreenWidth();
            int height = decoder.getScreenHeight();
            if (width <= 0 || height <= 0) {
                throw new IOException("Invalid GIF dimensions: " + width + "x" + height);
            }
            if (width > TextureProvider.MAX_TEXTURE_SIZE || height > TextureProvider.MAX_TEXTURE_SIZE) {
                throw new IOException("Image is too big: " + width + "x" + height);
            }
            long requiredBytes = estimateGifBytes(width, height, data.length);
            if (expected != null) {
                if (width != expected.width() || height != expected.height()
                        || requiredBytes > reservation.bytes()) {
                    throw new IOException("GIF dimensions changed during decoding");
                }
            } else {
                growReservation(reservation, requiredBytes);
            }

            image = new NativeImage(width, height, true);
            ByteBuffer pixels = image.getPixelBytes();
            pixels.position(0);
            long firstFrameDelay = decoder.decodeNextFrame(pixels);

            PreparedGif prepared = new PreparedGif(identifier, decoder, width, height, image,
                    firstFrameDelay, reservation);
            image = null;
            return prepared;
        } catch (Throwable t) {
            closeQuietly(image);
            throw unwrap(t);
        }
    }

    private static PreparedStatic prepareStatic(byte[] data, @Nullable ImageHeaderParser.Dimensions expected,
                                                Identifier identifier, MemoryReservation reservation) {
        NativeImage image = null;
        NativeImage[] mipmaps = null;
        try {
            if (WebpToPng.isWebP(data)) {
                data = WebpToPng.webpToPng(data);
            }
            if (expected != null) {
                // Reserve for the converted PNG size before allocating the native image.
                growReservation(reservation,
                        estimateStaticBytes(expected.width(), expected.height(), data.length));
            }
            image = NativeImageReader.read(data);
            int sourceWidth = image.getWidth();
            int sourceHeight = image.getHeight();
            if (sourceWidth <= 0 || sourceHeight <= 0) {
                throw new IOException("Invalid image dimensions: " + sourceWidth + "x" + sourceHeight);
            }
            if (sourceWidth > TextureProvider.MAX_TEXTURE_SIZE || sourceHeight > TextureProvider.MAX_TEXTURE_SIZE) {
                throw new IOException("Image is too big: " + sourceWidth + "x" + sourceHeight);
            }
            if (expected != null) {
                if (sourceWidth != expected.width() || sourceHeight != expected.height()) {
                    throw new IOException("Image dimensions changed during decoding");
                }
            } else {
                growReservation(reservation,
                        estimateStaticBytes(sourceWidth, sourceHeight, data.length));
            }

            image = StaticTextureProvider.downscaleIfNeeded(image, Config.getMaxTextureSize());
            int width = image.getWidth();
            int height = image.getHeight();
            Transparency transparency = image.computeTransparency();
            int maxLevel = StaticTextureProvider.clampMipLevel(width, height);
            mipmaps = MipmapGenerator.generateMipLevels(identifier, new NativeImage[]{image}, maxLevel,
                    MipmapStrategy.AUTO, 0.0F, transparency);
            PreparedStatic prepared = new PreparedStatic(identifier, width, height, mipmaps,
                    transparency.isOpaque(), reservation);
            mipmaps = null;
            image = null;
            return prepared;
        } catch (Throwable t) {
            if (mipmaps != null) {
                for (NativeImage mipmap : mipmaps) {
                    closeQuietly(mipmap);
                }
            } else {
                closeQuietly(image);
            }
            throw unwrap(t);
        }
    }

    private static TextureProvider uploadStatic(PreparedStatic prepared) {
        return StaticTextureProvider.createUploaded(prepared.identifier, prepared.width, prepared.height,
                prepared.mipmaps, prepared.opaque);
    }

    private static TextureProvider uploadGif(PreparedGif prepared) {
        GpuTexture texture = null;
        GpuTextureView view = null;
        TextureResources resources = null;
        try {
            GpuDevice device = RenderSystem.getDevice();
            texture = SlideTextures.createTexture("Slideshow GIF " + prepared.identifier,
                    prepared.width, prepared.height);
            view = device.createTextureView(texture);
            GpuSampler sampler = SlideTextures.createSampler(FilterMode.NEAREST, false);
            resources = new TextureResources(texture, view, sampler);

            prepared.image.writeToGpuTexture(device.createCommandEncoder(), texture);
            RenderType renderType = SlideTextures.register(prepared.identifier, resources);
            AnimatedTextureProvider provider = AnimatedTextureProvider.createUploaded(
                    prepared.identifier, prepared.decoder, prepared.image,
                    prepared.firstFrameDelay, resources, renderType, prepared.reservation);
            prepared.transferred = true;
            resources = null;
            return provider;
        } catch (Throwable t) {
            SlideTextures.cleanupGpuResources(resources, view, texture);
            Slideshow.LOGGER.warn("Failed to generate texture", t);
            throw new CompletionException(t);
        }
    }

    static void cleanupAsync(Runnable cleanup) {
        Runnable guarded = () -> {
            try {
                cleanup.run();
            } catch (Throwable t) {
                Slideshow.LOGGER.debug("Failed to clean up prepared texture", t);
            }
        };
        if (!execute(guarded)) {
            CLEANUP_EXECUTOR.execute(guarded);
        }
    }

    static boolean execute(Runnable task) {
        while (true) {
            ThreadPoolExecutor executor = getExecutor();
            try {
                executor.execute(task);
                return true;
            } catch (RejectedExecutionException e) {
                if (getExecutor() == executor) {
                    return false;
                }
            }
        }
    }

    private static ThreadPoolExecutor getExecutor() {
        int threads = Math.clamp(Config.getAsyncDecodeThreads(),
                Config.MIN_ASYNC_DECODE_THREADS, Config.MAX_ASYNC_DECODE_THREADS);
        ThreadPoolExecutor executor = sExecutor;
        if (executor != null && !executor.isShutdown() && executor.getMaximumPoolSize() == threads) {
            return executor;
        }
        synchronized (EXECUTOR_LOCK) {
            executor = sExecutor;
            if (executor == null || executor.isShutdown() || executor.getMaximumPoolSize() != threads) {
                if (executor != null) {
                    executor.shutdown();
                }
                sExecutor = executor = createExecutor(threads);
            }
            return executor;
        }
    }

    private static ThreadPoolExecutor createExecutor(int threads) {
        int queueCapacity = Math.max(16, threads * 8);
        return new ThreadPoolExecutor(threads, threads,
                0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(queueCapacity),
                runnable -> {
                    Thread thread = new Thread(runnable,
                            "SlideShow-Decode-" + THREAD_INDEX.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    private static long memoryLimitBytes() {
        int mb = Math.clamp(Config.getAsyncDecodeMemoryMB(),
                Config.MIN_ASYNC_DECODE_MEMORY_MB, Config.MAX_ASYNC_DECODE_MEMORY_MB);
        return (long) mb * 1024L * 1024L;
    }

    private static MemoryReservation tryReserve(long bytes) {
        long limit = memoryLimitBytes();
        while (true) {
            long used = RESERVED_BYTES.get();
            if (used + bytes > limit) {
                return null;
            }
            if (RESERVED_BYTES.compareAndSet(used, used + bytes)) {
                return new MemoryReservation(bytes);
            }
        }
    }

    private static MemoryReservation tryReserveExclusive(long bytes) {
        return RESERVED_BYTES.compareAndSet(0L, bytes) ? new MemoryReservation(bytes) : null;
    }

    private static long estimateStaticBytes(int width, int height, int dataLength) {
        int maxLevel = StaticTextureProvider.clampMipLevel(width, height);
        long total = 0L;
        for (int level = 0; level <= maxLevel; ++level) {
            long w = Math.max(1, width >> level);
            long h = Math.max(1, height >> level);
            total += w * h * 4L;
        }
        return total + Math.max(0, dataLength);
    }

    private static long estimateGifBytes(int width, int height, int dataLength) {
        return 9L * width * height + Math.max(0, dataLength) + 4096L;
    }

    private static long estimateUnknownBytes(int dataLength) {
        // The header has not been parsed yet: reserve the compressed data plus a minimal buffer,
        // then grow the reservation once the worker discovers the real dimensions.
        return Math.max(0, dataLength) + 4096L;
    }

    private static void growReservation(MemoryReservation reservation, long requiredBytes) throws IOException {
        long additional = requiredBytes - reservation.bytes();
        if (additional > 0 && !reservation.tryGrow(additional)) {
            throw new IOException("Decode memory budget exceeded");
        }
    }

    private static CompletionException unwrap(Throwable t) {
        return t instanceof CompletionException completionException
                ? completionException : new CompletionException(t);
    }

    private static void closeQuietly(NativeImage image) {
        if (image != null) {
            try {
                image.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class DecodeRequest {
        final byte[] data;
        final Identifier identifier;
        volatile long reservationBytes;
        @Nullable
        volatile ImageHeaderParser.Dimensions dimensions;
        volatile boolean gif;
        volatile boolean parsed;
        final CompletableFuture<TextureProvider> result = new CompletableFuture<>();
        volatile boolean cancelled;
        volatile PendingUpload pendingUpload; // guarded by UPLOAD_LOCK

        DecodeRequest(byte[] data, Identifier identifier, long reservationBytes) {
            this.data = data;
            this.identifier = identifier;
            this.reservationBytes = reservationBytes;
        }
    }

    static final class MemoryReservation {
        private long bytes;
        private boolean released;

        MemoryReservation(long bytes) {
            this.bytes = bytes;
        }

        synchronized long bytes() {
            return bytes;
        }

        synchronized boolean tryGrow(long additional) {
            if (released) {
                return false;
            }
            if (additional <= 0) {
                return true;
            }
            final long limit = memoryLimitBytes();
            while (true) {
                long used = RESERVED_BYTES.get();
                long target = used + additional;
                if (target > limit && used != bytes) {
                    return false;
                }
                if (RESERVED_BYTES.compareAndSet(used, target)) {
                    bytes += additional;
                    return true;
                }
            }
        }

        void release() {
            long toRelease = markReleased();
            if (toRelease >= 0) {
                RESERVED_BYTES.addAndGet(-toRelease);
                schedulePending();
            }
        }

        private void releaseInternal() {
            long toRelease = markReleased();
            if (toRelease >= 0) {
                RESERVED_BYTES.addAndGet(-toRelease);
            }
        }

        private synchronized long markReleased() {
            if (released) {
                return -1;
            }
            released = true;
            return bytes;
        }
    }

    private record PendingUpload(DecodeRequest request, PreparedStatic staticImage, PreparedGif gif) {
        static PendingUpload ofStatic(DecodeRequest request, PreparedStatic prepared) {
            return new PendingUpload(request, prepared, null);
        }

        static PendingUpload ofGif(DecodeRequest request, PreparedGif prepared) {
            return new PendingUpload(request, null, prepared);
        }

        void cleanupPrepared() {
            if (staticImage != null) {
                staticImage.cleanup();
            }
            if (gif != null) {
                gif.cleanup();
            }
        }
    }

    private static final class PreparedStatic {
        final Identifier identifier;
        final int width, height;
        final NativeImage[] mipmaps;
        final boolean opaque;
        private final MemoryReservation reservation;
        private final AtomicBoolean cleaned = new AtomicBoolean();

        PreparedStatic(Identifier identifier, int width, int height, NativeImage[] mipmaps,
                       boolean opaque, MemoryReservation reservation) {
            this.identifier = identifier;
            this.width = width;
            this.height = height;
            this.mipmaps = mipmaps;
            this.opaque = opaque;
            this.reservation = reservation;
        }

        void cleanup() {
            if (!cleaned.compareAndSet(false, true)) {
                return;
            }
            for (NativeImage mipmap : mipmaps) {
                closeQuietly(mipmap);
            }
            reservation.release();
        }
    }

    private static final class PreparedGif {
        final Identifier identifier;
        final GIFDecoder decoder;
        final int width, height;
        final NativeImage image;
        final long firstFrameDelay;
        final MemoryReservation reservation;
        private final AtomicBoolean cleaned = new AtomicBoolean();
        volatile boolean transferred;

        PreparedGif(Identifier identifier, GIFDecoder decoder, int width, int height,
                    NativeImage image, long firstFrameDelay, MemoryReservation reservation) {
            this.identifier = identifier;
            this.decoder = decoder;
            this.width = width;
            this.height = height;
            this.image = image;
            this.firstFrameDelay = firstFrameDelay;
            this.reservation = reservation;
        }

        void cleanup() {
            if (transferred || !cleaned.compareAndSet(false, true)) {
                return;
            }
            closeQuietly(image);
            reservation.release();
        }
    }
}
