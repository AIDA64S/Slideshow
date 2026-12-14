package org.teacon.slides.slide;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import org.teacon.slides.texture.TextureProvider;

public interface Slide extends AutoCloseable {
    void submit(PoseStack poseStack, SubmitNodeCollector collector, float width, float height, int color,
                boolean front, boolean back, long tick, float partialTick);

    @Override
    void close();

    default int getWidth() {
        return 1;
    }

    default int getHeight() {
        return 1;
    }

    default float getImageAspectRatio() {
        return Float.NaN;
    }

    static Slide make(TextureProvider texture) {
        return new ImageSlide(texture);
    }

    static Slide failed() {
        return IconSlide.DEFAULT_FAILED;
    }

    static Slide loading() {
        return IconSlide.DEFAULT_LOADING;
    }
}
