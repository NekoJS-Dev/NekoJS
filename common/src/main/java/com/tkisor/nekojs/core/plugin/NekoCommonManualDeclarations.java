package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;
import com.tkisor.nekojs.api.ScriptType;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

/**
 * Common manual type declarations shared by all platforms (registered via
 * {@code NekoJSPlugin.registerTypeDocs} → {@link TypeDocsRegister#registerManualDeclaration}).
 * Emitted into probe's {@code @manual/index.d.ts}.
 */
public final class NekoCommonManualDeclarations {
    private NekoCommonManualDeclarations() {}

    public static void register(TypeDocsRegister registry) {
        register(registry, Map.of());
    }

    /** Platform-owned classes remain outside common; the caller supplies their explicit declaration references. */
    public static void register(TypeDocsRegister registry,
                                Map<String, ManualDeclarationCatalogEntry.TypeReference> references) {
        registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                "nekojs.recipe-json-value",
                "type RecipeJsonValue = null | boolean | number | string | JsonObject | JsonArray "
                        + "| IngredientFactory | SizedIngredientJS | ItemStack | FluidStack "
                        + "| FluidIngredientJS | SizedFluidIngredient;",
                "RecipeJsonValue boundary accepted by recipe builder/custom/path APIs.",
                List.of("builder.property('ingredients', [Ingredient.of('minecraft:stone')])"))
                .withReferences(select(references, "JsonObject", "JsonArray", "SizedIngredientJS", "ItemStack",
                        "FluidStack", "FluidIngredientJS", "SizedFluidIngredient")));

        registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                "nekojs.recipe-filter",
                "type RecipeFilterInput = string | RecipeFilterInput[] "
                        + "| { mod?: string; type?: string; group?: string; id?: string; "
                        + "input?: unknown; output?: unknown; and?: RecipeFilterInput[]; "
                        + "or?: RecipeFilterInput[]; not?: RecipeFilterInput; "
                        + "idStartsWith?: string; idEndsWith?: string; idContains?: string; };",
                "Recipe filter input accepted by query/remove/replace/dump APIs.",
                List.of("event.remove({ output: 'minecraft:stick' })")));

        registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                "nekojs.ingredient-js",
                "interface IngredientFactory { "
                        + "or(ingredient: IngredientInput): IngredientFactory; "
                        + "and(ingredient: IngredientInput): IngredientFactory; "
                        + "except(ingredient: IngredientInput): IngredientFactory; "
                        + "matches(value: unknown): boolean; "
                        + "first(): ItemStack; stacks(): ItemStack[]; "
                        + "withCount(count: number): SizedIngredientJS; "
                        + "unwrap(): Ingredient; }",
                "Script wrapper returned by Ingredient helper methods.",
                List.of("Ingredient.of('minecraft:stone').withCount(3)"))
                .withReferences(select(references, "IngredientInput", "ItemStack", "SizedIngredientJS", "Ingredient")));

        registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                "nekojs.recipe-json-builder",
                "interface RecipeJsonBuilder { "
                        + "id(id: string): RecipeJsonBuilder; "
                        + "group(group: string): RecipeJsonBuilder; "
                        + "property(key: string, value: RecipeJsonValue): RecipeJsonBuilder; "
                        + "merge(value: RecipeJsonValue): RecipeJsonBuilder; "
                        + "removeProperty(key: string): RecipeJsonBuilder; "
                        + "setPath(path: string, value: RecipeJsonValue): RecipeJsonBuilder; "
                        + "setPaths(values: Record<string, RecipeJsonValue>): RecipeJsonBuilder; "
                        + "removePath(path: string): RecipeJsonBuilder; "
                        + "removePaths(paths: string[]): RecipeJsonBuilder; "
                        + "json(): JsonObject; validate(): RecipeJsonBuilder; }",
                "JSON-first recipe builder with RecipeJsonValue boundary.",
                List.of("event.builder('minecraft:crafting_shapeless').property('ingredients', "
                        + "[Ingredient.of('minecraft:stone')])"))
                .withReferences(select(references, "JsonObject")));

        registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                ScriptType.SERVER,
                "nekojs.recipe-registry-proxy",
                "interface RecipeRegistryProxy { "
                        + "namespaces(): string[]; types(namespace: string): string[]; "
                        + "hasNamespace(namespace: string): boolean; "
                        + "hasType(namespace: string, type: string): boolean; "
                        + "[namespace: string]: unknown; } "
                        + "interface RecipeEventJS extends RecipeLifecycleContext { "
                        + "readonly recipes: RecipeRegistryProxy; }",
                "Recipe namespace registry exposed as event.recipes, including typed handler "
                        + "introspection and raw JSON fallback namespaces.",
                List.of(
                        "event.recipes.namespaces()",
                        "event.recipes.types('minecraft')",
                        "event.recipes.mymod.custom_type({ key: 'value' })")));

        registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                "nekojs.recipe-lifecycle-context",
                "interface RecipeLifecycleContext { "
                        + "ids(): string[]; count(): number; exists(id: string): boolean; "
                        + "getJson(id: string): string | null; setJson(id: string, json: string): void; "
                        + "removeById(id: string): void; dump(): string; print(): void; } "
                        + "interface RecipeLifecyclePlugin { "
                        + "beforeRecipeLoading(context: RecipeLifecycleContext): void; "
                        + "afterRecipes(context: RecipeLifecycleContext): void; }",
                "Java plugin lifecycle hook context for pre/post recipe JSON processing.",
                List.of(
                        "registry.beforeRecipeLoading(context -> context.print())",
                        "registry.afterRecipes(context -> context.count())")));

        registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                ScriptType.TEST,
                "nekojs.test-helper",
                "interface NekoTestHelper { "
                        + "section(name: string): NekoTestHelper; "
                        + "pass(message?: string): NekoTestHelper; "
                        + "fail(message?: string): NekoTestHelper; "
                        + "assertTrue(condition: boolean, message?: string): NekoTestHelper; "
                        + "assertFalse(condition: boolean, message?: string): NekoTestHelper; "
                        + "assertEquals(expected: unknown, actual: unknown, message?: string): NekoTestHelper; "
                        + "assertNotNull(value: unknown, message?: string): NekoTestHelper; "
                        + "assertThrows(callback: () => unknown, message?: string): NekoTestHelper; "
                        + "summary(): NekoTestHelper; passed(): number; failed(): number; }",
                "Test helper available only in test_scripts.",
                List.of("Test.assertEquals(2, 1 + 1, 'math works')")));

        registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                "nekojs.persistent-data-js",
                "interface PersistentDataJS { "
                        + "contains(key: string): boolean; remove(key: string): PersistentDataJS; "
                        + "getByte(key: string): number; getShort(key: string): number; "
                        + "getInt(key: string): number; getLong(key: string): number; "
                        + "getFloat(key: string): number; getDouble(key: string): number; "
                        + "getString(key: string): string; getBoolean(key: string): boolean; "
                        + "getByteArray(key: string): number[]; getIntArray(key: string): number[]; "
                        + "getLongArray(key: string): number[]; getCompound(key: string): CompoundTag; "
                        + "put(key: string, value: unknown): PersistentDataJS; "
                        + "putList(key: string, value: readonly unknown[]): PersistentDataJS; "
                        + "getList<T = unknown>(key: string): T[]; "
                        + "putByte(key: string, value: number): PersistentDataJS; "
                        + "putShort(key: string, value: number): PersistentDataJS; "
                        + "putInt(key: string, value: number): PersistentDataJS; "
                        + "putLong(key: string, value: number): PersistentDataJS; "
                        + "putFloat(key: string, value: number): PersistentDataJS; "
                        + "putDouble(key: string, value: number): PersistentDataJS; "
                        + "putString(key: string, value: string): PersistentDataJS; "
                        + "putBoolean(key: string, value: boolean): PersistentDataJS; "
                        + "putByteArray(key: string, value: number[]): PersistentDataJS; "
                        + "putIntArray(key: string, value: number[]): PersistentDataJS; "
                        + "putLongArray(key: string, value: number[]): PersistentDataJS; "
                        + "putCompound(key: string, value: CompoundTag): PersistentDataJS; "
                        + "copyTag(): CompoundTag; replaceTag(tag: CompoundTag): PersistentDataJS; "
                        + "merge(tag: CompoundTag): PersistentDataJS; clear(): PersistentDataJS; "
                        + "edit(editor: (tag: CompoundTag) => void): PersistentDataJS; "
                        + "setVisibility(key: string, visibility: 'public' | 'owner' | 'server'): PersistentDataJS; "
                        + "setSyncInterval(ticks: number): PersistentDataJS; "
                        + "markDirty(): PersistentDataJS; sync(): PersistentDataJS; "
                        + "get(key: string): unknown; }",
                "Typed CompoundTag wrapper returned by entity/player pdata() and related helpers.",
                List.of("player.pdata().putInt('nekojs:hits', 1).sync()"))
                .withReferences(select(references, "CompoundTag")));

        registry.registerManualDeclaration(ManualDeclarationCatalogEntry.of(
                ScriptType.STARTUP,
                "nekojs.entity-goal",
                "type EntityCategoryInput = 'creature' | 'monster' | 'hostile' | 'ambient' "
                        + "| 'water_creature' | 'watercreature' | 'water_ambient' | 'waterambient' "
                        + "| 'underground_water_creature' | 'undergroundwatercreature' "
                        + "| 'axolotls' | 'axolotl' | 'misc'; "
                        + "interface EntityTypeBuilder { "
                        + "category: EntityCategoryInput; width: number; height: number; "
                        + "trackingRange: number; updateInterval: number; "
                        + "receiveVelocityUpdates: boolean; "
                        + "fireImmune: boolean; noSave: boolean; noSummon: boolean; "
                        + "size(width: number, height: number): void; "
                        + "spawnEgg(background: number, highlight: number): void; "
                        + "attributes(consumer: (attributes: EntityAttributeBuilderJS) => void): void; "
                        + "goals(consumer: (goals: GoalBuilderJS) => void): void; } "
                        + "interface EntityAttributeBuilderJS { "
                        + "maxHealth(value: number): EntityAttributeBuilderJS; "
                        + "movementSpeed(value: number): EntityAttributeBuilderJS; "
                        + "followRange(value: number): EntityAttributeBuilderJS; "
                        + "attackDamage(value: number): EntityAttributeBuilderJS; "
                        + "armor(value: number): EntityAttributeBuilderJS; "
                        + "armorToughness(value: number): EntityAttributeBuilderJS; "
                        + "knockbackResistance(value: number): EntityAttributeBuilderJS; } "
                        + "type EntityTypeInput = string | EntityType; "
                        + "interface GoalRegisterEventJS { "
                        + "forType(type: EntityTypeInput): GoalBuilderJS; "
                        + "forType(type: EntityTypeInput, consumer: (goals: GoalBuilderJS) => void): void; } "
                        + "interface GoalBuilderJS { "
                        + "forType(type: EntityTypeInput): GoalBuilderJS; "
                        + "floatInWater(priority?: number): GoalBuilderJS; "
                        + "randomStroll(speed: number): GoalBuilderJS; "
                        + "randomStroll(priority: number, speed: number): GoalBuilderJS; "
                        + "meleeAttack(speed: number, longMemory: boolean): GoalBuilderJS; "
                        + "meleeAttack(priority: number, speed: number, longMemory: boolean): GoalBuilderJS; "
                        + "panic(speed: number): GoalBuilderJS; "
                        + "panic(priority: number, speed: number): GoalBuilderJS; "
                        + "register(): void; }",
                "Startup-only scripted EntityType and vanilla goal registration declarations.",
                List.of(
                        "StartupEvents.registry('entity_type', event => event.create('nekojs:test_mob', "
                                + "build => build.goals(goals => goals.floatInWater())))",
                        "GoalEvents.register(event => event.forType('minecraft:pig', "
                                + "goals => goals.randomStroll(6, 0.8)))"))
                .withReferences(select(references, "EntityType")));
    }

    private static Map<String, ManualDeclarationCatalogEntry.TypeReference> select(
            Map<String, ManualDeclarationCatalogEntry.TypeReference> available, String... names) {
        var selected = new LinkedHashMap<String, ManualDeclarationCatalogEntry.TypeReference>();
        for (String name : names) {
            if (available.containsKey(name)) selected.put(name, available.get(name));
        }
        return selected;
    }
}
