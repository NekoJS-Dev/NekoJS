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

## Reading generated `.d.ts` types

- **Collection & map aliases**: Probe emits shared aliases like `$List_<string>` when host and guest element types match, while keeping adapter input unions explicit (e.g. a JS array of ingredient strings is accepted as input, without turning a Java `List<Ingredient>` into `List<IngredientInput>`; `Set` and concrete collection classes do not accept JS arrays). Re-run Probe after updating NekoJS to refresh local `.d.ts` files.
- **Bean properties vs. methods**: getters expose readable properties and setters expose writable properties; parameterized accessors stay methods. When a field and method share a name, follow the exact emitted `.d.ts` signature.

## Persistent data (PData)

Call `pdata()` on an entity, player or item stack. Use namespaced keys. On both loaders, `put(key, value)` recursively converts plain objects to `CompoundTag` and arrays to `ListTag`. Use `putList` to require an array or native `ListTag` at the top level.

```javascript
// Call from a SERVER script with a player.
function saveBag(player) {
    const data = player.pdata()
    data.setVisibility("example:items", "owner")
        .setVisibility("example:bag", "server")
        .setSyncInterval(5)
    data.putList("example:items", [{id: "a", count: 1}, {id: "b", count: 1}])
    const items = data.getList("example:items")
    items[0].count++
    data.putList("example:items", items)
    data.put("example:bag", {name: "tools", items})
}
```

`getList` returns a detached JavaScript array, or `[]` for missing or non-list keys. Write changes back explicitly. Booleans round-trip as bytes (0 or 1). Use `get(key)` for a native list copy that preserves numeric tag types. Each list needs one NBT element type. Mixed lists, nulls, cycles, depth over 64 or more than 10,000 nodes raise `NEKO-5368` and leave the previous value intact.

### Automatic entity sync

- Set visibility **before** writing sensitive data. Each rule covers a top-level key and its descendants. The default `public` reaches tracking players and the player themself. Use `owner` for the player alone (player PData only), or `server` to keep the field on the server. Client entity mirrors are read-only.
- `setSyncInterval(ticks)` applies to the entire entity. The minimum and default are 1 tick. Ordinary updates coalesce changed and removed keys, replacing a changed list in full. Call `sync()` for an immediate filtered snapshot. Visibility and interval settings survive saves, respawns, `remove` and `clear`.
- Keep each audience's encoded snapshot within 32,768 bytes. Overflow clears that client view and logs `NEKO-3010`. Server data stays intact. Item stacks use vanilla `CUSTOM_DATA` component sync and do not accept entity policies.

Entity data lives under `NeoForgeData.NekoJSPersistentData` on both loaders. Older Fabric saves with a doubly nested `NekoJSPersistentData` compound require explicit migration.
