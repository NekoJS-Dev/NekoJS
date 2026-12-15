package com.tkisor.nekojs.api.ui;

import java.util.List;
import java.util.Optional;

/// Resolved visual properties of a UI node. Missing properties are `null`. Parse failures
/// also produce diagnostics. Valid resource IDs remain available for fallback rendering
/// even when the corresponding resource is missing.
///
/// @param color text color
/// @param background panel background color
/// @param borderColor border color
/// @param borderWidth nonnegative border width in pixels
/// @param radius nonnegative corner radius in pixels
/// @param opacity opacity from zero to one, inclusive
/// @param fontSize positive, finite font size in logical pixels
/// @param truncate whether to truncate overlong text with an ellipsis
/// @param image image resource ID
/// @param fit image fit mode
/// @param crop source rectangle in texture pixels
/// @param icon icon resource ID
/// @param font logical font ID, independent of whether its provider loaded
/// @param preserveWhitespace whether layout preserves spaces and blank lines
/// @param diagnostics immutable list of resolution diagnostics, never null
public record VisualSpec(
        UiColor color,
        UiColor background,
        UiColor borderColor,
        Integer borderWidth,
        Integer radius,
        Double opacity,
        Double fontSize,
        Boolean truncate,
        UiResourceId image,
        ImageFit fit,
        CropRect crop,
        UiResourceId icon,
        UiResourceId font,
        Boolean preserveWhitespace,
        List<UiDiagnostic> diagnostics) {
    public VisualSpec {
        diagnostics = List.copyOf(diagnostics);
    }

    public VisualSpec(UiColor color, UiColor background, UiColor borderColor, Integer borderWidth,
                      Integer radius, Double opacity, Double fontSize, Boolean truncate,
                      UiResourceId image, ImageFit fit, CropRect crop, UiResourceId icon,
                      UiResourceId font, List<UiDiagnostic> diagnostics) {
        this(color, background, borderColor, borderWidth, radius, opacity, fontSize,
                truncate, image, fit, crop, icon, font, null, diagnostics);
    }

    public VisualSpec(UiColor color, UiColor background, UiColor borderColor, Integer borderWidth,
                      Integer radius, Double opacity, Double fontSize, Boolean truncate,
                      UiResourceId image, ImageFit fit, CropRect crop, UiResourceId icon,
                      List<UiDiagnostic> diagnostics) {
        this(color, background, borderColor, borderWidth, radius, opacity, fontSize,
                truncate, image, fit, crop, icon, null, null, diagnostics);
    }

    /** How an image is fitted into its box. */
    public enum ImageFit { CONTAIN, COVER, STRETCH }

    /** Image source crop rectangle in texture pixels. */
    public record CropRect(int x, int y, int width, int height) {
        public CropRect {
            if (x < 0 || y < 0 || width <= 0 || height <= 0) {
                throw new IllegalArgumentException("CropRect requires non-negative origin and positive size");
            }
        }
    }

    public Optional<UiDiagnostic> firstDiagnostic() {
        return diagnostics.stream().findFirst();
    }
}
