# Client rendering and post effects

Platform availability in `CLIENT` scripts (import `ClientEvents` from `nekojs:event/versioned`):

- **NeoForge & Fabric**: `ClientEvents.hud` and `ClientEvents.screenRender` (Painter callbacks).
- **NeoForge only**: named `ClientEvents.hudRender`, `ClientEvents.worldRender`, and `ClientEvents.postEffects` (retained JSX Screens on NeoForge 26.x live in [JSX UI](jsx-ui.md)).

## Named HUD and world registrations (NeoForge)

```javascript
import { ClientEvents } from "nekojs:event/versioned";

// nekojs/client_scripts/render-example.js
ClientEvents.hudRender("nekojs:status", {
  layer: "foreground",
  priority: 10
}, ctx => {
  ctx.text("NekoJS status", 8, 8, 0xFFFFFFFF);
});

ClientEvents.worldRender("nekojs:origin-box", {
  layer: "late",
  priority: 0
}, ctx => {
  ctx.box(0, 64, 0, 1, 65, 1, 0xFF00FF00);
});
```

- **Signatures**: `(id, callback)` or `(id, options, callback)` (`options` also accepts a shorthand layer string or integer priority). Registering the same `id` twice in one reload replaces the earlier callback; `/nekojs reload client` swaps the active batch atomically.
- **Layers & priority**:
  - HUD layers: `"background"`, `"normal"` (default), `"foreground"`.
  - World layers: `"early"`, `"normal"` (default), `"late"`. Note that vanilla may clear the depth buffer before `late` (`AfterLevel`), so prefer `"normal"` for depth-occluded world outlines.
  - `priority`: finite 32-bit signed integer (default `0`, sorted ascending within each layer). Unknown keys, invalid layer names, or non-integer priorities fail registration.
- **Frame rules**: render contexts, matrices, and buffers are valid only for the current frame—never store them across frames. World `line` and `box` take world coordinates (camera offset is subtracted automatically). On NeoForge 26.2, each draw helper allocates a temporary GPU stage (~256 KiB minimum), so prefer one `ctx.box(...)` call over twelve `ctx.line(...)` calls.

## Post-effect declarations and runtime control (NeoForge)

```javascript
import { ClientEvents } from "nekojs:event/versioned";

// NeoForge 26.x: nekojs/client_scripts/effect-declarations.js
ClientEvents.postEffects(event => {
  event.register("nekojs:sample_blur", build => {
    build.blurRadius = 4;
    build.blurRounds = 1;
  });
});
```

- **Builder rules**: configure Bean properties inside `build => {}` (no `.build()`, and do not retain `build` outside the callback).
  - **NeoForge 26.x**: supports `chainJson`, fragment-shader, or blur declarations (`blurRadius` in `[0, 64]`, integer `blurRounds` in `[1, 8]`). Resource-pack chains live at `assets/<namespace>/post_effect/<path>.json`.
  - **NeoForge 1.21.1**: supports legacy `chainJson` or `program` declarations (`assets/<namespace>/shaders/post/<path>.json`). Check the target node's `.d.ts` before setting version-specific shader fields.
- **Checking & activating**: `PostEffects.hasDefinition(id)` checks registered script definitions; `PostEffects.isAvailable(id)` checks whether the backing shader resources are loaded and activatable.
- **Runtime control**: `PostEffects.set(id)`, `toggle(id)`, and `clear()` take effect immediately on the client outside the reload transaction—call them from events/UI actions rather than top-level script load, and call `PostEffects.clear()` before removing an active effect's script.
