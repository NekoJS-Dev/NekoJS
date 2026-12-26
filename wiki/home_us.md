<!-- wiki-page: home; locale: us -->

> **English** · [中文](home_cn)

<a id="wiki-section-1"></a>
# NekoJS Wiki

NekoJS is a Minecraft scripting mod. Write scripts in JavaScript (or TypeScript, or Python) to change recipes, react to game events, and add new items and blocks — no Java and no recompiling.

If you have used KubeJS, this will feel familiar. Scripts live in your game folder. You can reload server and client scripts with a command. Changes to startup scripts require a game or dedicated server restart.

<a id="wiki-section-2"></a>
## Where should I start?

| You are… | Read first | Then |
|---|---|---|
| New to NekoJS | [Quick start](quick-start_us) | [Script basics](script-basics_us) |
| A modpack author changing recipes or adding items | [Recipe system](recipe-system_us), [Registering new content](registering-new-content_us) | [Event reference](event-reference_us), [Global bindings](global-bindings_us) |
| Using TypeScript or splitting code into files | [TypeScript and JSX](typescript-and-jsx_us) | [Module system](module-system_us) |
| Writing scripts in Python | [Python scripts](python-scripts_us) | [Python feature support](python-feature-support_us) |
| Extending NekoJS with a Java plugin | [Plugin development](plugin-development_us) | [Type adapters](type-adapters_us), [Event extensions](event-extensions_us) |
| Contributing to NekoJS itself | [Project architecture](project-architecture_us) | [Build system](build-system_us) |

If something goes wrong, check the [FAQ](faq_us). If you see a `NEKO-xxxx` code, look it up in the [Error and log reference](error-reference_us).

<a id="wiki-section-3"></a>
## Try it in one minute

1. Put NekoJS, Graal and (on Fabric) Fabric API in `mods/` and start the game. See [installation instructions](quick-start_us#wiki-section-2) for the required versions.
2. A `nekojs/` folder appears in your game folder. Create `nekojs/server_scripts/hello.js`:

```javascript
console.info('Hello, NekoJS!')
```

3. Enter a world, run `/nekojs reload`, then open `logs/nekojs/server.log`. The line is there.

For the full walkthrough — changing a recipe, adding an item, and turning on code completion — see [Quick start](quick-start_us).

<a id="wiki-section-4"></a>
## What can NekoJS do?

Import the Event Groups in this table from an event module, for example `import { ServerEvents } from "nekojs:event/versioned"`. The available events and their members can vary by loader.

| You want to… | Use | Details |
|---|---|---|
| Add, remove or change recipes | `ServerEvents.recipes` | [Recipe system](recipe-system_us) |
| Add new items, blocks or entities | `StartupEvents.registry` (startup scripts, partial support on Fabric) | [Registering new content](registering-new-content_us) |
| Run code when players act, blocks break, and so on | `PlayerEvents`, `BlockEvents` and other events | [Event reference](event-reference_us) |
| Add custom commands | `CommandEvents.register` | [Event reference](event-reference_us#wiki-command-events) |
| Draw a HUD or build screens | `ClientEvents.hud`, JSX screens (NeoForge 26.x only) | [Client rendering](client-rendering_us), [JSX client UI](jsx-client-ui_us) |
| Get code completion in your editor | `/nekojs probe` generates type declarations | [Probe type generation](probe-type-generation_us) |
| Use pure-JavaScript libraries from npm | `import` / `require` | [Module system](module-system_us) |

<a id="wiki-section-5"></a>
## Build targets and downloads

| Loader | Minecraft | Java |
|---|---|---|
| NeoForge | 1.21.1 | 21 |
| NeoForge | 26.1.2, 26.2.0, 26.3.0, 26.4.0 | 25 |
| Fabric | 26.1.2, 26.2, 26.3, 26.4 | 25 |

Starting with `1.2.0-beta-1`, you can download both NeoForge and Fabric builds from [GitHub Releases](https://github.com/NekoJS-Dev/NekoJS/releases) or [CurseForge](https://www.curseforge.com/minecraft/mc-mods/nekojs). Some features are still missing on Fabric. See [Platforms and compatibility](platform-compatibility_us).

<!-- wiki-nav -->

---

[Contents](Home) · [Next: Platforms and compatibility](platform-compatibility_us)
