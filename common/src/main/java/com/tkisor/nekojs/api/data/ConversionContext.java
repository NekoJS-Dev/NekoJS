package com.tkisor.nekojs.api.data;

/// Immutable context for adapter conversions. [#empty()] returns the shared empty instance.
public final class ConversionContext {
    private static final ConversionContext EMPTY = new ConversionContext();

    private ConversionContext() {}

    /** Returns the shared empty context instance. */
    public static ConversionContext empty() {
        return EMPTY;
    }
}
