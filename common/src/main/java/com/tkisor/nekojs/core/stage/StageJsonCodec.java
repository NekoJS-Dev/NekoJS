package com.tkisor.nekojs.core.stage;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/// Shared JSON codec helpers for permanent and temporary stage collections used by both
/// {@link StagePersistence} and {@link com.tkisor.nekojs.core.stage.gate.StageWireProtocol}.
public final class StageJsonCodec {

    /// Policy governing how decoding handles a stage present in both `permanent` and `temporary`.
    public enum OverlapPolicy {
        /// Reject overlapping stages as invalid input.
        REJECT,
        /// Ignore the overlapping temporary entry so the permanent stage takes precedence.
        PREFER_PERMANENT
    }

    private StageJsonCodec() {
    }

    /// Normalizes, validates, deduplicates, and lexicographically sorts permanent stage names.
    public static Set<String> normalizePermanent(@Nullable Collection<String> stages) {
        if (stages == null || stages.isEmpty()) {
            return Set.of();
        }
        Set<String> sorted = new TreeSet<>();
        for (String stage : stages) {
            sorted.add(StageStore.validateStageName(stage));
        }
        return sorted;
    }

    /// Encodes a pre-normalized, sorted stage collection into a `JsonArray`.
    public static JsonArray encodePermanentSorted(Collection<String> sortedStages) {
        JsonArray arr = new JsonArray();
        for (String stage : sortedStages) {
            arr.add(stage);
        }
        return arr;
    }

    /// Encodes permanent stage names into a deterministically sorted `JsonArray`.
    public static JsonArray encodePermanent(@Nullable Collection<String> stages) {
        return encodePermanentSorted(normalizePermanent(stages));
    }

    /// Encodes positive-duration temporary stages into a deterministically sorted `JsonObject`,
    /// omitting any stage already present in `permanent` and rejecting invalid names or durations.
    public static JsonObject encodeTemporary(
            @Nullable Map<String, Long> temporary,
            @Nullable Set<String> permanent
    ) {
        JsonObject obj = new JsonObject();
        if (temporary == null || temporary.isEmpty()) {
            return obj;
        }
        Set<String> excluded = normalizePermanent(permanent);
        Map<String, Long> sorted = new TreeMap<>();
        for (Map.Entry<String, Long> entry : temporary.entrySet()) {
            String name = StageStore.validateStageName(entry.getKey());
            Long ticks = entry.getValue();
            if (ticks == null || ticks <= 0L) {
                throw new IllegalArgumentException(
                        "[NEKO-4072] Temporary stage ticks for '" + name + "' must be > 0, got: " + ticks);
            }
            if (!excluded.contains(name)) {
                sorted.put(name, ticks);
            }
        }
        sorted.forEach(obj::addProperty);
        return obj;
    }

    /// Decodes a JSON array of stage names into an unmodifiable insertion-ordered set.
    public static Set<String> decodePermanent(
            @Nullable JsonElement element,
            boolean required,
            String fieldDescription,
            Function<String, RuntimeException> errorFactory
    ) {
        Objects.requireNonNull(fieldDescription, "fieldDescription");
        Objects.requireNonNull(errorFactory, "errorFactory");
        if (element == null || element.isJsonNull()) {
            if (required) {
                throw errorFactory.apply("[NEKO-4072] Missing required field " + fieldDescription);
            }
            return Set.of();
        }
        if (!element.isJsonArray()) {
            throw errorFactory.apply("[NEKO-4072] Expected JSON array for " + fieldDescription);
        }
        Set<String> out = new LinkedHashSet<>();
        for (JsonElement item : element.getAsJsonArray()) {
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) {
                throw errorFactory.apply("[NEKO-4072] Expected string element in " + fieldDescription);
            }
            out.add(StageStore.validateStageName(item.getAsString()));
        }
        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }

    /// Decodes a JSON object mapping stage names to positive integer tick counts.
    public static Map<String, Long> decodeTemporary(
            @Nullable JsonElement element,
            Set<String> permanent,
            boolean required,
            OverlapPolicy overlapPolicy,
            String fieldDescription,
            Function<String, RuntimeException> errorFactory
    ) {
        Objects.requireNonNull(permanent, "permanent");
        Objects.requireNonNull(overlapPolicy, "overlapPolicy");
        Objects.requireNonNull(fieldDescription, "fieldDescription");
        Objects.requireNonNull(errorFactory, "errorFactory");
        if (element == null || element.isJsonNull()) {
            if (required) {
                throw errorFactory.apply("[NEKO-4072] Missing required field " + fieldDescription);
            }
            return Map.of();
        }
        if (!element.isJsonObject()) {
            throw errorFactory.apply("[NEKO-4072] Expected JSON object for " + fieldDescription);
        }
        Map<String, Long> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
            String stage = StageStore.validateStageName(entry.getKey());
            long ticks = requireExactLong(
                    entry.getValue(),
                    "Temporary stage ticks for '" + stage + "'",
                    errorFactory
            );
            if (ticks <= 0L) {
                throw errorFactory.apply(
                        "[NEKO-4072] Temporary stage ticks for '" + stage + "' must be > 0, got: " + ticks);
            }
            if (permanent.contains(stage)) {
                if (overlapPolicy == OverlapPolicy.REJECT) {
                    throw errorFactory.apply(
                            "[NEKO-4072] Stage '" + stage + "' cannot appear in both 'permanent' and 'temporary'");
                }
                continue;
            }
            out.put(stage, ticks);
        }
        return out.isEmpty() ? Map.of() : Collections.unmodifiableMap(out);
    }

    /// Extracts an exact 32-bit integer from `element`, rejecting floats and out-of-range numbers.
    public static int requireExactInt(
            @Nullable JsonElement element,
            String fieldDescription,
            Function<String, RuntimeException> errorFactory
    ) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw errorFactory.apply("[NEKO-4072] " + fieldDescription + " must be an integer");
        }
        try {
            return element.getAsJsonPrimitive().getAsBigDecimal().intValueExact();
        } catch (NumberFormatException | ArithmeticException ex) {
            throw errorFactory.apply(
                    "[NEKO-4072] " + fieldDescription + " must be an exact integer, got: " + element);
        }
    }

    /// Extracts an exact 64-bit integer from `element`, rejecting floats and out-of-range numbers.
    public static long requireExactLong(
            @Nullable JsonElement element,
            String fieldDescription,
            Function<String, RuntimeException> errorFactory
    ) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw errorFactory.apply("[NEKO-4072] " + fieldDescription + " must be an integer");
        }
        try {
            return element.getAsJsonPrimitive().getAsBigDecimal().longValueExact();
        } catch (NumberFormatException | ArithmeticException ex) {
            throw errorFactory.apply(
                    "[NEKO-4072] " + fieldDescription + " must be an exact integer, got: " + element);
        }
    }
}
