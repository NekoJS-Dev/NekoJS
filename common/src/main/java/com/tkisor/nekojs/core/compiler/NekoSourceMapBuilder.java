package com.tkisor.nekojs.core.compiler;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/// Builds and composes source maps. The [#identity] fallback maps exact columns only
/// for unchanged source and approximates line positions after a transformation.
public final class NekoSourceMapBuilder {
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

    /// Builds a single-source v3 map from zero-based `{generatedLine, originalLine[, originalColumn]}`
    /// positions, padding empty lines up to `totalLines`. Pairs retain the original column of zero.
    public static String fromLineMappings(String file, String source, List<int[]> lineMappings, int totalLines) {
        List<Segment> segments = new ArrayList<>(lineMappings == null ? 0 : lineMappings.size());
        if (lineMappings != null) {
            for (int[] point : lineMappings) {
                if (point != null && point.length >= 2) {
                    segments.add(new Segment(point[0], 0, 0, point[1], point.length >= 3 ? point[2] : 0, -1));
                }
            }
        }
        String encoded = encodeSegments(segments, totalLines);
        return buildV3Json(file, source == null ? "" : source, encoded, true);
    }

    /** Replacement span mapping a range in the prepared code to its range in the rewritten code. */
    public record RewriteSpan(int originalStart, int originalEnd, int generatedStart, int generatedEnd) {}

    /**
     * Rebases an existing v3 source map over text replacements, keeping authored sources/content intact
     * and shifting generated coordinates across each {@link RewriteSpan}. Returns {@code null} when the
     * input map has no decodable mappings or cannot be parsed.
     */
    public static String composeRewritten(String sourceMapJson, String originalCode, String generatedSource,
                                          List<RewriteSpan> rewriteSpans) {
        if (sourceMapJson == null || sourceMapJson.isBlank()) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(sourceMapJson).getAsJsonObject();
            List<Segment> original = decodeSegments(root.get("mappings").getAsString());
            if (original.isEmpty()) {
                return null;
            }
            int[] originalLineStarts = lineStartOffsets(originalCode);
            int[] generatedLineStarts = lineStartOffsets(generatedSource);
            int originalLength = originalCode.length();
            int generatedLength = generatedSource.length();
            List<RewriteSpan> spans = rewriteSpans == null ? List.of() : rewriteSpans.stream()
                    .sorted(Comparator.comparingInt(RewriteSpan::originalStart)).toList();
            List<Segment> composed = new ArrayList<>(original.size());
            for (Segment segment : original) {
                int originalOffset = offsetOf(originalLineStarts, originalLength,
                        segment.generatedLine(), segment.generatedColumn());
                int generatedOffset = rewrittenOffset(originalOffset, spans);
                Position generated = positionOf(generatedLineStarts, generatedLength, generatedOffset);
                composed.add(segment.withGenerated(generated.line(), generated.column()));
            }
            for (RewriteSpan span : spans) {
                Segment anchor = anchorAtOrBefore(original,
                        positionOf(originalLineStarts, originalLength, span.originalStart()));
                if (anchor == null) continue;
                Position start = positionOf(generatedLineStarts, generatedLength, span.generatedStart());
                int generatedLine = start.line();
                int generatedColumn = start.column();
                String replacement = generatedSource.substring(
                        Math.max(0, Math.min(span.generatedStart(), generatedLength)),
                        Math.max(0, Math.min(span.generatedEnd(), generatedLength)));
                for (String ignored : replacement.split("\\n", -1)) {
                    composed.add(new Segment(generatedLine, generatedColumn,
                            anchor.sourceIndex(), anchor.originalLine(), anchor.originalColumn(), anchor.nameIndex()));
                    generatedLine++;
                    generatedColumn = 0;
                }
            }
            root.addProperty("mappings", encodeSegments(composed, 0));
            return root.toString();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /// The TS input is either authored text or JSX output with a single-source map.
    /// Materialized only for structural edits, TSX diagnostics or a changed TS map.
    static final class TypeScriptOffsets {
        private final String authored;
        private int[] offsets;
        private int size;

        TypeScriptOffsets(String input, String jsxMap) {
            size = input.length();
            offsets = new int[size + 1];
            if (jsxMap == null) {
                authored = input;
                Arrays.setAll(offsets, i -> i);
                return;
            }

            JsonObject root = JsonParser.parseString(jsxMap).getAsJsonObject();
            authored = root.getAsJsonArray("sourcesContent").get(0).getAsString();
            int[] generatedLines = lineStartOffsets(input);
            int[] authoredLines = lineStartOffsets(authored);
            Arrays.fill(offsets, -1);
            for (Segment point : decodeSegments(root.get("mappings").getAsString())) {
                int generated = generatedLines[point.generatedLine()] + point.generatedColumn();
                offsets[generated] = authoredLines[point.originalLine()] + point.originalColumn();
            }

            /// Follow exact copies after a JSX mapping. Synthetic text stays at its anchor;
            /// the automatic import has no anchor.
            int anchor = -1;
            int cursor = -1;
            for (int i = 0; i < size; i++) {
                if (offsets[i] >= 0) anchor = cursor = offsets[i];
                if (cursor >= 0 && cursor < authored.length() && input.charAt(i) == authored.charAt(cursor)) {
                    offsets[i] = cursor++;
                } else {
                    offsets[i] = anchor;
                    cursor = -1;
                }
            }
            offsets[size] = authored.length();
        }

        void replace(int start, int end, int generatedLength) {
            int anchor = offsets[start];
            int nextSize = size + generatedLength - (end - start);
            if (nextSize >= offsets.length) {
                offsets = Arrays.copyOf(offsets, Math.max(nextSize + 1, offsets.length * 2));
            }
            System.arraycopy(offsets, end, offsets, start + generatedLength, size + 1 - end);
            Arrays.fill(offsets, start, start + generatedLength, anchor);
            size = nextSize;
        }

        int[] location(int index) {
            if (index < 0 || index > size || offsets[index] < 0) return new int[]{-1, -1};
            return NekoSourceLexerBase.lineColumn(authored, offsets[index]);
        }

        String sourceMap(Path file, String generated) {
            NekoSourceMapBuilder builder = new NekoSourceMapBuilder(file, authored);
            int[] lines = lineStartOffsets(authored);
            int generatedLine = 0, generatedColumn = 0;
            for (int i = 0; i < size; i++) {
                int origin = offsets[i];
                char c = generated.charAt(i);
                if (origin >= 0 && (generatedColumn == 0 || startsSegment(generated, i))) {
                    Position p = positionOf(lines, authored.length(), origin);
                    builder.add(generatedLine, generatedColumn, p.line(), p.column());
                }
                if (c == '\n') {
                    generatedLine++;
                    generatedColumn = 0;
                } else {
                    generatedColumn++;
                }
            }
            return builder.build();
        }

        private boolean startsSegment(String generated, int i) {
            if (offsets[i] == offsets[i - 1]) return false;
            if (offsets[i] != offsets[i - 1] + 1) return true;
            return NekoSourceLexerBase.isIdentifierPart(generated.charAt(i))
                    && !NekoSourceLexerBase.isIdentifierPart(generated.charAt(i - 1));
        }
    }

    static Emitter emitter(Path file, String source) {
        return new Emitter(new NekoSourceMapBuilder(file, source));
    }

    /// Computes the starting character offset of each 0-based line in `text`.
    public static int[] lineStartOffsets(String text) {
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
        String encoded = encodeMappings();
        String mappingsValue = prependedUnmappedLines > 0
                ? ";".repeat(prependedUnmappedLines) + encoded
                : encoded;
        return buildV3Json(displayName(file), source, mappingsValue, false);
    }

    private static String buildV3Json(String fileName, String sourceContent, String mappings, boolean includeSourceRoot) {
        JsonObject root = new JsonObject();
        root.addProperty("version", 3);
        root.addProperty("file", fileName);
        if (includeSourceRoot) {
            root.addProperty("sourceRoot", "");
        }

        JsonArray sources = new JsonArray();
        sources.add(fileName);
        root.add("sources", sources);

        JsonArray sourcesContent = new JsonArray();
        sourcesContent.add(sourceContent);
        root.add("sourcesContent", sourcesContent);

        root.add("names", new JsonArray());
        root.addProperty("mappings", mappings);
        return root.toString();
    }

    private String encodeMappings() {
        List<Segment> segments = new ArrayList<>(mappings.size());
        for (Mapping m : mappings) {
            segments.add(new Segment(m.generatedLine, m.generatedColumn, 0, m.originalLine, m.originalColumn, -1));
        }
        return encodeSegments(segments, 0);
    }

    private static List<Segment> decodeSegments(String mappings) {
        List<Segment> result = new ArrayList<>();
        if (mappings == null || mappings.isEmpty()) {
            return result;
        }
        int[] values = new int[5];
        int line = 0;
        int generatedColumn = 0;
        int sourceIndex = 0;
        int originalLine = 0;
        int originalColumn = 0;
        int nameIndex = 0;
        int start = 0;
        int length = mappings.length();
        while (start <= length) {
            int end = start;
            while (end < length && mappings.charAt(end) != ',' && mappings.charAt(end) != ';') {
                end++;
            }
            int count = SourceMapVlq.decodeSegment(mappings, start, end, values);
            if (count > 0) {
                generatedColumn += values[0];
                if (count >= 4) {
                    sourceIndex += values[1];
                    originalLine += values[2];
                    originalColumn += values[3];
                    if (count >= 5) nameIndex += values[4];
                    result.add(new Segment(line, generatedColumn, sourceIndex, originalLine, originalColumn,
                            count >= 5 ? nameIndex : -1));
                }
            }
            if (end == length) {
                break;
            }
            if (mappings.charAt(end) == ';') {
                line++;
                generatedColumn = 0;
            }
            start = end + 1;
        }
        return result;
    }

    private static String encodeSegments(List<Segment> segments, int minLineCount) {
        segments.sort(Comparator.comparingInt(Segment::generatedLine)
                .thenComparingInt(Segment::generatedColumn)
                .thenComparingInt(Segment::sourceIndex)
                .thenComparingInt(Segment::originalLine)
                .thenComparingInt(Segment::originalColumn));

        StringBuilder out = new StringBuilder();
        int currentLine = 0;
        int previousGeneratedColumn = 0;
        int previousSource = 0;
        int previousOriginalLine = 0;
        int previousOriginalColumn = 0;
        int previousName = 0;
        boolean firstInLine = true;
        Segment previous = null;

        for (Segment segment : segments) {
            if (previous != null
                    && previous.generatedLine() == segment.generatedLine()
                    && previous.generatedColumn() == segment.generatedColumn()
                    && previous.sourceIndex() == segment.sourceIndex()
                    && previous.originalLine() == segment.originalLine()
                    && previous.originalColumn() == segment.originalColumn()
                    && previous.nameIndex() == segment.nameIndex()) {
                continue;
            }
            while (currentLine < segment.generatedLine()) {
                out.append(';');
                currentLine++;
                previousGeneratedColumn = 0;
                firstInLine = true;
            }
            if (!firstInLine) {
                out.append(',');
            }
            SourceMapVlq.encode(out, segment.generatedColumn() - previousGeneratedColumn);
            SourceMapVlq.encode(out, segment.sourceIndex() - previousSource);
            SourceMapVlq.encode(out, segment.originalLine() - previousOriginalLine);
            SourceMapVlq.encode(out, segment.originalColumn() - previousOriginalColumn);
            if (segment.nameIndex() >= 0) {
                SourceMapVlq.encode(out, segment.nameIndex() - previousName);
                previousName = segment.nameIndex();
            }

            previousGeneratedColumn = segment.generatedColumn();
            previousSource = segment.sourceIndex();
            previousOriginalLine = segment.originalLine();
            previousOriginalColumn = segment.originalColumn();
            firstInLine = false;
            previous = segment;
        }
        while (currentLine + 1 < minLineCount) {
            out.append(';');
            currentLine++;
        }
        return out.toString();
    }

    private static Segment anchorAtOrBefore(List<Segment> segments, Position position) {
        Segment anchor = null;
        for (Segment segment : segments) {
            if (segment.generatedLine() < 0) continue;
            if (segment.generatedLine() < position.line()
                    || segment.generatedLine() == position.line() && segment.generatedColumn() <= position.column()) {
                anchor = segment;
            } else {
                break;
            }
        }
        return anchor == null && !segments.isEmpty() ? segments.get(0) : anchor;
    }

    private static int rewrittenOffset(int originalOffset, List<RewriteSpan> spans) {
        int delta = 0;
        for (RewriteSpan span : spans) {
            if (originalOffset < span.originalStart()) return originalOffset + delta;
            if (originalOffset < span.originalEnd()) return span.generatedStart();
            delta += (span.generatedEnd() - span.generatedStart()) - (span.originalEnd() - span.originalStart());
        }
        return originalOffset + delta;
    }

    private static int offsetOf(int[] lineStarts, int sourceLength, int line, int column) {
        int safeLine = Math.max(0, line);
        if (safeLine >= lineStarts.length) {
            return sourceLength;
        }
        int offset = lineStarts[safeLine];
        int safeColumn = Math.max(0, column);
        return Math.min(sourceLength, offset + safeColumn);
    }

    private static Position positionOf(int[] lineStarts, int sourceLength, int offset) {
        int safe = Math.max(0, Math.min(sourceLength, offset));
        int idx = Arrays.binarySearch(lineStarts, safe);
        int line = idx >= 0 ? idx : (-idx) - 2;
        return new Position(line, safe - lineStarts[line]);
    }

    private record Segment(int generatedLine, int generatedColumn, int sourceIndex,
                           int originalLine, int originalColumn, int nameIndex) {
        Segment withGenerated(int line, int column) {
            return new Segment(line, column, sourceIndex, originalLine, originalColumn, nameIndex);
        }
    }

    private record Position(int line, int column) {}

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
