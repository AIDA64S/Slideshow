package org.teacon.slides.slide;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.teacon.slides.Slideshow;
import org.teacon.slides.texture.SlideRenderTypes;

public enum IconSlide implements Slide {
    DEFAULT_FAILED("textures/gui/slide_icon_failed.png"),
    DEFAULT_LOADING("textures/gui/slide_icon_loading.png");

    private static final int FULL_BRIGHT = 0xF000F0;
    private static final Identifier BACKGROUND_TEXTURE = Identifier.fromNamespaceAndPath(Slideshow.ID, "textures/gui/slide_default.png");
    private static final RenderType BACKGROUND_RENDER_TYPE = SlideRenderTypes.translucent(BACKGROUND_TEXTURE);
    private static final RenderType BACKGROUND_LOW_ALPHA_RENDER_TYPE = SlideRenderTypes.lowAlpha(BACKGROUND_TEXTURE);

    private final RenderType iconRenderType;
    private final RenderType iconLowAlphaRenderType;

    IconSlide(String icon) {
        Identifier iconTexture = Identifier.fromNamespaceAndPath(Slideshow.ID, icon);
        this.iconRenderType = SlideRenderTypes.translucent(iconTexture);
        this.iconLowAlphaRenderType = SlideRenderTypes.lowAlpha(iconTexture);
    }

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector collector, float width, float height, int color,
                       boolean front, boolean back, long tick, float partialTick) {
        final int alpha = color >>> 24;
        final boolean lowAlpha = SlideRenderTypes.isLowAlpha(alpha);
        final RenderType iconType = lowAlpha ? this.iconLowAlphaRenderType : this.iconRenderType;
        final RenderType backgroundType = lowAlpha ? BACKGROUND_LOW_ALPHA_RENDER_TYPE : BACKGROUND_RENDER_TYPE;
        final float factor = getFactor(width, height);
        final int xSize = Math.round(width / factor);
        final int ySize = Math.round(height / factor);

        // icon (19x16 texels in a 19x19 layout, centered)
        final float iconX1 = (1F - 19F / xSize) / 2F;
        final float iconZ1 = (1F - 16F / ySize) / 2F;
        final float iconX2 = 1F - iconX1;
        final float iconZ2 = 1F - iconZ1;
        collector.submitCustomGeometry(poseStack, iconType, (pose, consumer) ->
                addQuad(consumer, pose, iconX1, iconX2, iconZ1, iconZ2, 0F, 1F, 0F, 1F,
                        1F / 128F, alpha, front, back));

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
        collector.submitCustomGeometry(poseStack, backgroundType, (pose, consumer) -> {
            for (int ix = 0; ix < 3; ix++) {
                for (int iz = 0; iz < 3; iz++) {
                    addQuad(consumer, pose, xs[ix], xs[ix + 1], zs[iz], zs[iz + 1],
                            us[ix], us[ix + 1], vs[iz], vs[iz + 1],
                            1F / 256F, alpha, front, back);
                }
            }
        });
    }

    private static void addQuad(VertexConsumer consumer, PoseStack.Pose pose,
                                float x1, float x2, float z1, float z2,
                                float u1, float u2, float v1, float v2,
                                float y, int alpha, boolean front, boolean back) {
        if (front) {
            addVertex(consumer, pose, x1, y, z2, u1, v2, 1, alpha);
            addVertex(consumer, pose, x2, y, z2, u2, v2, 1, alpha);
            addVertex(consumer, pose, x2, y, z1, u2, v1, 1, alpha);
            addVertex(consumer, pose, x1, y, z1, u1, v1, 1, alpha);
        }
        if (back) {
            addVertex(consumer, pose, x1, -y, z1, u1, v1, -1, alpha);
            addVertex(consumer, pose, x2, -y, z1, u2, v1, -1, alpha);
            addVertex(consumer, pose, x2, -y, z2, u2, v2, -1, alpha);
            addVertex(consumer, pose, x1, -y, z2, u1, v2, -1, alpha);
        }
    }

    private static void addVertex(VertexConsumer consumer, PoseStack.Pose pose,
                                  float x, float y, float z, float u, float v,
                                  float normalY, int alpha) {
        consumer.addVertex(pose, x, y, z)
                .setColor(255, 255, 255, alpha).setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                .setNormal(pose, 0, normalY, 0);
    }

    private static float getFactor(float width, float height) {
        return Math.min(width, height) / (24 + Mth.fastInvCubeRoot(0.00390625F / (width * width + height * height)));
    }

    @Override
    public void close() {
    }
}
