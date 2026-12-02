package com.tkisor.nekojs.api.ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

/// Auxiliary pixel-evidence metadata and optional PNG payload for an [InspectorSnapshot].
///
/// Measurement and behavior assertions remain the primary evidence; `pngBytes` is optional and
/// omitted in headless or metadata-only captures (represented as `null`).
///
/// @param source   capture origin, e.g. `fake-frame`, `minecraft-viewport-meta`, or
///                 `minecraft-framebuffer`
/// @param width    capture width in pixels
/// @param height   capture height in pixels
/// @param pngBytes optional PNG-encoded RGBA bytes, or `null` when only metadata was captured
public record InspectorScreenshot(String source, int width, int height, byte[] pngBytes) {

    public InspectorScreenshot {
        pngBytes = (pngBytes == null || pngBytes.length == 0) ? null : pngBytes.clone();
    }

    /// Creates a metadata-only screenshot record with no PNG pixel payload.
    public InspectorScreenshot(String source, int width, int height) {
        this(source, width, height, null);
    }

    /// Returns a defensive copy of the PNG-encoded bytes, or `null` when absent.
    @Override
    public byte[] pngBytes() {
        return pngBytes == null ? null : pngBytes.clone();
    }

    /// Returns `true` when this screenshot carries encoded PNG pixel bytes.
    public boolean hasPixels() {
        return pngBytes != null && pngBytes.length > 0;
    }

    /// Returns the PNG payload encoded as Base64, or `null` when [#hasPixels()] is `false`.
    public String pngBase64() {
        return hasPixels() ? Base64.getEncoder().encodeToString(pngBytes) : null;
    }

    /// Writes the encoded PNG bytes to `target`, creating parent directories when needed.
    ///
    /// @throws IllegalStateException when this screenshot contains no pixel data
    /// @throws IOException           when creating parent directories or writing the file fails
    public void writePng(Path target) throws IOException {
        Objects.requireNonNull(target, "target");
        if (!hasPixels()) {
            throw new IllegalStateException(
                    "Inspector screenshot '" + source + "' does not contain PNG pixel data");
        }
        Path parent = target.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.write(target, pngBytes);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof InspectorScreenshot that)) {
            return false;
        }
        return width == that.width
                && height == that.height
                && Objects.equals(source, that.source)
                && Arrays.equals(pngBytes, that.pngBytes);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(source, width, height);
        result = 31 * result + Arrays.hashCode(pngBytes);
        return result;
    }

    @Override
    public String toString() {
        return "InspectorScreenshot[source=" + source
                + ", width=" + width
                + ", height=" + height
                + ", pngBytes=" + (pngBytes == null ? "none" : pngBytes.length + " bytes")
                + "]";
    }
}
