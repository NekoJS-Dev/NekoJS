package com.tkisor.nekojs.core.compiler;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Source-map utility shared by compiler implementations and prepared native modules.
 *
 * <p>This is a source-map utility only, not a parser, lowering, compiler, or language SPI.
 * The fallback map preserves authored source content and conservative line correspondence when no
 * compiler-produced map exists; only unchanged native source receives exact column identity.</p>
 */
public final class NekoSourceMapBuilder {
    private static final String VLQ_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

    private final Path file;
    private final String source;
    private final List<Mapping> mappings = new ArrayList<>();

    private NekoSourceMapBuilder(Path file, String source) {
        this.file = file;
        this.source = source == null ? "" : source;
    }

    /**
     * Build a non-empty map for authored and generated source. Identical native source gets
     * line/column mappings; transformed source gets a conservative line map whose authored line
     * is clamped to the last existing line.
     */
    public static String identity(Path file, String source, String generated) {
        NekoSourceMapBuilder builder = new NekoSourceMapBuilder(file, source);
        String text = generated == null ? "" : generated;
        int authoredLineCount = authoredLineCount(builder.source);
        boolean exactSource = builder.source.equals(text);
        int generatedLineCount = lineCount(text);
        int generatedOffset = 0;
        for (int generatedLine = 0; generatedLine < generatedLineCount; generatedLine++) {
            int generatedLength = lineLength(text, generatedOffset);
            int originalLine = Math.min(generatedLine, authoredLineCount - 1);
            if (exactSource) {
                for (int column = 0; column <= generatedLength; column++) {
                    builder.add(generatedLine, column, originalLine, column);
                }
            } else {
                builder.add(generatedLine, 0, originalLine, 0);
            }
            generatedOffset += generatedLength;
            if (generatedOffset < text.length() && text.charAt(generatedOffset) == '\n') {
                generatedOffset++;
            }
        }
        return builder.build();
    }

    static Emitter emitter(Path file, String source) {
        return new Emitter(new NekoSourceMapBuilder(file, source));
    }

    /// Computes the starting character offset of each 0-based line in `text`.
    static int[] lineStartOffsets(String text) {
        int lineCount = 1;
        for (int i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', i + 1)) {
            lineCount++;
        }
        int[] starts = new int[lineCount];
        int line = 1;
        for (int i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', i + 1)) {
            starts[line++] = i + 1;
        }
        return starts;
    }

    private void add(int generatedLine, int generatedColumn, int originalLine, int originalColumn) {
        if (!mappings.isEmpty()) {
            Mapping last = mappings.get(mappings.size() - 1);
            if (last.generatedLine == generatedLine
                    && last.generatedColumn == generatedColumn
                    && last.originalLine == originalLine
                    && last.originalColumn == originalColumn) {
                return;
            }
        }
        mappings.add(new Mapping(generatedLine, generatedColumn, originalLine, originalColumn));
    }

    private String build() {
        return build(0);
    }

    private String build(int prependedUnmappedLines) {
        JsonObject root = new JsonObject();
        root.addProperty("version", 3);
        root.addProperty("file", displayName(file));

        JsonArray sources = new JsonArray();
        sources.add(displayName(file));
        root.add("sources", sources);

        JsonArray sourcesContent = new JsonArray();
        sourcesContent.add(source);
        root.add("sourcesContent", sourcesContent);

        root.add("names", new JsonArray());
        String encoded = encodeMappings();
        root.addProperty("mappings", prependedUnmappedLines > 0
                ? ";".repeat(prependedUnmappedLines) + encoded
                : encoded);
        return root.toString();
    }

    private String encodeMappings() {
        mappings.sort(Comparator
                .comparingInt(Mapping::generatedLine)
                .thenComparingInt(Mapping::generatedColumn)
                .thenComparingInt(Mapping::originalLine)
                .thenComparingInt(Mapping::originalColumn));

        StringBuilder out = new StringBuilder();
        int currentGeneratedLine = 0;
        int previousGeneratedColumn = 0;
        int previousSourceIndex = 0;
        int previousOriginalLine = 0;
        int previousOriginalColumn = 0;
        boolean firstInLine = true;
        Mapping previous = null;

        for (Mapping mapping : mappings) {
            if (previous != null
                    && previous.generatedLine == mapping.generatedLine
                    && previous.generatedColumn == mapping.generatedColumn
                    && previous.originalLine == mapping.originalLine
                    && previous.originalColumn == mapping.originalColumn) {
                continue;
            }
            while (currentGeneratedLine < mapping.generatedLine) {
                out.append(';');
                currentGeneratedLine++;
                previousGeneratedColumn = 0;
                firstInLine = true;
            }
            if (!firstInLine) {
                out.append(',');
            }
            encodeVlq(out, mapping.generatedColumn - previousGeneratedColumn);
            // This builder always emits a single source (see build(): sources has exactly one entry),
            // so every segment references source index 0 and the source-index VLQ is always the
            // delta from previousSourceIndex (0) to 0 — i.e. a constant 0. The earlier
            // `-previousSourceIndex` form was misleading: the `-` looked like negation of a tracked
            // index when in fact previousSourceIndex was always 0. Encode the constant 0 explicitly
            // (DEFECT-D4) and keep previousSourceIndex for a structural assertion of single-source.
            if (previousSourceIndex != 0) {
                throw new IllegalStateException("NekoSourceMapBuilder is single-source only");
            }
            encodeVlq(out, 0);
            encodeVlq(out, mapping.originalLine - previousOriginalLine);
            encodeVlq(out, mapping.originalColumn - previousOriginalColumn);

            previousGeneratedColumn = mapping.generatedColumn;
            previousOriginalLine = mapping.originalLine;
            previousOriginalColumn = mapping.originalColumn;
            firstInLine = false;
            previous = mapping;
        }
        return out.toString();
    }

    private static void encodeVlq(StringBuilder out, int value) {
        int vlq = value < 0 ? ((-value) << 1) + 1 : value << 1;
        do {
            int digit = vlq & 31;
            vlq >>>= 5;
            if (vlq > 0) {
                digit |= 32;
            }
            out.append(VLQ_CHARS.charAt(digit));
        } while (vlq > 0);
    }

    private static String displayName(Path path) {
        if (path == null) {
            return "unknown.js";
        }
        Path normalized = path.normalize();
        return normalized.toString().replace('\\', '/');
    }

    private static int lineCount(String text) {
        int count = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                count++;
            }
        }
        return count;
    }

    private static int authoredLineCount(String text) {
        int count = lineCount(text);
        return Math.max(1, count - (text.endsWith("\n") ? 1 : 0));
    }

    private static int lineLength(String text, int offset) {
        int end = offset;
        while (end < text.length() && text.charAt(end) != '\n') {
            end++;
        }
        return end - offset;
    }

    static final class Emitter {
        private final NekoSourceMapBuilder builder;
        private final int[] lineStarts;
        private final StringBuilder out = new StringBuilder();
        private int generatedLine;
        private int generatedColumn;
        private int lastOriginalLine;

        private Emitter(NekoSourceMapBuilder builder) {
            this.builder = builder;
            this.lineStarts = lineStartOffsets(builder.source);
        }

        void addMapping(int originalOffset) {
            int safeOffset = Math.max(0, Math.min(originalOffset, builder.source.length()));
            int line = lineForOffset(safeOffset);
            builder.add(generatedLine, generatedColumn, line, safeOffset - lineStarts[line]);
        }

        private int lineForOffset(int safeOffset) {
            int cursor = lastOriginalLine;
            if (safeOffset >= lineStarts[cursor]
                    && (cursor + 1 >= lineStarts.length || safeOffset < lineStarts[cursor + 1])) {
                return cursor;
            }
            if (cursor + 1 < lineStarts.length
                    && safeOffset >= lineStarts[cursor + 1]
                    && (cursor + 2 >= lineStarts.length || safeOffset < lineStarts[cursor + 2])) {
                lastOriginalLine = cursor + 1;
                return lastOriginalLine;
            }
            int idx = Arrays.binarySearch(lineStarts, safeOffset);
            int line = idx >= 0 ? idx : (-idx) - 2;
            lastOriginalLine = line;
            return line;
        }

        void append(String text) {
            if (text == null || text.isEmpty()) {
                return;
            }
            appendRange(text, 0, text.length());
        }

        private void appendRange(String text, int start, int end) {
            if (end <= start) {
                return;
            }
            out.append(text, start, end);
            int cursor = start;
            while (cursor < end) {
                int newline = text.indexOf('\n', cursor, end);
                if (newline < 0) {
                    generatedColumn += end - cursor;
                    break;
                }
                generatedLine++;
                generatedColumn = 0;
                cursor = newline + 1;
            }
        }

        void appendOriginalRange(int start, int end) {
            if (end <= start) {
                return;
            }
            String source = builder.source;
            addMapping(start);
            out.append(source, start, end);
            int cursor = start;
            while (cursor < end) {
                int newline = source.indexOf('\n', cursor, end);
                if (newline < 0) {
                    generatedColumn += end - cursor;
                    break;
                }
                generatedLine++;
                generatedColumn = 0;
                cursor = newline + 1;
                if (cursor < end) {
                    addMapping(cursor);
                }
            }
        }

        void appendMapped(String text, List<MappingPoint> mappings) {
            if (text == null || text.isEmpty()) {
                return;
            }
            int length = text.length();
            if (mappings == null || mappings.isEmpty()) {
                appendRange(text, 0, length);
                return;
            }
            List<MappingPoint> sorted = mappings;
            if (!isSortedByGeneratedOffset(mappings)) {
                sorted = new ArrayList<>(mappings);
                sorted.sort(Comparator.comparingInt(MappingPoint::generatedOffset));
            }
            int index = 0;
            for (MappingPoint mapping : sorted) {
                int offset = Math.max(0, Math.min(mapping.generatedOffset(), length));
                if (offset < index) {
                    continue;
                }
                appendRange(text, index, offset);
                addMapping(mapping.originalOffset());
                index = offset;
            }
            appendRange(text, index, length);
        }

        private static boolean isSortedByGeneratedOffset(List<MappingPoint> mappings) {
            for (int i = 1; i < mappings.size(); i++) {
                if (mappings.get(i).generatedOffset() < mappings.get(i - 1).generatedOffset()) {
                    return false;
                }
            }
            return true;
        }

        String code() {
            return out.toString();
        }

        String sourceMap() {
            return builder.build();
        }

        String sourceMap(int prependedUnmappedLines) {
            return builder.build(prependedUnmappedLines);
        }

        List<Mapping> mappings() {
            return Collections.unmodifiableList(builder.mappings);
        }
    }

    record MappingPoint(int generatedOffset, int originalOffset) {}

    record Mapping(int generatedLine, int generatedColumn, int originalLine, int originalColumn) {}
}
