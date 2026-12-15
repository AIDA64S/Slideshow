package org.teacon.slides.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.util.PngInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.teacon.slides.texture.NativeImageReader;

import java.io.IOException;
import java.nio.ByteBuffer;

@Mixin(NativeImage.class)
public abstract class NativeImageMixin {
    @Redirect(method = "read(Ljava/nio/ByteBuffer;)Lcom/mojang/blaze3d/platform/NativeImage;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/PngInfo;validateHeader(Ljava/nio/ByteBuffer;)V"))
    private static void redirectValidateHeader(ByteBuffer buffer) throws IOException {
        if (!NativeImageReader.shouldSkipPngHeaderValidation()) {
            PngInfo.validateHeader(buffer);
        }
    }
}
