# Recipes and tags

Modify recipes and tags in `SERVER` scripts by importing `ServerEvents` from `nekojs:event/versioned` (runnable examples in [scripting examples](scripting-examples.md)). Always verify `event.recipes.<namespace>.<type>` signatures against this instance's `.d.ts` declarations.

## Recipe filters

```javascript
// Inside ServerEvents.recipes(event => { ... }):
event.count({ type: "minecraft:crafting_shaped" });
event.count({ recipeType: "minecraft:crafting" });
event.count({ id: /^minecraft:.*planks$/ });
event.count(match => match.recipe.mod === "minecraft");
event.count({ output: { match: Item.of("minecraft:stick"), exact: true } });
```

- **Accepted filter forms**: recipe ID strings, `"*"` (all), `"-"` (none), JS `RegExp` or `/pattern/flags` strings (Java `Pattern.find` with `dixmsuU` flags), predicates `match => boolean`, arrays (OR), and filter objects (fields within one object are AND; unknown keys throw an error).
- **Logical combinators**: `{ and: [...] }` (empty matches all), `{ or: [...] }` (empty matches none), and `{ not: filter }`. A null operand in any of these three fields is invalid; it never means "ignore this condition". Use an explicit filter instead. These operators differ from the MCP query API's `all`/`any`/`some`.
- **`type` vs. `recipeType`**: `type` matches the exact **serializer ID** (e.g. `minecraft:crafting_shaped`), whereas `recipeType` matches the broader **recipe category** (e.g. `minecraft:crafting`). Bare IDs default to `minecraft:`.
- **Predicates**: receive a read-only `match` context (`match.recipe` exposes `getOrCreateId()`, `getMod()`, `getType()`, `getGroup()`) and must return a boolean. Do not store `match` or predicates across reloads.
- **`input` / `output` matching**: accepts `Ingredient` / `ItemStack` values, item or `#namespace:tag` strings, arrays, and stack objects with components. Count is ignored; `{ match: stack }` checks the item and specified component patch, while `{ match: stack, exact: true }` compares all components (supported on standard shaped, shapeless, single-item, and cooking recipes).
- **Tags vs. stacks**: `#namespace:path` is a tag selector (accepted by `Ingredient` inputs, not `ItemStack` outputs). On NeoForge, `ServerEvents.tags(...)` edits require `/nekojs reload server` followed by vanilla `/reload`.

## Data-pack recipe schemas

Both NeoForge and Fabric load custom JSON recipe schemas from `nekojs/data/<namespace>/nekojs/recipe_types/<type>.json` (exposing `event.recipes.<namespace>.<type>`):

- `fields` maps named parameters to recipe JSON paths, `constructors` defines positional argument lists, and optional `type` overrides the target serializer ID.
- After adding or editing a schema, run vanilla `/reload` and then `/nekojs probe` to regenerate `.d.ts` completions.
- Both loaders discover recipe schemas from registered serializers. On Fabric, inspect `RecipeSchema.describe(namespace, type)` in a recipe event before assuming a positional signature. Standard record codecs can expose typed fields, including ingredients, item stacks, primitives, lists, and optional values. For fields whose types the scanner cannot infer, pass JSON and let the recipe serializer validate it. A single object passed to a discovered Fabric recipe is raw JSON. Use positional arguments for typed conversion. Pass a complete recipe object if no schema or native handler is available. Typed `fluid_stack`, `fluid_ingredient` and `sized_fluid_ingredient` fields remain NeoForge-only.

## NekuJS addon (NeoForge 1.21.1) and `.d.ts` signatures

- **NekuJS**: optional compatibility addon on NeoForge 1.21.1 that translates supported KubeJS addon recipe schemas (such as Create or Mekanism) into `event.recipes.<namespace>.<type>` builders. Restart and re-run `/nekojs probe` after installing or updating addons, and use `.id("namespace:name")` when you need a deterministic recipe ID.
- **Generated type aliases**: Probe emits TypeScript-only helper types such as `$RecipeFilter_` and `$List_<$ItemStack_>` (not runtime globals). Trailing optional arguments can be omitted with `undefined`, while `null` and interior gaps are preserved; Java varargs expect an array unless an overload declares rest parameters.
