package org.teacon.slides.texture;

import net.minecraft.client.renderer.rendertype.RenderType;

import javax.annotation.Nonnull;

public interface TextureProvider extends AutoCloseable {
    int MAX_TEXTURE_SIZE = 4096;

    @Nonnull
    RenderType updateAndGet(long tick, float partialTick, boolean allowOpaque);

    @Nonnull
    default RenderType updateAndGet(long tick, float partialTick) {
        return updateAndGet(tick, partialTick, false);
    }

    int getWidth();

    int getHeight();

    @Override
    void close();
}
