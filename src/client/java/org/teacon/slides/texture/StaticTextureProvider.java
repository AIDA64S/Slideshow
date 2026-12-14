package org.teacon.slides.texture;

import com.mojang.blaze3d.platform.NativeImage;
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

import javax.annotation.Nonnull;
import java.io.IOException;
import java.util.concurrent.CompletionException;

public final class StaticTextureProvider implements TextureProvider {
    private static final int MAX_MIP_LEVEL = 4;

    private final Identifier mIdentifier;
    private final int mWidth, mHeight;
    private TextureResources mResources;
    private RenderType mRenderType;
    private boolean mClosed;

    public StaticTextureProvider(@Nonnull byte[] data) {
        this.mIdentifier = SlideTextures.nextIdentifier();
        NativeImage[] mipmaps = null;
        try (NativeImage image = NativeImage.read(data)) {
            this.mWidth = image.getWidth();
            this.mHeight = image.getHeight();
            if (this.mWidth > MAX_TEXTURE_SIZE || this.mHeight > MAX_TEXTURE_SIZE) {
                throw new IOException("Image is too big: " + this.mWidth + "x" + this.mHeight);
            }

            int maxLevel = clampMipLevel(this.mWidth, this.mHeight, MAX_MIP_LEVEL);
            mipmaps = MipmapGenerator.generateMipLevels(this.mIdentifier, new NativeImage[]{image}, maxLevel,
                    MipmapStrategy.AUTO, 0.0F, image.computeTransparency());

            GpuDevice device = RenderSystem.getDevice();
            GpuTexture texture = SlideTextures.createTexture("Slideshow " + this.mIdentifier, this.mWidth, this.mHeight, mipmaps.length);
            GpuTextureView view = device.createTextureView(texture);
            GpuSampler sampler = SlideTextures.createSampler(FilterMode.LINEAR, FilterMode.NEAREST, true);

            CommandEncoder encoder = device.createCommandEncoder();
            for (int level = 0; level < mipmaps.length; ++level) {
                SlideTextures.upload(encoder, mipmaps[level], texture, level);
            }

            for (int level = 1; level < mipmaps.length; ++level) {
                mipmaps[level].close();
            }

            this.mResources = new TextureResources(texture, view, sampler);
            this.mRenderType = SlideTextures.register(this.mIdentifier, this.mResources);
        } catch (Throwable t) {
            if (mipmaps != null) {
                for (int level = 1; level < mipmaps.length; ++level) {
                    try {
                        mipmaps[level].close();
                    } catch (Throwable ignored) {
                    }
                }
            }
            this.close();
            Slideshow.LOGGER.warn("Failed to generate texture", t);
            throw new CompletionException(t);
        }
    }

    private static int clampMipLevel(int width, int height, int maxMipLevel) {
        int minPowerOfTwo = Math.min(Integer.lowestOneBit(width), Integer.lowestOneBit(height));
        int maxMipSize = Math.min(Math.min(width, height), minPowerOfTwo);
        return Math.min(maxMipLevel, Mth.log2(maxMipSize));
    }

    @Nonnull
    @Override
    public RenderType updateAndGet(long tick, float partialTick) {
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
