// 1.21.1 implementation, paired with the 26.x file of the same name under the version tree's src/.
// The content is that file as evaluated on this node. Keep this file in sync when the 26.x side
// changes behavior.
// Exempt from the version guard: this is a general registry rewrite target, and recipe read/write
// shapes differ heavily between the two eras.
package com.tkisor.nekojs.wrapper.event.server;

import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.annotation.CalledByDynamicCode;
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
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.FluidIngredient;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;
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
 * Recipe JSON is stored in a {@code Map<ResourceLocation, JsonElement>} and
 * modifications happen in-place. The mixin {@code RecipeManagerMixin} reads
 * modified JSON during the final CODEC parse phase.
 */
@CalledByDynamicCode
public class RecipeEventJS implements RecipeLifecycleContext {

    private final Map<ResourceLocation, JsonElement> jsons;
    private final Map<ResourceLocation, RecipeCreationContext> contexts = new HashMap<>();
    private final HolderLookup.Provider registries;
    private final RecipeTypeDefinitionRegistry baseRecipeTypeDefinitions;
    private final Map<String, RecipeTypeDefinition> scriptRecipeDefinitions = new LinkedHashMap<>();
    private RecipeTypeDefinitionRegistry scriptRecipeTypeDefinitions = RecipeTypeDefinitionRegistry.EMPTY;
    private RecipeTypeDefinitionRegistry recipeTypeDefinitions;
    private int recipeCounter = 0;
    private final Deque<Runnable> beforeEncode = new ArrayDeque<>();
    private boolean preparingRecipes;

    private final Set<ResourceLocation> takenIds = new HashSet<>();
    // Lazily created by getRecipes(): constructing the proxy in a constructor or field
    // initializer would hand a partially initialized `this` to another object (this-escape).
    private volatile RecipeRegistryProxy recipesProxy;

    public RecipeEventJS(Map<ResourceLocation, JsonElement> originalJsons, HolderLookup.Provider registries) {
        this(originalJsons, registries, RecipeTypeDefinitionRegistry.EMPTY);
    }

    public RecipeEventJS(Map<ResourceLocation, JsonElement> originalJsons, HolderLookup.Provider registries, RecipeTypeDefinitionRegistry recipeTypeDefinitions) {
        // Inline recipe stage gates are pure script state rebuilt on each recipe reload;
        // clearing on event construction drops stale script gates across reloads and isolated tests.
        InlineRecipeStageRegistry.current().clear();
        this.jsons = new HashMap<>();
        // Script edits must not mutate the datapack baseline reused by later applications.
        originalJsons.forEach((id, json) -> this.jsons.put(id, json == null ? null : json.deepCopy()));
        // ids already present in the wrapped datapack JSON map must be treated as taken,
        // otherwise generateRecipeId can silently return an existing recipe id and
        // RecipeJsonBuilder would overwrite that recipe.
        this.takenIds.addAll(jsons.keySet());
        this.registries = registries;
        this.baseRecipeTypeDefinitions = recipeTypeDefinitions == null ? RecipeTypeDefinitionRegistry.EMPTY : recipeTypeDefinitions;
        this.recipeTypeDefinitions = this.baseRecipeTypeDefinitions;
    }

    public Map<ResourceLocation, JsonElement> getFinalJsons() { return this.jsons; }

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
    public RecipeBuilderSession builderSession(Supplier<ResourceLocation> currentId, JsonObject json) {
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
        return jsons.keySet().stream().map(ResourceLocation::toString).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Override
    public String getJson(String id) {
        ResourceLocation parsedId = RecipeJsonBuilder.parseId(id);
        if (parsedId == null) return null;
        JsonElement json = jsons.get(parsedId);
        return json == null ? null : json.toString();
    }

    @Override
    public void setJson(String id, String json) {
        ResourceLocation parsedId = RecipeJsonBuilder.parseId(id);
        if (parsedId == null) {
            throw new IllegalArgumentException("Invalid recipe id: " + id);
        }
        jsons.put(parsedId, JsonParser.parseString(json));
        contexts.remove(parsedId);
    }

    @Override
    public void removeById(String id) {
        ResourceLocation parsedId = RecipeJsonBuilder.parseId(id);
        if (parsedId == null) return;
        jsons.remove(parsedId);
        contexts.remove(parsedId);
        InlineRecipeStageRegistry.current().remove(NekoId.resource(parsedId.getNamespace(), parsedId.getPath()));
    }

    public void setRecipeContext(ResourceLocation id, RecipeCreationContext context) {
        if (id != null && context != null) contexts.put(id, context);
    }

    public RecipeCreationContext getRecipeContext(ResourceLocation id) {
        return contexts.get(id);
    }

    public void removeRecipeContext(ResourceLocation id) {
        contexts.remove(id);
    }

    public String describeRecipe(ResourceLocation id, JsonObject json) {
        RecipeCreationContext context = contexts.get(id);
        if (context != null) return context.describe(id.toString());
        String type = json != null && json.has("type") && json.get("type").isJsonPrimitive() ? json.get("type").getAsString() : "unknown";
        return "id=" + id + ", type=" + type + ", api=datapack, prefix=existing";
    }

    public JsonElement serializeResult(ItemStack stack) {
        return ItemStack.CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), stack).getOrThrow(JsonParseException::new);
    }

    public JsonElement serializeIngredient(Ingredient ingredient) {
        if (ingredient == null || ingredient.isEmpty()) return new JsonArray();
        // A #tag ingredient cannot go through Ingredient.CODEC encode: the creating side (the
        // BuiltInRegistries owner) and the serializing side (the RegistryOps of the current data pack
        // load) wrap different instances, so HolderSetCodec's owner check always rejects it ("is not
        // valid in current registry set"). Write the vanilla {"tag": ...} reference form instead:
        // Ingredient.CODEC's either(TagKey, list) branch accepts it directly, and when
        // RecipeManagerMixin parses it again the current ops resolve the correct named set.
        return Ingredient.CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), ingredient).getOrThrow(JsonParseException::new);
    }

    public JsonElement serializeFluidStack(FluidStack stack) {
        return FluidStack.CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), stack).getOrThrow(JsonParseException::new);
    }

    public JsonElement serializeFluidIngredient(FluidIngredient ingredient) {
        return FluidIngredient.CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), ingredient).getOrThrow(JsonParseException::new);
    }

    public JsonElement serializeSizedFluidIngredient(SizedFluidIngredient ingredient) {
        return SizedFluidIngredient.NESTED_CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), ingredient).getOrThrow(JsonParseException::new);
    }

    public ResourceLocation generateRecipeId(String prefix) {
        String baseString = prefix + "_" + (recipeCounter++);

        String randomSuffix = UUID.nameUUIDFromBytes(baseString.getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "").substring(0, 8);

        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("nekojs", prefix + "_" + randomSuffix);
        int attempt = 1;
        while (!takenIds.add(id)) {
            id = ResourceLocation.fromNamespaceAndPath("nekojs", prefix + "_" + randomSuffix + "_" + (attempt++));
        }
        return id;
    }

    public void replaceInput(RecipeFilter filter, Ingredient match, Ingredient replacement) {
        if (match == null || replacement == null) return;
        JsonElement replacementJson = serializeIngredient(replacement);
        int replaced = 0;
        for (Map.Entry<ResourceLocation, JsonElement> entry : jsons.entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            JsonObject jsonObj = entry.getValue().getAsJsonObject();
            if (filter != null && !passFilter(entry.getKey(), jsonObj, filter)) continue;
            Set<String> inputKeys = inputKeysFor(jsonObj);
            if (replaceInputInJson(jsonObj, match, replacementJson, false, inputKeys)) replaced++;
        }
        NekoJS.LOGGER.debug("Successfully intercepted JSON tree and replaced input ingredients in {} recipes", replaced);
    }

    private boolean replaceInputInJson(JsonElement element, Ingredient match, JsonElement replacementJson, boolean inputContext, Set<String> inputKeys) {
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
                } else if (replaceInputInJson(child, match, replacementJson, inputContext, inputKeys)) {
                    modified = true;
                }
            }
            return modified;
        }
        if (!element.isJsonObject()) return false;

        boolean modified = false;
        JsonObject object = element.getAsJsonObject();
        for (String key : new ArrayList<>(object.keySet())) {
            JsonElement child = object.get(key);
            boolean childInputContext = inputContext || inputKeys.contains(key);
            if (childInputContext && testIngredientNode(child, match)) {
                object.add(key, replacementJson.deepCopy());
                modified = true;
            } else if (replaceInputInJson(child, match, replacementJson, childInputContext, inputKeys)) {
                modified = true;
            }
        }
        return modified;
    }

    /** Parse single element through Ingredient.CODEC — works for individual items in arrays. */
    // items() has no equivalent non-deprecated API: getValues().stream() does not expand
    // custom ingredients. Kept on purpose.
    private boolean testSingleIngredient(JsonElement node, Ingredient match) {
        try {
            Ingredient nodeIng = Ingredient.CODEC.parse(registries.createSerializationContext(JsonOps.INSTANCE), node).getOrThrow();
            // For single-element matching: the node must contain the match, not be exactly equal
            return !nodeIng.isEmpty() && java.util.Arrays.stream(nodeIng.getItems()).anyMatch(h -> match.test(h));
        } catch (Exception e) {
            return false;
        }
    }

    // items() has no equivalent non-deprecated API: getValues().stream() does not expand
    // custom ingredients. Kept on purpose.
    private boolean testIngredientNode(JsonElement node, Ingredient match) {
        try {
            Ingredient nodeIng = Ingredient.CODEC.parse(registries.createSerializationContext(JsonOps.INSTANCE), node).getOrThrow();
            List<String> nodeItems = Arrays.stream(nodeIng.getItems()).map(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).toString()).toList();
            List<String> matchItems = Arrays.stream(match.getItems()).map(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).toString()).toList();
            // Partial match: a non-empty intersection is enough. Requiring equal sizes was the usual
            // trap where a tag ingredient failed because it holds more items than the match.
            return !nodeItems.isEmpty() && !matchItems.isEmpty() && nodeItems.stream().anyMatch(matchItems::contains);
        } catch (Exception e) {
            return false;
        }
    }

    public void replaceOutput(RecipeFilter filter, Ingredient match, ItemStack replacement) {
        if (match == null || replacement == null) return;
        JsonElement replacementJson = serializeResult(replacement);
        int replaced = 0;
        for (Map.Entry<ResourceLocation, JsonElement> entry : jsons.entrySet()) {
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
        for (String key : new ArrayList<>(object.keySet())) {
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
     * Replaces the output while keeping the original count. When the original node is
     * {@code {item, count: N}} and the replacement JSON is a single item object without a count,
     * N is carried over to the replacement so the amount is not lost.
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
            ItemStack outputStack = ItemStack.CODEC.parse(registries.createSerializationContext(JsonOps.INSTANCE), node).getOrThrow();
            return !outputStack.isEmpty() && match.test(outputStack);
        } catch (Exception e) {
            if (node.isJsonPrimitive() && node.getAsJsonPrimitive().isString()) {
                ResourceLocation id = ResourceLocation.tryParse(node.getAsString());
                return id != null && testOutputId(id, match);
            }
            return false;
        }
    }

    // items() has no equivalent non-deprecated API: getValues().stream() does not expand
    // custom ingredients. Kept on purpose.
    private boolean testOutputId(ResourceLocation id, Ingredient match) {
        return Arrays.stream(match.getItems()).anyMatch(stack -> BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(id));
    }

    /// Names that mark an input slot for the given recipe: the conservative hardcoded fallback
    /// (classic ingredient slots) plus any schema field tagged `role=INPUT` (both field name and
    /// leaf JSON path key) for this recipe type.
    Set<String> inputKeysFor(JsonObject json) {
        Set<String> keys = new HashSet<>();
        keys.add("ingredient");
        keys.add("ingredients");
        keys.add("input");
        keys.add("inputs");
        keys.add("key");
        RecipeTypeDefinition def = definitionOf(json);
        if (def != null) {
            for (RecipeFieldDefinition field : def.fields().values()) {
                if (field.role() == RecipeFieldRole.INPUT) addFieldKey(keys, field);
            }
        }
        return keys;
    }

    Set<String> outputKeysFor(JsonObject json) {
        Set<String> keys = new HashSet<>();
        keys.add("result");
        keys.add("results");
        keys.add("output");
        keys.add("outputs");
        RecipeTypeDefinition def = definitionOf(json);
        if (def != null) {
            for (RecipeFieldDefinition field : def.fields().values()) {
                if (field.role() == RecipeFieldRole.OUTPUT) addFieldKey(keys, field);
            }
        }
        return keys;
    }

    private static void addFieldKey(Set<String> keys, RecipeFieldDefinition field) {
        keys.add(field.name());
        String path = field.path();
        if (path != null && !path.isBlank()) {
            int dot = path.lastIndexOf('.');
            keys.add(dot >= 0 ? path.substring(dot + 1) : path);
        }
    }

    private RecipeTypeDefinition definitionOf(JsonObject json) {
        if (json == null || !json.has("type") || !json.get("type").isJsonPrimitive()) return null;
        String type = json.get("type").getAsString();
        int colon = type.indexOf(':');
        if (colon > 0) {
            RecipeTypeDefinition direct = recipeTypeDefinitions.get(type.substring(0, colon), type.substring(colon + 1));
            if (direct != null) return direct;
        }
        for (String namespace : recipeTypeDefinitions.namespaces()) {
            for (String name : recipeTypeDefinitions.types(namespace)) {
                RecipeTypeDefinition candidate = recipeTypeDefinitions.get(namespace, name);
                if (candidate != null && type.equals(candidate.type())) {
                    return candidate;
                }
            }
        }
        return null;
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
        for (Map.Entry<ResourceLocation, JsonElement> entry : jsons.entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            if (passFilter(entry.getKey(), entry.getValue().getAsJsonObject(), filter)) {
                ResourceLocation id = entry.getKey();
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
        for (Map.Entry<ResourceLocation, JsonElement> entry : jsons.entrySet()) {
            if (entry.getValue().isJsonObject()) {
                recipes.add(new RecipeEntryJS(this, entry.getKey(), entry.getValue().getAsJsonObject()));
            }
        }
        return recipes;
    }

    public RecipeEntryJS get(String id) {
        ResourceLocation parsedId = RecipeJsonBuilder.parseId(id);
        if (parsedId == null) return null;
        JsonElement json = jsons.get(parsedId);
        if (json == null || !json.isJsonObject()) return null;
        return new RecipeEntryJS(this, parsedId, json.getAsJsonObject());
    }

    public int count() {
        return jsons.size();
    }

    public int count(RecipeFilter filter) {
        return find(filter).size();
    }

    public boolean exists(String id) {
        ResourceLocation parsedId = RecipeJsonBuilder.parseId(id);
        return parsedId != null && jsons.containsKey(parsedId);
    }

    public boolean exists(RecipeFilter filter) {
        return !find(filter).isEmpty();
    }

    public List<RecipeEntryJS> find(RecipeFilter filter) {
        List<RecipeEntryJS> recipes = new ArrayList<>();
        if (filter == null) return recipes;
        for (Map.Entry<ResourceLocation, JsonElement> entry : jsons.entrySet()) {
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

    private boolean passFilter(ResourceLocation id, JsonObject jsonObj, RecipeFilter filter) {
        Recipe<?> recipe;
        try {
            recipe = Recipe.CODEC.parse(registries.createSerializationContext(JsonOps.INSTANCE), jsonObj).getOrThrow();
        } catch (Exception invalidRecipe) {
            return false;
        }
        // A callback failure is not a non-match; let the owning script report it.
        return filter.test(new RecipeHolder<>(id, recipe), registries);
    }

    public void validateRecipe(ResourceLocation id, JsonObject json) {
        try {
            Recipe.CODEC.parse(registries.createSerializationContext(JsonOps.INSTANCE), json).getOrThrow(JsonParseException::new);
        } catch (Exception e) {
            throw new IllegalArgumentException(formatRecipeError("Invalid recipe", id, json, e), e);
        }
    }

    public String formatRecipeError(String prefix, ResourceLocation id, JsonObject json, Exception e) {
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

    public static String getRecipeOutputId(Recipe<?> recipe, HolderLookup.Provider registries) {
        if (recipe instanceof ShapedRecipe shaped) return BuiltInRegistries.ITEM.getKey(shaped.getResultItem(registries).getItem()).toString();
        if (recipe instanceof ShapelessRecipe shapeless) return BuiltInRegistries.ITEM.getKey(shapeless.getResultItem(registries).getItem()).toString();
        if (recipe instanceof SingleItemRecipe single) return BuiltInRegistries.ITEM.getKey(single.getResultItem(registries).getItem()).toString();
        if (recipe instanceof AbstractCookingRecipe cooking) return BuiltInRegistries.ITEM.getKey(cooking.getResultItem(registries).getItem()).toString();
        return null;
    }


    public static List<Ingredient> getIngredients(Recipe<?> recipe) {
        return recipe.getIngredients();
    }

    /** Reads the native result stack, including its components. */
    public static ItemStack getRecipeOutputStack(Recipe<?> recipe, HolderLookup.Provider registries) {
        return recipe.getResultItem(registries);
    }

    /** Enumerates native ingredient representatives for overlap checks. */
    public static List<ItemStack> getIngredientStacks(Ingredient ingredient) {
        return java.util.Arrays.asList(ingredient.getItems());
    }

    // ---- Version-neutral static helpers. They match the methods of the same name in the shared
    // 26.x tree, so RecipeFilter can call them without version guards. ----

    /** Version-neutral accessor for a recipe id: on 1.21.1, holder.id() already returns the
     *  ResourceLocation itself. */
    public static ResourceLocation recipeHolderId(RecipeHolder<?> holder) {
        return holder.id();
    }

    /** Version-neutral accessor for the group of a recipe: on 1.21.1 this is getGroup(). */
    public static String recipeGroup(Recipe<?> recipe) {
        return recipe.getGroup();
    }

    /** Returns whether one ingredient matches the tag/id filter. On 1.21.1 an ingredient is matched
     *  as a set of ItemStacks; the registries parameter only keeps the signature neutral. */
    public static boolean ingredientMatches(Ingredient ingredient, @Nullable TagKey<Item> tagKey,
                                            @Nullable ResourceLocation itemID, HolderLookup.Provider registries) {
        if (ingredient.isEmpty()) return false;
        if (tagKey != null) {
            for (ItemStack stack : ingredient.getItems()) {
                if (stack.is(tagKey)) return true;
            }
        }
        else if (itemID != null) {
            Item targetItem = BuiltInRegistries.ITEM.get(itemID);
            if (ingredient.test(new ItemStack(targetItem))) {
                return true;
            }
        }
        return false;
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
    public void rekeyInlineStage(ResourceLocation oldId, ResourceLocation newId) {
        if (oldId != null && newId != null) {
            InlineRecipeStageRegistry.current().rekey(
                    NekoId.resource(oldId.getNamespace(), oldId.getPath()),
                    NekoId.resource(newId.getNamespace(), newId.getPath()));
        }
    }

    /// Assigns an inline recipe stage gate to a recipe ID.
    @HideFromJS
    public void assignInlineStage(ResourceLocation recipeId, String stage, StageScope scope) {
        InlineRecipeStageRegistry.current().put(
                NekoId.resource(recipeId.getNamespace(), recipeId.getPath()),
                stage,
                scope);
    }

    public RecipeJsonBuilder builder(String type) {
        int colon = type != null ? type.indexOf(':') : -1;
        String prefix = colon >= 0 && colon + 1 < type.length() ? type.substring(colon + 1) : "custom";
        return new RecipeJsonBuilder(this, type, prefix);
    }
}
