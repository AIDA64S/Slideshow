package org.teacon.slides.texture;

import net.minecraft.client.renderer.rendertype.RenderType;

import javax.annotation.Nonnull;

public interface TextureProvider extends AutoCloseable {
    int MAX_TEXTURE_SIZE = 4096;

    @Nonnull
    RenderType updateAndGet(long tick, float partialTick, int alpha);

    int getWidth();

    int getHeight();

    @Override
    void close();
}
