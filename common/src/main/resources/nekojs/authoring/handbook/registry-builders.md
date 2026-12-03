# Registry builders

Register custom content in `startup_scripts/` by importing `StartupEvents` from `nekojs:event/versioned` and calling `StartupEvents.registry(selector, callback)`:

- **Selector**: vanilla path or full registry ID (`"item"` and `"minecraft:item"` both target items; modded registries require `"namespace:registry"`). Each callback handles one registry.
- **`event.create(id, build => { ... })`**: uses the registry's default builder.
- **`event.create(id, typeName, build => { ... })`**: selects a named builder variant (required when the registry has no default builder).
- **`event.createCustom(id, () => nativeEntry)`**: registers a supplier directly for an open registry without using a builder.

Configure Bean properties and builder methods inside the trailing `build => {}` callback (do not call `.build()`). See the [item and block startup example](scripting-examples.md#register-an-item-and-a-block-at-process-startup).

## Important limits

- **Full restart required**: `STARTUP` registrations run once during game boot; `/nekojs reload` cannot add, modify, or remove registered entries.
- **Static registries only**: only static registries explicitly opened by NekoJS or a plugin are supported (`fluid` is NeoForge-only). Data-driven registries such as `26.x` enchantments are loaded via data packs instead.
- **No `RegistryEvents`**: legacy `RegistryEvents` was removed—use `StartupEvents.registry(selector, ...)` with `event.create(...)` or `event.createCustom(...)`.
