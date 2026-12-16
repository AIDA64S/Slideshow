package org.teacon.slides.cache;

import org.teacon.slides.Slideshow;
import org.teacon.slides.texture.TextureProvider;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Iterator;

public final class WebpToPng {
    private static final int MIN_BUFFER_SIZE = 8192;

    private WebpToPng() {
    }

    public static boolean isWebP(byte[] webp) {
        return webp.length >= 12
                && webp[0] == 'R' && webp[1] == 'I' && webp[2] == 'F' && webp[3] == 'F'
                && webp[8] == 'W' && webp[9] == 'E' && webp[10] == 'B' && webp[11] == 'P';
    }

    public static byte[] webpToPng(byte[] webp) {
        return isWebP(webp) ? convertWebpToPng(webp) : webp;
    }

    private static byte[] convertWebpToPng(byte[] webp) {
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("webp");
        if (!readers.hasNext()) {
            return webp;
        }
        ImageReader webpReader = readers.next();
        try (ByteArrayInputStream bais = new ByteArrayInputStream(webp);
             MemoryCacheImageInputStream inputStream = new MemoryCacheImageInputStream(bais)) {
            webpReader.setInput(inputStream);
            int width = webpReader.getWidth(0);
            int height = webpReader.getHeight(0);
            if (width <= 0 || height <= 0
                    || width > TextureProvider.MAX_TEXTURE_SIZE || height > TextureProvider.MAX_TEXTURE_SIZE) {
                return webp;
            }
            BufferedImage image = webpReader.read(0);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(MIN_BUFFER_SIZE, webp.length));
            try (MemoryCacheImageOutputStream outputStream = new MemoryCacheImageOutputStream(out)) {
                ImageIO.write(image, "png", outputStream);
                outputStream.flush();
            }
            return out.toByteArray();
        } catch (Exception e) {
            Slideshow.LOGGER.warn("Failed to convert webp to PNG", e);
            return webp;
        } finally {
            webpReader.dispose();
        }
    }
}
