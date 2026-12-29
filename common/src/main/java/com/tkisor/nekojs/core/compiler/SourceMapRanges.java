package com.tkisor.nekojs.core.compiler;

/// Streaming codec for the optional [rangeMappings](https://github.com/tc39/ecma426/blob/main/proposals/range-mappings.md)
/// field. Each line holds unsigned VLQ deltas between zero-based segment indices.
/// Missing or malformed range metadata leaves the ordinary v3 points usable.
public final class SourceMapRanges {
    private SourceMapRanges() {}

    public static final class Reader {
        private final String text;
        private int offset;
        private int index;
        private int next = -1;

        public Reader(String text) {
            this.text = text == null ? "" : text;
        }

        public boolean nextSegment() {
            if (next < index) next = readNext();
            return next == index++;
        }

        public void nextLine() {
            while (offset < text.length() && text.charAt(offset++) != ';') {
                // Skip any offsets beyond the last segment of this line.
            }
            index = 0;
            next = -1;
        }

        private int readNext() {
            long value = Math.max(0, next);
            int shift = 0;
            while (offset < text.length() && text.charAt(offset) != ';' && shift <= 30) {
                int digit = SourceMapVlq.decodeDigit(text.charAt(offset++));
                if (digit < 0) break;
                value += (long) (digit & 31) << shift;
                if (value > Integer.MAX_VALUE) break;
                if ((digit & 32) == 0) return value > next ? (int) value : Integer.MAX_VALUE;
                shift += 5;
            }
            return Integer.MAX_VALUE;
        }
    }

    static final class Writer {
        private final StringBuilder text = new StringBuilder();
        private int line;
        private int previous;

        void mark(int generatedLine, int segmentIndex) {
            if (generatedLine > line) {
                text.repeat(';', generatedLine - line);
                previous = 0;
                line = generatedLine;
            }
            SourceMapVlq.encodeUnsigned(text, segmentIndex - previous);
            previous = segmentIndex;
        }

        String encoded() {
            return text.isEmpty() ? null : text.toString();
        }
    }
}
