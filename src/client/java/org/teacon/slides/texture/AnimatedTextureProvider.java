package org.teacon.slides.texture;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import org.teacon.slides.Slideshow;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class AnimatedTextureProvider implements TextureProvider {
    private static final LZWDecoder gRenderThreadDecoder = new LZWDecoder();

    private final GIFDecoder mDecoder;
    private final Identifier mIdentifier;
    private final int mWidth;
    private final int mHeight;
    private final boolean mAsync;
    private final SlideDecodeService.MemoryReservation mReservation;
    private volatile NativeImage mImage;
    private TextureResources mResources;
    private final RenderType mRenderType;
    private final RenderType mLowAlphaRenderType;
    private volatile boolean mClosed;

    // State used only in asynchronous mode
    private final Object mAsyncLock = new Object();
    private final AtomicBoolean mDecodeScheduled = new AtomicBoolean();
    private final AtomicBoolean mNativeReleased = new AtomicBoolean();
    private boolean mDecodeInFlight; // guarded by mAsyncLock
    private volatile boolean mNextFrameReady;
    private volatile boolean mDecodeStopped;
    private volatile long mPendingDelay;

    private long mFrameStartTime;
    private long mFrameDelayTime;

    public AnimatedTextureProvider(byte[] data) {
        this.mAsync = false;
        this.mReservation = null;
        this.mIdentifier = SlideTextures.nextIdentifier();
        GpuTexture texture = null;
        GpuTextureView view = null;
        try {
            if (data.length >= 10) {
                int headerWidth = (data[6] & 0xFF) | ((data[7] & 0xFF) << 8);
                int headerHeight = (data[8] & 0xFF) | ((data[9] & 0xFF) << 8);
                if (headerWidth == 0 || headerHeight == 0
                        || headerWidth > MAX_TEXTURE_SIZE || headerHeight > MAX_TEXTURE_SIZE) {
                    throw new IOException("Image is too big: " + headerWidth + "x" + headerHeight);
                }
            }
            this.mDecoder = new GIFDecoder(ByteBuffer.wrap(data), gRenderThreadDecoder);
            final int width = this.mDecoder.getScreenWidth();
            final int height = this.mDecoder.getScreenHeight();
            if (width <= 0 || height <= 0) {
                throw new IOException("Invalid image dimensions: " + width + "x" + height);
            }
            if (width > MAX_TEXTURE_SIZE || height > MAX_TEXTURE_SIZE) {
                throw new IOException("Image is too big: " + width + "x" + height);
            }
            this.mWidth = width;
            this.mHeight = height;

            this.mImage = new NativeImage(width, height, true);
            ByteBuffer pixels = this.mImage.getPixelBytes();
            pixels.position(0);
            this.mFrameDelayTime = this.mDecoder.decodeNextFrame(pixels);

            GpuDevice device = RenderSystem.getDevice();
            texture = SlideTextures.createTexture("Slideshow GIF " + this.mIdentifier, width, height);
            view = device.createTextureView(texture);
            GpuSampler sampler = SlideTextures.createSampler(FilterMode.NEAREST, false);
            this.mImage.writeToGpuTexture(device.createCommandEncoder(), texture);

            this.mResources = new TextureResources(texture, view, sampler);
            texture = null;
            view = null;
            this.mRenderType = SlideTextures.register(this.mIdentifier, this.mResources);
            this.mLowAlphaRenderType = SlideRenderTypes.lowAlpha(this.mIdentifier);
        } catch (Throwable t) {
            SlideTextures.cleanupGpuResources(null, view, texture);
            this.close();
            throw new CompletionException(t);
        }
    }

    private AnimatedTextureProvider(Identifier identifier, GIFDecoder decoder, NativeImage image,
                                    int width, int height, long firstFrameDelay, TextureResources resources,
                                    RenderType renderType, SlideDecodeService.MemoryReservation reservation) {
        this.mAsync = true;
        this.mReservation = reservation;
        this.mIdentifier = identifier;
        this.mDecoder = decoder;
        this.mWidth = width;
        this.mHeight = height;
        this.mImage = image;
        this.mFrameDelayTime = firstFrameDelay;
        this.mResources = resources;
        this.mRenderType = renderType;
        this.mLowAlphaRenderType = SlideRenderTypes.lowAlpha(identifier);
    }

    static AnimatedTextureProvider createUploaded(Identifier identifier, GIFDecoder decoder, NativeImage image,
                                                  long firstFrameDelay, TextureResources resources,
                                                  RenderType renderType, SlideDecodeService.MemoryReservation reservation) {
        return new AnimatedTextureProvider(identifier, decoder, image,
                decoder.getScreenWidth(), decoder.getScreenHeight(),
                firstFrameDelay, resources, renderType, reservation);
    }

    @Nonnull
    @Override
    public RenderType updateAndGet(long tick, float partialTick, int alpha) {
        final RenderType renderType = SlideRenderTypes.isLowAlpha(alpha) ? mLowAlphaRenderType : mRenderType;
        long timeMillis = (long) ((tick + partialTick) * 50);
        if (!mAsync) {
            if (mFrameStartTime == 0) {
                mFrameStartTime = timeMillis;
            } else if (mFrameStartTime + mFrameDelayTime <= timeMillis) {
                try {
                    // Decode directly into the NativeImage backing memory, then upload in place
                    ByteBuffer pixels = mImage.getPixelBytes();
                    pixels.position(0);
                    mFrameDelayTime = mDecoder.decodeNextFrame(pixels);
                    mImage.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), mResources.texture());
                } catch (Exception e) {
                    // If an exception occurs, keep the texture image as the last frame and no longer update
                    mFrameDelayTime = Integer.MAX_VALUE;
                }
                // Don't skip frames if FPS is low
                mFrameStartTime = timeMillis;
            }
            return renderType;
        }

        if (mClosed) {
            return renderType;
        }
        if (mFrameStartTime == 0) {
            mFrameStartTime = timeMillis;
        }
        if (!mDecodeStopped && !mNextFrameReady && !mDecodeScheduled.get()) {
            scheduleNextFrameDecode();
        }
        if (!mClosed && mNextFrameReady && mFrameStartTime + mFrameDelayTime <= timeMillis) {
            boolean uploaded = true;
            try {
                // The worker is idle while a frame is ready, and is only restarted after this upload
                mImage.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), mResources.texture());
            } catch (Exception e) {
                uploaded = false;
                mDecodeStopped = true;
            }
            mFrameDelayTime = uploaded ? mPendingDelay : Integer.MAX_VALUE;
            mFrameStartTime = timeMillis;
            mNextFrameReady = false;
            mDecodeScheduled.set(false);
            if (!mDecodeStopped) {
                scheduleNextFrameDecode();
            }
        }
        return renderType;
    }

    private void scheduleNextFrameDecode() {
        if (mClosed || mDecodeStopped || mNextFrameReady) {
            return;
        }
        if (!mDecodeScheduled.compareAndSet(false, true)) {
            return;
        }
        final NativeImage target;
        synchronized (mAsyncLock) {
            if (mClosed || mDecodeStopped || mImage == null) {
                mDecodeScheduled.set(false);
                return;
            }
            target = mImage;
            mDecodeInFlight = true;
        }
        if (!SlideDecodeService.execute(() -> decodeNextFrameAsync(target))) {
            synchronized (mAsyncLock) {
                mDecodeInFlight = false;
            }
            mDecodeScheduled.set(false);
        }
    }

    private void decodeNextFrameAsync(NativeImage target) {
        long delay = 0L;
        boolean failed = false;
        try {
            ByteBuffer pixels = target.getPixelBytes();
            pixels.position(0);
            delay = mDecoder.decodeNextFrame(pixels);
        } catch (Throwable t) {
            failed = true;
            Slideshow.LOGGER.warn("Failed to decode GIF frame", t);
        }
        boolean cleanup = false;
        synchronized (mAsyncLock) {
            mDecodeInFlight = false;
            if (mClosed) {
                cleanup = true;
            } else if (failed) {
                mDecodeStopped = true;
            } else {
                mPendingDelay = delay;
                mNextFrameReady = true;
            }
        }
        if (cleanup) {
            closeNativeResources();
        }
    }

    private void closeNativeResources() {
        if (!mNativeReleased.compareAndSet(false, true)) {
            return;
        }
        NativeImage image = mImage;
        mImage = null;
        if (image != null) {
            try {
                image.close();
            } catch (Throwable ignored) {
            }
        }
        if (mReservation != null) {
            mReservation.release();
        }
    }

    @Override
    public int getWidth() {
        return mWidth;
    }

    @Override
    public int getHeight() {
        return mHeight;
    }

    @Override
    public void close() {
        if (!mAsync) {
            if (!this.mClosed) {
                this.mClosed = true;
                SlideTextures.release(this.mIdentifier, this.mResources);
                this.mResources = null;
                if (this.mImage != null) {
                    this.mImage.close();
                    this.mImage = null;
                }
            }
            return;
        }
        boolean cleanupNow;
        synchronized (mAsyncLock) {
            if (mClosed) {
                return;
            }
            mClosed = true;
            cleanupNow = !mDecodeInFlight;
        }
        SlideTextures.release(this.mIdentifier, this.mResources);
        this.mResources = null;
        if (cleanupNow) {
            closeNativeResources();
        }
    }
}
