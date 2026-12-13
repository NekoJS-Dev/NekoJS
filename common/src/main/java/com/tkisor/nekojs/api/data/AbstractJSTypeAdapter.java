package com.tkisor.nekojs.api.data;

import com.tkisor.nekojs.api.JSTypeAdapter;
import graal.graalvm.polyglot.Value;

/// Converts Graal values without depending on Minecraft types. Platform adapters inspect the
/// objects returned by {@link Value#asHostObject()} in {@link #fromHostObject(Object)}.
///
/// Both {@link #test(Value)} and {@link #apply(Value)} can call {@link #fromString} and
/// {@link #fromHostObject}. Successful conversions must return a non-null value.
/// Use an empty value of the target type for accepted null input.
public abstract class AbstractJSTypeAdapter<T> implements JSTypeAdapter<T> {

    // Conversion hooks

    /// Supply a non-null replacement when {@link #acceptNull()} permits null input.
    protected T defaultValue() {
        return null;
    }

    /// Accepts null input by default when {@link #defaultValue()} is non-null.
    protected boolean acceptNull() {
        return defaultValue() != null;
    }

    /// Converts a string. The default throws {@link ValueConversionException}.
    protected T fromString(String s) {
        throw new ValueConversionException(getTargetClass(), "string", s,
            "adapter does not accept string input");
    }

    /// Returns `null` for an unrecognized host type. For a recognized type with invalid data,
    /// throw {@link ValueConversionException}. Both cases fail `test`, but `apply` preserves
    /// an exception thrown by the converter.
    protected abstract T fromHostObject(Object host);

    /// Whether this adapter accepts another input shape, such as an array or JS object.
    protected boolean acceptOther(Value value) {
        return false;
    }

    /// Converts an input accepted by {@link #acceptOther(Value)}. The default throws.
    protected T fromOther(Value value) {
        throw new ValueConversionException(getTargetClass(), "value", value,
            "adapter does not accept this input shape");
    }

    // Shared dispatch

    @Override
    public final boolean test(Value value) {
        if (value == null || value.isNull()) return acceptNull();
        if (value.isString()) {
            try {
                fromString(value.asString());
                return true;
            } catch (ValueConversionException e) {
                return false;
            }
        }
        if (value.isHostObject()) {
            try {
                return fromHostObject(value.asHostObject()) != null;
            } catch (ValueConversionException e) {
                return false;
            }
        }
        return acceptOther(value);
    }

    @Override
    public final T apply(Value value) {
        if (value == null || value.isNull()) {
            if (!acceptNull()) {
                throw new ValueConversionException(getTargetClass(), "non-null value", value,
                    "null input is not accepted by this adapter");
            }
            return defaultValue();
        }
        if (value.isString()) {
            return fromString(value.asString());
        }
        if (value.isHostObject()) {
            T r = fromHostObject(value.asHostObject());
            if (r == null) {
                throw new ValueConversionException(getTargetClass(), "recognized host object", value,
                    "unrecognized host object type for this adapter");
            }
            return r;
        }
        if (acceptOther(value)) {
            return fromOther(value);
        }
        throw new ValueConversionException(getTargetClass(), "string | recognized host object | supported shape", value,
            "unsupported input shape");
    }
}
