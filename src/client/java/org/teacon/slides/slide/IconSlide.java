package org.teacon.slides.slide;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.teacon.slides.Slideshow;

public enum IconSlide implements Slide {
    DEFAULT_FAILED("textures/gui/slide_icon_failed.png"),
    DEFAULT_LOADING("textures/gui/slide_icon_loading.png");

    private static final int FULL_BRIGHT = 0xF000F0;
    private static final RenderType BACKGROUND_RENDER_TYPE = RenderTypes.entityTranslucent(
            Identifier.fromNamespaceAndPath(Slideshow.ID, "textures/gui/slide_default.png"));

    private final RenderType iconRenderType;

    IconSlide(String icon) {
        this.iconRenderType = RenderTypes.entityTranslucent(Identifier.fromNamespaceAndPath(Slideshow.ID, icon));
    }

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector collector, float width, float height, int color,
                       boolean front, boolean back, long tick, float partialTick) {
        final int alpha = color >>> 24;
        final float factor = getFactor(width, height);
        final int xSize = Math.round(width / factor);
        final int ySize = Math.round(height / factor);

        // icon (19x16 texels in a 19x19 layout, centered)
        final float iconX1 = (1F - 19F / xSize) / 2F;
        final float iconZ1 = (1F - 16F / ySize) / 2F;
        final float iconX2 = 1F - iconX1;
        final float iconZ2 = 1F - iconZ1;
        collector.submitCustomGeometry(poseStack, this.iconRenderType, (pose, consumer) ->
                addQuad(consumer, pose, iconX1, iconX2, iconZ1, iconZ2, 0F, 1F, 0F, 1F,
                        1F / 128F, 255, 255, 255, alpha, front, back));

        // 9-slice background border
        final float x1 = 9F / xSize;
        final float x2 = 1F - x1;
        final float z1 = 9F / ySize;
        final float z2 = 1F - z1;
        final float u1 = 9F / 19F;
        final float u2 = 1F - u1;
        final float[] xs = {0F, x1, x2, 1F};
        final float[] zs = {0F, z1, z2, 1F};
        final float[] us = {0F, u1, u2, 1F};
        final float[] vs = {0F, u1, u2, 1F};
        collector.submitCustomGeometry(poseStack, BACKGROUND_RENDER_TYPE, (pose, consumer) -> {
            for (int ix = 0; ix < 3; ix++) {
                for (int iz = 0; iz < 3; iz++) {
                    addQuad(consumer, pose, xs[ix], xs[ix + 1], zs[iz], zs[iz + 1],
                            us[ix], us[ix + 1], vs[iz], vs[iz + 1],
                            1F / 256F, 255, 255, 255, alpha, front, back);
                }
            }
        });
    }

    private static void addQuad(VertexConsumer consumer, PoseStack.Pose pose,
                                float x1, float x2, float z1, float z2,
                                float u1, float u2, float v1, float v2,
                                float y, int red, int green, int blue, int alpha,
                                boolean front, boolean back) {
        if (front) {
            consumer.addVertex(pose, x1, y, z2)
                    .setColor(red, green, blue, alpha).setUv(u1, v2)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                    .setNormal(pose, 0, 1, 0);
            consumer.addVertex(pose, x2, y, z2)
                    .setColor(red, green, blue, alpha).setUv(u2, v2)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                    .setNormal(pose, 0, 1, 0);
            consumer.addVertex(pose, x2, y, z1)
                    .setColor(red, green, blue, alpha).setUv(u2, v1)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                    .setNormal(pose, 0, 1, 0);
            consumer.addVertex(pose, x1, y, z1)
                    .setColor(red, green, blue, alpha).setUv(u1, v1)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                    .setNormal(pose, 0, 1, 0);
        }
        if (back) {
            consumer.addVertex(pose, x1, -y, z1)
                    .setColor(red, green, blue, alpha).setUv(u1, v1)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                    .setNormal(pose, 0, -1, 0);
            consumer.addVertex(pose, x2, -y, z1)
                    .setColor(red, green, blue, alpha).setUv(u2, v1)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                    .setNormal(pose, 0, -1, 0);
            consumer.addVertex(pose, x2, -y, z2)
                    .setColor(red, green, blue, alpha).setUv(u2, v2)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                    .setNormal(pose, 0, -1, 0);
            consumer.addVertex(pose, x1, -y, z2)
                    .setColor(red, green, blue, alpha).setUv(u1, v2)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                    .setNormal(pose, 0, -1, 0);
        }
    }

    private static float getFactor(float width, float height) {
        return Math.min(width, height) / (24 + Mth.fastInvCubeRoot(0.00390625F / (width * width + height * height)));
    }

    @Override
    public void close() {
    }
}
