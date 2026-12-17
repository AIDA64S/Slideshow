package org.teacon.slides.texture;

import com.mojang.blaze3d.platform.NativeImage;

import java.io.IOException;

public final class NativeImageReader {
    private static final ThreadLocal<Boolean> SKIP_PNG_HEADER_VALIDATION =
            ThreadLocal.withInitial(() -> Boolean.FALSE);

    private NativeImageReader() {
    }

    public static NativeImage read(byte[] data) throws IOException {
        boolean previous = SKIP_PNG_HEADER_VALIDATION.get();
        SKIP_PNG_HEADER_VALIDATION.set(Boolean.TRUE);
        try {
            return NativeImage.read(data);
        } finally {
            SKIP_PNG_HEADER_VALIDATION.set(previous);
        }
    }

    public static boolean shouldSkipPngHeaderValidation() {
        return SKIP_PNG_HEADER_VALIDATION.get();
    }
}
