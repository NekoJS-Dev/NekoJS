<!-- wiki-page: script-basics; locale: us -->

> **English** · [中文](script-basics_cn)

<a id="wiki-section-1"></a>
# Script basics

Choose a folder for your script, apply your changes and check the logs for errors.

<a id="wiki-section-2"></a>
## The four script types

NekoJS tells scripts apart by folder. Scripts in different folders run at different times and can use different APIs.

| Folder | When it runs | What it is for | Available APIs | How to apply changes |
|---|---|---|---|---|
| `startup_scripts/` | Once, while the game starts | Registering items, blocks, entities, capabilities and mob AI | Server and client (no client APIs on a dedicated server) | **Restart the game** |
| `server_scripts/` | When a world loads or a server starts | Recipes, tags, loot tables, player and world events, custom commands | Server | `/nekojs reload server` |
| `client_scripts/` | While the game starts (client only) | HUD, key bindings, JSX screens, item tooltips | Client | `/nekojs reload client` |
| `test_scripts/` | Only when you run the test command | Assertions that check recipes and script behavior | Server | `/nekojs test` |

Choose a folder based on what you want to change.

- **Adding new things** (items, blocks) → `startup_scripts`
- **Changing game rules or data** (recipes, events) → `server_scripts`
- **Changing what the player sees or presses** → `client_scripts`

<a id="wiki-section-3"></a>
> Import event groups from their event modules and use them in a supported script type. For example, a client script cannot subscribe to `ServerEvents.recipes`. See the [Event reference](event-reference_us) and [Global bindings](global-bindings_us).

<a id="wiki-section-4"></a>
## File types

When discovering loose scripts, NekoJS includes files under `lib/` and skips `node_modules/` and `.d.ts` files. Avoid registering listeners more than once at the top level of a helper module.

| Extension | Description |
|---|---|
| `.js` | Plain JavaScript, recommended for beginners |
| `.mjs` / `.cjs` | An explicit ES module or CommonJS module. See [Module system](module-system_us). |
| `.ts` | TypeScript. NekoJS removes annotations before running the script and skips type checking in game. |
| `.jsx` / `.tsx` | JavaScript or TypeScript with JSX syntax, often used for client screens. See [TypeScript and JSX](typescript-and-jsx_us). |
| `.py` | The built-in [Python subset](python-scripts_us) runs without a Python installation. |

<a id="wiki-section-5"></a>
## Applying changes

After saving a file, apply the change manually.

| You changed | Do this |
|---|---|
| A server script | `/nekojs reload server` (same as `/nekojs reload`) |
| A client script | `/nekojs reload client` (F3+T normally reloads client scripts on both loaders) |
| A test script | `/nekojs test` |
| A startup script | Restart the game or dedicated server. NekoJS rejects `/nekojs reload startup` |

> To debug a file, use a relative path such as `/nekojs reload server recipes.js`. Press Tab to complete the path. Other entry scripts that import this module may run again. A file reload can partially apply changes, so reload the whole type for everyday work.

<a id="wiki-section-6"></a>
### What happens when a reload fails

When you reload a whole type, a syntax error or top-level exception before commit leaves **the last working scripts active**. If the command reports that it committed the scripts but cleanup or recipe replay failed, the new scripts are active. Check the reported stage and logs before retrying.

> Files already written, items already given to players and changes inside existing objects persist even if the script fails.

<a id="wiki-section-7"></a>
### The recipe viewer did not refresh

First check that the server reported a successful recipe reload, then try crafting the recipe. If crafting works but JEI or REI still shows an old list, re-enter the world to refresh the viewer.

<a id="wiki-section-8"></a>
## Load order and shared state

### Load order

Loose scripts of the same type load in file path order by default. To load a script early, add a property comment at the top of the file before any code.

```javascript
// priority: 100
```

- Higher numbers load first. The default is 0 and negative values work too.
- To make one file load after another, use `// after: lib/init.js`.
- NekoJS ignores property comments after code. See [Script properties](script-properties_us) for the full list.

<a id="wiki-section-9"></a>
### Sharing data between scripts

Each script file has its own scope: a variable defined in one file is not visible in another. To share data:

- **`global`**: shared by scripts of the same type. For example, all server scripts share one `global`.
- **`shared`**: shared by scripts of all types. For example, a server script writes and a client script reads (single player only, within the same game process).

```javascript
// server_scripts/a.js
global.counter = global.counter ?? 0

// server_scripts/b.js
import { ServerEvents } from "nekojs:event/versioned";

ServerEvents.tickPost(event => {
  global.counter++
})
```

> Basic values in `global` and `shared` survive reloads and disappear when the game closes. These stores cannot carry data between processes in multiplayer. For persistence and client sync, see [Data and state](data-and-state_us).

<a id="wiki-section-10"></a>
## Finding errors

When a script fails or seems to do nothing, try these steps in order.

1. Run `/nekojs error` to see whether there are errors.
2. As a player, run `/nekojs view_all_errors`. NeoForge opens an error panel. Fabric prints the list in chat.
3. Open `startup.log`, `server.log`, `client.log` or `test.log` under `logs/nekojs/` in the game directory.

An error message shows the file, line and column, and the line of code that failed:

```text
> 12 |   event.shapd('minecraft:stone', ...)
     |         ^
```

The effect of an error depends on when it happens.

- A **whole-type reload** that fails before commit keeps the last working scripts active.
- For **loose startup scripts**, check the startup log for the failing file and restart after fixing it.
- An exception in an **ordinary event callback** is usually logged and other listeners can still run. Operations such as recipe replay also report failures to the command caller.

<a id="wiki-section-11"></a>
### Spelling checks before loading

Member checks can flag common API spelling errors before loading. To disable the hints after a false alarm, set `scriptMemberValidation = false` in `nekojs/config/engine.toml`.

<a id="wiki-section-12"></a>
### Watch out for infinite loops

Give loops in synchronous callbacks an exit condition. Top-level `await` waits for asynchronous work, so make sure the Promise can settle. Keep code that runs every tick short.

<a id="wiki-section-13"></a>
## Next steps

- [Script properties](script-properties_us) explains `priority`, `modloaded`, `disable` and `after`.
- [Script API conventions](script-api-style_us) covers events, bindings, builders and properties.
- [Global bindings](global-bindings_us) lists ready-to-use helpers such as `Item`, `Text` and `JsonIO`.
- [Commands](commands_us) lists the `/nekojs` commands.

<!-- wiki-nav -->

---

[Previous: FAQ](faq_us) · [Contents](Home) · [Next: Script API conventions](script-api-style_us)
