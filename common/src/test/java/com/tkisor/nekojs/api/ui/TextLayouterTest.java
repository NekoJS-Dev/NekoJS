package com.tkisor.nekojs.api.ui;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Numeric layout assertions over a deterministic fake font: every character is
 * 2 px wide, line height 9, ascent 7. Fixed inputs, exact expected boxes.
 */
class TextLayouterTest {
    private static final FontAdapter FONT = new FontAdapter() {
        @Override
        public int stringWidth(String text) {
            return text == null ? 0 : text.length() * 2;
        }

        @Override
        public int lineHeight() {
            return 9;
        }

        @Override
        public int ascent() {
            return 7;
        }
    };

    @Test
    void singleLineMeasuresExactBox() {
        TextLayout layout = TextLayouter.layout(FONT, "hello", 100, false, TextLayouter.Truncation.OFF);
        assertEquals(10, layout.width());
        assertEquals(9, layout.height());
        assertEquals(List.of("hello"), layout.lines());
        assertFalse(layout.truncated());
        assertEquals(9, layout.lineHeight());
        assertEquals(7, layout.ascent());
    }

    @Test
    void wrapsGreedyOnSpaces() {
        TextLayout layout = TextLayouter.layout(FONT, "aaa bbb ccc", 10, true, TextLayouter.Truncation.OFF);
        // 5 characters fit into 10 px; every word plus a space exceeds that.
        assertEquals(List.of("aaa", "bbb", "ccc"), layout.lines());
        assertEquals(6, layout.width());
        assertEquals(27, layout.height());
        assertFalse(layout.truncated());
    }

    @Test
    void keepsWordsTogetherWhenTheyFit() {
        TextLayout layout = TextLayouter.layout(FONT, "ab cd", 10, true, TextLayouter.Truncation.OFF);
        // "ab cd" is exactly 10 px wide, so it stays one line.
        assertEquals(List.of("ab cd"), layout.lines());
        assertEquals(10, layout.width());
        assertEquals(9, layout.height());
    }

    @Test
    void breaksOverlongWordsByCharacters() {
        TextLayout layout = TextLayouter.layout(FONT, "aaaaaa", 10, true, TextLayouter.Truncation.OFF);
        assertEquals(List.of("aaaaa", "a"), layout.lines());
        assertEquals(10, layout.width());
        assertEquals(18, layout.height());
    }

    @Test
    void wrappingLongWordsDoesNotMeasureTheEntireSuffixForEachLine() {
        class CountingFont implements FontAdapter {
            int measured;
            @Override public int stringWidth(String text) { measured += text.length(); return text.length(); }
            @Override public int lineHeight() { return 9; }
            @Override public int ascent() { return 7; }
        }
        int previous = 0;
        for (int length : List.of(512, 1024, 2048, 4096)) {
            var font = new CountingFont();
            String word = "x".repeat(length);
            var layout = TextLayouter.layout(font, word, 16, true, TextLayouter.Truncation.OFF);
            assertEquals(length / 16, layout.lines().size());
            assertEquals(word, String.join("", layout.lines()));
            assertEquals(16, layout.width());
            if (previous > 0) assertTrue(font.measured < previous * 2.2, "Expected linear growth in measured characters");
            previous = font.measured;
        }
        assertEquals(List.of("aaaaa", "a bb"),
                TextLayouter.layout(FONT, "aaaaaa bb", 10, true, TextLayouter.Truncation.OFF).lines());
    }

    @Test
    void explicitNewlinesSplitParagraphs() {
        TextLayout layout = TextLayouter.layout(FONT, "ab\ncd", 100, true, TextLayouter.Truncation.OFF);
        assertEquals(List.of("ab", "cd"), layout.lines());
        assertEquals(4, layout.width());
        assertEquals(18, layout.height());
    }

    @Test
    void ellipsisTruncatesSingleLineToLimit() {
        TextLayout layout = TextLayouter.layout(FONT, "aaaaaa", 10, false, TextLayouter.Truncation.ELLIPSIS);
        // "aa..." is exactly 10 px; everything beyond that is replaced.
        assertEquals(List.of("aa..."), layout.lines());
        assertEquals(10, layout.width());
        assertEquals(9, layout.height());
        assertTrue(layout.truncated());
    }

    @Test
    void textWithinLimitIsNotMarkedTruncated() {
        TextLayout layout = TextLayouter.layout(FONT, "ab", 10, false, TextLayouter.Truncation.ELLIPSIS);
        assertEquals(List.of("ab"), layout.lines());
        assertFalse(layout.truncated());
    }

    @Test
    void emptyTextStillHasOneLineBox() {
        TextLayout layout = TextLayouter.layout(FONT, "", 100, true, TextLayouter.Truncation.OFF);
        assertEquals(List.of(""), layout.lines());
        assertEquals(0, layout.width());
        assertEquals(9, layout.height());
        TextLayout nullLayout = TextLayouter.layout(FONT, null, 100, true, TextLayouter.Truncation.OFF);
        assertEquals(List.of(""), nullLayout.lines());
    }

    @Test
    void zeroMaxWidthTerminatesWithCharacterLines() {
        TextLayout layout = TextLayouter.layout(FONT, "ab cd", 0, true, TextLayouter.Truncation.OFF);
        assertEquals(List.of("a", "b", "c", "d"), layout.lines());
    }

    @Test
    void scaledLayoutDoublesEveryBoxDimension() {
        TextLayout layout = TextLayouter.layoutScaled(FONT, "hello", 18, 100, false, TextLayouter.Truncation.OFF);
        assertEquals(20, layout.width());
        assertEquals(18, layout.height());
        assertEquals(18, layout.lineHeight());
        assertEquals(14, layout.ascent());
    }

    @Test
    void scaledLayoutWrapsAgainstScaledDownBudget() {
        // At 18 px the 100 px budget is 50 px at base size: "aaa bbb" (14 px) fits one
        // line; the reported box is scaled back up (ceil), so 14 px becomes 28 px.
        TextLayout layout = TextLayouter.layoutScaled(FONT, "aaa bbb", 18, 100, true, TextLayouter.Truncation.OFF);
        assertEquals(List.of("aaa bbb"), layout.lines());
        assertEquals(28, layout.width());
        assertEquals(18, layout.height());
    }

    @Test
    void baseFontSizeMatchesUnscaledLayout() {
        TextLayout base = TextLayouter.layout(FONT, "aaa bbb ccc", 10, true, TextLayouter.Truncation.OFF);
        TextLayout scaled = TextLayouter.layoutScaled(FONT, "aaa bbb ccc", 9, 10, true, TextLayouter.Truncation.OFF);
        assertEquals(base, scaled);
    }

    @Test
    void preserveWhitespaceKeepsBlankLinesAndIndentation() {
        String code = "   12 | a\n\n > 14 |   x + y";
        TextLayout collapsed = TextLayouter.layout(FONT, code, 100, true, TextLayouter.Truncation.OFF, false);
        assertEquals(List.of("12 | a", "> 14 | x + y"), collapsed.lines());

        TextLayout preserved = TextLayouter.layout(FONT, code, 100, true, TextLayouter.Truncation.OFF, true);
        assertEquals(List.of("   12 | a", "", " > 14 |   x + y"), preserved.lines());
        assertEquals(30, preserved.width());
        assertEquals(27, preserved.height());
    }

    @Test
    void preserveWhitespaceWrapsLongIndentedLinesWithoutCollapsingSpaces() {
        TextLayout layout = TextLayouter.layout(FONT, "  abcd", 8, true, TextLayouter.Truncation.OFF, true);
        assertEquals(List.of("  ab", "cd"), layout.lines());
        assertEquals(8, layout.width());
        assertEquals(18, layout.height());
    }

    @Test
    void ellipsisMeasuresCompleteCandidateWithNonAdditiveFont() {
        FontAdapter nonAdditive = new FontAdapter() {
            @Override
            public int stringWidth(String text) {
                if (text == null) return 0;
                int extra = text.length() > 3 && text.endsWith("...") ? 3 : 0;
                return text.length() * 2 + extra;
            }

            @Override
            public int lineHeight() {
                return 9;
            }

            @Override
            public int ascent() {
                return 7;
            }
        };
        // width("...") = 6, width("a...") = 11, width("aa...") = 13.
        // An additive budget (11 - 6 = 5) would pick "aa" and overflow with width 13.
        TextLayout fitOne = TextLayouter.layout(nonAdditive, "aaaaaa", 11, false, TextLayouter.Truncation.ELLIPSIS);
        assertEquals(List.of("a..."), fitOne.lines());
        assertEquals(11, fitOne.width());
        assertTrue(fitOne.truncated());

        // Even 1 code point + "..." (11 px) exceeds 10 px, so fall back to "...".
        TextLayout fallback = TextLayouter.layout(nonAdditive, "aaaaaa", 10, false, TextLayouter.Truncation.ELLIPSIS);
        assertEquals(List.of("..."), fallback.lines());
        assertEquals(6, fallback.width());
        assertTrue(fallback.truncated());
    }

    @Test
    void ellipsisNeverSplitsSurrogatePairs() {
        String emoji = "\uD83D\uDE00";
        // "a..." = 8 px, "a<high>..." = 10 px (invalid split), "a<emoji>..." = 12 px.
        TextLayout beforeEmoji = TextLayouter.layout(FONT, "a" + emoji + "bcdef", 10, false, TextLayouter.Truncation.ELLIPSIS);
        assertEquals(List.of("a..."), beforeEmoji.lines());
        assertEquals(8, beforeEmoji.width());
        assertTrue(beforeEmoji.truncated());

        TextLayout withEmoji = TextLayouter.layout(FONT, "a" + emoji + "bcdef", 12, false, TextLayouter.Truncation.ELLIPSIS);
        assertEquals(List.of("a" + emoji + "..."), withEmoji.lines());
        assertEquals(12, withEmoji.width());
        assertTrue(withEmoji.truncated());

        // When even the leading surrogate pair + "..." (10 px) exceeds 8 px, fall back to "...".
        TextLayout leadingEmoji = TextLayouter.layout(FONT, emoji + "bcdef", 8, false, TextLayouter.Truncation.ELLIPSIS);
        assertEquals(List.of("..."), leadingEmoji.lines());
        assertEquals(6, leadingEmoji.width());
        assertTrue(leadingEmoji.truncated());
    }
}
