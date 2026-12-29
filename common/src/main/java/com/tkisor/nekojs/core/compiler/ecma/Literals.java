package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.core.compiler.NekoSourceLexerBase;

import java.math.BigDecimal;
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

    /// Numeric property keys and template substitutions use ECMAScript number spelling.
    static String propertyNumber(double value) {
        if (value == 0) return "0";
        if (!Double.isFinite(value)) return Double.toString(value);
        var decimal = BigDecimal.valueOf(value).stripTrailingZeros();
        int exponent = decimal.precision() - decimal.scale() - 1;
        if (exponent >= -6 && exponent < 21) return decimal.toPlainString();
        return decimal.movePointLeft(exponent).stripTrailingZeros().toPlainString()
                + "e" + (exponent > 0 ? "+" : "") + exponent;
    }

    static String templatePart(String text) {
        return NekoSourceLexerBase.decodeString("`" + text.replace("\r\n", "\n").replace('\r', '\n') + "`");
    }

    static String string(EcmaScanner.Token token) {
        if (token.kind() == EcmaScanner.Kind.NUMBER) {
            Double value = number(token.text());
            if (value != null) return propertyNumber(value);
        }
        return token.string() ? NekoSourceLexerBase.decodeString(token.text()) : token.text();
    }
}
