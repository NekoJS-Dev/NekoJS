package com.tkisor.nekojs.core.bridge;

import graal.graalvm.polyglot.Value;

/// Converts finite script numbers to Java primitives. Unlike [Value#asFloat()],
/// `toFloat` permits rounding but rejects overflow to infinity. As with
/// [Value#asInt()] and [Value#asLong()], integer conversions reject fractions
/// and values outside the target range.
///
/// Validation failures raise [IllegalArgumentException] with the caller's member context.
public final class ScriptNumberCoercion {

    private ScriptNumberCoercion() {}

    /** Narrows a script number to an {@code int} parameter (integral, in range). */
    public static int toInt(Value value, String what) {
        double raw = requireFiniteNumber(value, what);
        if (raw != Math.rint(raw) || raw < Integer.MIN_VALUE || raw > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(what + " expects an integer in the int range, got " + raw);
        }
        return (int) raw;
    }

    /** Narrows a script number to a {@code long} parameter (integral, in range). */
    public static long toLong(Value value, String what) {
        double raw = requireFiniteNumber(value, what);
        if (raw != Math.rint(raw) || raw < Long.MIN_VALUE || raw >= 0x1.0p63) {
            throw new IllegalArgumentException(what + " expects an integer in the long range, got " + raw);
        }
        return (long) raw;
    }

    /** Narrows a script number to a {@code float} parameter (finite, Java casting semantics). */
    public static float toFloat(Value value, String what) {
        double raw = requireFiniteNumber(value, what);
        float narrowed = (float) raw;
        if (Float.isInfinite(narrowed)) {
            throw new IllegalArgumentException(what + " expects a number in the float range, got " + raw);
        }
        return narrowed;
    }

    private static double requireFiniteNumber(Value value, String what) {
        if (!value.isNumber()) {
            throw new IllegalArgumentException(what + " expects a number");
        }
        double raw = value.asDouble();
        if (!Double.isFinite(raw)) {
            throw new IllegalArgumentException(what + " expects a finite number, got " + raw);
        }
        return raw;
    }
}
