package com.tkisor.nekojs.core.compiler;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonWriter;
import com.tkisor.nekojs.core.compiler.source.SourceText;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/// Builds and composes source maps. The [#identity] fallback maps exact columns only
/// for unchanged source and approximates line positions after a transformation.
public final class NekoSourceMapBuilder {
    private NekoSourceMapBuilder() {}

    /// An unchanged line has two v3 points and one exact range between them. The final
    /// point clamps queries beyond the line. Transformed plugin output without a map
    /// uses only line starts, clamped to the original file.
    public static String identity(Path file, String source, String generated) {
        String authored = source == null ? "" : source;
        String text = generated == null ? "" : generated;
        boolean exact = text.equals(authored);
        int[] starts = lineStartOffsets(text);
        int[] original = exact ? starts : lineStartOffsets(authored);
        int last = original.length - 1;
        if (!exact && last > 0 && original[last] == authored.length()) last--;
        int previousLine = 0;
        int previousColumn = 0;
        StringBuilder mappings = new StringBuilder();
        var ranges = new SourceMapRanges.Writer();
        for (int line = 0; line < starts.length; line++) {
            if (line != 0) mappings.append(';');
            int target = Math.min(line, last);
            mappings.append("AA");
            SourceMapVlq.encode(mappings, target - previousLine);
            SourceMapVlq.encode(mappings, -previousColumn);
            previousLine = target;
            if (exact) {
                int end = line + 1 < starts.length ? starts[line + 1] - 1 : text.length();
                previousColumn = end - starts[line];
                if (previousColumn > 0) {
                    if (previousColumn > 1) ranges.mark(line, 0);
                    mappings.append(',');
                    SourceMapVlq.encode(mappings, previousColumn);
                    mappings.append("AA");
                    SourceMapVlq.encode(mappings, previousColumn);
                }
            }
        }
        return buildV3Json(displayName(file), authored, mappings.toString(), false, ranges.encoded());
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
        String encoded = encodeSegments(segments, totalLines, new SourceMapRanges.Writer());
        return buildV3Json(file, source == null ? "" : source, encoded, true);
    }

    /// Replacement span mapping prepared code to its range in the rewritten code.
    public record RewriteSpan(int originalStart, int originalEnd, int generatedStart, int generatedEnd) {}

    /// Rebase a v3 source map over [RewriteSpan] replacements, preserving source content.
    /// Returns null for missing or unreadable mappings.
    public static String composeRewritten(String sourceMapJson, String originalCode, String generatedSource,
                                          List<RewriteSpan> rewriteSpans) {
        if (sourceMapJson == null || sourceMapJson.isBlank()) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(sourceMapJson).getAsJsonObject();
            var encodedRanges = root.remove("rangeMappings");
            String ranges = encodedRanges != null && encodedRanges.isJsonPrimitive() ? encodedRanges.getAsString() : null;
            List<Segment> original = decodeSegments(root.get("mappings").getAsString(), new SourceMapRanges.Reader(ranges));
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
            int spanIndex = 0;
            int delta = 0;
            for (Segment segment : original) {
                int offset = offsetOf(originalLineStarts, originalLength,
                        segment.generatedLine(), segment.generatedColumn());
                while (spanIndex < spans.size() && offset >= spans.get(spanIndex).originalEnd()) {
                    RewriteSpan crossed = spans.get(spanIndex++);
                    delta = crossed.generatedEnd() - crossed.originalEnd();
                }
                // Interior anchors are removed with the replaced text. Collapsing them onto
                // its first column would make the *last* removed token win at lookup time.
                if (spanIndex < spans.size() && offset >= spans.get(spanIndex).originalStart()) continue;
                Position generated = positionOf(generatedLineStarts, generatedLength, offset + delta);
                composed.add(segment.withGenerated(generated.line(), generated.column()));
            }
            for (int i = 0; i < spans.size(); i++) {
                RewriteSpan span = spans.get(i);
                // Resume a range cut in two by an insertion, deletion or replacement.
                // An existing explicit point at the end was already copied above.
                if (i + 1 == spans.size() || spans.get(i + 1).originalStart() > span.originalEnd()) {
                    Position after = positionOf(originalLineStarts, originalLength, span.originalEnd());
                    Segment tail = anchorAtOrBefore(original, after);
                    if (tail != null && tail.range() && tail.generatedColumn() < after.column()) {
                        Position resume = positionOf(generatedLineStarts, generatedLength, span.generatedEnd());
                        composed.add(tail.project(after, true).withGenerated(resume.line(), resume.column()));
                    }
                }
                if (span.generatedStart() == span.generatedEnd()) continue;
                Position before = positionOf(originalLineStarts, originalLength, span.originalStart());
                Segment anchor = anchorAtOrBefore(original, before);
                Position start = positionOf(generatedLineStarts, generatedLength, span.generatedStart());
                if (anchor == null) anchor = new Segment(0, 0, -1, -1, -1, -1);
                else anchor = anchor.project(before, false);
                composed.add(anchor.withGenerated(start.line(), start.column()));
                for (int line = start.line() + 1; line < generatedLineStarts.length
                        && generatedLineStarts[line] < span.generatedEnd(); line++) {
                    composed.add(anchor.withGenerated(line, 0));
                }
            }
            var outputRanges = new SourceMapRanges.Writer();
            root.addProperty("mappings", encodeSegments(composed, generatedLineStarts.length, outputRanges));
            String encoded = outputRanges.encoded();
            if (encoded != null) root.addProperty("rangeMappings", encoded);
            return root.toString();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /// Computes the starting character offset of each zero-based ECMAScript line.
    public static int[] lineStartOffsets(String text) {
        return SourceText.lineStarts(text, false);
    }

    static String buildV3Json(String fileName, String sourceContent, String mappings, boolean includeSourceRoot) {
        return buildV3Json(fileName, sourceContent, mappings, includeSourceRoot, null);
    }

    private static String buildV3Json(String fileName, String sourceContent, String mappings,
                                      boolean includeSourceRoot, String ranges) {
        // This fixed layout has no intermediate JSON tree. Reserve room for the
        // source and VLQs but avoid excessive speculative allocation for large files.
        int size = (int) Math.min(1 << 22, 256L + sourceContent.length() + mappings.length());
        var buffer = new StringWriter(size);
        try (var json = new JsonWriter(buffer)) {
            json.beginObject().name("version").value(3).name("file").value(fileName);
            if (includeSourceRoot) json.name("sourceRoot").value("");
            json.name("sources").beginArray().value(fileName).endArray()
                    .name("sourcesContent").beginArray().value(sourceContent).endArray()
                    .name("names").beginArray().endArray()
                    .name("mappings").value(mappings);
            if (ranges != null) json.name("rangeMappings").value(ranges);
            json.endObject();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return buffer.toString();
    }

    private static List<Segment> decodeSegments(String mappings, SourceMapRanges.Reader ranges) {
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
            boolean range = end > start && ranges.nextSegment();
            int count = SourceMapVlq.decodeSegment(mappings, start, end, values);
            if (count > 0) {
                generatedColumn += values[0];
                if (count == 1) {
                    result.add(new Segment(line, generatedColumn, -1, -1, -1, -1));
                } else if (count >= 4) {
                    sourceIndex += values[1];
                    originalLine += values[2];
                    originalColumn += values[3];
                    if (count >= 5) nameIndex += values[4];
                    result.add(new Segment(line, generatedColumn, sourceIndex, originalLine, originalColumn,
                            count >= 5 ? nameIndex : -1, range));
                }
            }
            if (end == length) {
                break;
            }
            if (mappings.charAt(end) == ';') {
                line++;
                ranges.nextLine();
                generatedColumn = 0;
            }
            start = end + 1;
        }
        return result;
    }

    private static String encodeSegments(List<Segment> segments, int minLineCount, SourceMapRanges.Writer ranges) {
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
        int segmentIndex = 0;
        Segment previous = null;

        for (Segment segment : segments) {
            if (previous != null
                    && previous.generatedLine() == segment.generatedLine()
                    && previous.generatedColumn() == segment.generatedColumn()
                    && previous.sourceIndex() == segment.sourceIndex()
                    && previous.originalLine() == segment.originalLine()
                    && previous.originalColumn() == segment.originalColumn()
                    && previous.nameIndex() == segment.nameIndex() && previous.range() == segment.range()) {
                continue;
            }
            while (currentLine < segment.generatedLine()) {
                out.append(';');
                currentLine++;
                previousGeneratedColumn = 0;
                segmentIndex = 0;
            }
            if (segmentIndex > 0) out.append(',');
            if (segment.range()) ranges.mark(currentLine, segmentIndex);
            segmentIndex++;
            SourceMapVlq.encode(out, segment.generatedColumn() - previousGeneratedColumn);
            if (segment.sourceIndex() < 0) {
                previousGeneratedColumn = segment.generatedColumn();
                previous = segment;
                continue;
            }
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
            previous = segment;
        }
        while (currentLine + 1 < minLineCount) {
            out.append(';');
            currentLine++;
        }
        return out.toString();
    }

    private static Segment anchorAtOrBefore(List<Segment> segments, Position position) {
        int low = 0;
        int high = segments.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            Segment candidate = segments.get(mid);
            if (candidate.generatedLine() < position.line()
                    || candidate.generatedLine() == position.line() && candidate.generatedColumn() <= position.column()) {
                low = mid + 1;
            } else high = mid;
        }
        return low == 0 || segments.get(low - 1).generatedLine() != position.line() ? null : segments.get(low - 1);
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
                           int originalLine, int originalColumn, int nameIndex, boolean range) {
        Segment(int generatedLine, int generatedColumn, int sourceIndex, int originalLine, int originalColumn, int nameIndex) {
            this(generatedLine, generatedColumn, sourceIndex, originalLine, originalColumn, nameIndex, false);
        }

        Segment project(Position position, boolean continueRange) {
            int advance = range ? position.column() - generatedColumn : 0;
            return new Segment(position.line(), position.column(), sourceIndex, originalLine, originalColumn + advance,
                    nameIndex, range && continueRange);
        }

        Segment withGenerated(int line, int column) {
            return new Segment(line, column, sourceIndex, originalLine, originalColumn, nameIndex, range);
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
}
