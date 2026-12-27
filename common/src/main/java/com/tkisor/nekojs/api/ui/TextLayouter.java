package com.tkisor.nekojs.api.ui;

import java.util.ArrayList;
import java.util.List;

/**
 * Text measurement and wrapping over a {@link FontAdapter}: the single algorithm the
 * UI contract uses for line breaking, so every node and the host painter agree on how
 * text turns into lines. Consumes only adapter measurements; contains no glyph
 * width guesses.
 */
public final class TextLayouter {
    private static final String ELLIPSIS = "...";

    /** Whether text that exceeds the available width is cut with an ellipsis. */
    public enum Truncation { OFF, ELLIPSIS }

    private TextLayouter() {
    }

    /**
     * Lays text out at the adapter's base size.
     *
     * <p>Explicit {@code \n} breaks paragraphs; within a paragraph, greedy word wrap
     * breaks on spaces, and a single word wider than {@code maxWidth} is broken by
     * characters. {@code maxWidth <= 0} is treated as 1 so layout always terminates.
     * With {@code wrap} false each paragraph stays one line and may overflow
     * {@code maxWidth}. {@code truncated} is true only when an ellipsis replaced
     * content.
     *
     * @param font        measurement source
     * @param text        text to lay out; {@code null} is treated as empty
     * @param maxWidth    maximum line width in logical pixels
     * @param wrap        true to wrap lines at {@code maxWidth}
     * @param truncation  whether overlong single results get an ellipsis
     * @return measured layout, never null
     */
    public static TextLayout layout(FontAdapter font, String text, int maxWidth, boolean wrap, Truncation truncation) {
        return layout(font, text, maxWidth, wrap, truncation, false);
    }

    /**
     * Lays text out at the adapter's base size, optionally preserving blank lines and
     * leading/internal spaces verbatim for code or stack views.
     */
    public static TextLayout layout(
            FontAdapter font, String text, int maxWidth, boolean wrap, Truncation truncation,
            boolean preserveWhitespace) {
        int limit = Math.max(1, maxWidth);
        List<String> lines = new ArrayList<>();
        boolean truncated = false;
        List<String> paragraphs = preserveWhitespace ? preservedParagraphs(text) : paragraphs(text);
        for (String paragraph : paragraphs) {
            if (wrap) {
                if (preserveWhitespace) {
                    appendWrappedPreservingWhitespace(font, paragraph, limit, lines);
                } else {
                    appendWrapped(font, paragraph, limit, lines);
                }
            } else {
                lines.add(paragraph);
            }
            if (truncation == Truncation.ELLIPSIS) {
                int last = lines.size() - 1;
                String fit = fitWithEllipsis(font, lines.get(last), limit);
                if (!fit.equals(lines.get(last))) truncated = true;
                // Ellipsis shortens only the last line of this paragraph; earlier wrapped
                // lines already fit, so unwrap-free truncation keeps them untouched.
                lines.set(last, fit);
            }
        }
        int width = 0;
        for (String line : lines) width = Math.max(width, font.stringWidth(line));
        int lineHeight = font.lineHeight();
        return new TextLayout(width, lineHeight * lines.size(), lines, truncated, lineHeight, font.ascent());
    }

    /**
     * Lays text out for a requested font size, scaling base measurements by
     * {@code fontSize / lineHeight}. Layout runs at the base size with the scaled-down
     * width budget, then dimensions are scaled back up (ceil for boxes, round for
     * ascent) so pixels are never lost to rounding.
     *
     * @param font       measurement source
     * @param text       text to lay out; {@code null} is treated as empty
     * @param fontSize   requested font size in logical pixels; {@code <= 0} uses the base size
     * @param maxWidth   maximum line width in logical pixels
     * @param wrap       true to wrap lines at {@code maxWidth}
     * @param truncation whether overlong single results get an ellipsis
     * @return measured layout at the requested size
     */
    public static TextLayout layoutScaled(
            FontAdapter font, String text, double fontSize, int maxWidth, boolean wrap, Truncation truncation) {
        return layoutScaled(font, text, fontSize, maxWidth, wrap, truncation, false);
    }

    /**
     * Lays text out for a requested font size, optionally preserving blank lines and spaces verbatim.
     */
    public static TextLayout layoutScaled(
            FontAdapter font, String text, double fontSize, int maxWidth, boolean wrap, Truncation truncation,
            boolean preserveWhitespace) {
        double scale = fontSize <= 0 ? 1.0 : fontSize / font.lineHeight();
        if (scale == 1.0) return layout(font, text, maxWidth, wrap, truncation, preserveWhitespace);
        TextLayout base = layout(
                font, text, maxWidth <= 0 ? 0 : (int) Math.floor(maxWidth / scale), wrap, truncation, preserveWhitespace);
        return new TextLayout(
                (int) Math.ceil(base.width() * scale),
                (int) Math.ceil(base.height() * scale),
                base.lines(),
                base.truncated(),
                (int) Math.ceil(base.lineHeight() * scale),
                (int) Math.round(base.ascent() * scale));
    }

    private static List<String> preservedParagraphs(String text) {
        if (text == null || text.isEmpty()) return List.of("");
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        List<String> paragraphs = new ArrayList<>();
        int start = 0;
        for (int i = 0; i <= normalized.length(); i++) {
            if (i == normalized.length() || normalized.charAt(i) == '\n') {
                paragraphs.add(normalized.substring(start, i));
                start = i + 1;
            }
        }
        return paragraphs;
    }

    private static void appendWrappedPreservingWhitespace(
            FontAdapter font, String paragraph, int limit, List<String> lines) {
        if (paragraph.isEmpty()) {
            lines.add("");
            return;
        }
        int start = 0;
        while (start < paragraph.length()) {
            int end = fittingEnd(font, paragraph, start, limit);
            if (end == start) end = start + Character.charCount(paragraph.codePointAt(start));
            lines.add(paragraph.substring(start, end));
            start = end;
        }
    }

    private static int fittingEnd(FontAdapter font, String text, int start, int limit) {
        // Exponential + binary search avoids quadratic prefix measurements on long lines.
        int fitted = start;
        int step = 1;
        while (fitted < text.length()) {
            int end = fitted;
            int count = 0;
            while (end < text.length() && count < step) {
                end += Character.charCount(text.codePointAt(end));
                count++;
            }
            if (font.stringWidth(text.substring(start, end)) <= limit) {
                fitted = end;
                step = Math.min(1 << 20, step * 2);
                continue;
            }
            int low = 0;
            int high = count;
            while (low < high) {
                int mid = (low + high + 1) / 2;
                int candidate = text.offsetByCodePoints(fitted, mid);
                if (font.stringWidth(text.substring(start, candidate)) <= limit) low = mid;
                else high = mid - 1;
            }
            return text.offsetByCodePoints(fitted, low);
        }
        return fitted;
    }

    private static List<String> paragraphs(String text) {
        String normalized = text == null ? "" : text;
        List<String> paragraphs = new ArrayList<>();
        int start = 0;
        for (int i = 0; i <= normalized.length(); i++) {
            if (i == normalized.length() || normalized.charAt(i) == '\n') {
                if (i > start) paragraphs.add(normalized.substring(start, i));
                start = i + 1;
            }
        }
        // An entirely empty input still yields one empty line so callers always have a line box.
        if (paragraphs.isEmpty()) paragraphs.add("");
        return paragraphs;
    }

    private static void appendWrapped(FontAdapter font, String paragraph, int limit, List<String> lines) {
        String[] words = paragraph.trim().split("\\s+");
        if (words.length == 0 || (words.length == 1 && words[0].isEmpty())) {
            lines.add("");
            return;
        }
        StringBuilder current = new StringBuilder();
        for (String word : words) {
            if (!current.isEmpty()) {
                int prevLen = current.length();
                current.append(' ').append(word);
                if (font.stringWidth(current.toString()) <= limit) {
                    continue;
                }
                current.setLength(prevLen);
                lines.add(current.toString());
                current.setLength(0);
            }
            // A word wider than the limit is broken by code points; a single code point may
            // still overflow the limit, which is reported through the layout width.
            if (font.stringWidth(word) <= limit) {
                current.append(word);
                continue;
            }
            int start = 0;
            while (start < word.length()) {
                int end = fittingEnd(font, word, start, limit);
                if (end == start) {
                    end = start + Character.charCount(word.codePointAt(start));
                }
                if (end >= word.length()) {
                    break;
                }
                lines.add(word.substring(start, end));
                start = end;
            }
            current.append(word, start, word.length());
        }
        if (!current.isEmpty()) lines.add(current.toString());
    }

    private static String fitWithEllipsis(FontAdapter font, String line, int limit) {
        if (font.stringWidth(line) <= limit) return line;
        int low = 0;
        int high = line.length();
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (mid < high && Character.isSurrogatePair(line.charAt(mid - 1), line.charAt(mid))) {
                mid = mid - 1 > low ? mid - 1 : mid + 1;
            }
            if (font.stringWidth(line.substring(0, mid) + ELLIPSIS) <= limit) {
                low = mid;
            } else {
                high = mid >= 2 && Character.isSurrogatePair(line.charAt(mid - 2), line.charAt(mid - 1))
                        ? mid - 2 : mid - 1;
            }
        }
        return line.substring(0, low) + ELLIPSIS;
    }
}
