package org.teacon.slides.texture;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.EntityRenderPipelineVariant;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import org.teacon.slides.Slideshow;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared helpers for GPU-backed slide textures.
 * All methods must be called on the render thread.
 */
final class SlideTextures {
    private static final AtomicInteger NEXT_ID = new AtomicInteger();

    private SlideTextures() {
    }

    static Identifier nextIdentifier() {
        return Identifier.fromNamespaceAndPath(Slideshow.ID, "dynamic/slide_" + NEXT_ID.getAndIncrement());
    }

    static GpuSampler createSampler(FilterMode magFilter, boolean mipmaps) {
        // Arguments: addressU, addressV, minFilter, magFilter, useMipmaps
        return RenderSystem.getSamplerCache().getSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE,
                FilterMode.LINEAR, magFilter, mipmaps);
    }

    static GpuTexture createTexture(String label, int width, int height) {
        return createTexture(label, width, height, 1,
                GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING);
    }

    static GpuTexture createTexture(String label, int width, int height, int mipLevels, int usage) {
        GpuDevice device = RenderSystem.getDevice();
        return device.createTexture(label, usage, GpuFormat.RGBA8_UNORM, width, height, 1, mipLevels);
    }

    static void upload(CommandEncoder encoder, NativeImage image, GpuTexture texture, int mipLevel) {
        image.writeToGpuTexture(encoder, texture, mipLevel, 0, 0, 0);
    }

    static RenderType register(Identifier identifier, TextureResources resources) {
        TextureManager textureManager = Minecraft.getInstance().getTextureManager();
        textureManager.registerProvider(identifier, new ExternalTextureProvider(resources));
        // Build the RenderType directly from vanilla pipelines instead of RenderTypes.entityTranslucentCull,
        // because its memoize cache keyed by identifier would retain an entry for every dynamic slide forever.
        RenderSetup setup = RenderSetup.builder(stage -> RenderPipelines.entity(
                        new RenderPipelines.EntityParameters(EntityRenderPipelineVariant.TRANSLUCENT_CULL, stage)))
                .withTexture("Sampler0", identifier)
                .useLightmap()
                .useOverlay()
                .affectsCrumbling()
                .sortOnUpload()
                .setOutline(RenderSetup.OutlineProperty.AFFECTS_OUTLINE)
                .createRenderSetup();
        return RenderType.create("entity_translucent_cull", setup);
    }

    static RenderType opaqueRenderType(Identifier identifier) {
        // The texture is fully opaque, so the solid entity pipeline avoids alpha-cutout work.
        RenderSetup setup = RenderSetup.nonOitBuilder(RenderPipelines.entity(
                        new RenderPipelines.EntityParameters(EntityRenderPipelineVariant.SOLID, null)))
                .withTexture("Sampler0", identifier)
                .useLightmap()
                .useOverlay()
                .affectsCrumbling()
                .setOutline(RenderSetup.OutlineProperty.AFFECTS_OUTLINE)
                .createRenderSetup();
        return RenderType.create("entity_solid", setup);
    }

    static void release(Identifier identifier, TextureResources resources) {
        Minecraft.getInstance().getTextureManager().release(identifier);
        if (resources != null) {
            resources.close();
        }
    }

    static void cleanupGpuResources(TextureResources resources, GpuTextureView view, GpuTexture texture) {
        if (resources != null) {
            try {
                resources.close();
            } catch (Throwable ignored) {
            }
            return;
        }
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
