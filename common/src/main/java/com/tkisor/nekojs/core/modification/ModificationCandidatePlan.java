package com.tkisor.nekojs.core.modification;

import com.tkisor.nekojs.core.state.CandidateStatePlan;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/// A [CandidateStatePlan] for one generation's item and block modifications.
/// Collection records declarations without changing live objects. At commit,
/// [ModificationApplier] restores the baseline and applies the validated batch.
public final class ModificationCandidatePlan implements CandidateStatePlan {

    /** Domain identifier for the plan, used in failure results. */
    public static final String DOMAIN = "item-block-modification";

    private final ModificationApplier applier;
    private final List<ModificationDeclaration> declarations = new ArrayList<>();
    private volatile String collectionFailure;
    private volatile Throwable collectionError;

    public ModificationCandidatePlan(ModificationApplier applier) {
        this.applier = Objects.requireNonNull(applier, "applier");
    }

    @Override
    public String domain() {
        return DOMAIN;
    }

    /** Appends a declaration in collection order. A later declaration for the same target replaces earlier ones on apply. */
    public synchronized void add(ModificationDeclaration declaration) {
        if (collectionFailure != null) {
            return; // Keep only the first error for a failed batch and stop accumulating declarations
        }
        declarations.add(Objects.requireNonNull(declaration, "declaration"));
    }

    /// Collectors that defer failure can record the first error here. Further declarations
    /// are ignored and preflight rejects the batch. Item and block callbacks instead
    /// propagate collection errors immediately.
    public synchronized void fail(String reason, Throwable error) {
        if (collectionFailure == null) {
            collectionFailure = reason;
            collectionError = error;
        }
    }

    public synchronized List<ModificationDeclaration> declarations() {
        return List.copyOf(declarations);
    }

    public synchronized String collectionFailure() {
        return collectionFailure;
    }

    /** Returns whether the plan has no declarations and no failure. Publishing an empty plan only restores the baseline. */
    public synchronized boolean isEmpty() {
        return declarations.isEmpty() && collectionFailure == null;
    }

    /**
     * Deterministic text fingerprint of normalized declarations (declaration order plus normalized values
     * sorted by property name). Explicit setters and JavaBean-style property assignments produce the same
     * fingerprint after normalization. Used for equality skipping and assertions, not for persistence.
     */
    public synchronized String fingerprint() {
        return fingerprintOf(applier.adapterId(), declarations, collectionFailure);
    }

    /**
     * Static fingerprint calculation used by adapters for equality skipping and diagnostics.
     * Evaluates any declaration sequence with the same algorithm.
     */
    public static String fingerprintOf(String adapterId, List<ModificationDeclaration> declarations,
            String collectionFailure) {
        StringBuilder sb = new StringBuilder("modification-plan[v1]:");
        sb.append(adapterId).append(';');
        for (ModificationDeclaration declaration : declarations) {
            sb.append(declaration.kind()).append('|').append(declaration.targetId()).append('|');
            // Sort properties by name so write order within a declaration does not change semantics
            new TreeMap<>(declaration.properties()).forEach((name, value) ->
                    sb.append(name).append('=').append(canonicalValue(value)).append(','));
            sb.append(';');
        }
        if (collectionFailure != null) {
            sb.append("failed(").append(collectionFailure).append(')');
        }
        return sb.toString();
    }

    private static String canonicalValue(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Map<?, ?> map) {
            StringBuilder sb = new StringBuilder("{");
            TreeMap<String, String> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                sorted.put(String.valueOf(entry.getKey()), canonicalValue(entry.getValue()));
            }
            sorted.forEach((k, v) -> sb.append(k).append(':').append(v).append(','));
            return sb.append('}').toString();
        }
        if (value instanceof Double || value instanceof Float) {
            // Normalize numbers so values like 5 and 5.0 produce the same fingerprint regardless of int or double representation
            double d = ((Number) value).doubleValue();
            if (d == Math.rint(d) && !Double.isInfinite(d) && Math.abs(d) < 1e15) {
                return String.valueOf((long) d);
            }
            return String.valueOf(d);
        }
        return String.valueOf(value);
    }

    // ---- CandidateStatePlan: preflight and publication ----

    @Override
    public void preflight() {
        String failure = collectionFailure;
        if (failure != null) {
            throw new IllegalStateException("modification collection failed: " + failure,
                    collectionError);
        }
        applier.preflight(declarations());
    }

    @Override
    public void publish() {
        applier.apply(declarations());
    }
}
