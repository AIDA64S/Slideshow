package org.teacon.slides.cache;

import org.teacon.slides.Slideshow;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

final class WebpToPng {
    private static final int MIN_BUFFER_SIZE = 8192;

    private WebpToPng() {
    }

    static boolean isWebP(byte[] webp) {
        return webp.length >= 12
                && webp[0] == 'R' && webp[1] == 'I' && webp[2] == 'F' && webp[3] == 'F'
                && webp[8] == 'W' && webp[9] == 'E' && webp[10] == 'B' && webp[11] == 'P';
    }

    static byte[] webpToPng(byte[] webp) {
        if (!isWebP(webp)) {
            return webp;
        }
        var readers = ImageIO.getImageReadersByFormatName("webp");
        if (!readers.hasNext()) {
            return webp;
        }
        var webpReader = readers.next();
        try (var bais = new ByteArrayInputStream(webp);
             var inputStream = new MemoryCacheImageInputStream(bais)) {
            webpReader.setInput(inputStream);
            var image = webpReader.read(0);
            var out = new ByteArrayOutputStream(Math.max(MIN_BUFFER_SIZE, webp.length));
            try (var outputStream = new MemoryCacheImageOutputStream(out)) {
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
