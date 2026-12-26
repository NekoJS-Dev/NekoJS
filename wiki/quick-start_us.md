<!-- wiki-page: quick-start; locale: us -->

> **English** · [中文](quick-start_cn)

<a id="wiki-section-1"></a>
# Quick start

This page walks you through installing NekoJS, writing your first script, changing a recipe and adding a new item. It takes about 15 minutes.

<a id="wiki-section-2"></a>
## 1. Install

Choose files that match your Minecraft version and loader.

- Download **NekoJS** from [GitHub Releases](https://github.com/NekoJS-Dev/NekoJS/releases) or [CurseForge](https://www.curseforge.com/minecraft/mc-mods/nekojs). Starting with `1.2.0-beta-1`, choose a JAR whose name starts with `nekojs-fabric-` for Fabric or `nekojs-neoforge-` for NeoForge.
- **[Graal](https://www.curseforge.com/minecraft/mc-mods/graal)**: the dependency that actually runs JavaScript. Use **GraalMC 25.5.0 or newer on both loaders**. The pinned downloads are [NeoForge on Modrinth](https://modrinth.com/mod/bjcrgPcA/version/O8qtoV6d) and [Fabric on CurseForge (file 9555615)](https://www.curseforge.com/minecraft/mc-mods/graal/files/9555615).
- On Fabric, also install **[Fabric API](https://www.curseforge.com/minecraft/mc-mods/fabric-api)**.

Put the downloaded JARs in the `mods/` folder and start the game.

> Each Minecraft version and loader combination ships one NekoJS mod jar for both clients and dedicated servers. There is no separate `-server` jar.

> NekoJS does not bundle ICU4J. Both pinned GraalMC 25.5.0 builds include relocated ICU for GraalJS, so no separate ICU library is needed for that runtime.

> If Graal is too old, any script that uses a regular expression fails with `No language for id regex found`. Update Graal when you see this.

<a id="wiki-section-3"></a>
## 2. The nekojs folder

After the first launch, your game folder contains a new `nekojs/` folder. The first four directories correspond to the four Script Types.

```text
nekojs/
├── startup_scripts/   # Startup scripts: register new items and blocks. Restart the game after changes
├── server_scripts/    # Server scripts: change recipes, listen to game events. Apply with /nekojs reload
├── client_scripts/    # Client scripts: HUD, key bindings, screens. Apply with /nekojs reload client
├── test_scripts/      # Test scripts: only run when you execute /nekojs test
├── assets/            # Resources: textures, models, language files
├── data/              # Data pack content
├── packs/             # Optional: package scripts for distribution, see "Script packs"
└── config/            # Configuration files, see "Configuration"
```

Script files can be `.js`, `.ts`, `.jsx`, `.tsx`, `.mjs`, `.cjs` or `.py`. If you are new, use `.js`.

> A script in the wrong folder is the most common reason a script "does nothing". Recipe changes belong in `server_scripts`; item registration belongs in `startup_scripts`. See [Script basics](script-basics_us).

<a id="wiki-section-4"></a>
## 3. Your first script

Create `nekojs/server_scripts/hello.js`:

```javascript
console.info('Hello, NekoJS!')
```

Enter a world. If a world is already open, run:

```text
/nekojs reload
```

Then open `logs/nekojs/server.log` in your game folder and you will see `Hello, NekoJS!`. Each script type has its own log: `startup.log`, `server.log`, `client.log` and `test.log`.

> After saving a server script, run `/nekojs reload` and wait for the final result.

<a id="wiki-section-5"></a>
## 4. Change a recipe

Create `nekojs/server_scripts/recipes.js`:

```javascript
import { ServerEvents } from "nekojs:event/versioned";

ServerEvents.recipes(event => {
  // Remove every recipe that outputs sticks
  event.remove({ output: 'minecraft:stick' })

  // Add: 1 cobblestone makes 4 sticks
  event.shaped(Item.of('minecraft:stick', 4), [
    'C'
  ], {
    C: 'minecraft:cobblestone'
  }).id('nekojs:cobble_to_sticks')
})
```

Run `/nekojs reload` and wait for the recipe reload to succeed. Put one cobblestone in a crafting table and you get 4 sticks. The original stick recipes are gone.

If the command reports a recipe replay failure, check `/nekojs error`, fix the problem and reload again. If crafting works but a recipe viewer such as JEI still shows the old recipes, try re-entering the world. To undo the change, delete the file and reload again.

See [Recipe system](recipe-system_us) for more.

<a id="wiki-section-6"></a>
## 5. Add a new item

New items must be registered in a **startup script**. Create `nekojs/startup_scripts/items.js`:

```javascript
import { StartupEvents } from "nekojs:event/versioned";

StartupEvents.registry('item', event => {
  event.create('mymod:cool_gem', build => {
    build.maxStackSize = 16
    build.rarity = 'rare'
    build.texture('mymod:item/cool_gem')
  })
})
```

**Restart the game** (startup scripts cannot be reloaded), then run `/give @s mymod:cool_gem`.

`build.texture(...)` tells NekoJS to generate the item model. You still need to provide the texture and name. Until then the item shows a purple-and-black texture and the translation key `item.mymod.cool_gem`.

- Texture: put a PNG at `nekojs/assets/mymod/textures/item/cool_gem.png`
- Name: write `{ "item.mymod.cool_gem": "Cool Gem" }` to `nekojs/assets/mymod/lang/en_us.json`

> Once an item has been used in a save, do not delete its registration script, or the items in that save are lost. Try new content in a test world first.

See [Registering new content](registering-new-content_us) for more.

<a id="wiki-section-7"></a>
## 6. Turn on code completion

NekoJS can generate type declarations from your current game, including the mods you have installed, so VS Code can suggest events, methods and item IDs.

1. Run `/nekojs probe` in game and wait for the TypeScript declarations to finish generating.
2. In VS Code, **open the `nekojs/server_scripts` folder** (not the whole game folder).
3. Open `recipes.js` from the example above. Keep `import { ServerEvents } from "nekojs:event/versioned"` and type `ServerEvents.` to see suggestions.

Run `/nekojs probe` again after adding mods or registering new content.

Run `/nekojs probe python` to generate Python stubs. Plain `/nekojs probe` generates only TypeScript declarations. Put `from nekojs import *` at the top of each `.py` file for code completion. The transpiler removes that line. Import Event Groups through a local JavaScript module as shown in [Python scripts](python-scripts_us).

<a id="wiki-section-8"></a>
## 7. Next steps

- [Script basics](script-basics_us): the four script types, load order, and how to find errors.
- [Commands](commands_us): every `/nekojs` command.
- [Event reference](event-reference_us): which game events you can listen to.
- [Global bindings](global-bindings_us): ready-to-use helpers such as `Item`, `Text` and `JsonIO`.
- [FAQ](faq_us): start here when something goes wrong.

<!-- wiki-nav -->

---

[Previous: Platforms and compatibility](platform-compatibility_us) · [Contents](Home) · [Next: Configuration](configuration_us)
