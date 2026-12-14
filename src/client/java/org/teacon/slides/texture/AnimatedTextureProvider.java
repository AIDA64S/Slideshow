package org.teacon.slides.texture;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.device.GpuDevice;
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

public final class AnimatedTextureProvider implements TextureProvider {
    private static final LZWDecoder gRenderThreadDecoder = new LZWDecoder();

    private final GIFDecoder mDecoder;
    private final Identifier mIdentifier;
    private NativeImage mImage;
    private TextureResources mResources;
    private RenderType mRenderType;
    private boolean mClosed;

    private long mFrameStartTime;
    private long mFrameDelayTime;

    public AnimatedTextureProvider(byte[] data) {
        this.mIdentifier = SlideTextures.nextIdentifier();
        try {
            this.mDecoder = new GIFDecoder(ByteBuffer.wrap(data), gRenderThreadDecoder);
            final int width = this.mDecoder.getScreenWidth();
            final int height = this.mDecoder.getScreenHeight();
            if (width > MAX_TEXTURE_SIZE || height > MAX_TEXTURE_SIZE) {
                throw new IOException("Image is too big: " + width + "x" + height);
            }

            this.mImage = new NativeImage(width, height, true);
            this.mFrameDelayTime = this.mDecoder.decodeNextFrame(this.mImage.getPixelBytes());

            GpuDevice device = RenderSystem.getDevice();
            GpuTexture texture = SlideTextures.createTexture("Slideshow GIF " + this.mIdentifier, width, height, 1);
            GpuTextureView view = device.createTextureView(texture);
            GpuSampler sampler = SlideTextures.createSampler(FilterMode.LINEAR, FilterMode.NEAREST, false);
            this.mImage.writeToGpuTexture(device.createCommandEncoder(), texture);

            this.mResources = new TextureResources(texture, view, sampler);
            this.mRenderType = SlideTextures.register(this.mIdentifier, this.mResources);
        } catch (Throwable t) {
            this.close();
            throw new CompletionException(t);
        }
    }

    @Nonnull
    @Override
    public RenderType updateAndGet(long tick, float partialTick) {
        long timeMillis = (long) ((tick + partialTick) * 50);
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
        return mRenderType;
    }

    @Override
    public int getWidth() {
        return mDecoder.getScreenWidth();
    }

    @Override
    public int getHeight() {
        return mDecoder.getScreenHeight();
    }

    @Override
    public void close() {
        if (!this.mClosed) {
            this.mClosed = true;
            SlideTextures.release(this.mIdentifier, this.mResources);
            this.mResources = null;
            if (this.mImage != null) {
                this.mImage.close();
                this.mImage = null;
            }
        }
    }
}
