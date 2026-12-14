package org.teacon.slides.texture;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Transparency;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.MipmapGenerator;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import org.teacon.slides.Slideshow;
import org.teacon.slides.config.Config;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Coordinates optional experimental off-thread image decoding.
 * CPU decoding happens on a bounded worker pool, while all GPU work stays on the render thread.
 * Requests wait for the off-heap memory budget instead of falling back to render-thread decoding.
 */
public final class SlideDecodeService {
    private static final Executor RENDER_EXECUTOR = r -> Minecraft.getInstance().execute(r);
    private static final AtomicLong RESERVED_BYTES = new AtomicLong();
    private static final AtomicInteger THREAD_INDEX = new AtomicInteger();
    private static final Object EXECUTOR_LOCK = new Object();
    private static volatile ThreadPoolExecutor sExecutor;

    private static final Object SCHEDULER_LOCK = new Object();
    private static final ArrayDeque<DecodeRequest> PENDING = new ArrayDeque<>();
    private static final Object UPLOAD_LOCK = new Object();
    private static final ArrayDeque<PendingUpload> UPLOADS = new ArrayDeque<>();
    private static final long UPLOAD_TIME_BUDGET_NANOS = 3_000_000L; // 3 ms per frame after the first upload

    private SlideDecodeService() {
    }

    public static CompletableFuture<TextureProvider> createTexture(byte[] data) {
        if (!Config.isAsyncDecodeEnabled()) {
            return createSync(data);
        }

        boolean gif = GIFDecoder.checkMagic(data);
        ImageDimensions dimensions = gif ? readGifDimensions(data) : readImageDimensions(data);
        if (dimensions == null) {
            // Unknown format or truncated header: use the normal synchronous path.
            return createSync(data);
        }
        if (!gif) {
            long pixels = (long) dimensions.width() * dimensions.height();
            if (pixels < Config.getAsyncDecodeThresholdPixels()) {
                return createSync(data);
            }
        }
        if (dimensions.width() > TextureProvider.MAX_TEXTURE_SIZE
                || dimensions.height() > TextureProvider.MAX_TEXTURE_SIZE) {
            String message = "Image is too big: " + dimensions.width() + "x" + dimensions.height();
            Slideshow.LOGGER.warn("Failed to generate texture: {}", message);
            return CompletableFuture.failedFuture(new IOException(message));
        }

        long bytes = gif ? estimateGifBytes(dimensions.width(), dimensions.height())
                : estimateStaticBytes(dimensions.width(), dimensions.height(), data.length);
        if (bytes > memoryLimitBytes()) {
            Slideshow.LOGGER.debug("Async decode request ({} bytes) exceeds off-heap budget ({} MB), decoding synchronously",
                    bytes, Config.getAsyncDecodeMemoryMB());
            return createSync(data);
        }

        Identifier identifier = SlideTextures.nextIdentifier();
        DecodeRequest request = new DecodeRequest(data, dimensions, identifier, gif, bytes);
        request.result.whenComplete((provider, error) -> {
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
                while (!UPLOADS.isEmpty()) {
                    PendingUpload candidate = UPLOADS.pollFirst();
                    DecodeRequest request = candidate.request;
                    if (request.pendingUpload == candidate) {
                        request.pendingUpload = null;
                    }
                    if (request.cancelled) {
                        cancelledUpload = candidate;
                        break;
                    }
                    upload = candidate;
                    break;
                }
            }
            if (cancelledUpload != null) {
                cancelledUpload.cleanupPrepared();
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

    private static CompletableFuture<TextureProvider> createSync(byte[] data) {
        boolean gif = GIFDecoder.checkMagic(data);
        return CompletableFuture.supplyAsync(() -> decodeSync(data, gif), RENDER_EXECUTOR);
    }

    private static TextureProvider decodeSync(byte[] data, boolean gif) {
        return gif ? new AnimatedTextureProvider(data) : new StaticTextureProvider(data);
    }

    private static void fallbackSync(DecodeRequest request) {
        CompletableFuture.supplyAsync(() -> decodeSync(request.data, request.gif), RENDER_EXECUTOR)
                .whenComplete((provider, error) -> {
                    if (request.result.isCancelled()) {
                        if (provider != null) {
                            provider.close();
                        }
                    } else if (error != null) {
                        request.result.completeExceptionally(unwrap(error));
                    } else if (provider != null && !request.result.complete(provider)) {
                        provider.close();
                    }
                });
    }

    private static void performUpload(PendingUpload upload) {
        DecodeRequest request = upload.request;
        TextureProvider provider = null;
        try {
            if (upload.gif != null) {
                provider = uploadGif(upload.gif);
            } else {
                provider = uploadStatic(upload.staticImage);
                upload.staticImage.cleanup();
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
            upload.cleanupPrepared();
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
            toClean.cleanupPrepared();
        }
        schedulePending();
    }

    private static void schedulePending() {
        synchronized (SCHEDULER_LOCK) {
            if (PENDING.isEmpty()) {
                return;
            }
            ThreadPoolExecutor executor = getExecutor();
            Iterator<DecodeRequest> iterator = PENDING.iterator();
            while (iterator.hasNext()) {
                DecodeRequest request = iterator.next();
                if (request.cancelled) {
                    iterator.remove();
                    continue;
                }
                if (request.reservationBytes > memoryLimitBytes()) {
                    iterator.remove();
                    fallbackSync(request);
                    continue;
                }
                MemoryReservation reservation = tryReserve(request.reservationBytes);
                if (reservation == null) {
                    continue;
                }
                if (executeRaw(executor, () -> runDecode(request, reservation))) {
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
            if (request.gif) {
                PreparedGif prepared = prepareGif(request.data, request.dimensions,
                        request.identifier, reservation);
                reservationHandled = true;
                if (request.cancelled) {
                    prepared.cleanup();
                    return;
                }
                enqueueUpload(request, PendingUpload.ofGif(request, prepared));
            } else {
                PreparedStatic prepared = prepareStatic(request.data, request.dimensions,
                        request.identifier, reservation);
                reservationHandled = true;
                if (request.cancelled) {
                    prepared.cleanup();
                    return;
                }
                enqueueUpload(request, PendingUpload.ofStatic(request, prepared));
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

    private static PreparedGif prepareGif(byte[] data, ImageDimensions expected,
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
            if (width != expected.width() || height != expected.height()
                    || estimateGifBytes(width, height) > reservation.bytes()) {
                throw new IOException("GIF dimensions changed during decoding");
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

    private static PreparedStatic prepareStatic(byte[] data, ImageDimensions expected,
                                                Identifier identifier, MemoryReservation reservation) {
        NativeImage image = null;
        NativeImage[] mipmaps = null;
        try {
            image = NativeImage.read(data);
            int sourceWidth = image.getWidth();
            int sourceHeight = image.getHeight();
            if (sourceWidth <= 0 || sourceHeight <= 0) {
                throw new IOException("Invalid image dimensions: " + sourceWidth + "x" + sourceHeight);
            }
            if (sourceWidth > TextureProvider.MAX_TEXTURE_SIZE || sourceHeight > TextureProvider.MAX_TEXTURE_SIZE) {
                throw new IOException("Image is too big: " + sourceWidth + "x" + sourceHeight);
            }
            if (sourceWidth != expected.width() || sourceHeight != expected.height()
                    || estimateStaticBytes(sourceWidth, sourceHeight, data.length) > reservation.bytes()) {
                throw new IOException("Image dimensions changed during decoding");
            }

            image = StaticTextureProvider.downscaleIfNeeded(image, Config.getMaxTextureSize());
            int width = image.getWidth();
            int height = image.getHeight();
            Transparency transparency = image.computeTransparency();
            if (Config.isGpuMipmapGenerationEnabled()) {
                PreparedStatic prepared = new PreparedStatic(identifier, width, height, null, image,
                        transparency.isOpaque(), reservation);
                image = null;
                return prepared;
            }
            int maxLevel = StaticTextureProvider.clampMipLevel(width, height, StaticTextureProvider.MAX_MIP_LEVEL);
            mipmaps = MipmapGenerator.generateMipLevels(identifier, new NativeImage[]{image}, maxLevel,
                    MipmapStrategy.AUTO, 0.0F, transparency);
            PreparedStatic prepared = new PreparedStatic(identifier, width, height, mipmaps, null,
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
        if (prepared.mipmaps != null) {
            return StaticTextureProvider.createUploaded(prepared.identifier, prepared.width, prepared.height,
                    prepared.mipmaps, prepared.opaque);
        }
        return StaticTextureProvider.createUploadedFromBase(prepared.identifier, prepared.width, prepared.height,
                prepared.baseImage, prepared.opaque);
    }

    private static TextureProvider uploadGif(PreparedGif prepared) {
        GpuTexture texture = null;
        GpuTextureView view = null;
        TextureResources resources = null;
        try {
            GpuDevice device = RenderSystem.getDevice();
            texture = SlideTextures.createTexture("Slideshow GIF " + prepared.identifier,
                    prepared.width, prepared.height, 1);
            view = device.createTextureView(texture);
            GpuSampler sampler = SlideTextures.createSampler(FilterMode.LINEAR, FilterMode.NEAREST, false);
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
            if (resources != null) {
                try {
                    resources.close();
                } catch (Throwable ignored) {
                }
            } else {
                if (view != null) {
                    try {
                        view.close();
                    } catch (Throwable ignored) {
                    }
                }
                if (texture != null) {
                    try {
                        texture.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
            Slideshow.LOGGER.warn("Failed to generate texture", t);
            throw new CompletionException(t);
        }
    }

    static boolean execute(Runnable task) {
        try {
            getExecutor().execute(task);
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    private static boolean executeRaw(ThreadPoolExecutor executor, Runnable task) {
        try {
            executor.execute(task);
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    private static ThreadPoolExecutor getExecutor() {
        int threads = Math.max(Config.MIN_ASYNC_DECODE_THREADS,
                Math.min(Config.MAX_ASYNC_DECODE_THREADS, Config.getAsyncDecodeThreads()));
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
                int queueCapacity = Math.max(16, threads * 8);
                ThreadPoolExecutor created = new ThreadPoolExecutor(threads, threads,
                        0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(queueCapacity),
                        runnable -> {
                            Thread thread = new Thread(runnable,
                                    "SlideShow-Decode-" + THREAD_INDEX.incrementAndGet());
                            thread.setDaemon(true);
                            return thread;
                        },
                        new ThreadPoolExecutor.AbortPolicy());
                sExecutor = executor = created;
            }
            return executor;
        }
    }

    private static long memoryLimitBytes() {
        int mb = Math.max(Config.MIN_ASYNC_DECODE_MEMORY_MB,
                Math.min(Config.MAX_ASYNC_DECODE_MEMORY_MB, Config.getAsyncDecodeMemoryMB()));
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

    private static long estimateStaticBytes(int width, int height, int dataLength) {
        int maxLevel = StaticTextureProvider.clampMipLevel(width, height, StaticTextureProvider.MAX_MIP_LEVEL);
        long total = 0L;
        for (int level = 0; level <= maxLevel; ++level) {
            long w = Math.max(1, width >> level);
            long h = Math.max(1, height >> level);
            total += w * h * 4L;
        }
        return total + Math.max(0, dataLength);
    }

    private static long estimateGifBytes(int width, int height) {
        return (long) width * height * 4L;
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

    private static ImageDimensions readGifDimensions(byte[] data) {
        if (!GIFDecoder.checkMagic(data) || data.length < 10) {
            return null;
        }
        int width = (data[6] & 0xFF) | ((data[7] & 0xFF) << 8);
        int height = (data[8] & 0xFF) | ((data[9] & 0xFF) << 8);
        return width > 0 && height > 0 ? new ImageDimensions(width, height) : null;
    }

    private static ImageDimensions readImageDimensions(byte[] data) {
        ImageDimensions dimensions = readPngDimensions(data);
        if (dimensions == null) {
            dimensions = readJpegDimensions(data);
        }
        if (dimensions == null) {
            dimensions = readBmpDimensions(data);
        }
        return dimensions;
    }

    private static ImageDimensions readPngDimensions(byte[] data) {
        if (data.length < 24) {
            return null;
        }
        if ((data[0] & 0xFF) != 0x89 || data[1] != 'P' || data[2] != 'N' || data[3] != 'G'
                || data[4] != 0x0D || data[5] != 0x0A || data[6] != 0x1A || data[7] != 0x0A) {
            return null;
        }
        if (readIntBE(data, 8) != 13
                || data[12] != 'I' || data[13] != 'H' || data[14] != 'D' || data[15] != 'R') {
            return null;
        }
        int width = readIntBE(data, 16);
        int height = readIntBE(data, 20);
        return width > 0 && height > 0 ? new ImageDimensions(width, height) : null;
    }

    private static ImageDimensions readJpegDimensions(byte[] data) {
        if (data.length < 4 || (data[0] & 0xFF) != 0xFF || (data[1] & 0xFF) != 0xD8) {
            return null;
        }
        int pos = 2;
        while (pos + 1 < data.length) {
            if ((data[pos] & 0xFF) != 0xFF) {
                pos++;
                continue;
            }
            while (pos < data.length && (data[pos] & 0xFF) == 0xFF) {
                pos++;
            }
            if (pos >= data.length) {
                return null;
            }
            int marker = data[pos] & 0xFF;
            pos++;
            if (marker == 0x00 || marker == 0x01 || marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7)) {
                continue;
            }
            if (marker == 0xD9 || marker == 0xDA) {
                return null;
            }
            if (pos + 2 > data.length) {
                return null;
            }
            int segmentLength = ((data[pos] & 0xFF) << 8) | (data[pos + 1] & 0xFF);
            if (segmentLength < 2 || pos + segmentLength > data.length) {
                return null;
            }
            if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                if (segmentLength < 7) {
                    return null;
                }
                int height = ((data[pos + 3] & 0xFF) << 8) | (data[pos + 4] & 0xFF);
                int width = ((data[pos + 5] & 0xFF) << 8) | (data[pos + 6] & 0xFF);
                return width > 0 && height > 0 ? new ImageDimensions(width, height) : null;
            }
            pos += segmentLength;
        }
        return null;
    }

    private static ImageDimensions readBmpDimensions(byte[] data) {
        if (data.length < 26 || data[0] != 'B' || data[1] != 'M') {
            return null;
        }
        int dibHeaderSize = readIntLE(data, 14);
        int width;
        int height;
        if (dibHeaderSize == 12) {
            // BITMAPCOREHEADER uses 16-bit unsigned dimensions
            width = (data[18] & 0xFF) | ((data[19] & 0xFF) << 8);
            height = (data[20] & 0xFF) | ((data[21] & 0xFF) << 8);
        } else {
            width = readIntLE(data, 18);
            height = readIntLE(data, 22);
        }
        if (width <= 0 || height == 0 || height == Integer.MIN_VALUE) {
            return null;
        }
        if (height < 0) {
            height = -height;
        }
        return new ImageDimensions(width, height);
    }

    private static int readIntBE(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    private static int readIntLE(byte[] data, int offset) {
        return (data[offset] & 0xFF)
                | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16)
                | ((data[offset + 3] & 0xFF) << 24);
    }

    private record ImageDimensions(int width, int height) {
    }

    private static final class DecodeRequest {
        final byte[] data;
        final ImageDimensions dimensions;
        final Identifier identifier;
        final boolean gif;
        final long reservationBytes;
        final CompletableFuture<TextureProvider> result = new CompletableFuture<>();
        volatile boolean cancelled;
        volatile PendingUpload pendingUpload; // guarded by UPLOAD_LOCK

        DecodeRequest(byte[] data, ImageDimensions dimensions, Identifier identifier,
                      boolean gif, long reservationBytes) {
            this.data = data;
            this.dimensions = dimensions;
            this.identifier = identifier;
            this.gif = gif;
            this.reservationBytes = reservationBytes;
        }
    }

    static final class MemoryReservation {
        private final long bytes;
        private final AtomicBoolean released = new AtomicBoolean();

        MemoryReservation(long bytes) {
            this.bytes = bytes;
        }

        long bytes() {
            return bytes;
        }

        void release() {
            if (released.compareAndSet(false, true)) {
                RESERVED_BYTES.addAndGet(-bytes);
                schedulePending();
            }
        }

        private void releaseInternal() {
            if (released.compareAndSet(false, true)) {
                RESERVED_BYTES.addAndGet(-bytes);
            }
        }
    }

    private static final class PendingUpload {
        final DecodeRequest request;
        final PreparedStatic staticImage;
        final PreparedGif gif;

        private PendingUpload(DecodeRequest request, PreparedStatic staticImage, PreparedGif gif) {
            this.request = request;
            this.staticImage = staticImage;
            this.gif = gif;
        }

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
        final NativeImage baseImage;
        final boolean opaque;
        private final MemoryReservation reservation;
        private final AtomicBoolean cleaned = new AtomicBoolean();

        PreparedStatic(Identifier identifier, int width, int height, NativeImage[] mipmaps,
                       NativeImage baseImage, boolean opaque, MemoryReservation reservation) {
            this.identifier = identifier;
            this.width = width;
            this.height = height;
            this.mipmaps = mipmaps;
            this.baseImage = baseImage;
            this.opaque = opaque;
            this.reservation = reservation;
        }

        void cleanup() {
            if (!cleaned.compareAndSet(false, true)) {
                return;
            }
            if (mipmaps != null) {
                for (NativeImage mipmap : mipmaps) {
                    closeQuietly(mipmap);
                }
            } else {
                closeQuietly(baseImage);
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
