package com.tkisor.nekojs.api.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Unit tests for [InspectorScreenshot] metadata compatibility, defensive copying, Base64/disk export,
/// and canonical snapshot formatting stability.
class InspectorScreenshotTest {

    @Test
    void metadataOnlyConstructorOmitsPixelPayload(@TempDir Path tempDir) {
        InspectorScreenshot shot = new InspectorScreenshot("minecraft-viewport-meta", 640, 360);
        assertEquals("minecraft-viewport-meta", shot.source());
        assertEquals(640, shot.width());
        assertEquals(360, shot.height());
        assertFalse(shot.hasPixels());
        assertNull(shot.pngBytes());
        assertNull(shot.pngBase64());
        assertTrue(shot.toString().contains("none"));

        InspectorScreenshot emptyBytes = new InspectorScreenshot("minecraft-viewport-meta", 640, 360, new byte[0]);
        assertFalse(emptyBytes.hasPixels());
        assertNull(emptyBytes.pngBytes());
        assertEquals(shot, emptyBytes);
        assertEquals(shot.hashCode(), emptyBytes.hashCode());

        assertThrows(IllegalStateException.class, () -> shot.writePng(tempDir.resolve("missing.png")));
    }

    @Test
    void pixelScreenshotDefensivelyClonesAndWritesPng(@TempDir Path tempDir) throws IOException {
        byte[] original = UiPngEncoder.encodeArgb(new int[] { 0xFF112233, 0xFF445566 }, 2, 1);
        byte[] input = original.clone();
        InspectorScreenshot first = new InspectorScreenshot("minecraft-framebuffer", 2, 1, input);

        // Mutating caller input must not mutate the stored bytes.
        input[0] ^= 0xFF;
        assertTrue(first.hasPixels());
        byte[] returned = first.pngBytes();
        assertArrayEquals(original, returned);

        // Mutating returned array must not mutate the stored bytes.
        returned[0] ^= 0xFF;
        assertArrayEquals(original, first.pngBytes());

        // Value equality and hashCode compare payload bytes.
        InspectorScreenshot equalCopy = new InspectorScreenshot("minecraft-framebuffer", 2, 1, original);
        assertEquals(first, equalCopy);
        assertEquals(first.hashCode(), equalCopy.hashCode());
        byte[] different = UiPngEncoder.encodeArgb(new int[] { 0xFF778899, 0xFF445566 }, 2, 1);
        assertNotEquals(first, new InspectorScreenshot("minecraft-framebuffer", 2, 1, different));

        // Base64 round-trip and concise toString().
        assertArrayEquals(original, Base64.getDecoder().decode(first.pngBase64()));
        assertTrue(first.toString().contains(original.length + " bytes"));

        // Disk export creates parent directories and writes exact PNG bytes.
        Path output = tempDir.resolve("nested/captures/frame.png");
        first.writePng(output);
        assertTrue(Files.isRegularFile(output));
        assertArrayEquals(original, Files.readAllBytes(output));
    }

    @Test
    void canonicalSnapshotFormatIsUnaffectedByPngPayload() {
        InspectorViewport viewport = new InspectorViewport(
                320, 180, new InspectorViewport.SafeArea(0, 0, 0, 0), 320, 180, 1, 2, 1.0);
        byte[] png = UiPngEncoder.encodeArgb(new int[] { 0xFF00FF00 }, 1, 1);
        InspectorSnapshot withoutPixels = new InspectorSnapshot(
                "root-a", "test-host", viewport, List.of(), List.of(), List.of(),
                new InspectorScreenshot("minecraft-framebuffer", 320, 180));
        InspectorSnapshot withPixels = new InspectorSnapshot(
                "root-a", "test-host", viewport, List.of(), List.of(), List.of(),
                new InspectorScreenshot("minecraft-framebuffer", 320, 180, png));

        String canonicalWithout = InspectorSnapshots.canonical(withoutPixels);
        String canonicalWith = InspectorSnapshots.canonical(withPixels);
        assertEquals(canonicalWithout, canonicalWith);
        assertTrue(canonicalWith.contains("screenshot=minecraft-framebuffer 320x180"));
    }
}
