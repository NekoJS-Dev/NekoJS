package com.tkisor.nekojs.core.compiler;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Unit tests for [SourceMapVlq] and the upgraded [NekoSourceLexerBase] helpers.
class SourceMapVlqTest {

    @Test
    void vlqRoundTripCoversZeroSmallNegativeAndLargeIntegers() {
        int maxSigned31 = (1 << 30) - 1;
        int[] samples = {
                0, 1, -1, 15, -15, 16, -16, 31, -31, 32, -32,
                1024, -1024, 65535, -65535, 1_000_000, -1_000_000,
                maxSigned31, -maxSigned31,
                1 << 30, -(1 << 30),
                Integer.MAX_VALUE, Integer.MIN_VALUE
        };

        StringBuilder encoded = new StringBuilder();
        for (int sample : samples) {
            encoded.setLength(0);
            SourceMapVlq.encode(encoded, sample);
            int[] cursor = {0};
            int decoded = SourceMapVlq.decode(encoded, encoded.length(), cursor);
            assertEquals(sample, decoded, "single-value decode failed for " + sample + " (" + encoded + ")");
            assertEquals(encoded.length(), cursor[0], "cursor must reach end of encoded VLQ for " + sample);

            int[] segment = new int[1];
            int count = SourceMapVlq.decodeSegment(encoded, 0, encoded.length(), segment);
            assertEquals(1, count, "decodeSegment must decode 1 field for " + sample);
            assertEquals(sample, segment[0], "decodeSegment value mismatch for " + sample);
        }
    }

    @Test
    void vlqMultiSegmentMappingsRoundTrip() {
        int[][] segments = {
                {0, 0, 0, 0},
                {4, 0, 1, 2},
                {-3, 1, 120, -45, 7},
                {50000, -1, -120, 99999}
        };

        StringBuilder mappings = new StringBuilder();
        for (int s = 0; s < segments.length; s++) {
            if (s > 0) mappings.append(',');
            for (int field : segments[s]) {
                SourceMapVlq.encode(mappings, field);
            }
        }

        int[] buffer = new int[5];
        int start = 0;
        int segmentIndex = 0;
        while (start <= mappings.length()) {
            int end = mappings.indexOf(",", start);
            if (end < 0) end = mappings.length();
            int count = SourceMapVlq.decodeSegment(mappings, start, end, buffer);
            assertEquals(segments[segmentIndex].length, count);
            for (int f = 0; f < count; f++) {
                assertEquals(segments[segmentIndex][f], buffer[f],
                        "segment " + segmentIndex + " field " + f);
            }
            segmentIndex++;
            if (end == mappings.length()) break;
            start = end + 1;
        }
        assertEquals(segments.length, segmentIndex);
    }

    @Test
    void vlqRejectsMalformedInputs() {
        int[] out = new int[5];
        assertEquals(0, SourceMapVlq.decodeSegment("AA!A", 0, 4, out), "invalid Base64 must reject whole segment");

        assertThrows(IllegalArgumentException.class, () -> SourceMapVlq.decode("!", 1, new int[] {0}));
        assertThrows(IllegalArgumentException.class, () -> SourceMapVlq.decode("g", 1, new int[] {0}));
    }

    @Test
    void lexerSupportsCharSequenceLineColumnKeywordsAndUrlStrings() {
        StringBuilder sb = new StringBuilder("line1\nline2\nreturn /abc/g");
        assertArrayEquals(new int[] {1, 1}, NekoSourceLexerBase.lineColumn(sb, 0));
        assertArrayEquals(new int[] {2, 1}, NekoSourceLexerBase.lineColumn(sb, 6));
        assertArrayEquals(new int[] {3, 8}, NekoSourceLexerBase.lineColumn(sb, sb.indexOf("/")));

        assertTrue(NekoSourceLexerBase.looksLikeRegexStart(sb, sb.indexOf("/")));
        assertTrue(NekoSourceLexerBase.looksLikeRegexStart("typeof /foo/", 7));
        assertTrue(NekoSourceLexerBase.looksLikeRegexStart("await /foo/", 6));
        assertFalse(NekoSourceLexerBase.looksLikeRegexStart("obj.return / 2", 11));

        StringBuilder withUrl = new StringBuilder("const u = \"http://example.com\"; obj.class");
        int beforeClass = NekoSourceLexerBase.previousNonTrivia(withUrl, withUrl.length(), withUrl.indexOf("class") - 1);
        assertEquals('.', withUrl.charAt(beforeClass), "'//' inside URL string must not be treated as a line comment");

        // Postfix ++/-- and contextual `of` are division, while ^ and ~ can precede regex literals.
        assertFalse(NekoSourceLexerBase.looksLikeRegexStart("n++ / 2", 4));
        assertFalse(NekoSourceLexerBase.looksLikeRegexStart("n-- / 2", 4));
        assertFalse(NekoSourceLexerBase.looksLikeRegexStart("of / 2", 3));
        assertTrue(NekoSourceLexerBase.looksLikeRegexStart("1 ^ /[}`]/", 4));
        assertTrue(NekoSourceLexerBase.looksLikeRegexStart("~ /[}`]/", 2));

        // Template expression scanning must stay linear even with many divisions in one interpolation.
        StringBuilder manyTemplateDivs = new StringBuilder("`${1");
        for (int i = 0; i < 25; i++) {
            manyTemplateDivs.append(" / 2");
        }
        manyTemplateDivs.append("}`");
        assertTimeoutPreemptively(Duration.ofSeconds(2), () ->
                assertEquals(manyTemplateDivs.length(),
                        NekoSourceLexerBase.skipTemplate(manyTemplateDivs, manyTemplateDivs.length(), 0)));
    }
}
