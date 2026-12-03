# Stable and version API modules

NekoJS splits explicit module APIs into two stability tiers:

- **`stable`**: portable surface kept consistent across loaders and Minecraft versions.
- **`version` / `versioned`**: exposes the active node's native or loader-specific types. Check this instance's declarations for exact members.

```ts
import { ID, Native } from "nekojs/api/stable";
import { Item } from "nekojs/api/version";

const resource = ID.resource("minecraft:stone");
const nativeId = Native.ids.toNative(resource);
const restored = Native.ids.fromNative(nativeId);
```

## Module routes

| Kind | Built-in (`nekojs`) | Third-party plugin (`<owner>`) |
|---|---|---|
| Binding modules | `nekojs/api/stable`, `nekojs/api/version` | `nekojs/plugins/<owner>/api/stable`, `nekojs/plugins/<owner>/api/version` |
| Event virtual modules | `nekojs:event/stable`, `nekojs:event/versioned` | `nekojs:event/stable/<owner>`, `nekojs:event/versioned/<owner>` |

- Built-in `nekojs/api/stable` exports `ID`, `Native`, and (`CLIENT` only) `I18n`; `nekojs/api/version` exports `Item` (plus `NativeEvents` on NeoForge `STARTUP`).
- Note the spelling difference on versioned routes: Binding modules end in `/api/version` (for example `nekojs/plugins/myaddon/api/version`), whereas Event modules use `nekojs:event/versioned` (legacy `nekojs/api/stable/<owner>` and `nekojs/api/version/<owner>` routes were removed).
- ESM `import` and CommonJS `require(...)` return the same frozen namespace (`const { ID } = require("nekojs/api/stable")`).
- Ordinary global Bindings (such as `Item`) and domain modules (such as `nekojs/commands`) remain unchanged. Java and built-in Event Groups have **no global aliases** and must be imported; script-created dynamic groups remain global (`ScriptEvents` itself is imported from `nekojs:event/versioned`).
- Module event listeners must be synchronous functions (do not return a Promise).

## ID and native values

- `ID.of(...)`: permissive parser (defaults namespace to `nekojs`).
- `ID.resource(...)`: strict `[a-z0-9_.-]+:[a-z0-9/._-]+` parser (defaults namespace to `nekojs`, no trimming or lowercasing; invalid inputs throw `NEKO-4056`).
- `Native.ids.toNative` / `fromNative`: convert between `ID` and the active node's native identifier class with strict validation.

## Native entity conversion

`Native.entities` converts between native Minecraft entities and portable stable views (`StableEntity`, `StableLivingEntity`, `StablePlayer`, `StableServerPlayer`) **during a synchronous event callback**:

- `fromNative(entity)` wraps a native entity in its most specific stable view.
- `toNative(view)`, `toNativeLivingEntity(view)`, `toNativePlayer(view)`, and `toNativeServerPlayer(view)` unwrap the live Minecraft entity (invalid or expired views throw `NEKO-4067`). Do not retain unwrapped native entities after the callback returns.

```ts
import { Native } from "nekojs/api/stable";
import { PlayerEvents } from "nekojs:event/stable";

PlayerEvents.chat(event => {
    const player = event.player?.asServerPlayer();
    if (!player) return;
    const nativePlayer = Native.entities.toNativeServerPlayer(player);
    const stablePlayer = Native.entities.fromNative(nativePlayer).asServerPlayer();
    console.info(stablePlayer?.uuid);
});
```

## Stable server ticks

`ServerEvents.tickPre` and `tickPost` from `nekojs:event/stable` work identically on NeoForge and Fabric:

```ts
import { ServerEvents } from "nekojs:event/stable";

ServerEvents.tickPre(event => {
  if (event.tick % 20 === 0) console.info("Server tick", event.tick);
});
ServerEvents.tickPost(event => {
  console.info("Completed tick", event.tick);
});
```

`event` (`StableServerTickEvent`) exposes a read-only `tick` counter matching the server's native `getTickCount()` (starts at `1`, matches between `tickPre` and `tickPost`, unaffected by script reloads, non-cancellable). Import `ServerEvents` from `nekojs:event/versioned` instead when you need native server tick members.
