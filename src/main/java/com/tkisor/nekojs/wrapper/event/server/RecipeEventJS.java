package com.tkisor.nekojs.wrapper.event.server;

import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.recipe.RecipeCreationContext;
import com.tkisor.nekojs.api.recipe.RecipeBuilderSession;
import com.tkisor.nekojs.api.recipe.RecipeEntryJS;
import com.tkisor.nekojs.api.recipe.RecipeFilter;
import com.tkisor.nekojs.api.recipe.RecipeJsonBuilder;
import com.tkisor.nekojs.api.recipe.RecipeLifecycleContext;
import com.tkisor.nekojs.api.recipe.RecipeJsonValue;
import com.tkisor.nekojs.api.recipe.RecipeJsonValueConverter;
import com.tkisor.nekojs.api.recipe.definition.RecipeFieldDefinition;
import com.tkisor.nekojs.api.recipe.definition.RecipeFieldRole;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinition;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionJsonLoader;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionRegistry;
import com.tkisor.nekojs.api.recipe.definition.RecipeTypeDefinitionStorage;
import com.tkisor.nekojs.api.stage.StageScope;
import com.tkisor.nekojs.core.stage.gate.InlineRecipeStageRegistry;
import com.tkisor.nekojs.wrapper.RecipeRegistryProxy;
import com.tkisor.nekojs.wrapper.item.IngredientResolver;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.item.crafting.display.SlotDisplay;
//? if neoforge {
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;
//?}
import org.jetbrains.annotations.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Server-side recipe modification event. Wraps the raw datapack recipe JSON map
 * and provides query/modify/remove/replace operations.
 *
 * <h2>JS API</h2>
 * <pre>
 * ServerEvents.recipes(event {@code ->} {
 *   event.remove({ mod: "minecraft", output: "minecraft:stick" });
 *   event.forEach({ type: "minecraft:crafting_shaped" }, recipe {@code ->} recipe.setPath("result.count", 4));
 *   event.recipes.minecraft.smelting(Ingredient.of("iron_ore"), ItemJS.of("iron_ingot"));
 *   event.dump({ mod: "create" });  // dump recipes to log
 * });
 * </pre>
 *
 * <h2>Internal</h2>
 * Recipe JSON is stored in a {@code Map<Identifier, JsonElement>} and
 * modifications happen in-place. The mixin {@code RecipeManagerMixin} reads
 * modified JSON during the final CODEC parse phase.
 */
public class RecipeEventJS implements RecipeLifecycleContext {

    private static final Set<String> DEFAULT_INPUT_KEYS = Set.of("ingredient", "ingredients", "input", "inputs", "key");
    private static final Set<String> DEFAULT_OUTPUT_KEYS = Set.of("result", "results", "output", "outputs");

    private final Map<Identifier, JsonElement> jsons;
    private final Map<Identifier, RecipeCreationContext> contexts = new HashMap<>();
    private final HolderLookup.Provider registries;
    private final @Nullable RegistryOps<JsonElement> jsonOps;
    private final RecipeTypeDefinitionRegistry baseRecipeTypeDefinitions;
    private final Map<String, RecipeTypeDefinition> scriptRecipeDefinitions = new LinkedHashMap<>();
    private RecipeTypeDefinitionRegistry scriptRecipeTypeDefinitions = RecipeTypeDefinitionRegistry.EMPTY;
    private RecipeTypeDefinitionRegistry recipeTypeDefinitions;
    private Map<String, RecipeTypeDefinition> recipeTypeByType;
    private int recipeCounter = 0;
    private final Deque<Runnable> beforeEncode = new ArrayDeque<>();
    private boolean preparingRecipes;

    private final Set<Identifier> takenIds = new HashSet<>();
    // Lazily created by getRecipes(): constructing the proxy in a constructor or field
    // initializer would hand a partially initialized `this` to another object (this-escape).
    private volatile RecipeRegistryProxy recipesProxy;

    public RecipeEventJS(Map<Identifier, JsonElement> originalJsons, HolderLookup.Provider registries) {
        this(originalJsons, registries, RecipeTypeDefinitionRegistry.EMPTY);
    }

    public RecipeEventJS(Map<Identifier, JsonElement> originalJsons, HolderLookup.Provider registries, RecipeTypeDefinitionRegistry recipeTypeDefinitions) {
        // Inline recipe stage gates are pure script state rebuilt on each recipe reload;
        // clearing on event construction drops stale script gates across reloads and isolated tests.
        InlineRecipeStageRegistry.current().clear();
        this.jsons = new HashMap<>();
        // Script edits must not mutate the datapack baseline reused by later applications.
        originalJsons.forEach((id, json) -> this.jsons.put(id, json.deepCopy()));
        // ids already present in the wrapped datapack JSON map must be treated as taken,
        // otherwise generateRecipeId can silently return an existing recipe id and
        // RecipeJsonBuilder would overwrite that recipe.
        this.takenIds.addAll(jsons.keySet());
        this.registries = registries;
        this.jsonOps = registries == null ? null : registries.createSerializationContext(JsonOps.INSTANCE);
        this.baseRecipeTypeDefinitions = recipeTypeDefinitions == null ? RecipeTypeDefinitionRegistry.EMPTY : recipeTypeDefinitions;
        this.recipeTypeDefinitions = this.baseRecipeTypeDefinitions;
        this.recipeTypeByType = indexByType(this.recipeTypeDefinitions);
    }

    public Map<Identifier, JsonElement> getFinalJsons() { return this.jsons; }

    /** Returns the exact registry view borrowed from the current datapack reload. */
    @HideFromJS
    public HolderLookup.Provider registryAccess() {
        return registries;
    }

    /** Completes pending native builders before the owner's final recipe decode pass. */
    @HideFromJS
    public void prepareRecipesForDecode() {
        if (preparingRecipes) return;
        preparingRecipes = true;
        try {
            while (!beforeEncode.isEmpty()) beforeEncode.removeFirst().run();
        } finally {
            preparingRecipes = false;
        }
    }

    /** Borrows this event's recipe view and preparation lifecycle without taking ownership. */
    @HideFromJS
    public RecipeBuilderSession builderSession(Supplier<Identifier> currentId, JsonObject json) {
        return new RecipeBuilderSession() {
            @Override
            public String currentId() {
                return currentId.get().toString();
            }

            @Override
            public JsonObject snapshot() {
                return json.deepCopy();
            }

            @Override
            public void beforeEncode(Runnable action) {
                Objects.requireNonNull(action, "action");
                beforeEncode.addLast(() -> {
                    // Removed or replaced builders must not publish deferred side effects.
                    if (jsons.get(currentId.get()) == json) action.run();
                });
            }

        };
    }

    public RecipeTypeDefinitionRegistry getRecipeTypeDefinitions() { return this.recipeTypeDefinitions; }

    /// Returns the recipe type definitions registered via [#registerSchema] during this event run.
    @HideFromJS
    public RecipeTypeDefinitionRegistry getScriptRecipeTypeDefinitions() { return this.scriptRecipeTypeDefinitions; }

    /// Registers a script-scoped recipe type schema under a `"namespace:name"` identifier.
    ///
    /// The schema becomes available immediately on `event.recipes` and for schema-aware
    /// `replaceInput`/`replaceOutput` during this reload, overriding lower-priority layers for the
    /// same key, and is committed to [RecipeTypeDefinitionStorage] only if the reload succeeds.
    @Doc("Registers a script-scoped recipe type schema using a 'namespace:name' identifier.")
    @Param(name = "typeId", value = "recipe type identifier in 'namespace:name' form")
    @Param(name = "definition", value = "JSON schema definition object declaring fields, optional constructors, id_prefix/idPrefix, and unique keys")
    public void registerSchema(String typeId, RecipeJsonValue definition) {
        RecipeTypeDefinitionJsonLoader.TypeId parsed = RecipeTypeDefinitionJsonLoader.parseTypeId(typeId);
        registerSchema(parsed.namespace(), parsed.name(), definition);
    }

    /// Registers a script-scoped recipe type schema under `(namespace, name)`.
    ///
    /// The schema becomes available immediately on `event.recipes` and for schema-aware
    /// `replaceInput`/`replaceOutput` during this reload, overriding lower-priority layers for the
    /// same key, and is committed to [RecipeTypeDefinitionStorage] only if the reload succeeds.
    @Doc("Registers a script-scoped recipe type schema under a namespace and type name.")
    @Param(name = "namespace", value = "recipe type namespace, e.g. 'coolmod'")
    @Param(name = "name", value = "recipe type name within the namespace, e.g. 'crusher'")
    @Param(name = "definition", value = "JSON schema definition object declaring fields, optional constructors, id_prefix/idPrefix, and unique keys")
    public void registerSchema(String namespace, String name, RecipeJsonValue definition) {
        RecipeTypeDefinitionJsonLoader.validateTypeSegments(namespace, name);
        String key = namespace + ":" + name;
        JsonObject json = requireSchemaObject(definition, key);
        RecipeTypeDefinition parsed = RecipeTypeDefinitionJsonLoader.parse(namespace, name, json);
        this.scriptRecipeDefinitions.put(key, parsed);
        RecipeTypeDefinitionRegistry.Builder builder = RecipeTypeDefinitionRegistry.builder();
        this.scriptRecipeDefinitions.values().forEach(builder::add);
        this.scriptRecipeTypeDefinitions = builder.build();
        this.recipeTypeDefinitions = this.baseRecipeTypeDefinitions.merge(this.scriptRecipeTypeDefinitions);
        this.recipeTypeByType = indexByType(this.recipeTypeDefinitions);
        RecipeTypeDefinitionStorage.updateScriptDraft(this.scriptRecipeTypeDefinitions);
    }

    private JsonObject requireSchemaObject(RecipeJsonValue value, String key) {
        if (value == null) {
            throw new IllegalArgumentException("[NEKO-5210] Invalid recipe definition " + key + ": definition must be a JSON object");
        }
        JsonElement json = RecipeJsonValueConverter.toJson(this, value);
        if (json == null || !json.isJsonObject()) {
            throw new IllegalArgumentException("[NEKO-5210] Invalid recipe definition " + key + ": definition must be a JSON object");
        }
        return json.getAsJsonObject();
    }

    @Override
    public Set<String> ids() {
        return jsons.keySet().stream().map(Identifier::toString).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Override
    public String getJson(String id) {
        Identifier parsedId = RecipeJsonBuilder.parseId(id);
        if (parsedId == null) return null;
        JsonElement json = jsons.get(parsedId);
        return json == null ? null : json.toString();
    }

    @Override
    public void setJson(String id, String json) {
        Identifier parsedId = RecipeJsonBuilder.parseId(id);
        if (parsedId == null) {
            throw new IllegalArgumentException("Invalid recipe id: " + id);
        }
        jsons.put(parsedId, JsonParser.parseString(json));
        contexts.remove(parsedId);
    }

    @Override
    public void removeById(String id) {
        Identifier parsedId = RecipeJsonBuilder.parseId(id);
        if (parsedId == null) return;
        jsons.remove(parsedId);
        contexts.remove(parsedId);
        InlineRecipeStageRegistry.current().remove(NekoId.resource(parsedId.getNamespace(), parsedId.getPath()));
    }

    public void setRecipeContext(Identifier id, RecipeCreationContext context) {
        if (id != null && context != null) contexts.put(id, context);
    }

    public RecipeCreationContext getRecipeContext(Identifier id) {
        return contexts.get(id);
    }

    public void removeRecipeContext(Identifier id) {
        contexts.remove(id);
    }

    public String describeRecipe(Identifier id, JsonObject json) {
        RecipeCreationContext context = contexts.get(id);
        if (context != null) return context.describe(id.toString());
        String type = json != null && json.has("type") && json.get("type").isJsonPrimitive() ? json.get("type").getAsString() : "unknown";
        return "id=" + id + ", type=" + type + ", api=datapack, prefix=existing";
    }

    public JsonElement serializeResult(ItemStack stack) {
        return ItemStack.CODEC.encodeStart(jsonOps, stack).getOrThrow(JsonParseException::new);
    }

    public JsonElement serializeIngredient(Ingredient ingredient) {
        if (ingredient == null || ingredient.isEmpty()) return new JsonArray();
        // A #tag ingredient cannot go through Ingredient.CODEC encode: the creation side (the BuiltInRegistries owner) and
        // the serialization side (this data pack load's RegistryOps) wrap different instances, so HolderSetCodec's owner
        // check always rejects it ("is not valid in current registry set"). Rewritten into the vanilla-legal
        // {"tag": ...} reference form -- the either(TagKey, list) branch of Ingredient.CODEC accepts it directly, and
        // when RecipeManagerMixin parses it again the current ops resolve the correct Named set.
        var tagKey = IngredientResolver.tagOriginOf(ingredient);
        if (tagKey != null) {
            // In 26.x the compact tag form is the bare "#<id>" string (TagKey.hashedCodec = STRING with a '#' prefix,
            // and the first either branch of Ingredient.CODEC accepts it directly)
            return new JsonPrimitive("#" + tagKey.location());
        }
        // B5: always go through Ingredient.CODEC so the JSON shape matches NF1.21.1
        // (array/object form). Removed the previous serializeTagIngredient special-case
        // that produced JsonPrimitive("#"+key) for single-tag ingredients.
        return Ingredient.CODEC.encodeStart(jsonOps,
                ingredient).getOrThrow(JsonParseException::new);
    }

//? if neoforge {
    public JsonElement serializeFluidStack(FluidStack stack) {
        return FluidStack.CODEC.encodeStart(jsonOps, stack).getOrThrow(JsonParseException::new);
    }

    public JsonElement serializeFluidIngredient(FluidIngredient ingredient) {
        return FluidIngredient.CODEC.encodeStart(jsonOps, ingredient).getOrThrow(JsonParseException::new);
    }

    public JsonElement serializeSizedFluidIngredient(SizedFluidIngredient ingredient) {
        return SizedFluidIngredient.CODEC.encodeStart(jsonOps, ingredient).getOrThrow(JsonParseException::new);
    }
//?}

    public Identifier generateRecipeId(String prefix) {
        String baseString = prefix + "_" + (recipeCounter++);

        String randomSuffix = UUID.nameUUIDFromBytes(baseString.getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "").substring(0, 8);

        Identifier id = Identifier.fromNamespaceAndPath("nekojs", prefix + "_" + randomSuffix);
        int attempt = 1;
        while (!takenIds.add(id)) {
            id = Identifier.fromNamespaceAndPath("nekojs", prefix + "_" + randomSuffix + "_" + (attempt++));
        }
        return id;
    }

    public void replaceInput(RecipeFilter filter, Ingredient match, Ingredient replacement) {
        if (match == null || replacement == null) return;
        JsonElement replacementJson = serializeIngredient(replacement);
        Set<Item> matchItems = collectItems(match);
        int replaced = 0;
        for (var entry : jsons.entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            JsonObject jsonObj = entry.getValue().getAsJsonObject();
            if (filter != null && !passFilter(entry.getKey(), jsonObj, filter)) continue;
            Set<String> inputKeys = inputKeysFor(jsonObj);
            if (replaceInputInJson(jsonObj, match, matchItems, replacementJson, false, inputKeys)) replaced++;
        }
        NekoJS.LOGGER.debug("Successfully intercepted JSON tree and replaced input ingredients in {} recipes", replaced);
    }

    @SuppressWarnings("deprecation")
    private static Set<Item> collectItems(Ingredient ingredient) {
        return ingredient.items().map(Holder::value).collect(Collectors.toSet());
    }

    private boolean replaceInputInJson(JsonElement element, Ingredient match, Set<Item> matchItems, JsonElement replacementJson, boolean inputContext, Set<String> inputKeys) {
        if (element == null || element.isJsonNull()) return false;
        if (element.isJsonArray()) {
            boolean modified = false;
            JsonArray array = element.getAsJsonArray();
            for (int i = 0; i < array.size(); i++) {
                JsonElement child = array.get(i);
                // Schema-aware: in INPUT context, try individual element matching via Codec
                // (handles partial replacement of compound ingredients like [#planks, #stones])
                if (inputContext && testSingleIngredient(child, match)) {
                    array.set(i, replacementJson.deepCopy());
                    modified = true;
                } else if (replaceInputInJson(child, match, matchItems, replacementJson, inputContext, inputKeys)) {
                    modified = true;
                }
            }
            return modified;
        }
        if (!element.isJsonObject()) return false;

        boolean modified = false;
        JsonObject object = element.getAsJsonObject();
        for (String key : object.keySet()) {
            JsonElement child = object.get(key);
            boolean childInputContext = inputContext || inputKeys.contains(key);
            if (childInputContext && testIngredientNode(child, matchItems)) {
                object.add(key, replacementJson.deepCopy());
                modified = true;
            } else if (replaceInputInJson(child, match, matchItems, replacementJson, childInputContext, inputKeys)) {
                modified = true;
            }
        }
        return modified;
    }

    /** Parse single element through Ingredient.CODEC — works for individual items in arrays. */
    // items() has no equivalent non-deprecated API (getValues().stream() does not expand custom ingredients), so it is kept on purpose
    @SuppressWarnings("deprecation")
    private boolean testSingleIngredient(JsonElement node, Ingredient match) {
        try {
            Ingredient nodeIng = Ingredient.CODEC.parse(jsonOps, node).getOrThrow();
            // For single-element matching: the node must contain the match, not be exactly equal
            return !nodeIng.isEmpty() && nodeIng.items().anyMatch(h -> match.test(new ItemStack(h)));
        } catch (Exception e) {
            return false;
        }
    }

    // items() has no equivalent non-deprecated API (getValues().stream() does not expand custom ingredients), so it is kept on purpose
    @SuppressWarnings("deprecation")
    private boolean testIngredientNode(JsonElement node, Set<Item> matchItems) {
        if (matchItems.isEmpty()) return false;
        try {
            Ingredient nodeIng = Ingredient.CODEC.parse(jsonOps, node).getOrThrow();
            // Partial match: a non-empty intersection suffices — the size-equality guard
            // was the common "tag ingredient fails because it has more items than match" trap.
            return !nodeIng.isEmpty() && nodeIng.items().anyMatch(h -> matchItems.contains(h.value()));
        } catch (Exception e) {
            return false;
        }
    }

    public void replaceOutput(RecipeFilter filter, Ingredient match, ItemStack replacement) {
        if (match == null || replacement == null) return;
        JsonElement replacementJson = serializeResult(replacement);
        int replaced = 0;
        for (var entry : jsons.entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            JsonObject jsonObj = entry.getValue().getAsJsonObject();
            if (filter != null && !passFilter(entry.getKey(), jsonObj, filter)) continue;
            Set<String> outputKeys = outputKeysFor(jsonObj);
            if (replaceOutputInJson(jsonObj, match, replacementJson, false, outputKeys)) replaced++;
        }
        NekoJS.LOGGER.debug("Successfully intercepted JSON tree and replaced outputs in {} recipes", replaced);
    }

    private boolean replaceOutputInJson(JsonElement element, Ingredient match, JsonElement replacementJson, boolean outputContext, Set<String> outputKeys) {
        if (element == null || element.isJsonNull()) return false;
        if (element.isJsonArray()) {
            boolean modified = false;
            JsonArray array = element.getAsJsonArray();
            for (int i = 0; i < array.size(); i++) {
                JsonElement child = array.get(i);
                if (outputContext && testOutputNode(child, match)) {
                    array.set(i, replacementWithCount(child, replacementJson));
                    modified = true;
                } else if (replaceOutputInJson(child, match, replacementJson, outputContext, outputKeys)) {
                    modified = true;
                }
            }
            return modified;
        }
        if (!element.isJsonObject()) return false;

        boolean modified = false;
        JsonObject object = element.getAsJsonObject();
        for (String key : object.keySet()) {
            JsonElement child = object.get(key);
            boolean childOutputContext = outputContext || outputKeys.contains(key);
            if (childOutputContext && testOutputNode(child, match)) {
                object.add(key, replacementWithCount(child, replacementJson));
                modified = true;
            } else if (replaceOutputInJson(child, match, replacementJson, childOutputContext, outputKeys)) {
                modified = true;
            }
        }
        return modified;
    }

    /**
     * Keeps the original count when the output is replaced (result.count aware).
     * When the original node is {@code {item, count: N}} and the replacement JSON is a single-item object
     * (no count), N migrates onto the replacement result so the count is not lost.
     */
    private JsonElement replacementWithCount(JsonElement original, JsonElement replacement) {
        if (!original.isJsonObject() || !replacement.isJsonObject()) {
            return replacement.deepCopy();
        }
        JsonObject originalObj = original.getAsJsonObject();
        JsonObject replacementObj = replacement.getAsJsonObject();
        if (originalObj.has("count") && !replacementObj.has("count")) {
            JsonObject merged = replacementObj.deepCopy();
            merged.add("count", originalObj.get("count").deepCopy());
            return merged;
        }
        return replacement.deepCopy();
    }

    private boolean testOutputNode(JsonElement node, Ingredient match) {
        try {
            ItemStack outputStack = ItemStack.CODEC.parse(jsonOps, node).getOrThrow();
            return !outputStack.isEmpty() && match.test(outputStack);
        } catch (Exception e) {
            if (node.isJsonPrimitive() && node.getAsJsonPrimitive().isString()) {
                Identifier id = Identifier.tryParse(node.getAsString());
                return id != null && testOutputId(id, match);
            }
            return false;
        }
    }

    // items() has no equivalent non-deprecated API (getValues().stream() does not expand custom ingredients), so it is kept on purpose
    @SuppressWarnings("deprecation")
    private boolean testOutputId(Identifier id, Ingredient match) {
        return match.items().anyMatch(holder -> BuiltInRegistries.ITEM.getKey(holder.value()).equals(id));
    }

    /// Names that mark an input slot for the given recipe: the conservative hardcoded fallback
    /// (classic ingredient slots) plus any schema field tagged `role=INPUT` (both field name and
    /// leaf JSON path key) for this recipe type.
    Set<String> inputKeysFor(JsonObject json) {
        RecipeTypeDefinition def = definitionOf(json);
        if (def == null) return DEFAULT_INPUT_KEYS;
        Set<String> keys = null;
        for (RecipeFieldDefinition field : def.fields().values()) {
            if (field.role() == RecipeFieldRole.INPUT) {
                if (keys == null) keys = new HashSet<>(DEFAULT_INPUT_KEYS);
                addFieldKey(keys, field);
            }
        }
        return keys == null ? DEFAULT_INPUT_KEYS : keys;
    }

    Set<String> outputKeysFor(JsonObject json) {
        RecipeTypeDefinition def = definitionOf(json);
        if (def == null) return DEFAULT_OUTPUT_KEYS;
        Set<String> keys = null;
        for (RecipeFieldDefinition field : def.fields().values()) {
            if (field.role() == RecipeFieldRole.OUTPUT) {
                if (keys == null) keys = new HashSet<>(DEFAULT_OUTPUT_KEYS);
                addFieldKey(keys, field);
            }
        }
        return keys == null ? DEFAULT_OUTPUT_KEYS : keys;
    }

    private static void addFieldKey(Set<String> keys, RecipeFieldDefinition field) {
        keys.add(field.name());
        String path = field.path();
        if (path != null && !path.isBlank()) {
            int dot = path.lastIndexOf('.');
            keys.add(dot >= 0 ? path.substring(dot + 1) : path);
        }
    }

    private static Map<String, RecipeTypeDefinition> indexByType(RecipeTypeDefinitionRegistry registry) {
        Map<String, RecipeTypeDefinition> index = new HashMap<>();
        for (String namespace : registry.namespaces()) {
            for (String name : registry.types(namespace)) {
                RecipeTypeDefinition def = registry.get(namespace, name);
                if (def != null && def.type() != null) {
                    index.putIfAbsent(def.type(), def);
                }
            }
        }
        return index;
    }

    private RecipeTypeDefinition definitionOf(JsonObject json) {
        if (json == null || !json.has("type") || !json.get("type").isJsonPrimitive()) return null;
        String type = json.get("type").getAsString();
        int colon = type.indexOf(':');
        if (colon > 0) {
            RecipeTypeDefinition direct = recipeTypeDefinitions.get(type.substring(0, colon), type.substring(colon + 1));
            if (direct != null) return direct;
        }
        return recipeTypeByType.get(type);
    }

    public void remove(RecipeFilter filter) {
        if (filter == null) return;
        int before = jsons.size();
        InlineRecipeStageRegistry.current().runBatch(() -> jsons.entrySet().removeIf(entry -> {
            if (!entry.getValue().isJsonObject()) return false;
            boolean remove = passFilter(entry.getKey(), entry.getValue().getAsJsonObject(), filter);
            if (remove) {
                contexts.remove(entry.getKey());
                InlineRecipeStageRegistry.current().remove(
                        NekoId.resource(entry.getKey().getNamespace(), entry.getKey().getPath()));
            }
            return remove;
        }));
        NekoJS.LOGGER.debug("Removed {} recipes matching the filter", before - jsons.size());
    }

    @Doc("Gates all recipes matching the given filter behind a player progression stage without modifying recipe JSON.")
    @Param(name = "filter", value = "recipe filter object, recipe id, regex, array, or predicate")
    @Param(name = "stage", value = "required non-blank stage name")
    @Return("the number of matched recipes gated")
    public int stage(RecipeFilter filter, String stage) {
        return stage(filter, stage, "player");
    }

    @Doc("Gates all recipes matching the given filter behind a progression stage in the specified evaluation scope without modifying recipe JSON.")
    @Param(name = "filter", value = "recipe filter object, recipe id, regex, array, or predicate")
    @Param(name = "stage", value = "required non-blank stage name")
    @Param(name = "scope", value = "stage evaluation scope ('player', 'server', 'either', or 'both')")
    @Return("the number of matched recipes gated")
    public int stage(RecipeFilter filter, String stage, String scope) {
        if (stage == null || stage.isBlank()) {
            throw new IllegalArgumentException("[NEKO-4070] Recipe stage must not be blank");
        }
        StageScope parsedScope = StageScope.fromString(scope);
        if (parsedScope == null) {
            throw new IllegalArgumentException("[NEKO-4070] Unknown recipe stage scope: " + scope);
        }
        if (filter == null) {
            return 0;
        }
        String trimmedStage = stage.trim();
        List<NekoId> matchedIds = new ArrayList<>();
        for (Map.Entry<Identifier, JsonElement> entry : jsons.entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            if (passFilter(entry.getKey(), entry.getValue().getAsJsonObject(), filter)) {
                Identifier id = entry.getKey();
                matchedIds.add(NekoId.resource(id.getNamespace(), id.getPath()));
            }
        }
        if (!matchedIds.isEmpty()) {
            InlineRecipeStageRegistry.current().runBatch(() -> {
                for (NekoId recipeId : matchedIds) {
                    InlineRecipeStageRegistry.current().put(recipeId, trimmedStage, parsedScope);
                }
            });
        }
        return matchedIds.size();
    }

    public String dump(RecipeFilter filter) {
        List<RecipeEntryJS> recipes = filter == null ? all() : find(filter);
        JsonObject dump = new JsonObject();
        for (RecipeEntryJS recipe : recipes) {
            dump.add(recipe.id(), recipe.json().deepCopy());
        }
        return dump.toString();
    }

    public String dump() {
        return dump(null);
    }

    public void print(RecipeFilter filter) {
        List<RecipeEntryJS> recipes = filter == null ? all() : find(filter);
        for (RecipeEntryJS recipe : recipes) {
            NekoJS.LOGGER.info("Recipe dump {}: {}", recipe.id(), recipe.json());
        }
    }

    public void print() {
        print(null);
    }

    public List<RecipeEntryJS> all() {
        List<RecipeEntryJS> recipes = new ArrayList<>();
        for (Map.Entry<Identifier, JsonElement> entry : jsons.entrySet()) {
            if (entry.getValue().isJsonObject()) {
                recipes.add(new RecipeEntryJS(this, entry.getKey(), entry.getValue().getAsJsonObject()));
            }
        }
        return recipes;
    }

    public RecipeEntryJS get(String id) {
        Identifier parsedId = RecipeJsonBuilder.parseId(id);
        if (parsedId == null) return null;
        JsonElement json = jsons.get(parsedId);
        if (json == null || !json.isJsonObject()) return null;
        return new RecipeEntryJS(this, parsedId, json.getAsJsonObject());
    }

    public int count() {
        return jsons.size();
    }

    public int count(RecipeFilter filter) {
        if (filter == null) return 0;
        int matched = 0;
        for (Map.Entry<Identifier, JsonElement> entry : jsons.entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            if (passFilter(entry.getKey(), entry.getValue().getAsJsonObject(), filter)) {
                matched++;
            }
        }
        return matched;
    }

    public boolean exists(String id) {
        Identifier parsedId = RecipeJsonBuilder.parseId(id);
        return parsedId != null && jsons.containsKey(parsedId);
    }

    public boolean exists(RecipeFilter filter) {
        if (filter == null) return false;
        for (Map.Entry<Identifier, JsonElement> entry : jsons.entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            if (passFilter(entry.getKey(), entry.getValue().getAsJsonObject(), filter)) {
                return true;
            }
        }
        return false;
    }

    public List<RecipeEntryJS> find(RecipeFilter filter) {
        List<RecipeEntryJS> recipes = new ArrayList<>();
        if (filter == null) return recipes;
        for (Map.Entry<Identifier, JsonElement> entry : jsons.entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            JsonObject json = entry.getValue().getAsJsonObject();
            if (passFilter(entry.getKey(), json, filter)) {
                recipes.add(new RecipeEntryJS(this, entry.getKey(), json));
            }
        }
        return recipes;
    }

    public void forEach(RecipeFilter filter, Consumer<RecipeEntryJS> callback) {
        for (RecipeEntryJS recipe : find(filter)) {
            callback.accept(recipe);
        }
    }

    public void modify(RecipeFilter filter, Consumer<RecipeEntryJS> callback) {
        forEach(filter, callback);
    }

    public void forEach(Consumer<RecipeEntryJS> callback) {
        for (RecipeEntryJS recipe : all()) {
            callback.accept(recipe);
        }
    }

    private boolean passFilter(Identifier id, JsonObject jsonObj, RecipeFilter filter) {
        Boolean fast = filter.testRaw(id, jsonObj);
        if (fast != null) {
            return fast;
        }
        Recipe<?> recipe;
        try {
//? if >=26.3 {
/*            recipe = Recipe.DIRECT_CODEC.parse(jsonOps, jsonObj).getOrThrow();
*///?} else {
            recipe = Recipe.CODEC.parse(jsonOps, jsonObj).getOrThrow();
//?}
        } catch (Exception invalidRecipe) {
            return false;
        }
        // A callback failure is not a non-match; let the owning script report it.
        ResourceKey<Recipe<?>> recipeKey = ResourceKey.create(Registries.RECIPE, id);
        return filter.test(new RecipeHolder<>(recipeKey, recipe), registries);
    }

    public void validateRecipe(Identifier id, JsonObject json) {
        try {
//? if >=26.3 {
/*            Recipe.DIRECT_CODEC.parse(jsonOps, json).getOrThrow(JsonParseException::new);
*///?} else {
            Recipe.CODEC.parse(jsonOps, json).getOrThrow(JsonParseException::new);
//?}
        } catch (Exception e) {
            throw new IllegalArgumentException(formatRecipeError("Invalid recipe", id, json, e), e);
        }
    }

    public String formatRecipeError(String prefix, Identifier id, JsonObject json, Exception e) {
        return prefix + " (" + describeRecipe(id, json) + "): " + e.getMessage() + "\nJSON: " + json;
    }

    public RecipeJsonBuilder custom(String type, RecipeJsonValue value) {
        JsonObject recipeJson = requireJsonObject(value, "Custom recipe JSON");
        recipeJson.addProperty("type", type);
        return custom(recipeJson);
    }

    public RecipeJsonBuilder custom(RecipeJsonValue value) {
        return custom(requireJsonObject(value, "Custom recipe JSON"));
    }

    public RecipeJsonBuilder custom(JsonObject recipeJson) {
        if (recipeJson == null || !recipeJson.has("type") || !recipeJson.get("type").isJsonPrimitive()) {
            NekoJS.LOGGER.debug("Failed to register custom recipe: missing required 'type' field!");
            return null;
        }
        return new RecipeJsonBuilder(this, recipeJson, "custom");
    }

    public RecipeJsonBuilder shaped(ItemStack result, List<String> pattern, Map<String, Ingredient> keys) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "minecraft:crafting_shaped");
        JsonArray patternArray = new JsonArray();
        for (String row : pattern) patternArray.add(row);
        json.add("pattern", patternArray);
        JsonObject keyObj = new JsonObject();
        for (Map.Entry<String, Ingredient> entry : keys.entrySet()) {
            keyObj.add(entry.getKey(), serializeIngredient(entry.getValue()));
        }
        json.add("key", keyObj);
        json.add("result", serializeResult(result));
        return new RecipeJsonBuilder(this, json, "shaped");
    }

    private JsonObject requireJsonObject(RecipeJsonValue value, String name) {
        JsonElement json = RecipeJsonValueConverter.toJson(this, value);
        if (!json.isJsonObject()) {
            throw new IllegalArgumentException(name + " must be an object");
        }
        return json.getAsJsonObject();
    }

    public RecipeJsonBuilder shapeless(ItemStack result, List<Ingredient> ingredients) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "minecraft:crafting_shapeless");
        JsonArray ingredientsArray = new JsonArray();
        if (ingredients != null) for (Ingredient ing : ingredients) ingredientsArray.add(serializeIngredient(ing));
        json.add("ingredients", ingredientsArray);
        json.add("result", serializeResult(result));
        return new RecipeJsonBuilder(this, json, "shapeless");
    }

    private RecipeJsonBuilder createCookingRecipe(String type, ItemStack result, Ingredient ingredient, float xp, int cookTime, String prefix) {
        JsonObject json = new JsonObject();
        json.addProperty("type", type);
        json.add("ingredient", serializeIngredient(ingredient));
        json.add("result", serializeResult(result));
        json.addProperty("experience", xp);
        json.addProperty("cookingtime", cookTime);
        return new RecipeJsonBuilder(this, json, prefix);
    }

    public RecipeJsonBuilder smelting(ItemStack result, Ingredient ingredient) {
        return createCookingRecipe("minecraft:smelting", result, ingredient, 0.1f, 200, "smelting");
    }

    public RecipeJsonBuilder smelting(ItemStack result, Ingredient ingredient, float xp, int cookTime) {
        return createCookingRecipe("minecraft:smelting", result, ingredient, xp, cookTime, "smelting");
    }

    public RecipeJsonBuilder blasting(ItemStack result, Ingredient ingredient) {
        return createCookingRecipe("minecraft:blasting", result, ingredient, 0.1f, 100, "blasting");
    }

    public RecipeJsonBuilder blasting(ItemStack result, Ingredient ingredient, float xp, int cookTime) {
        return createCookingRecipe("minecraft:blasting", result, ingredient, xp, cookTime, "blasting");
    }

    public RecipeJsonBuilder smoking(ItemStack result, Ingredient ingredient) {
        return createCookingRecipe("minecraft:smoking", result, ingredient, 0.1f, 100, "smoking");
    }

    public RecipeJsonBuilder campfireCooking(ItemStack result, Ingredient ingredient) {
        return createCookingRecipe("minecraft:campfire_cooking", result, ingredient, 0.1f, 600, "campfire");
    }

    public static String getRecipeOutputId(Recipe<?> recipe) {
        if (recipe instanceof ShapedRecipe shaped) return getIdFromTemplate(shaped.result);
        if (recipe instanceof ShapelessRecipe shapeless) return getIdFromTemplate(shapeless.result);
        if (recipe instanceof SingleItemRecipe single) return getIdFromTemplate(single.result());
        if (recipe instanceof AbstractCookingRecipe cooking) return getIdFromTemplate(cooking.result);
        ItemStack displayed = staticDisplayResult(recipe);
        return displayed.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(displayed.getItem()).toString();
    }

    private static String getIdFromTemplate(ItemStackTemplate template) {
        return BuiltInRegistries.ITEM.getKey(template.item().value()).toString();
    }

    public static List<Ingredient> getIngredients(Recipe<?> recipe) {
        if (recipe instanceof ShapedRecipe shaped)
            return shaped.getIngredients().stream().flatMap(Optional::stream).collect(Collectors.toList());
        if (recipe instanceof ShapelessRecipe shapeless) return shapeless.ingredients;
        if (recipe instanceof SingleItemRecipe single) return List.of(single.input());
        if (recipe instanceof AbstractCookingRecipe cooking) return List.of(cooking.input());
        return List.of();
    }

    // ---- Version-neutral static helpers, so shared code such as RecipeFilter can call them without guards;
    // ---- the 1.21.1 twin file has a matching implementation (with 1.21.1 class names) and neutral signatures.

    /** Bridge for the 1.21.1 two-argument shape: in 26.x the output id is read straight from the recipe result template, so registries take no part in it. */
    public static String getRecipeOutputId(Recipe<?> recipe, HolderLookup.Provider registries) {
        return getRecipeOutputId(recipe);
    }

    /** Resolves the same vanilla result shapes without discarding their components. */
    public static ItemStack getRecipeOutputStack(Recipe<?> recipe, HolderLookup.Provider registries) {
        if (recipe instanceof ShapedRecipe shaped) return shaped.result.create();
        if (recipe instanceof ShapelessRecipe shapeless) return shapeless.result.create();
        if (recipe instanceof SingleItemRecipe single) return single.result().create();
        if (recipe instanceof AbstractCookingRecipe cooking) return cooking.result.create();
        return staticDisplayResult(recipe);
    }

    private static ItemStack staticDisplayResult(Recipe<?> recipe) {
        ItemStack output = ItemStack.EMPTY;
        for (var display : recipe.display()) {
            ItemStack next = staticDisplayResult(display.result());
            if (next.isEmpty() || (!output.isEmpty() && !ItemStack.isSameItem(output, next))) return ItemStack.EMPTY;
            output = next;
        }
        return output;
    }

    private static ItemStack staticDisplayResult(SlotDisplay display) {
        return switch (display) {
            case SlotDisplay.ItemStackSlotDisplay stack -> stack.stack().create();
            case SlotDisplay.ItemSlotDisplay item -> new ItemStack(item.item());
            case SlotDisplay.WithRemainder remainder -> staticDisplayResult(remainder.input());
            default -> ItemStack.EMPTY;
        };
    }

    /** Enumerates native ingredient representatives for overlap checks. */
    public static List<ItemStack> getIngredientStacks(Ingredient ingredient) {
        return ingredient.items().map(ItemStack::new).toList();
    }

    /** Neutral accessor for a recipe id: 26.x RecipeId needs .identifier() to unwrap, while 1.21.1's holder.id() is the id itself. */
    public static Identifier recipeHolderId(RecipeHolder<?> holder) {
        return holder.id().identifier();
    }

    /** Neutral accessor for a recipe group: group() in 26.x, getGroup() in 1.21.1. */
    public static String recipeGroup(Recipe<?> recipe) {
        return recipe.group();
    }

    /** Whether a single ingredient hits the tag/id filter: in 26.x an ingredient holds a HolderSet internally (isCustom / values / acceptsItem). */
    public static boolean ingredientMatches(Ingredient ingredient, @Nullable TagKey<Item> tagKey,
                                            @Nullable Identifier itemID, HolderLookup.Provider registries) {
        var itemRegistry = registries.lookupOrThrow(Registries.ITEM);
        if (tagKey != null) {
            boolean matches = ingredient.values.unwrap().map(
                    key -> key.equals(tagKey),
                    list -> {
                        for (var h : list) {
                            if (h.is(tagKey)) return true;
                        }
                        return false;
                    }
            );
            if (matches) return true;
        }
        else if (itemID != null) {
//? if neoforge {
            if (!ingredient.isCustom()) {
                if (isItemInHolderSet(ingredient.values, itemID, itemRegistry)) return true;
            } else {
                var itemHolder = itemRegistry.get(ResourceKey.create(Registries.ITEM, itemID));
                if (itemHolder.isPresent()) {
                    try {
                        if (ingredient.acceptsItem(itemHolder.get())) return true;
                    } catch (Exception ignored) {
                        NekoJS.LOGGER.debug("RecipeFilter.ByInput: ingredient.acceptsItem check failed for " + itemID, ignored);
                    }
                }
            }
//?} else {
/*            // fabric has no custom ingredient (isCustom is a NeoForge patch): everything goes through the values check
            if (isItemInHolderSet(ingredient.values, itemID, itemRegistry)) return true;
*///?}
        }
        return false;
    }

    private static boolean isItemInHolderSet(HolderSet<Item> set, Identifier targetId, HolderLookup.RegistryLookup<Item> registry) {
        return set.unwrap().map(
                key -> {
                    var targetHolder = registry.get(ResourceKey.create(Registries.ITEM, targetId));
                    return targetHolder.isPresent() && targetHolder.get().is(key);
                },
                list -> {
                    for (var h : list) {
                        if (BuiltInRegistries.ITEM.getKey(h.value()).equals(targetId)) return true;
                    }
                    return false;
                }
        );
    }

    public RecipeRegistryProxy getRecipes() {
        RecipeRegistryProxy proxy = recipesProxy;
        if (proxy == null) {
            proxy = new RecipeRegistryProxy(this);
            recipesProxy = proxy;
        }
        return proxy;
    }

    /// Moves an inline recipe stage gate when a builder rekeys its recipe ID.
    @HideFromJS
    public void rekeyInlineStage(Identifier oldId, Identifier newId) {
        if (oldId != null && newId != null) {
            InlineRecipeStageRegistry.current().rekey(
                    NekoId.resource(oldId.getNamespace(), oldId.getPath()),
                    NekoId.resource(newId.getNamespace(), newId.getPath()));
        }
    }

    /// Assigns an inline recipe stage gate to a recipe ID.
    @HideFromJS
    public void assignInlineStage(Identifier recipeId, String stage, StageScope scope) {
        InlineRecipeStageRegistry.current().put(
                NekoId.resource(recipeId.getNamespace(), recipeId.getPath()),
                stage,
                scope);
    }

    public RecipeJsonBuilder builder(String type) {
        String prefix = type.contains(":") ? type.split(":")[1] : "custom";
        return new RecipeJsonBuilder(this, type, prefix);
    }
}
