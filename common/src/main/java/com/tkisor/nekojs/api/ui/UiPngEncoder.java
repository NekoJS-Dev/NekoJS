package com.tkisor.nekojs.api.ui;

import java.io.ByteArrayOutputStream;
import java.util.Objects;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/// Pure-Java 8-bit RGBA PNG encoder and framebuffer region projection helpers for UI inspector
/// captures. Uses only `java.util.zip` with no AWT or Minecraft dependencies so it runs identically
/// inside `common/`, headless tests, and live client builds.
public final class UiPngEncoder {
    private static final byte[] PNG_SIGNATURE = {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };
    private static final byte[] CHUNK_IHDR = { 'I', 'H', 'D', 'R' };
    private static final byte[] CHUNK_IDAT = { 'I', 'D', 'A', 'T' };
    private static final byte[] CHUNK_IEND = { 'I', 'E', 'N', 'D' };
    private static final int DEFLATE_BUFFER_SIZE = 8192;

    private UiPngEncoder() {
    }

    /// Integer pixel rectangle inside a framebuffer, using top-left origin coordinates.
    public record PixelRect(int x, int y, int width, int height) {
    }

    /// Encodes packed `0xAARRGGBB` pixels (matching Minecraft 26.x `NativeImage#getPixels()`) into
    /// an 8-bit RGBA PNG byte array.
    public static byte[] encodeArgb(int[] argbPixels, int width, int height) {
        return encode(argbPixels, width, height, false);
    }

    /// Encodes packed `0xAABBGGRR` pixels (matching Minecraft 1.21.1 `NativeImage#getPixelsRGBA()`
    /// and 26.x `NativeImage#getPixelsABGR()`) into an 8-bit RGBA PNG byte array.
    public static byte[] encodeAbgr(int[] abgrPixels, int width, int height) {
        return encode(abgrPixels, width, height, true);
    }

    /// Projects a logical GUI-scaled top-left rectangle into clamped framebuffer pixel coordinates.
    ///
    /// Falls back to a `1.0` scale factor when `guiWidth <= 0` or `guiHeight <= 0`. Uses `floor`
    /// for the start edge and `ceil` for the end edge, clamps strictly to `[0, fbWidth]` and
    /// `[0, fbHeight]`, and returns `null` if the resulting width or height is not positive.
    public static PixelRect projectRegionToPixels(
            int fbWidth, int fbHeight,
            int guiWidth, int guiHeight,
            int regionX, int regionY, int regionWidth, int regionHeight) {
        if (fbWidth <= 0 || fbHeight <= 0 || regionWidth <= 0 || regionHeight <= 0) {
            return null;
        }
        double scaleX = guiWidth > 0 ? (double) fbWidth / guiWidth : 1.0;
        double scaleY = guiHeight > 0 ? (double) fbHeight / guiHeight : 1.0;
        long rawMinX = (long) Math.floor(regionX * scaleX);
        long rawMinY = (long) Math.floor(regionY * scaleY);
        long rawMaxX = (long) Math.ceil(((long) regionX + regionWidth) * scaleX);
        long rawMaxY = (long) Math.ceil(((long) regionY + regionHeight) * scaleY);

        int x0 = (int) Math.max(0L, Math.min((long) fbWidth, rawMinX));
        int y0 = (int) Math.max(0L, Math.min((long) fbHeight, rawMinY));
        int x1 = (int) Math.max(0L, Math.min((long) fbWidth, rawMaxX));
        int y1 = (int) Math.max(0L, Math.min((long) fbHeight, rawMaxY));
        int width = x1 - x0;
        int height = y1 - y0;
        if (width <= 0 || height <= 0) {
            return null;
        }
        return new PixelRect(x0, y0, width, height);
    }

    private static byte[] encode(int[] pixels, int width, int height, boolean abgr) {
        Objects.requireNonNull(pixels, "pixels");
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException(
                    "PNG dimensions must be positive, got " + width + "x" + height);
        }
        long pixelCount = (long) width * height;
        if (pixelCount > pixels.length) {
            throw new IllegalArgumentException(
                    "Pixel buffer too small for " + width + "x" + height
                            + ": expected at least " + pixelCount + ", got " + pixels.length);
        }
        long rowBytesLong = 1L + (long) width * 4L;
        if (rowBytesLong > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("PNG scanline width exceeds maximum buffer size: " + width);
        }

        byte[] compressed = compressScanlines(pixels, width, height, (int) rowBytesLong, abgr);

        ByteArrayOutputStream out = new ByteArrayOutputStream(
                PNG_SIGNATURE.length + 25 + compressed.length + 24);
        out.writeBytes(PNG_SIGNATURE);

        byte[] ihdr = new byte[13];
        writeIntBE(ihdr, 0, width);
        writeIntBE(ihdr, 4, height);
        ihdr[8] = 8; // 8 bits per channel
        ihdr[9] = 6; // RGBA color type
        ihdr[10] = 0; // deflate compression method
        ihdr[11] = 0; // adaptive filter method 0
        ihdr[12] = 0; // non-interlaced
        writeChunk(out, CHUNK_IHDR, ihdr);
        writeChunk(out, CHUNK_IDAT, compressed);
        writeChunk(out, CHUNK_IEND, new byte[0]);
        return out.toByteArray();
    }

    private static byte[] compressScanlines(int[] pixels, int width, int height, int rowBytes, boolean abgr) {
        byte[] scanline = new byte[rowBytes];
        byte[] deflateBuffer = new byte[DEFLATE_BUFFER_SIZE];
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION);
        try {
            for (int y = 0; y < height; y++) {
                scanline[0] = 0; // Filter type 0 (None)
                int rowOffset = y * width;
                int outPos = 1;
                for (int x = 0; x < width; x++) {
                    int pixel = pixels[rowOffset + x];
                    if (abgr) {
                        scanline[outPos++] = (byte) (pixel & 0xFF);
                        scanline[outPos++] = (byte) ((pixel >>> 8) & 0xFF);
                        scanline[outPos++] = (byte) ((pixel >>> 16) & 0xFF);
                        scanline[outPos++] = (byte) ((pixel >>> 24) & 0xFF);
                    } else {
                        scanline[outPos++] = (byte) ((pixel >>> 16) & 0xFF);
                        scanline[outPos++] = (byte) ((pixel >>> 8) & 0xFF);
                        scanline[outPos++] = (byte) (pixel & 0xFF);
                        scanline[outPos++] = (byte) ((pixel >>> 24) & 0xFF);
                    }
                }
                deflater.setInput(scanline, 0, rowBytes);
                while (!deflater.needsInput()) {
                    int written = deflater.deflate(deflateBuffer);
                    if (written > 0) {
                        compressed.write(deflateBuffer, 0, written);
                    }
                }
            }
            deflater.finish();
            while (!deflater.finished()) {
                int written = deflater.deflate(deflateBuffer);
                if (written > 0) {
                    compressed.write(deflateBuffer, 0, written);
                }
            }
        } finally {
            deflater.end();
        }
        return compressed.toByteArray();
    }

    private static void writeChunk(ByteArrayOutputStream out, byte[] type, byte[] data) {
        writeIntBE(out, data.length);
        out.writeBytes(type);
        out.writeBytes(data);
        CRC32 crc = new CRC32();
        crc.update(type);
        crc.update(data);
        writeIntBE(out, (int) crc.getValue());
    }

    private static void writeIntBE(ByteArrayOutputStream out, int value) {
        out.write((value >>> 24) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    private static void writeIntBE(byte[] target, int offset, int value) {
        target[offset] = (byte) ((value >>> 24) & 0xFF);
        target[offset + 1] = (byte) ((value >>> 16) & 0xFF);
        target[offset + 2] = (byte) ((value >>> 8) & 0xFF);
        target[offset + 3] = (byte) (value & 0xFF);
    }
}
