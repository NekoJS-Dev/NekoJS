package com.tkisor.nekojs.api.data;

import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.JSTypeAdapter;

import graal.graalvm.polyglot.Value;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Function;

/**
 * Alias adapter: target type X reuses the adapter of source type Y for input recognition. The
 * value is converted to Y first and then goes through {@code converter: Y -> X} to produce the
 * final value; this is the counterpart of KubeJS {@code registerAlias}.
 *
 * <p>The source adapter is resolved lazily from the registry on first use, by
 * {@code getTargetClass() == from}, and then cached, so an alias may be registered before its
 * source adapter. Alias chains (an alias pointing at another alias) work through plain
 * delegation: the X->Y alias calls Y's adapter, and if Y is itself an alias it delegates
 * again, so resolution takes one step. A cycle (X->Y->X) is detected on first use by the
 * active set kept during conversion and throws {@link IllegalStateException}:
 * {@link #test(Value)} treats it as "not accepted", while {@link #apply(Value)} rethrows it so
 * a configuration error surfaces early.
 *
 * <p>The probe side ({@link #inputShapes()}/{@link #syntaxDoc()}) passes the source adapter's
 * declarations through unchanged, and the alias generator renders them under X's own name
 * {@code $X_} (across packages a union type must be self-contained, so no
 * {@code $X_ = $Y_} reference is emitted). A conversion failure is reported by the source
 * adapter, whose target is Y, because the failure happened in the Y step and that is more
 * accurate for debugging.
 */
public final class AliasJSTypeAdapter<F, T> implements JSTypeAdapter<T> {

    /** Active set for the current conversion: re-entering the same alias within one conversion means a cycle. */
    private static final ThreadLocal<Set<AliasJSTypeAdapter<?, ?>>> ACTIVE =
            ThreadLocal.withInitial(HashSet::new);

    private final Class<T> target;
    private final Class<F> from;
    private final Function<F, T> converter;
    private final ConversionPrecedence precedenceOverride;
    private final JSTypeAdapterRegistry registry;
    private volatile JSTypeAdapter<F> resolved;

    public AliasJSTypeAdapter(Class<T> target, Class<F> from, Function<F, T> converter,
                              ConversionPrecedence precedenceOverride, JSTypeAdapterRegistry registry) {
        this.target = Objects.requireNonNull(target, "target");
        this.from = Objects.requireNonNull(from, "from");
        this.converter = Objects.requireNonNull(converter, "converter");
        this.precedenceOverride = precedenceOverride;
        this.registry = Objects.requireNonNull(registry, "registry");
        if (target == from) {
            throw new IllegalArgumentException("alias target must differ from source: " + target.getName());
        }
    }

    @Override
    public Class<T> getTargetClass() {
        return target;
    }

    @Override
    public ConversionPrecedence getPrecedence() {
        // Registration (building hostAccess) can happen before the source adapter is visible; when it
        // cannot be resolved, fall back to LOWEST
        if (precedenceOverride != null) return precedenceOverride;
        return withPeekedSource(JSTypeAdapter::getPrecedence, ConversionPrecedence.LOWEST);
    }

    @Override
    public List<AdapterInputShape> inputShapes() {
        return withPeekedSource(JSTypeAdapter::inputShapes, List.of());
    }

    @Override
    public Optional<String> syntaxDoc() {
        return withPeekedSource(JSTypeAdapter::syntaxDoc, Optional.empty());
    }

    @Override
    public boolean test(Value value) {
        Set<AliasJSTypeAdapter<?, ?>> active = ACTIVE.get();
        if (!active.add(this)) return false; // A cycle is treated as "not accepted"; apply reports the error explicitly
        try {
            return resolve().test(value);
        } catch (IllegalStateException unresolvable) {
            return false;
        } finally {
            active.remove(this);
        }
    }

    @Override
    public T apply(Value value) {
        Set<AliasJSTypeAdapter<?, ?>> active = ACTIVE.get();
        if (!active.add(this)) {
            throw new IllegalStateException("alias cycle while converting to " + target.getName());
        }
        try {
            return converter.apply(resolve().apply(value));
        } finally {
            active.remove(this);
        }
    }

    /// Eagerly validates and caches the alias chain during registry freeze, failing fast on
    /// cross-registry alias reuse, missing source adapters, or cycles of any length.
    void freezeResolve(
            JSTypeAdapterRegistry ownerRegistry,
            List<JSTypeAdapter<?>> snapshot,
            Set<Class<?>> visiting,
            Set<AliasJSTypeAdapter<?, ?>> validated) {
        if (this.registry != ownerRegistry) {
            throw new IllegalStateException("alias adapter for " + target.getName()
                    + " belongs to a different JSTypeAdapterRegistry and cannot be frozen by another registry");
        }
        if (validated.contains(this)) {
            return;
        }
        if (!visiting.add(target)) {
            throw new IllegalStateException("alias cycle detected: " + formatCycle(visiting, target));
        }
        try {
            JSTypeAdapter<F> source = findIn(snapshot);
            if (source instanceof AliasJSTypeAdapter<?, ?> sourceAlias) {
                sourceAlias.freezeResolve(ownerRegistry, snapshot, visiting, validated);
            }
            this.resolved = source;
            validated.add(this);
        } finally {
            visiting.remove(target);
        }
    }

    private <R> R withPeekedSource(Function<JSTypeAdapter<F>, R> reader, R fallback) {
        Set<AliasJSTypeAdapter<?, ?>> active = ACTIVE.get();
        if (!active.add(this)) {
            return fallback;
        }
        try {
            JSTypeAdapter<F> source = peekResolved();
            return source != null ? reader.apply(source) : fallback;
        } finally {
            active.remove(this);
        }
    }

    /// Resolves read-only: does not cache the result and returns null when the source cannot be
    /// resolved. Used by best-effort reads such as probe and precedence queries.
    private JSTypeAdapter<F> peekResolved() {
        try {
            JSTypeAdapter<F> cached = resolved;
            return cached != null ? cached : findIn(registry.view());
        } catch (IllegalStateException unresolvable) {
            return null;
        }
    }

    private JSTypeAdapter<F> resolve() {
        JSTypeAdapter<F> cached = resolved;
        if (cached != null) return cached;
        JSTypeAdapter<F> source = findIn(registry.view());
        resolved = source;
        return source;
    }

    @SuppressWarnings("unchecked")
    private JSTypeAdapter<F> findIn(Collection<JSTypeAdapter<?>> candidates) {
        for (JSTypeAdapter<?> candidate : candidates) {
            if (candidate.getTargetClass() == from) {
                return (JSTypeAdapter<F>) candidate;
            }
        }
        throw new IllegalStateException("no adapter registered for alias source " + from.getName()
                + " (target " + target.getName() + ")");
    }

    private static String formatCycle(Set<Class<?>> visiting, Class<?> repeated) {
        StringJoiner joiner = new StringJoiner(" -> ");
        boolean inCycle = false;
        for (Class<?> node : visiting) {
            if (node == repeated) {
                inCycle = true;
            }
            if (inCycle) {
                joiner.add(node.getName());
            }
        }
        joiner.add(repeated.getName());
        return joiner.toString();
    }
}
