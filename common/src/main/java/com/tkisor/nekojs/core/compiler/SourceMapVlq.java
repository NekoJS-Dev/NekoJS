package com.tkisor.nekojs.core.compiler;

import java.util.Arrays;

/// Base64 VLQ codec for Source Map v3 `mappings` segments.
public final class SourceMapVlq {
    private static final char[] ENCODE_TABLE =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final byte[] DECODE_TABLE = new byte[128];

    static {
        Arrays.fill(DECODE_TABLE, (byte) -1);
        for (int i = 0; i < ENCODE_TABLE.length; i++) {
            DECODE_TABLE[ENCODE_TABLE[i]] = (byte) i;
        }
    }

    private SourceMapVlq() {}

    /// Appends the Base64 VLQ encoding of a signed integer to `out`.
    public static void encode(StringBuilder out, int value) {
        long vlq = value < 0 ? ((-(long) value) << 1) | 1L : ((long) value) << 1;
        encodeUnsigned(out, vlq);
    }

    static void encodeUnsigned(StringBuilder out, long vlq) {
        do {
            int digit = (int) (vlq & 31L);
            vlq >>>= 5;
            if (vlq != 0L) {
                digit |= 32;
            }
            out.append(ENCODE_TABLE[digit]);
        } while (vlq != 0L);
    }

    /// Decodes a single Base64 VLQ integer starting at `cursor[0]` within `text[0..end)`, advancing
    /// `cursor[0]` past the consumed characters.
    ///
    /// @throws IllegalArgumentException if the input is truncated or contains an invalid Base64
    ///                                  character
    public static int decode(CharSequence text, int end, int[] cursor) {
        int index = cursor[0];
        long value = 0L;
        int shift = 0;
        while (index < end) {
            int digit = decodeDigit(text.charAt(index++));
            if (digit < 0) {
                throw new IllegalArgumentException("Invalid Base64 VLQ character at index " + (index - 1));
            }
            value |= (long) (digit & 31) << shift;
            if ((digit & 32) == 0) {
                cursor[0] = index;
                long decoded = value >>> 1;
                return (int) ((value & 1L) != 0L ? -decoded : decoded);
            }
            shift += 5;
        }
        throw new IllegalArgumentException("Truncated Base64 VLQ value at index " + index);
    }

    /// Decodes all complete Base64 VLQ fields in `text[start..end)` into `values`, returning the
    /// total number of complete fields decoded. Extra fields beyond `values.length` are still
    /// validated and counted. If any character in the segment is invalid Base64, the entire
    /// segment is rejected and `0` is returned.
    public static int decodeSegment(CharSequence text, int start, int end, int[] values) {
        int count = 0;
        long value = 0L;
        int shift = 0;
        for (int i = start; i < end; i++) {
            int digit = decodeDigit(text.charAt(i));
            if (digit < 0) {
                return 0;
            }
            value |= (long) (digit & 31) << shift;
            if ((digit & 32) == 0) {
                long decoded = value >>> 1;
                if (count < values.length) {
                    values[count] = (int) ((value & 1L) != 0L ? -decoded : decoded);
                }
                count++;
                value = 0L;
                shift = 0;
            } else {
                shift += 5;
            }
        }
        return count;
    }

    /// Decodes a segment while preserving `SourceMapRegistry`'s legacy 32-bit signed-shift (`>> 1`)
    /// wrap semantics for oversized VLQ deltas.
    public static int decodeSegmentLegacyIntWrap(CharSequence text, int start, int end, int[] values) {
        int count = 0;
        int value = 0;
        int shift = 0;
        for (int i = start; i < end; i++) {
            int digit = decodeDigit(text.charAt(i));
            if (digit < 0) {
                return 0;
            }
            value |= (digit & 31) << shift;
            if ((digit & 32) == 0) {
                int decoded = value >> 1;
                if (count < values.length) {
                    values[count] = (value & 1) != 0 ? -decoded : decoded;
                }
                count++;
                value = 0;
                shift = 0;
            } else {
                shift += 5;
            }
        }
        return count;
    }

    static int decodeDigit(char c) {
        return c < DECODE_TABLE.length ? DECODE_TABLE[c] : -1;
    }
}
