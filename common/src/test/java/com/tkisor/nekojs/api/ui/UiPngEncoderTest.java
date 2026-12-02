package com.tkisor.nekojs.api.ui;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Unit tests for [UiPngEncoder] PNG encoding, channel ordering, chunk CRCs, and region projection.
class UiPngEncoderTest {
    private static final byte[] EXPECTED_SIGNATURE = {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };

    @Test
    void encodeArgbProducesValidPngWithExactRgbaChannels() throws IOException {
        int width = 3;
        int height = 2;
        int[] argb = {
                0xFFFF1122, // opaque red-ish: R=FF G=11 B=22 A=FF
                0x8033EE44, // translucent green-ish: R=33 G=EE B=44 A=80
                0xFF5566FF, // opaque blue-ish: R=55 G=66 B=FF A=FF
                0x00000000, // fully transparent black
                0x40ABCDEF, // translucent arbitrary: R=AB G=CD B=EF A=40
                0xFFFFFFFF  // opaque white
        };

        byte[] png = UiPngEncoder.encodeArgb(argb, width, height);
        assertValidPngStructure(png, width, height);

        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(png));
        assertNotNull(decoded);
        assertEquals(width, decoded.getWidth());
        assertEquals(height, decoded.getHeight());
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int px = x;
                int py = y;
                int expected = argb[y * width + x];
                int actual = decoded.getRGB(x, y);
                assertEquals(expected, actual,
                        () -> String.format("Pixel mismatch at (%d,%d): expected 0x%08X, got 0x%08X",
                                px, py, expected, actual));
            }
        }
    }

    @Test
    void encodeAbgrProducesValidPngMatchingArgbOutput() throws IOException {
        int width = 2;
        int height = 2;
        // Desired RGBA pixels:
        // (0,0): R=0x12, G=0x34, B=0x56, A=0xFF -> ARGB 0xFF123456, ABGR 0xFF563412
        // (1,0): R=0xFE, G=0xDC, B=0xBA, A=0x7F -> ARGB 0x7FFEDCBA, ABGR 0x7FBADCFE
        // (0,1): R=0xFF, G=0x00, B=0x00, A=0xFF -> ARGB 0xFFFF0000, ABGR 0xFF0000FF
        // (1,1): R=0x00, G=0x00, B=0xFF, A=0x80 -> ARGB 0x800000FF, ABGR 0x80FF0000
        int[] argb = { 0xFF123456, 0x7FFEDCBA, 0xFFFF0000, 0x800000FF };
        int[] abgr = { 0xFF563412, 0x7FBADCFE, 0xFF0000FF, 0x80FF0000 };

        byte[] pngFromArgb = UiPngEncoder.encodeArgb(argb, width, height);
        byte[] pngFromAbgr = UiPngEncoder.encodeAbgr(abgr, width, height);
        assertArrayEquals(pngFromArgb, pngFromAbgr,
                "encodeAbgr must swap R and B into the exact same PNG bytes as encodeArgb");

        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(pngFromAbgr));
        assertNotNull(decoded);
        assertEquals(0xFF123456, decoded.getRGB(0, 0));
        assertEquals(0x7FFEDCBA, decoded.getRGB(1, 0));
        assertEquals(0xFFFF0000, decoded.getRGB(0, 1));
        assertEquals(0x800000FF, decoded.getRGB(1, 1));
    }

    @Test
    void rejectsInvalidDimensionsAndUndersizedBuffers() {
        assertThrows(NullPointerException.class, () -> UiPngEncoder.encodeArgb(null, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> UiPngEncoder.encodeArgb(new int[4], 0, 2));
        assertThrows(IllegalArgumentException.class, () -> UiPngEncoder.encodeAbgr(new int[4], 2, -1));
        assertThrows(IllegalArgumentException.class, () -> UiPngEncoder.encodeArgb(new int[3], 2, 2));
    }

    @Test
    void projectRegionToPixelsHandlesScaleClampingAndEmptyRegions() {
        // 1x scale
        assertEquals(new UiPngEncoder.PixelRect(10, 20, 100, 50),
                UiPngEncoder.projectRegionToPixels(640, 360, 640, 360, 10, 20, 100, 50));

        // 2x HiDPI scale
        assertEquals(new UiPngEncoder.PixelRect(20, 40, 200, 100),
                UiPngEncoder.projectRegionToPixels(1280, 720, 640, 360, 10, 20, 100, 50));

        // Fractional scale (1.5x): start floors, end ceils
        // x: floor(3 * 1.5) = 4, ceil(6 * 1.5) = 9 -> width 5
        // y: floor(5 * 1.5) = 7, ceil(8 * 1.5) = 12 -> height 5
        assertEquals(new UiPngEncoder.PixelRect(4, 7, 5, 5),
                UiPngEncoder.projectRegionToPixels(150, 150, 100, 100, 3, 5, 3, 3));

        // Partial clamping across both negative and positive framebuffer boundaries
        assertEquals(new UiPngEncoder.PixelRect(0, 0, 100, 80),
                UiPngEncoder.projectRegionToPixels(100, 80, 100, 80, -25, -10, 200, 150));
        assertEquals(new UiPngEncoder.PixelRect(80, 60, 20, 20),
                UiPngEncoder.projectRegionToPixels(100, 80, 100, 80, 80, 60, 50, 50));

        // Fallback to 1.0 scale when GUI dimensions are non-positive
        assertEquals(new UiPngEncoder.PixelRect(5, 6, 20, 30),
                UiPngEncoder.projectRegionToPixels(200, 100, 0, -1, 5, 6, 20, 30));

        // Completely offscreen or empty regions return null
        assertNull(UiPngEncoder.projectRegionToPixels(100, 80, 100, 80, 100, 0, 20, 20));
        assertNull(UiPngEncoder.projectRegionToPixels(100, 80, 100, 80, -30, 0, 20, 20));
        assertNull(UiPngEncoder.projectRegionToPixels(100, 80, 100, 80, 10, 10, 0, 20));
        assertNull(UiPngEncoder.projectRegionToPixels(0, 80, 100, 80, 10, 10, 20, 20));
    }

    private static void assertValidPngStructure(byte[] png, int expectedWidth, int expectedHeight) {
        assertTrue(png.length > EXPECTED_SIGNATURE.length + 36, "PNG byte array is too short");
        byte[] signature = new byte[8];
        System.arraycopy(png, 0, signature, 0, 8);
        assertArrayEquals(EXPECTED_SIGNATURE, signature, "PNG signature mismatch");

        ByteBuffer buffer = ByteBuffer.wrap(png).order(ByteOrder.BIG_ENDIAN);
        buffer.position(8);
        boolean sawIhdr = false;
        boolean sawIdat = false;
        boolean sawIend = false;
        while (buffer.hasRemaining()) {
            int length = buffer.getInt();
            byte[] typeBytes = new byte[4];
            buffer.get(typeBytes);
            String type = new String(typeBytes, StandardCharsets.US_ASCII);
            byte[] data = new byte[length];
            buffer.get(data);
            int recordedCrc = buffer.getInt();

            CRC32 crc = new CRC32();
            crc.update(typeBytes);
            crc.update(data);
            assertEquals((int) crc.getValue(), recordedCrc, "CRC mismatch for chunk " + type);

            switch (type) {
                case "IHDR" -> {
                    sawIhdr = true;
                    assertEquals(13, length);
                    ByteBuffer ihdr = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN);
                    assertEquals(expectedWidth, ihdr.getInt());
                    assertEquals(expectedHeight, ihdr.getInt());
                    assertEquals(8, ihdr.get()); // bit depth
                    assertEquals(6, ihdr.get()); // RGBA
                    assertEquals(0, ihdr.get()); // compression
                    assertEquals(0, ihdr.get()); // filter
                    assertEquals(0, ihdr.get()); // interlace
                }
                case "IDAT" -> {
                    sawIdat = true;
                    assertTrue(length > 0);
                }
                case "IEND" -> {
                    sawIend = true;
                    assertEquals(0, length);
                }
                default -> {
                    // Other ancillary chunks are not emitted by UiPngEncoder.
                }
            }
        }
        assertTrue(sawIhdr && sawIdat && sawIend, "PNG must contain IHDR, IDAT, and IEND chunks");
    }
}
