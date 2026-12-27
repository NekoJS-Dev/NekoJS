package com.tkisor.nekojs.core.stage.gate;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.stage.StageReadView;
import com.tkisor.nekojs.api.stage.StageScope;
import com.tkisor.nekojs.core.stage.ClientStageMirror;
import com.tkisor.nekojs.core.stage.StageJsonCodec;
import com.tkisor.nekojs.core.stage.StageJsonCodec.OverlapPolicy;
import com.tkisor.nekojs.core.stage.StagePlatformHooks.ReplacementChange;
import com.tkisor.nekojs.core.stage.gate.CompiledStageGateSnapshot.WireItemEntry;
import com.tkisor.nekojs.core.stage.gate.CompiledStageGateSnapshot.WireItemRule;
import com.tkisor.nekojs.core.stage.gate.CompiledStageGateSnapshot.WireRecipeEntry;
import com.tkisor.nekojs.core.stage.gate.CompiledStageGateSnapshot.WireRecipeRule;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Function;

/// Compact JSON wire codec for server-to-client stage state and viewer gate synchronization
/// transported over the reserved `CHANNEL_KEY` slot of `ClientDataSyncPacket`.
public final class StageWireProtocol {

    /// Reserved `ClientDataSyncPacket` channel key intercepted by client stage sync hooks.
    public static final String CHANNEL_KEY = "__nekojs_stages__";

    /// Wire protocol schema version.
    public static final int SCHEMA_VERSION = 1;

    private static final String TYPE_FULL = "full";
    private static final String TYPE_DELTA = "delta";
    private static final String TYPE_GATES = "gates";
    private static final String TYPE_GATE_DELTA = "gate_delta";

    private static final Map<ClientStageMirror, ClientGateSummary> CLIENT_GATE_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private StageWireProtocol() {
    }

    /// Encodes a full stage and viewer-gate synchronization payload for a joining or resyncing player.
    public static String encodeFullSync(
            @Nullable Set<String> playerPermanent,
            @Nullable Map<String, Long> playerTemporary,
            @Nullable Set<String> serverPermanent,
            @Nullable Map<String, Long> serverTemporary,
            @Nullable CompiledStageGateSnapshot snapshot
    ) {
        return encodeFullSync(playerPermanent, playerTemporary, serverPermanent, serverTemporary, snapshot, false);
    }

    /// Encodes a full stage synchronization payload with optional `stateOnly` flag.
    public static String encodeFullSync(
            @Nullable Set<String> playerPermanent,
            @Nullable Map<String, Long> playerTemporary,
            @Nullable Set<String> serverPermanent,
            @Nullable Map<String, Long> serverTemporary,
            @Nullable CompiledStageGateSnapshot snapshot,
            boolean stateOnly
    ) {
        JsonObject root = new JsonObject();
        root.addProperty("v", SCHEMA_VERSION);
        root.addProperty("type", TYPE_FULL);
        if (stateOnly) {
            root.addProperty("stateOnly", true);
        }
        root.add("playerPermanent", StageJsonCodec.encodePermanent(playerPermanent));
        root.add("playerTemporary", StageJsonCodec.encodeTemporary(playerTemporary, playerPermanent));
        root.add("serverPermanent", StageJsonCodec.encodePermanent(serverPermanent));
        root.add("serverTemporary", StageJsonCodec.encodeTemporary(serverTemporary, serverPermanent));
        if (snapshot != null) {
            root.add("gates", buildGateSummaryObject(snapshot));
        }
        return root.toString();
    }

    /// Encodes a full player and server stage snapshot without replacing the client's gate summary.
    public static String encodeFullSync(
            @Nullable Set<String> playerPermanent,
            @Nullable Map<String, Long> playerTemporary,
            @Nullable Set<String> serverPermanent,
            @Nullable Map<String, Long> serverTemporary
    ) {
        return encodeFullSync(playerPermanent, playerTemporary, serverPermanent, serverTemporary, null);
    }

    /// Encodes an incremental stage delta (`add`, `remove`, `clear`, or `replace`).
    public static String encodeDelta(
            String scope,
            String action,
            @Nullable String stage,
            long remainingTicks
    ) {
        return encodeDelta(scope, action, stage, remainingTicks, null, null);
    }

    /// Encodes an incremental stage delta with optional full replacement state for `replace` actions.
    public static String encodeDelta(
            String scope,
            String action,
            @Nullable String stage,
            long remainingTicks,
            @Nullable Set<String> fullPermanent,
            @Nullable Map<String, Long> fullTemporary
    ) {
        return buildDeltaObject(scope, action, stage, remainingTicks, fullPermanent, fullTemporary).toString();
    }

    /// Encodes a full replacement delta with detailed per-stage replacement changes.
    public static String encodeReplacement(
            String scope,
            Set<String> permanent,
            Map<String, Long> temporary,
            List<ReplacementChange> changes
    ) {
        JsonObject root = buildDeltaObject(scope, "replace", "", 0L, permanent, temporary);
        JsonArray entries = new JsonArray();
        for (ReplacementChange change : changes) {
            JsonObject entry = new JsonObject();
            entry.addProperty("stage", change.stage());
            entry.addProperty("temporary", change.temporary());
            entry.addProperty("remainingTicks", change.remainingTicks());
            entries.add(entry);
        }
        root.add("replacementChanges", entries);
        return root.toString();
    }

    private static JsonObject buildDeltaObject(
            String scope,
            String action,
            @Nullable String stage,
            long remainingTicks,
            @Nullable Set<String> fullPermanent,
            @Nullable Map<String, Long> fullTemporary
    ) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(action, "action");
        String trimmedScope = scope.trim();
        String canonicalScope;
        if ("server".equalsIgnoreCase(trimmedScope)) {
            canonicalScope = "server";
        } else if ("player".equalsIgnoreCase(trimmedScope)) {
            canonicalScope = "player";
        } else {
            throw new IllegalArgumentException(
                    "[NEKO-4072] Invalid stage delta scope '" + scope + "': expected 'player' or 'server'");
        }
        String canonicalAction = action.trim().toLowerCase(Locale.ROOT);

        JsonObject root = new JsonObject();
        root.addProperty("v", SCHEMA_VERSION);
        root.addProperty("type", TYPE_DELTA);
        root.addProperty("scope", canonicalScope);
        boolean expired = "expire".equals(canonicalAction);
        root.addProperty("action", expired ? "remove" : canonicalAction);
        if (expired) {
            root.addProperty("reason", "expired");
        }
        root.addProperty("stage", stage == null ? "" : stage.trim());
        root.addProperty("remainingTicks", remainingTicks);
        if (fullPermanent != null) {
            root.add("permanent", StageJsonCodec.encodePermanent(fullPermanent));
        }
        if (fullTemporary != null) {
            root.add("temporary", StageJsonCodec.encodeTemporary(fullTemporary, fullPermanent));
        }
        return root;
    }

    /// Encodes a standalone viewer gate summary from `snapshot` for client recipe-viewer and
    /// tooltip synchronization after a script or recipe reload.
    public static String encodeGateSummary(@Nullable CompiledStageGateSnapshot snapshot) {
        JsonObject gates = buildGateSummaryObject(snapshot != null ? snapshot : CompiledStageGateSnapshot.EMPTY);
        return wrapGatesEnvelope(gates).toString();
    }

    /// Parses a wire JSON payload and applies the resulting stage and viewer visibility state to `mirror`.
    public static void applyOnClient(String json, ClientStageMirror mirror) {
        Objects.requireNonNull(mirror, "mirror");
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("[NEKO-4072] Stage sync payload cannot be null or blank");
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(json);
        } catch (JsonParseException ex) {
            throw new IllegalArgumentException("[NEKO-4072] Invalid stage sync JSON: " + ex.getMessage(), ex);
        }
        applyOnClient(parsed, mirror);
    }

    /// Applies an already-parsed JSON stage sync element to `mirror`.
    public static void applyOnClient(JsonElement element, ClientStageMirror mirror) {
        Objects.requireNonNull(mirror, "mirror");
        JsonObject root = requireObject(element, "stage sync payload");
        int version = optionalInt(root, "v", SCHEMA_VERSION);
        if (version != SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "[NEKO-4072] Unsupported stage wire schema version: " + version
            );
        }

        String type = requireString(root, "type");
        switch (type) {
            case TYPE_FULL -> {
                Set<String> playerPerm = decodeStageSet(root.get("playerPermanent"));
                Map<String, Long> playerTemp = decodeTemporaryMap(root.get("playerTemporary"), playerPerm);
                Set<String> serverPerm = decodeStageSet(root.get("serverPermanent"));
                Map<String, Long> serverTemp = decodeTemporaryMap(root.get("serverTemporary"), serverPerm);
                boolean stateOnly = optionalBoolean(root, "stateOnly", false);
                ClientGateSummary summary = root.has("gates")
                        ? decodeGateSummaryObject(requireObject(root.get("gates"), "'gates' in full stage sync"))
                        : null;

                mirror.applyFullSnapshot(playerPerm, playerTemp, serverPerm, serverTemp, stateOnly);
                if (summary != null) {
                    CLIENT_GATE_CACHE.put(mirror, summary);
                    applyEvaluatedSummary(summary, mirror);
                } else {
                    ClientGateSummary cached = CLIENT_GATE_CACHE.get(mirror);
                    if (cached != null) {
                        applyEvaluatedSummary(cached, mirror);
                    }
                }
            }
            case TYPE_DELTA -> {
                String scope = requireString(root, "scope");
                String action = requireString(root, "action");
                if ("remove".equals(action) && "expired".equals(optionalString(root, "reason"))) {
                    action = "expire";
                }
                String stage = optionalString(root, "stage");
                long remainingTicks = optionalLong(root, "remainingTicks", 0L);
                Set<String> fullPerm = root.has("permanent") ? decodeStageSet(root.get("permanent")) : null;
                Map<String, Long> fullTemp = root.has("temporary")
                        ? decodeTemporaryMap(root.get("temporary"), fullPerm != null ? fullPerm : Set.of())
                        : null;
                if ("replace".equalsIgnoreCase(action.trim()) && root.has("replacementChanges")) {
                    mirror.applyReplacement(scope, fullPerm, fullTemp,
                            decodeReplacementChanges(root.get("replacementChanges")));
                } else {
                    mirror.applyDelta(scope, action, stage, remainingTicks, fullPerm, fullTemp);
                }

                ClientGateSummary cached = CLIENT_GATE_CACHE.get(mirror);
                if (cached != null) {
                    applyEvaluatedSummary(cached, mirror);
                }
            }
            case TYPE_GATE_DELTA -> {
                ClientGateSummary old = CLIENT_GATE_CACHE.get(mirror);
                if (old == null) {
                    throw new IllegalStateException(
                            "[NEKO-4072] Received gate delta before initial gate summary");
                }
                ClientGateSummary changed = decodeGateSummaryObject(root);
                ClientGateSummary summary = new ClientGateSummary(
                        mergeGateEntries(
                                old.items(),
                                changed.items(),
                                decodeIdStringSet(root.get("itemsRemoved"), "'itemsRemoved'"),
                                WireItemEntry::itemId
                        ),
                        mergeGateEntries(
                                old.recipes(),
                                changed.recipes(),
                                decodeIdStringSet(root.get("recipesRemoved"), "'recipesRemoved'"),
                                WireRecipeEntry::recipeId
                        ));
                CLIENT_GATE_CACHE.put(mirror, summary);
                applyEvaluatedSummary(summary, mirror);
            }
            case TYPE_GATES -> {
                JsonObject gatesObj = requireObject(root.get("gates"), "'gates' in stage gate summary");
                ClientGateSummary summary = decodeGateSummaryObject(gatesObj);
                CLIENT_GATE_CACHE.put(mirror, summary);
                applyEvaluatedSummary(summary, mirror);
            }
            default -> throw new IllegalArgumentException(
                    "[NEKO-4072] Unknown stage wire payload type: " + type
            );
        }
    }

    /// Clears any cached client gate summary associated with `mirror`.
    public static void clearCachedSummary(ClientStageMirror mirror) {
        CLIENT_GATE_CACHE.remove(Objects.requireNonNull(mirror, "mirror"));
    }

    // ---- Gate summary encoding & client evaluation ----

    /// Pair of encoded wire message (empty when unchanged) and new serialized baseline.
    public record GateUpdate(String message, String baseline) {
    }

    /// Encodes a full gate summary when `previous` is `null`, or a compact delta patch against
    /// `previous` otherwise. Throws `IllegalArgumentException` (`[NEKO-4072]`) on invalid baselines.
    public static GateUpdate encodeGateUpdate(@Nullable String previous, CompiledStageGateSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        JsonObject next = buildGateSummaryObject(snapshot);
        if (previous == null) {
            return new GateUpdate(wrapGatesEnvelope(next).toString(), next.toString());
        }
        JsonObject old;
        try {
            old = requireObject(JsonParser.parseString(previous), "previous gate summary baseline");
        } catch (JsonParseException ex) {
            throw new IllegalArgumentException(
                    "[NEKO-4072] Invalid previous gate summary baseline JSON: " + ex.getMessage(), ex);
        }
        JsonObject patch = new JsonObject();
        patch.addProperty("v", SCHEMA_VERSION);
        patch.addProperty("type", TYPE_GATE_DELTA);
        for (String category : List.of("items", "recipes")) {
            var before = indexWireEntries(optionalArray(old, category), category);
            var after = indexWireEntries(optionalArray(next, category), category);
            JsonArray entries = new JsonArray();
            JsonArray removed = new JsonArray();
            after.forEach((id, entry) -> {
                if (!entry.equals(before.get(id))) {
                    entries.add(entry);
                }
            });
            before.keySet().forEach(id -> {
                if (!after.containsKey(id)) {
                    removed.add(id);
                }
            });
            if (!entries.isEmpty()) {
                patch.add(category, entries);
            }
            if (!removed.isEmpty()) {
                patch.add(category + "Removed", removed);
            }
        }
        return new GateUpdate(patch.size() == 2 ? "" : patch.toString(), next.toString());
    }

    private static JsonObject wrapGatesEnvelope(JsonObject gates) {
        JsonObject root = new JsonObject();
        root.addProperty("v", SCHEMA_VERSION);
        root.addProperty("type", TYPE_GATES);
        root.add("gates", gates);
        return root;
    }

    private static Map<String, JsonObject> indexWireEntries(@Nullable JsonArray entries, String category) {
        if (entries == null || entries.isEmpty()) {
            return Map.of();
        }
        Map<String, JsonObject> index = new LinkedHashMap<>(entries.size());
        for (JsonElement element : entries) {
            JsonObject entry = requireObject(element, "'" + category + "' baseline entry");
            index.put(requireString(entry, "id"), entry);
        }
        return index;
    }

    private static <T> List<T> mergeGateEntries(
            List<T> current,
            List<T> changed,
            Set<String> removed,
            Function<T, NekoId> id
    ) {
        Map<NekoId, T> entries = new LinkedHashMap<>();
        for (T entry : current) {
            NekoId key = id.apply(entry);
            if (!removed.contains(key.toString())) {
                entries.put(key, entry);
            }
        }
        for (T entry : changed) {
            entries.put(id.apply(entry), entry);
        }
        return List.copyOf(entries.values());
    }

    private static JsonObject buildGateSummaryObject(CompiledStageGateSnapshot snapshot) {
        JsonObject summary = new JsonObject();

        JsonArray itemsArray = new JsonArray();
        for (WireItemEntry entry : snapshot.exportClientItemEntries()) {
            JsonObject itemObj = new JsonObject();
            itemObj.addProperty("id", entry.itemId().toString());
            if (!entry.winningRules().isEmpty()) {
                JsonArray rulesArr = new JsonArray();
                for (WireItemRule rule : entry.winningRules()) {
                    JsonObject ruleObj = new JsonObject();
                    ruleObj.addProperty("s", rule.stage());
                    ruleObj.addProperty("sc", rule.scope().id());
                    if (rule.showInViewer()) {
                        ruleObj.addProperty("v", true);
                    }
                    if (!rule.lockedName().isEmpty()) {
                        ruleObj.addProperty("n", rule.lockedName());
                    }
                    rulesArr.add(ruleObj);
                }
                itemObj.add("r", rulesArr);
            }
            if (!entry.requiredStages().isEmpty()) {
                itemObj.add("req", StageJsonCodec.encodePermanentSorted(entry.requiredStages()));
            }
            itemsArray.add(itemObj);
        }
        summary.add("items", itemsArray);

        JsonArray recipesArray = new JsonArray();
        for (WireRecipeEntry entry : snapshot.exportClientRecipeEntries()) {
            JsonObject recObj = new JsonObject();
            recObj.addProperty("id", entry.recipeId().toString());
            JsonArray rulesArr = new JsonArray();
            for (WireRecipeRule rule : entry.winningHiddenRules()) {
                JsonObject ruleObj = new JsonObject();
                ruleObj.addProperty("s", rule.stage());
                ruleObj.addProperty("sc", rule.scope().id());
                rulesArr.add(ruleObj);
            }
            recObj.add("r", rulesArr);
            recipesArray.add(recObj);
        }
        summary.add("recipes", recipesArray);

        return summary;
    }

    private static ClientGateSummary decodeGateSummaryObject(JsonObject summaryObj) {
        List<WireItemEntry> items = new ArrayList<>();
        JsonArray itemsArray = optionalArray(summaryObj, "items");
        if (itemsArray != null) {
            for (JsonElement el : itemsArray) {
                JsonObject obj = requireObject(el, "entry in 'items'");
                NekoId itemId = NekoId.of(requireString(obj, "id").trim());
                List<WireItemRule> rules = new ArrayList<>();
                JsonArray rulesArray = optionalArray(obj, "r");
                if (rulesArray != null) {
                    for (JsonElement rEl : rulesArray) {
                        JsonObject rObj = requireObject(rEl, "entry in item rules 'r'");
                        String stage = requireString(rObj, "s").trim();
                        StageScope scope = StageScope.fromString(requireString(rObj, "sc"));
                        boolean showInViewer = optionalBoolean(rObj, "v", false);
                        String lockedName = Objects.requireNonNullElse(optionalString(rObj, "n"), "");
                        rules.add(new WireItemRule(stage, scope, showInViewer, lockedName));
                    }
                }
                Set<String> req = StageJsonCodec.decodePermanent(
                        obj.get("req"), false, "item required stages 'req'", IllegalArgumentException::new);
                items.add(new WireItemEntry(itemId, List.copyOf(rules), List.copyOf(req)));
            }
        }

        List<WireRecipeEntry> recipes = new ArrayList<>();
        JsonArray recipesArray = optionalArray(summaryObj, "recipes");
        if (recipesArray != null) {
            for (JsonElement el : recipesArray) {
                JsonObject obj = requireObject(el, "entry in 'recipes'");
                NekoId recipeId = NekoId.of(requireString(obj, "id").trim());
                List<WireRecipeRule> rules = new ArrayList<>();
                JsonArray rulesArray = optionalArray(obj, "r");
                if (rulesArray != null) {
                    for (JsonElement rEl : rulesArray) {
                        JsonObject rObj = requireObject(rEl, "entry in recipe rules 'r'");
                        String stage = requireString(rObj, "s").trim();
                        StageScope scope = StageScope.fromString(requireString(rObj, "sc"));
                        rules.add(new WireRecipeRule(stage, scope));
                    }
                }
                if (rules.isEmpty()) {
                    throw new IllegalArgumentException(
                            "[NEKO-4072] Wire recipe entry '" + recipeId + "' must include at least one rule in 'r'");
                }
                recipes.add(new WireRecipeEntry(recipeId, List.copyOf(rules)));
            }
        }

        return new ClientGateSummary(List.copyOf(items), List.copyOf(recipes));
    }

    private static void applyEvaluatedSummary(ClientGateSummary summary, ClientStageMirror mirror) {
        StageReadView playerView = mirror.playerView();
        StageReadView serverView = mirror.serverView();

        Set<NekoId> hiddenItems = new LinkedHashSet<>();
        Map<NekoId, String> lockedNames = new LinkedHashMap<>();
        Map<NekoId, List<String>> requiredStages = new LinkedHashMap<>();
        Map<NekoId, List<String>> missingStages = new LinkedHashMap<>();

        for (WireItemEntry entry : summary.items()) {
            if (!entry.requiredStages().isEmpty()) {
                requiredStages.put(entry.itemId(), entry.requiredStages());
            }
            Set<String> missing = new LinkedHashSet<>();
            boolean hidden = false;
            String lockedName = null;
            for (WireItemRule rule : entry.winningRules()) {
                if (!CompiledStageGateSnapshot.isUnlocked(rule.stage(), rule.scope(), playerView, serverView)) {
                    missing.add(rule.stage());
                    if (!rule.showInViewer()) {
                        hidden = true;
                    }
                    if (lockedName == null && !rule.lockedName().isEmpty()) {
                        lockedName = rule.lockedName();
                    }
                }
            }
            // Older senders can supply a stage name without a rule. Preserve their either-side check.
            for (String stage : entry.requiredStages()) {
                if (!playerView.has(stage) && !serverView.has(stage)) missing.add(stage);
            }
            if (!missing.isEmpty()) missingStages.put(entry.itemId(), List.copyOf(missing));
            if (hidden) {
                hiddenItems.add(entry.itemId());
            }
            if (lockedName != null) {
                lockedNames.put(entry.itemId(), lockedName);
            }
        }

        Set<NekoId> hiddenRecipes = new LinkedHashSet<>();
        for (WireRecipeEntry entry : summary.recipes()) {
            if (entry.isHidden(playerView, serverView)) {
                hiddenRecipes.add(entry.recipeId());
            }
        }

        mirror.applyVisibilitySnapshot(hiddenItems, hiddenRecipes, lockedNames, requiredStages, missingStages);
    }

    private record ClientGateSummary(List<WireItemEntry> items, List<WireRecipeEntry> recipes) {
    }

    // ---- Stage set/map & JSON primitive helpers ----

    private static Set<String> decodeStageSet(@Nullable JsonElement element) {
        return StageJsonCodec.decodePermanent(
                element, false, "permanent stages", IllegalArgumentException::new);
    }

    private static Map<String, Long> decodeTemporaryMap(
            @Nullable JsonElement element,
            Set<String> permanent
    ) {
        return StageJsonCodec.decodeTemporary(
                element, permanent, false,
                OverlapPolicy.PREFER_PERMANENT, "temporary stages", IllegalArgumentException::new);
    }

    private static Set<String> decodeIdStringSet(@Nullable JsonElement element, String fieldDescription) {
        if (element == null || element.isJsonNull()) {
            return Set.of();
        }
        if (!element.isJsonArray()) {
            throw new IllegalArgumentException("[NEKO-4072] Expected JSON array for " + fieldDescription);
        }
        Set<String> out = new LinkedHashSet<>();
        for (JsonElement item : element.getAsJsonArray()) {
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("[NEKO-4072] Expected string element in " + fieldDescription);
            }
            String raw = item.getAsString();
            if (raw.isBlank()) {
                throw new IllegalArgumentException("[NEKO-4072] Blank ID in " + fieldDescription);
            }
            out.add(raw.trim());
        }
        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }

    private static List<ReplacementChange> decodeReplacementChanges(JsonElement element) {
        if (!element.isJsonArray()) {
            throw new IllegalArgumentException("[NEKO-4072] Expected JSON array for replacement changes");
        }
        List<ReplacementChange> changes = new ArrayList<>();
        for (JsonElement item : element.getAsJsonArray()) {
            JsonObject entry = requireObject(item, "replacement change");
            String stage = requireString(entry, "stage").trim();
            long ticks = optionalLong(entry, "remainingTicks", Long.MIN_VALUE);
            boolean temporary = optionalBoolean(entry, "temporary", ticks > 0L);
            if (ticks < -1L || (ticks != 0L && temporary != (ticks > 0L))) {
                throw new IllegalArgumentException("[NEKO-4072] Invalid replacement change duration");
            }
            changes.add(new ReplacementChange(stage, temporary, ticks));
        }
        return changes;
    }

    private static @Nullable JsonArray optionalArray(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (el == null || el.isJsonNull()) {
            return null;
        }
        if (!el.isJsonArray()) {
            throw new IllegalArgumentException("[NEKO-4072] Expected JSON array for '" + field + "'");
        }
        return el.getAsJsonArray();
    }

    private static JsonObject requireObject(@Nullable JsonElement el, String context) {
        if (el == null || !el.isJsonObject()) {
            throw new IllegalArgumentException("[NEKO-4072] Expected JSON object for " + context);
        }
        return el.getAsJsonObject();
    }

    private static @Nullable JsonPrimitive optionalPrimitive(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (el == null || el.isJsonNull()) {
            return null;
        }
        if (!el.isJsonPrimitive()) {
            throw new IllegalArgumentException("[NEKO-4072] Expected primitive field '" + field + "'");
        }
        return el.getAsJsonPrimitive();
    }

    private static String requireString(JsonObject obj, String field) {
        String value = optionalString(obj, field);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("[NEKO-4072] Missing required string field '" + field + "'");
        }
        return value;
    }

    private static @Nullable String optionalString(JsonObject obj, String field) {
        JsonPrimitive primitive = optionalPrimitive(obj, field);
        if (primitive == null) {
            return null;
        }
        if (!primitive.isString()) {
            throw new IllegalArgumentException("[NEKO-4072] Expected string field '" + field + "'");
        }
        return primitive.getAsString();
    }

    private static int optionalInt(JsonObject obj, String field, int defaultValue) {
        JsonPrimitive primitive = optionalPrimitive(obj, field);
        if (primitive == null) {
            return defaultValue;
        }
        return StageJsonCodec.requireExactInt(primitive, "Field '" + field + "'", IllegalArgumentException::new);
    }

    private static long optionalLong(JsonObject obj, String field, long defaultValue) {
        JsonPrimitive primitive = optionalPrimitive(obj, field);
        if (primitive == null) {
            return defaultValue;
        }
        return StageJsonCodec.requireExactLong(primitive, "Field '" + field + "'", IllegalArgumentException::new);
    }

    private static boolean optionalBoolean(JsonObject obj, String field, boolean defaultValue) {
        JsonPrimitive primitive = optionalPrimitive(obj, field);
        if (primitive == null) {
            return defaultValue;
        }
        if (!primitive.isBoolean()) {
            throw new IllegalArgumentException("[NEKO-4072] Expected boolean field '" + field + "'");
        }
        return primitive.getAsBoolean();
    }
}
