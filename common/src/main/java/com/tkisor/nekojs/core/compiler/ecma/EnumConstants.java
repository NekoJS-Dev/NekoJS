package com.tkisor.nekojs.core.compiler.ecma;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.tkisor.nekojs.core.compiler.ecma.Syntax.*;

/// Compile-time facts about earlier members of this enum. Expressions still
/// print their original JS, and dynamic initializers are never evaluated here.
final class EnumConstants {
    final Map<String, Object> values = new LinkedHashMap<>();
    boolean complete = true;
    private final String name;
    private int stringBudget = 1 << 20;

    EnumConstants(String name) { this.name = name; }

    Object value(Value expression) {
        return switch (expression) {
            case Scalar s -> s.value();
            case Constant c -> c.value();
            case Reference r -> values.get(r.name());
            case Member m -> {
                if (m.receiver().name().equals(name)) yield values.get(m.name());
                var owner = m.receiver().scope().resolve(m.receiver().name(), m.at());
                yield owner == null || owner.enumeration == null ? null : owner.enumeration.values.get(m.name());
            }
            default -> null;
        };
    }

    Value unary(int at, String operator, Value argument) {
        if (value(argument) instanceof Double n && Double.isFinite(n)) {
            return switch (operator) {
                case "+" -> new Constant(at, n);
                case "-" -> new Constant(at, -n);
                case "~" -> new Constant(at, (double) ~int32(n));
                default -> new Unknown(at);
            };
        }
        return new Unknown(at);
    }

    Value binary(int at, String operator, Value left, Value right) {
        Object a = value(left), b = value(right);
        if (operator.equals("+") && (a instanceof String || b instanceof String)) {
            String x = text(a), y = text(b);
            if (x == null || y == null || x.length() > stringBudget - y.length()) return new Unknown(at);
            stringBudget -= x.length() + y.length();
            return new Constant(at, x + y);
        }
        if (!(a instanceof Double x && b instanceof Double y && Double.isFinite(x) && Double.isFinite(y))) {
            return new Unknown(at);
        }
        double result = switch (operator) {
            case "+" -> x + y;
            case "-" -> x - y;
            case "*" -> x * y;
            case "**" -> Math.pow(x, y);
            case "/" -> x / y;
            case "%" -> x % y;
            case "&" -> int32(x) & int32(y);
            case "|" -> int32(x) | int32(y);
            case "^" -> int32(x) ^ int32(y);
            case "<<" -> int32(x) << int32(y);
            case ">>" -> int32(x) >> int32(y);
            case ">>>" -> Integer.toUnsignedLong(int32(x) >>> int32(y));
            default -> Double.NaN;
        };
        return Double.isFinite(result) ? new Constant(at, result) : new Unknown(at);
    }

    static String text(Object value) {
        if (value instanceof Double number) return Literals.propertyNumber(number);
        return value instanceof String text ? text : null;
    }

    /// ECMAScript truncates modulo 2^32. A direct double-to-int cast saturates.
    private static int int32(double value) { return (int) (long) (value % 0x1p32); }
}
