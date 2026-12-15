package org.teacon.slides.texture;

final class ImageHeaderParser {
    record Dimensions(int width, int height) {
    }

    private ImageHeaderParser() {
    }

    static Dimensions readGif(byte[] data) {
        if (!GIFDecoder.checkMagic(data) || data.length < 10) {
            return null;
        }
        int width = (data[6] & 0xFF) | ((data[7] & 0xFF) << 8);
        int height = (data[8] & 0xFF) | ((data[9] & 0xFF) << 8);
        return width > 0 && height > 0 ? new Dimensions(width, height) : null;
    }

    static Dimensions read(byte[] data) {
        Dimensions dimensions = readPng(data);
        if (dimensions == null) {
            dimensions = readJpeg(data);
        }
        if (dimensions == null) {
            dimensions = readBmp(data);
        }
        return dimensions;
    }

    private static Dimensions readPng(byte[] data) {
        if (data.length < 24) {
            return null;
        }
        if ((data[0] & 0xFF) != 0x89 || data[1] != 'P' || data[2] != 'N' || data[3] != 'G'
                || data[4] != 0x0D || data[5] != 0x0A || data[6] != 0x1A || data[7] != 0x0A) {
            return null;
        }
        if (readIntBE(data, 8) != 13
                || data[12] != 'I' || data[13] != 'H' || data[14] != 'D' || data[15] != 'R') {
            return null;
        }
        int width = readIntBE(data, 16);
        int height = readIntBE(data, 20);
        return width > 0 && height > 0 ? new Dimensions(width, height) : null;
    }

    private static Dimensions readJpeg(byte[] data) {
        if (data.length < 4 || (data[0] & 0xFF) != 0xFF || (data[1] & 0xFF) != 0xD8) {
            return null;
        }
        int pos = 2;
        while (pos + 1 < data.length) {
            if ((data[pos] & 0xFF) != 0xFF) {
                pos++;
                continue;
            }
            while (pos < data.length && (data[pos] & 0xFF) == 0xFF) {
                pos++;
            }
            if (pos >= data.length) {
                return null;
            }
            int marker = data[pos] & 0xFF;
            pos++;
            if (marker == 0x00 || marker == 0x01 || marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7)) {
                continue;
            }
            if (marker == 0xD9 || marker == 0xDA) {
                return null;
            }
            if (pos + 2 > data.length) {
                return null;
            }
            int segmentLength = ((data[pos] & 0xFF) << 8) | (data[pos + 1] & 0xFF);
            if (segmentLength < 2 || pos + segmentLength > data.length) {
                return null;
            }
            if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                if (segmentLength < 7) {
                    return null;
                }
                int height = ((data[pos + 3] & 0xFF) << 8) | (data[pos + 4] & 0xFF);
                int width = ((data[pos + 5] & 0xFF) << 8) | (data[pos + 6] & 0xFF);
                return width > 0 && height > 0 ? new Dimensions(width, height) : null;
            }
            pos += segmentLength;
        }
        return null;
    }

    private static Dimensions readBmp(byte[] data) {
        if (data.length < 26 || data[0] != 'B' || data[1] != 'M') {
            return null;
        }
        int dibHeaderSize = readIntLE(data, 14);
        int width;
        int height;
        if (dibHeaderSize == 12) {
            // BITMAPCOREHEADER uses 16-bit unsigned dimensions
            width = (data[18] & 0xFF) | ((data[19] & 0xFF) << 8);
            height = (data[20] & 0xFF) | ((data[21] & 0xFF) << 8);
        } else {
            width = readIntLE(data, 18);
            height = readIntLE(data, 22);
        }
        if (width <= 0 || height == 0 || height == Integer.MIN_VALUE) {
            return null;
        }
        if (height < 0) {
            height = -height;
        }
        return new Dimensions(width, height);
    }

    private static int readIntBE(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    private static int readIntLE(byte[] data, int offset) {
        return (data[offset] & 0xFF)
                | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16)
                | ((data[offset + 3] & 0xFF) << 24);
    }
}
