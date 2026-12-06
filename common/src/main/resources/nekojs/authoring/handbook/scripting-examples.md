# Scripting examples

Runnable reference scenarios bundled under `examples/` in the active AI bundle (locate the bundle via `current.json` in `[output].directory` from `nekojs/config/ai.toml`, default `.github/neko_ai`). Machine-readable metadata lives in [examples/metadata.json](../examples/metadata.json).

Before testing examples that modify recipes, tags, or `STARTUP` registries, use a **disposable world/instance** (`STARTUP` registry entries cannot be hot-removed from an existing save). Remove copied example files and reload (or restart for `STARTUP`) when done.

## Scenario index

| Scenario | Bundled source | Copy destination | Trigger |
|---|---|---|---|
| [Login welcome](#welcome-a-player-after-login) | `server/player-login.js` | `nekojs/server_scripts/authoring-examples/player-login.js` | `/nekojs reload server`, then reconnect |
| [Recipes](#replace-and-add-recipes) | `server/recipes.js` | `nekojs/server_scripts/authoring-examples/recipes.js` | `/nekojs reload server` |
| [Item & block tags](#item-and-block-tags-separate-registries) | `server/item-tags.js`, `server/block-tags.js` | `nekojs/server_scripts/authoring-examples/{item,block}-tags.js` | `/nekojs reload server`, then `/reload` |
| [Registry builders](#register-an-item-and-a-block-at-process-startup) | `startup/registry.js` | `nekojs/startup_scripts/authoring-examples/registry.js` | Full game/server restart |
| [Item components](#construct-detached-stacks-with-components) | `server/item-components.js` | `nekojs/server_scripts/authoring-examples/item-components.js` | `/nekojs reload server` |
| [State and timer](#share-primitive-configuration-and-schedule-work) | `startup/shared-config.js` + `server/state-and-timer.js` | `nekojs/startup_scripts/...` + `nekojs/server_scripts/...` | Restart once, then `/nekojs reload server` |
| [CommonJS modules](#commonjs-two-files-one-relative-import) | `modules/hello.cjs` + `modules/lib/message.cjs` | `nekojs/server_scripts/authoring-examples/modules/...` | `/nekojs reload server` |
| [Test assertions](#explicit-test-assertions) | `test/assertions.js` | `nekojs/test_scripts/authoring-examples/assertions.js` | `/nekojs test` |
| [Smoke checks](#small-smoke-checks) | `greeting.js`, `event-subscription.js` | `nekojs/server_scripts/authoring-examples/...` | `/nekojs reload server` |
| [Client JSX UI](#client-jsx-ui-scenarios-neoforge-26x-only) | `client/{counter,controls,forms-and-dialogs,workspace}.tsx` | `nekojs/client_scripts/authoring-examples/<file>.tsx` | NeoForge 26.x: `/nekojs reload client` |

## Welcome a player after login

### [examples/server/player-login.js](../examples/server/player-login.js)

```js
import { PlayerEvents } from "nekojs:event/versioned";

// Place in server_scripts. The callback runs for future logins, not existing players.
// NeoForge default. On Fabric, replace the entity property below with player.
PlayerEvents.loggedIn(event => {
    event.entity.sendMessage("Welcome to NekoJS!");
});
```

- **Install**: `nekojs/server_scripts/authoring-examples/player-login.js` (on Fabric, change `event.entity` to `event.player`, or import `PlayerEvents` from `nekojs:event/stable` and use `event.player`).
- **Run & expect**: `/nekojs reload server`, then reconnect—joining players receive `Welcome to NekoJS!`. Do not store `event.entity` / `event.player` outside the callback.

## Replace and add recipes

### [examples/server/recipes.js](../examples/server/recipes.js)

```js
import { ServerEvents } from "nekojs:event/versioned";

// Use a disposable world: this replaces the vanilla stick recipe.
ServerEvents.recipes(event => {
    event.remove({ id: "minecraft:stick" });
    event.shaped(Item.of("minecraft:stick", 4), ["P", "P"], {
        P: Ingredient.of("minecraft:oak_planks")
    }).id("nekojs_example:sticks");
    event.shapeless(Item.of("minecraft:flint"), [
        Ingredient.of("minecraft:gravel"),
        Ingredient.of("minecraft:gravel")
    ]).id("nekojs_example:flint");
    event.smelting(Item.of("minecraft:glass"), Ingredient.of("minecraft:sand"), 0.1, 200)
        .id("nekojs_example:glass");
});
```

- **Install**: `nekojs/server_scripts/authoring-examples/recipes.js` (disposable world).
- **Run & expect**: `/nekojs reload server` removes `minecraft:stick` and registers `nekojs_example:sticks`, `nekojs_example:flint`, and `nekojs_example:glass` (removing the script and running `/nekojs reload server` restores vanilla recipes).

## Item and block tags: separate registries

Available on both NeoForge and Fabric via `ServerEvents.tags`; follow `/nekojs reload server` with vanilla `/reload` so tag loading picks up the edits.

### [examples/server/item-tags.js](../examples/server/item-tags.js)

```js
import { ServerEvents } from "nekojs:event/versioned";

// Follow server script reload with vanilla /reload to apply tag changes.
ServerEvents.tags("minecraft:item", event => {
    event.add("nekojs_example:stones", "minecraft:stone");
    event.add("nekojs_example:stones", "minecraft:granite");
    event.remove("nekojs_example:stones", "minecraft:granite");
});
```

### [examples/server/block-tags.js](../examples/server/block-tags.js)

```js
import { ServerEvents } from "nekojs:event/versioned";

// This block tag is separate from the item tag with the same name; follow reload with /reload.
ServerEvents.tags("minecraft:block", event => {
    event.add("nekojs_example:stones", "minecraft:stone");
});
```

- **Install**: `nekojs/server_scripts/authoring-examples/item-tags.js` and/or `nekojs/server_scripts/authoring-examples/block-tags.js`.
- **Run & expect**: `/nekojs reload server` followed by vanilla `/reload`. Pass plain entry IDs (without `#`) to `event.add` / `event.remove`; removals apply after additions, so item tag `nekojs_example:stones` keeps `minecraft:stone` only, independent of the block tag.

## Register an item and a block at process startup

### [examples/startup/registry.js](../examples/startup/registry.js)

```js
import { StartupEvents } from "nekojs:event/versioned";

// STARTUP only: restart the whole process. Use a disposable world and matching client/server definitions.
StartupEvents.registry("item", event => {
    event.create("nekojs_example:ruby", build => {
        build.maxStackSize = 16;
        build.rarity = "rare";
    });
});

StartupEvents.registry("block", event => {
    event.create("nekojs_example:ruby_block", build => {
        build.hardness = 2;
        build.resistance = 6;
        build.lightLevel = 3;
    });
});
```

- **Install**: `nekojs/startup_scripts/authoring-examples/registry.js` on both client and server before starting a disposable world.
- **Run & expect**: full process restart registers `nekojs_example:ruby` and `nekojs_example:ruby_block` (along with its automatic same-ID `BlockItem`; textures/lang files are supplied separately via resource packs). Test with `/give @s nekojs_example:ruby` and `/give @s nekojs_example:ruby_block`.

## Construct detached stacks with components

### [examples/server/item-components.js](../examples/server/item-components.js)

```js
// Detached stacks only: component decoding still needs the running instance registry and codec.
const exampleSword = Item.of("minecraft:iron_sword[damage=2]", 1);
const exampleStones = Item.of("minecraft:stone", 4);
console.info("Detached sword with damage 2:");
console.info(exampleSword);
console.info("Detached stone stack with count 4:");
console.info(exampleStones);
```

- **Install & run**: copy to `nekojs/server_scripts/authoring-examples/item-components.js` and run `/nekojs reload server` to create and log both in-memory `ItemStack` values.

## Share primitive configuration and schedule work

### [examples/startup/shared-config.js](../examples/startup/shared-config.js)

```js
// Restart the process after installing this STARTUP script. Store primitives, not player handles.
shared.authoringMessage = "Welcome to NekoJS";
```

### [examples/server/state-and-timer.js](../examples/server/state-and-timer.js)

```js
// Copy startup/shared-config.js first, then restart once. This counter is not saved to disk.
global.authoringLoads = (global.authoringLoads || 0) + 1;
console.info(`Authoring SERVER load #${global.authoringLoads}: ${shared.authoringMessage}`);
setTimeout(() => {
    console.info("Authoring timeout fired");
}, 1000);
```

- **Install**: `nekojs/startup_scripts/authoring-examples/shared-config.js` and `nekojs/server_scripts/authoring-examples/state-and-timer.js`.
- **Run & expect**: restart once, then open a world—logs `Authoring SERVER load #1: Welcome to NekoJS` and `Authoring timeout fired` ~1s later. Subsequent `/nekojs reload server` runs increment `global.authoringLoads`, keep `shared.authoringMessage`, and cancel pending timers from the previous generation. Store primitives in `global`/`shared`, never live entity/player handles.

## CommonJS: two files, one relative import

### [examples/modules/hello.cjs](../examples/modules/hello.cjs)

```js
// Copy this entry and lib/message.cjs together, preserving their relative paths.
const { formatGreeting } = require("./lib/message.cjs");
const message = formatGreeting("NekoJS");
console.info(message);
module.exports = { message };
```

### [examples/modules/lib/message.cjs](../examples/modules/lib/message.cjs)

```js
// This helper has no top-level side effects, even if discovered as an entry.
exports.formatGreeting = name => `Hello, ${name}!`;
```

- **Install & run**: copy to `nekojs/server_scripts/authoring-examples/modules/hello.cjs` and `nekojs/server_scripts/authoring-examples/modules/lib/message.cjs`, preserving `lib/`, then run `/nekojs reload server` (logs `Hello, NekoJS!`). Keep helper modules free of top-level side effects since recursive script discovery also evaluates files in subdirectories.

## Explicit TEST assertions

### [examples/test/assertions.js](../examples/test/assertions.js)

```js
// Place in test_scripts and run /nekojs test. This does not run on server reload.
Test.section("Authoring example assertions");
Test.assertEquals("minecraft:stick", ["minecraft", "stick"].join(":"), "identifier formatting");
Test.assertTrue(["oak", "birch"].includes("oak"), "membership check");
Test.assertThrows(() => { throw new Error("Expected example failure"); }, "failure is observed");
Test.summary();
```

- **Install & run**: copy to `nekojs/test_scripts/authoring-examples/assertions.js` and run `/nekojs test` (reports 3 passed assertions and 0 failures; also visible via `context.testRunReport` on in-mod MCP).

## Small smoke checks

### [examples/greeting.js](../examples/greeting.js)

```js
// Place in server_scripts. This example only writes a startup message.
console.info("NekoJS authoring example loaded");
```

### [examples/event-subscription.js](../examples/event-subscription.js)

```js
import { ServerEvents } from "nekojs:event/versioned";

// Place in server_scripts. Observe the recipe event without changing recipes.
ServerEvents.recipes(event => {
    console.info("NekoJS recipe authoring example loaded");
});
```

- **Install & run**: copy to `nekojs/server_scripts/authoring-examples/greeting.js` or `nekojs/server_scripts/authoring-examples/event-subscription.js` and run `/nekojs reload server` to verify basic script load and `ServerEvents.recipes` dispatch without modifying gameplay.

## Client JSX UI scenarios (NeoForge 26.x only)

All four `CLIENT` TSX examples require the `ClientUI` binding on **NeoForge 26.x** (skip on Fabric, 1.21.1, and dedicated servers). Install **one** example at a time and run `/nekojs reload client` because each script opens a Screen immediately on load (full component reference in [JSX UI](jsx-ui.md)):

### [examples/client/counter.tsx](../examples/client/counter.tsx)

```tsx
// CLIENT only: requires the ClientUI binding published on NeoForge 26.x.
import { UI } from "nekojs/jsx-runtime";

const count = UI.createSignal(0);
const host = ClientUI.screen("Authoring counter", false);
const root = UI.createRoot(() => (
    <screen>
        <column>
            <label id="count">{String(count.get())}</label>
            <button id="increment" onClick={() => count.update(value => value + 1)}>
                Increment
            </button>
        </column>
    </screen>
), host);
host.bindRoot(root);
host.open();
```

- **Counter**: copy [examples/client/counter.tsx](../examples/client/counter.tsx) to `nekojs/client_scripts/authoring-examples/counter.tsx` — minimal signal + button Screen (`0` -> `1` -> `2`).
- **Controls**: copy [examples/client/controls.tsx](../examples/client/controls.tsx) to `nekojs/client_scripts/authoring-examples/controls.tsx` — single-line `input` with clipboard/scrolling, `Toggle`, stepped `Slider`, inline `Select`, and shared `appearance` colors.
- **Forms & dialogs**: copy [examples/client/forms-and-dialogs.tsx](../examples/client/forms-and-dialogs.tsx) to `nekojs/client_scripts/authoring-examples/forms-and-dialogs.tsx` — `Tabs`, synchronous `validateForm` + `Validators`, modal `Dialog` confirmation, and read-only `<item>` icon/tooltip.
- **Workspace**: copy [examples/client/workspace.tsx](../examples/client/workspace.tsx) to `nekojs/client_scripts/authoring-examples/workspace.tsx` — three draggable/resizable/minimizable windows (`Notes`, `Tools`, `Preview`) managed by `createWorkspace` from `nekojs/jsx-workspace` with a bottom taskbar and `responsiveRect` bounds.
