package com.tkisor.nekojs.core.compiler.ecma;

import java.math.BigInteger;

/// Decode only literals whose values are determined without guest evaluation.
final class Literals {
    private Literals() {}

    static Double number(String text) {
        String s = text.replace("_", "");
        if (s.endsWith("n")) return null;
        try {
            int radix = s.length() < 2 || s.charAt(0) != '0' ? 10 : switch (s.charAt(1)) {
                case 'x', 'X' -> 16;
                case 'b', 'B' -> 2;
                case 'o', 'O' -> 8;
                default -> 10;
            };
            return radix == 10 ? Double.parseDouble(s) : new BigInteger(s.substring(2), radix).doubleValue();
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    static String numericText(double value) {
        if (value == 0 && Double.doubleToRawLongBits(value) < 0) return "-0";
        if (Math.abs(value) < 0x1p53 && value == (long) value) return Long.toString((long) value);
        return Double.toString(value);
    }

    static String string(EcmaScanner.Token token) {
        String s = token.text();
        if (!token.string()) return s;
        StringBuilder out = new StringBuilder();
        for (int i = 1; i < s.length() - 1; i++) {
            char c = s.charAt(i);
            if (c != '\\') { out.append(c); continue; }
            c = s.charAt(++i);
            switch (c) {
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case 'n' -> out.append('\n');
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'v' -> out.append('\u000b');
                case '0' -> out.append('\0');
                case '\r' -> { if (s.charAt(i + 1) == '\n') i++; }
                case '\n', '\u2028', '\u2029' -> {}
                case 'u', 'x' -> {
                    boolean braces = c == 'u' && s.charAt(i + 1) == '{';
                    int begin = i + (braces ? 2 : 1);
                    int end = braces ? s.indexOf('}', begin) : begin + (c == 'u' ? 4 : 2);
                    if (end < begin || end >= s.length()) return null;
                    try {
                        out.appendCodePoint(Integer.parseInt(s, begin, end, 16));
                    } catch (IllegalArgumentException invalid) {
                        return null;
                    }
                    i = braces ? end : end - 1;
                }
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
