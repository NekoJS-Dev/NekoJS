package com.tkisor.nekojs.api.data;

import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.JSTypeAdapter;
import graal.graalvm.polyglot.Value;
import org.jetbrains.annotations.ApiStatus;

import java.util.List;
import java.util.Objects;

/// Internal bridge adapting a Graal-free [JsTypeAdapter] to the legacy [JSTypeAdapter] SPI.
@ApiStatus.Internal
public final class NewAdapterBridge<T> implements JSTypeAdapter<T> {
    private final JsTypeAdapter<T> delegate;

    public NewAdapterBridge(JsTypeAdapter<T> delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public Class<T> getTargetClass() {
        return delegate.targetType();
    }

    @Override
    public boolean test(Value value) {
        JsValueView view = GraalValueView.wrap(value);
        if (view == null) view = NullJsValueView.INSTANCE;
        return delegate.supports(view, ConversionContext.empty());
    }

    @Override
    public T apply(Value value) {
        JsValueView view = GraalValueView.wrap(value);
        if (view == null) view = NullJsValueView.INSTANCE;
        return delegate.convert(view, ConversionContext.empty());
    }

    @Override
    public ConversionPrecedence getPrecedence() {
        return delegate.precedence();
    }

    @Override
    public List<AdapterInputShape> inputShapes() {
        return delegate.inputShapes();
    }
}
