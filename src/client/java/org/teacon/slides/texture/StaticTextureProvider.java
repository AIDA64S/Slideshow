package org.teacon.slides.texture;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.teacon.slides.Slideshow;

import javax.annotation.Nonnull;
import java.util.concurrent.CompletionException;

public final class StaticTextureProvider implements TextureProvider {
    static final int MAX_MIP_LEVEL = 12;

    private final Identifier mIdentifier;
    private final int mWidth, mHeight;
    private TextureResources mResources;
    private final RenderType mRenderType;
    private final RenderType mOpaqueRenderType;
    private boolean mClosed;

    private StaticTextureProvider(Identifier identifier, UploadedTexture uploaded) {
        this.mIdentifier = identifier;
        this.mWidth = uploaded.width();
        this.mHeight = uploaded.height();
        this.mResources = uploaded.resources();
        this.mRenderType = uploaded.renderType();
        this.mOpaqueRenderType = uploaded.opaqueRenderType();
    }

    /**
     * Uploads an already-decoded static image (including its CPU-generated mip levels) on the render thread.
     * The caller keeps ownership of {@code mipmaps} and must close them after this method returns.
     */
    static StaticTextureProvider createUploaded(Identifier identifier, int width, int height,
                                                NativeImage[] mipmaps, boolean opaque) {
        return new StaticTextureProvider(identifier, uploadMipmaps(identifier, width, height, mipmaps, opaque));
    }

    private record UploadedTexture(int width, int height, TextureResources resources,
                                   RenderType renderType, RenderType opaqueRenderType) {
    }

    private static UploadedTexture uploadMipmaps(Identifier identifier, int width, int height,
                                                 NativeImage[] mipmaps, boolean opaque) {
        int usage = GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING;
        GpuTexture texture = null;
        GpuTextureView view = null;
        TextureResources resources = null;
        try {
            GpuDevice device = RenderSystem.getDevice();
            texture = SlideTextures.createTexture("Slideshow " + identifier, width, height, mipmaps.length, usage);
            view = device.createTextureView(texture);
            GpuSampler sampler = SlideTextures.createSampler(FilterMode.NEAREST, true);
            resources = new TextureResources(texture, view, sampler);
            CommandEncoder encoder = device.createCommandEncoder();
            for (int level = 0; level < mipmaps.length; ++level) {
                SlideTextures.upload(encoder, mipmaps[level], texture, level);
            }

            RenderType renderType = SlideTextures.register(identifier, resources);
            RenderType opaqueRenderType = opaque ? SlideTextures.opaqueRenderType(identifier) : null;
            UploadedTexture uploaded = new UploadedTexture(width, height, resources, renderType, opaqueRenderType);
            resources = null;
            return uploaded;
        } catch (Throwable t) {
            SlideTextures.cleanupGpuResources(resources, view, texture);
            Slideshow.LOGGER.warn("Failed to generate texture", t);
            throw wrapException(t);
        }
    }

    private static CompletionException wrapException(Throwable t) {
        return t instanceof CompletionException completionException
                ? completionException : new CompletionException(t);
    }

    static NativeImage downscaleIfNeeded(NativeImage image, int maxSize) {
        int width = image.getWidth();
        int height = image.getHeight();
        int longest = Math.max(width, height);
        if (maxSize <= 0 || longest <= maxSize) {
            return image;
        }
        float scale = (float) maxSize / longest;
        int targetWidth = Math.max(1, Math.round(width * scale));
        int targetHeight = Math.max(1, Math.round(height * scale));
        NativeImage resized = new NativeImage(targetWidth, targetHeight, true);
        boolean success = false;
        try {
            image.resizeSubRectTo(0, 0, width, height, resized);
            success = true;
            return resized;
        } finally {
            if (success) {
                image.close();
            } else {
                resized.close();
            }
        }
    }

    static int clampMipLevel(int width, int height) {
        int minDimension = Math.min(width, height);
        if (minDimension <= 1) {
            return 0;
        }
        return Math.min(MAX_MIP_LEVEL, Mth.log2(minDimension));
    }

    @Nonnull
    @Override
    public RenderType updateAndGet(long tick, float partialTick, int alpha) {
        if (alpha == 255 && this.mOpaqueRenderType != null) {
            return this.mOpaqueRenderType;
        }
        return this.mRenderType;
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
        if (!this.mClosed) {
            this.mClosed = true;
            SlideTextures.release(this.mIdentifier, this.mResources);
            this.mResources = null;
        }
    }
}
