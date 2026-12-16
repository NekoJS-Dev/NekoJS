<!-- wiki-page: platform-compatibility; locale: us -->

> **English** · [中文](platform-compatibility_cn)

<a id="wiki-section-1"></a>
# Platforms and compatibility

This page covers the nine release nodes of **NekoJS 1.2.0-beta-1**. NeoForge and Fabric now share most scripting features, but native loader APIs, optional integrations, event semantics, and verification coverage still differ. Support for a feature does not imply identical behavior on every version.

<a id="wiki-section-2"></a>
## Build targets and downloads

| Loader | Minecraft | Stonecutter node | Java | Minimum Fabric API | Release CI build |
|---|---|---|---|---|---|
| NeoForge | 1.21.1 | `1.21.1` | 21 | — | [Passed](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366912) |
| NeoForge | 26.1.2 | `26.1.2` | 25 | — | [Passed](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047367024) |
| NeoForge | 26.2.0 | `26.2.0` | 25 | — | [Passed](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366764) |
| NeoForge | 26.3.0 | `26.3.0` | 25 | — | [Passed](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366771) |
| NeoForge | 26.4.0 | `26.4.0` | 25 | — | [Passed](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366751) |
| Fabric | 26.1.2 | `26.1.2-fabric` | 25 | 0.155.2+26.1.2 | [Passed](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366991) |
| Fabric | 26.2 | `26.2.0-fabric` | 25 | 0.159.0+26.2 | [Passed](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366832) |
| Fabric | 26.3 | `26.3.0-fabric` | 25 | 0.169.0+26.3 | [Passed](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047367736) |
| Fabric | 26.4 | `26.4.0-fabric` | 25 | 0.169.3+26.4 | [Passed](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530/job/153047366753) |

All nine JARs are available from [GitHub Releases](https://github.com/NekoJS-Dev/NekoJS/releases/tag/v1.2.0-beta-1); the [CurseForge](https://www.curseforge.com/minecraft/mc-mods/nekojs) publishing workflow also completed for all five NeoForge and four Fabric files. The four Fabric files were added later from the same release commit, `c58b33fd`. Both loaders require [Graal](https://www.curseforge.com/minecraft/mc-mods/graal). Fabric also requires [Fabric API](https://www.curseforge.com/minecraft/mc-mods/fabric-api). See [Quick start](quick-start_us).

<a id="wiki-section-3"></a>
## Feature comparison

The NeoForge column applies to 1.21.1 and all four NeoForge 26.x nodes; the Fabric column applies to all four Fabric 26.x nodes. ✅ means implemented; ❌ means unavailable or removed. This is not per-feature in-game certification; verify rendering, mod combinations, and other environment-specific behavior in the target environment.

| Feature | NeoForge | Fabric |
|---|---|---|
| Changing recipes (`ServerEvents.recipes`) | ✅ | ✅ |
| [JSON recipe schemas](recipe-system_us#wiki-recipe-schema-json) (`recipe_types`) and `event.registerSchema` | ✅ | ✅ |
| Automatic recipe schema discovery | ✅ | ❌ in beta-1. Available in [later development builds](recipe-system_us#wiki-recipe-schema-json) |
| Startup registration of items, blocks and entities (`StartupEvents.registry`) | ✅ | ✅ Core builders; excludes NeoForge-only types/members |
| Changing tags (`ServerEvents.tags`) and builder tags | ✅ | ✅ |
| Changing existing item and block properties (`ItemEvents.modification`, `BlockEvents.modification`) | ✅ | ✅ |
| Generating data packs, resource packs and translations (`ServerEvents.generateData`, `ClientEvents.generateAssets`, `ClientEvents.lang`) | ✅ | ✅ |
| Standalone typed asset binding (`Assets`) | ✅ 26.x only (1.21.1 ❌) | ❌; use the events above |
| Fluid registration (`FluidBuilder`), `Fluid` / `FluidIngredient` and fluid recipe fields | ✅ | ❌ NeoForge-specific APIs |
| HUD / screen drawing (`ClientEvents.hud`, `screenRender`) | ✅ | ✅ |
| Registered HUD / world rendering (`ClientEvents.hudRender`, `worldRender`) | ✅ | ✅ |
| Post-processing shaders (`ClientEvents.postEffects`, `PostEffects`) | ✅ | ✅ |
| JSX UI (`ClientUI.screen`, `ClientUI.region`) | ✅ Including 1.21.1 | ✅ |
| Villager trades (`ServerEvents.tradeDeclaration`, `tradeReload`, `VillagerTrades`) | ✅ | ✅ |
| JEI script events (`RecipeViewerEvents`) | ✅ Requires JEI | ❌ (distinct from Stage integration below) |
| Stage item/recipe visibility in JEI | ✅ Requires JEI | ✅ Requires JEI |
| Read-only registry queries (`Registry.get`, `exists`, `all`, `has`, `tag`) | ✅ Built-in registries | ✅ Built-in registries |
| NeoForge Data Maps (`DataMap`, `Registry.get(...).dataMapIds/dataMapValue`) | ✅ | ❌ No `DataMap`; queries return an empty list / null |
| Capabilities (`Capabilities`) | ✅ | ✅ Storage and energy interoperability differ; see below |
| Binary NBT I/O (`NBT.read` / `NBT.write`) | ✅ | ✅ |
| PData persistence and automatic entity/player PData sync | ✅ | ✅ |
| Error panel (`/nekojs view_all_errors`) | ✅ Graphical (players) | ✅ Graphical (players) |
| Runtime dynamic registration (former `/nekojs registry`) | ❌ Removed | ❌ Removed |

Both loaders provide core features such as script loading, modules, reload, Probe, and custom network channels. On both, `Platform.capabilities()` reports flags including `recipe-schema-aware`, `recipe-hot-reload`, `tags`, `resource-packs`, `client-screens`, `client-renderers`, `nbt-binary-io` and `capabilities`. A flag does not guarantee every native method or third-party integration: Fabric 1.2.0-beta-1 supports JSON schemas without automatic discovery, and JEI Stage integration does not imply `RecipeViewerEvents`.

<a id="wiki-section-4"></a>
## Differences to watch for

<a id="wiki-section-5"></a>
### Enchantments

Define enchantments through data packs under `nekojs/data/` using the format for your Minecraft version, including NeoForge 1.21.1. None of the nine nodes opens the enchantment registry through `StartupEvents.registry`; an internal builder type or type name in completion is not an available registration entry. Restart the game to register new objects. The former dynamic registration command has been removed.

<a id="wiki-section-6"></a>
### Capabilities

Both loaders provide storage and lookup capabilities, but native objects, transactions, and interoperability are not identical:

- NeoForge uses its native capability system, which works with item, fluid and energy storage from other mods.
- On Fabric, items and fluids use the Fabric Transfer API and work with other Fabric mods. **Energy** uses a NekoJS-specific interface, because Fabric has no common energy standard, so it does not connect directly to other mods' energy systems.
- On Fabric, fluid amounts are measured in droplets (1000 mB = 81000 droplets). The capacity you pass when creating a tank is still in mB.

<a id="wiki-section-7"></a>
### Item pickup event

`ItemEvents.canPickUp` can be blocked on both loaders by returning `true` from the callback. On NeoForge, calling the native payload method `event.setCanPickup(TriState.FALSE)` also works; do not rely on that NeoForge-specific method on Fabric. See [Event reference](event-reference_us#wiki-item-events).

<a id="wiki-section-8"></a>
### Vanilla /reload and F3+T

After editing server scripts, prefer `/nekojs reload server`. After editing client scripts, use `/nekojs reload client` (local client), and press F3+T if client resources also need refreshing. Vanilla `/reload` rereads data packs on both loaders, including `recipe_types` JSON, and replays registered recipe, tag, and data-generation handlers. NeoForge native data reload also attempts to reload server scripts; on Fabric, do not rely on vanilla `/reload` to reread script files. F3+T normally reloads client scripts and updates generated resources on both loaders; internal automatic resource refreshes may deliberately suppress duplicate script reloads.

<a id="wiki-section-9"></a>
### Other

- NekuJS (the KubeJS compatibility add-on) is installed separately and only supports NeoForge 1.21.1.
- [MixinJS](mixinjs_us) is experimental and off by default on both loaders. Read its page before using it.
- `Registry` queries built-in registries; it is not a general query for every dynamic world registry. Fabric has no NeoForge Data Maps; empty Data Map results do not mean the built-in registry is empty.
- The error panel is graphical when a player runs the command, with a native graphical fallback if the bundled JSX panel fails. A server command source without a player receives text.

<a id="wiki-section-10"></a>
## How to tell whether a feature is available

1. Check usage in the [Event reference](event-reference_us) and [Global bindings](global-bindings_us). If older platform notes disagree with this page, use the beta-1 scope of this page and your target environment.
2. Run `/nekojs probe` in your current game. Use fresh completion for that environment and actual execution results; stale declarations or a type name alone do not prove runtime availability.
3. For cross-platform scripts, rely only on features this page marks as supported on both.

> About Cleanroom 1.12.2: it is maintained on a separate branch, and this Wiki does not apply to it.

<a id="wiki-section-11"></a>
## For contributors

This page is based on the [release source](https://github.com/NekoJS-Dev/NekoJS/tree/c58b33fdbb29a1dad1476f4105196aff9fbe4f84), [nine-node release CI](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49686008530), and [Fabric backfill CI](https://github.com/NekoJS-Dev/NekoJS/actions/runs/49698854014), including [05b2aeda (tags, NBT, block modification)](https://github.com/NekoJS-Dev/NekoJS/commit/05b2aeda), [524af350 (resource generation)](https://github.com/NekoJS-Dev/NekoJS/commit/524af350), and [54c59dfe (dynamic registration removal)](https://github.com/NekoJS-Dev/NekoJS/commit/54c59dfe).

- All nine nodes passed build, test, and check in release CI. The five NeoForge nodes also ran NBT smoke tests; the four Fabric nodes passed artifact checks and development server smoke (startup, recipe schemas, spawnLightning, etc.). NeoForge 26.1.2 additionally passed GameTest smoke.
- [CI #210 nine-node in-game checks](https://github.com/NekoJS-Dev/NekoJS/blob/c58b33fdbb29a1dad1476f4105196aff9fbe4f84/docs/verification/ci-210.md) covered the server, client rendering, JSX regions, the empty error dashboard, and more. [Targeted follow-up checks](https://github.com/NekoJS-Dev/NekoJS/blob/c58b33fdbb29a1dad1476f4105196aff9fbe4f84/docs/verification/ci-210-follow-up.md) record fixes, limited retests, and unresolved Fabric 26.4 client recovery timing and resource-refresh scope. These are earlier baseline or local candidate tests, not per-feature in-game certification of the final beta JARs.
- The [historical Fabric porting ledger](https://github.com/NekoJS-Dev/NekoJS/blob/c58b33fdbb29a1dad1476f4105196aff9fbe4f84/docs/fabric-port-status.md) preserves earlier gaps and must not be read as the current compatibility table.

<!-- wiki-nav -->

---

[Previous: Home](home_us) · [Contents](Home) · [Next: Quick start](quick-start_us)
