# Bindings and adapters

Bindings are named script values (such as `Item`) that may combine instance helper methods with static members of an underlying class—resolve a Binding separately from a Java class of the same short name.

## Client localization (`I18n`)

`I18n` is a `CLIENT`-only Binding on all supported NeoForge and Fabric nodes (for server-sent localized text, use `Text.translatable(key, ...args)` instead so each receiving client resolves its own language):

```javascript
// CLIENT scripts on every supported node.
const doneLabel = I18n.translate("gui.done");
const countLabel = I18n.translate("example.saved_count", 3);
const hasTitle = I18n.has("example.title");
const safeCount = I18n.translateWithFallback("example.saved_count", "Saved %s times", 3);
const language = I18n.languageCode;
const rightToLeft = I18n.rightToLeft;
```

- `I18n.translate(key, ...args)`: resolves `key` against the active client language and resource packs (`%s`, `%1$s`, etc.; accepts strings, numbers, booleans, and `null`; rejects object args and `null` keys). Prefer spread args (`...values`) over passing an array directly. Results are not cached—re-evaluate when rebuilding UI after resource/language reloads.
- `I18n.has(key)`: checks whether `key` exists in the active translation table (including fallbacks).
- `I18n.translateWithFallback(key, fallback, ...args)`: uses `fallback` as a literal `Locale.ROOT` format string when `key` is missing (`%%` for a literal `%`; invalid format strings return `"Format error: " + fallback`).
- `I18n.languageCode` (e.g. `"zh_cn"`) and `I18n.rightToLeft`: read-only Bean properties reflecting current client state.

## Item strings, component objects, and adapters

- **Bracket component strings**: `Item.of("minecraft:iron_sword[damage=2]")` (matches `/nekojs hand` output; distinct from legacy `{...}` NBT syntax).
- **Object form**: `{ id: "minecraft:stone", count: 2, components: { "minecraft:max_stack_size": 16 } }` (use `id` or `item`, never both; prefix `!namespace:id` removes a component). Components are decoded via Minecraft's `DataComponentPatch` codec against active registries (server -> client -> built-in fallback; codec errors report `NEKO-4054`). For recipe filter matching rules, see [recipes and tags](recipes-and-tags.md); for runnable examples, see [scripting examples](scripting-examples.md).
- **Input adapters**: type adapters let declared parameters accept shorthand JS shapes (such as item strings for `ItemStackInput`). Only parameters whose emitted `.d.ts` type includes that input alias accept the shorthand.

## Reading generated `.d.ts` types and PData notes

- **Collection & map aliases**: Probe emits shared aliases like `$List_<string>` when host and guest element types match, while keeping adapter input unions explicit (e.g. a JS array of ingredient strings is accepted as input, without turning a Java `List<Ingredient>` into `List<IngredientInput>`; `Set` and concrete collection classes do not accept JS arrays). Re-run Probe after updating NekoJS to refresh local `.d.ts` files.
- **Bean properties vs. methods**: getters expose readable properties and setters expose writable properties; parameterized accessors stay methods. When a field and method share a name, follow the exact emitted `.d.ts` signature.
- **Persistent data (`PData`)**: entity and player `PData` on both loaders lives under `NeoForgeData.NekoJSPersistentData` (preserving sibling keys; older Fabric saves with a doubly nested `NekoJSPersistentData` compound are left untouched unless migrated explicitly). `ItemStack` `PData` uses the vanilla `CUSTOM_DATA` component directly.
