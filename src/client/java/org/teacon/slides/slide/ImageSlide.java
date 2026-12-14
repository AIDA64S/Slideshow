package org.teacon.slides.slide;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.teacon.slides.texture.TextureProvider;

public final class ImageSlide implements Slide {
    private static final int FULL_BRIGHT = 0xF000F0;
    private static final float FRONT_OFFSET = 1 / 192F;
    private static final float BACK_OFFSET = -1 / 256F;

    private final TextureProvider mTexture;

    ImageSlide(TextureProvider texture) {
        mTexture = texture;
    }

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector collector, float width, float height, int color,
                       boolean front, boolean back, long tick, float partialTick) {
        final int red = (color >> 16) & 255;
        final int green = (color >> 8) & 255;
        final int blue = color & 255;
        final int alpha = color >>> 24;
        final RenderType renderType = mTexture.updateAndGet(tick, partialTick, alpha == 255);
        collector.submitCustomGeometry(poseStack, renderType, (pose, consumer) -> {
            if (front) {
                consumer.addVertex(pose, 0, FRONT_OFFSET, 1)
                        .setColor(red, green, blue, alpha).setUv(0, 1)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                        .setNormal(pose, 0, 1, 0);
                consumer.addVertex(pose, 1, FRONT_OFFSET, 1)
                        .setColor(red, green, blue, alpha).setUv(1, 1)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                        .setNormal(pose, 0, 1, 0);
                consumer.addVertex(pose, 1, FRONT_OFFSET, 0)
                        .setColor(red, green, blue, alpha).setUv(1, 0)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                        .setNormal(pose, 0, 1, 0);
                consumer.addVertex(pose, 0, FRONT_OFFSET, 0)
                        .setColor(red, green, blue, alpha).setUv(0, 0)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                        .setNormal(pose, 0, 1, 0);
            }
            if (back) {
                consumer.addVertex(pose, 0, BACK_OFFSET, 0)
                        .setColor(red, green, blue, alpha).setUv(0, 0)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                        .setNormal(pose, 0, -1, 0);
                consumer.addVertex(pose, 1, BACK_OFFSET, 0)
                        .setColor(red, green, blue, alpha).setUv(1, 0)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                        .setNormal(pose, 0, -1, 0);
                consumer.addVertex(pose, 1, BACK_OFFSET, 1)
                        .setColor(red, green, blue, alpha).setUv(1, 1)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                        .setNormal(pose, 0, -1, 0);
                consumer.addVertex(pose, 0, BACK_OFFSET, 1)
                        .setColor(red, green, blue, alpha).setUv(0, 1)
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                        .setNormal(pose, 0, -1, 0);
            }
        });
    }

    @Override
    public int getWidth() {
        return mTexture.getWidth();
    }

    @Override
    public int getHeight() {
        return mTexture.getHeight();
    }

    @Override
    public float getImageAspectRatio() {
        return (float) getWidth() / getHeight();
    }

    @Override
    public void close() {
        mTexture.close();
    }
}
