package org.teacon.slides.texture;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Transparency;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.MipmapGenerator;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.teacon.slides.Slideshow;
import org.teacon.slides.config.Config;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.util.concurrent.CompletionException;

public final class StaticTextureProvider implements TextureProvider {
    static final int MAX_MIP_LEVEL = 12;

    private final Identifier mIdentifier;
    private final int mWidth, mHeight;
    private TextureResources mResources;
    private RenderType mRenderType;
    private RenderType mOpaqueRenderType;
    private boolean mClosed;

    public StaticTextureProvider(@Nonnull byte[] data) {
        Identifier identifier = SlideTextures.nextIdentifier();
        NativeImage image = null;
        UploadedTexture uploaded;
        try {
            image = NativeImage.read(data);
            int sourceWidth = image.getWidth();
            int sourceHeight = image.getHeight();
            if (sourceWidth > MAX_TEXTURE_SIZE || sourceHeight > MAX_TEXTURE_SIZE) {
                throw new IOException("Image is too big: " + sourceWidth + "x" + sourceHeight);
            }
            image = downscaleIfNeeded(image, Config.getMaxTextureSize());
            int width = image.getWidth();
            int height = image.getHeight();
            Transparency transparency = image.computeTransparency();
            if (Config.isGpuMipmapGenerationEnabled()) {
                uploaded = uploadBase(identifier, width, height, image, transparency.isOpaque());
            } else {
                int maxLevel = clampMipLevel(width, height, MAX_MIP_LEVEL);
                NativeImage[] mipmaps = MipmapGenerator.generateMipLevels(identifier, new NativeImage[]{image}, maxLevel,
                        MipmapStrategy.AUTO, 0.0F, transparency);
                try {
                    uploaded = uploadMipmaps(identifier, width, height, mipmaps, transparency.isOpaque());
                } finally {
                    for (int level = 1; level < mipmaps.length; ++level) {
                        try {
                            mipmaps[level].close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Slideshow.LOGGER.warn("Failed to generate texture", t);
            if (t instanceof CompletionException completionException) {
                throw completionException;
            }
            throw new CompletionException(t);
        } finally {
            if (image != null) {
                try {
                    image.close();
                } catch (Throwable ignored) {
                }
            }
        }
        this.mIdentifier = identifier;
        this.mWidth = uploaded.width();
        this.mHeight = uploaded.height();
        this.mResources = uploaded.resources();
        this.mRenderType = uploaded.renderType();
        this.mOpaqueRenderType = uploaded.opaqueRenderType();
    }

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

    /**
     * Uploads an already-decoded static image and generates its mip levels using the GPU when enabled.
     * The caller keeps ownership of {@code baseImage} and must close it after this method returns.
     */
    static StaticTextureProvider createUploadedFromBase(Identifier identifier, int width, int height,
                                                       NativeImage baseImage, boolean opaque) {
        return new StaticTextureProvider(identifier, uploadBase(identifier, width, height, baseImage, opaque));
    }

    private record UploadedTexture(int width, int height, TextureResources resources,
                                   RenderType renderType, RenderType opaqueRenderType) {
    }

    private static UploadedTexture uploadMipmaps(Identifier identifier, int width, int height,
                                                 NativeImage[] mipmaps, boolean opaque) {
        GpuTexture texture = null;
        GpuTextureView view = null;
        TextureResources resources = null;
        try {
            GpuDevice device = RenderSystem.getDevice();
            texture = SlideTextures.createTexture("Slideshow " + identifier, width, height, mipmaps.length);
            view = device.createTextureView(texture);
            GpuSampler sampler = SlideTextures.createSampler(FilterMode.LINEAR, FilterMode.NEAREST, true);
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
            cleanupGpuResources(resources, view, texture);
            Slideshow.LOGGER.warn("Failed to generate texture", t);
            if (t instanceof CompletionException completionException) {
                throw completionException;
            }
            throw new CompletionException(t);
        }
    }

    private static UploadedTexture uploadBase(Identifier identifier, int width, int height,
                                              NativeImage baseImage, boolean opaque) {
        GpuTexture texture = null;
        GpuTextureView view = null;
        TextureResources resources = null;
        try {
            GpuDevice device = RenderSystem.getDevice();
            int mipLevels = clampMipLevel(width, height, MAX_MIP_LEVEL) + 1;
            int usage = GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING;
            if (mipLevels > 1) {
                usage |= GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_RENDER_ATTACHMENT;
            }
            texture = SlideTextures.createTexture("Slideshow " + identifier, width, height, mipLevels, usage);
            view = device.createTextureView(texture);
            GpuSampler sampler = SlideTextures.createSampler(FilterMode.LINEAR, FilterMode.NEAREST, true);
            resources = new TextureResources(texture, view, sampler);

            CommandEncoder encoder = device.createCommandEncoder();
            SlideTextures.upload(encoder, baseImage, texture, 0);
            if (mipLevels > 1) {
                boolean gpuSuccess = false;
                if (Config.isGpuMipmapGenerationEnabled()) {
                    gpuSuccess = GpuMipmapGenerator.generate(device, encoder, texture,
                            width, height, mipLevels, "Slideshow " + identifier);
                }
                if (!gpuSuccess) {
                    NativeImage[] mipmaps = MipmapGenerator.generateMipLevels(identifier, new NativeImage[]{baseImage},
                            mipLevels - 1, MipmapStrategy.AUTO, 0.0F, baseImage.computeTransparency());
                    try {
                        for (int level = 0; level < mipmaps.length; ++level) {
                            SlideTextures.upload(encoder, mipmaps[level], texture, level);
                        }
                    } finally {
                        for (int level = 1; level < mipmaps.length; ++level) {
                            try {
                                mipmaps[level].close();
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            }

            RenderType renderType = SlideTextures.register(identifier, resources);
            RenderType opaqueRenderType = opaque ? SlideTextures.opaqueRenderType(identifier) : null;
            UploadedTexture uploaded = new UploadedTexture(width, height, resources, renderType, opaqueRenderType);
            resources = null;
            return uploaded;
        } catch (Throwable t) {
            cleanupGpuResources(resources, view, texture);
            Slideshow.LOGGER.warn("Failed to generate texture", t);
            if (t instanceof CompletionException completionException) {
                throw completionException;
            }
            throw new CompletionException(t);
        }
    }

    private static void cleanupGpuResources(TextureResources resources, GpuTextureView view, GpuTexture texture) {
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

    static int clampMipLevel(int width, int height, int maxMipLevel) {
        int minDimension = Math.min(width, height);
        if (minDimension <= 1) {
            return 0;
        }
        return Math.min(maxMipLevel, Mth.log2(minDimension));
    }

    @Nonnull
    @Override
    public RenderType updateAndGet(long tick, float partialTick, boolean allowOpaque) {
        if (allowOpaque && this.mOpaqueRenderType != null) {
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
