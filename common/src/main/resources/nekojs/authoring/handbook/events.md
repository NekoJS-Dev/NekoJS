# Events

Java plugin and built-in Event Groups are **not** globals—import them before subscribing (see [API modules](api-modules.md)):

- **`nekojs:event/stable`**: portable events and entity views shared across NeoForge and Fabric (`import { ServerEvents } from "nekojs:event/stable"`).
- **`nekojs:event/versioned`**: loader-native or wrapper events (`import { ServerEvents } from "nekojs:event/versioned"`).
- **Plugin Event Groups**: append `/<owner>` (for example `nekojs:event/versioned/myaddon`).
- **Dynamic script events**: script-created groups stay global, while their `ScriptEvents` registrar is imported from `nekojs:event/versioned`.
- **NeoForge native bus (`STARTUP`)**: `NativeEvents` is exported from `nekojs/api/version`.

## Subscription rules

- **Syntax**: `EventGroup.eventName(event => { ... })`, or `EventGroup.eventName(selector, event => { ... })` when the event requires a string target/registry ID (such as `StartupEvents.registry("item", ...)`—see [Registry builders](registry-builders.md)).
- **Check instance declarations**: verify the event and payload fields in the current Script Type's `.d.ts` or snapshot. Same-named versioned events can expose different native members across loaders—for example, versioned `PlayerEvents.loggedIn` exposes `event.entity` on NeoForge and `event.player` on Fabric (or use `nekojs:event/stable` where `event.player` is uniform).
- **Cancellation**: on cancellable NekoJS events, `return true` from the callback to cancel. Do not call `event.cancel()` unless the specific native payload explicitly declares it.
- See [scripting examples](scripting-examples.md) for runnable login, recipe, and timer handlers.

## Stable player and entity roles (`nekojs:event/stable`)

Common role properties on `stable` event payloads (`null` when absent):

- **`PlayerEvents`**: `event.player` (plus `event.originalPlayer` on clone/respawn when distinct, and `event.target` on `entityInteract`). Client player/key events expose `event.player` when a local player exists.
- **`EntityEvents`**: `event.entity` (damage events also expose `sourceEntity` and `directSourceEntity`).
- **Block & item events**: `event.actor` (entity item interactions also expose `event.target`).
- **Other events**: command execution exposes `sourceEntity`; explosions expose `directSourceEntity` and `indirectSourceEntity`; per-player datapack sync exposes `player`; stage events identify players by UUID.

Portable view hierarchy (`StableEntity` -> `StableLivingEntity` -> `StablePlayer` -> `StableServerPlayer`):

| Type | Narrowing method | Properties |
|---|---|---|
| `StableEntity` | — | `name`, `uuid`, `typeId`, `dimension`, `x`, `y`, `z`, `alive`, `clientSide` |
| `StableLivingEntity` | `asLivingEntity()` | + `health`, `maxHealth` |
| `StablePlayer` | `asPlayer()` | + `creative`, `spectator`, `stages` |
| `StableServerPlayer` | `asServerPlayer()` | + `latency` (ms) |

Narrowing methods return `null` when the entity is not of that subtype:

```ts
import { PlayerEvents } from "nekojs:event/stable";

PlayerEvents.chat(event => {
    const player = event.player;
    if (!player) return;
    console.info(player.name, player.health, event.message);
    const serverPlayer = player.asServerPlayer();
    if (serverPlayer) console.info(serverPlayer.latency);
});
```

Scalar fields on `event` (like `event.playerUuid` or `event.x`) keep their captured snapshot values, whereas entity view properties read live state during the synchronous callback—copy any values you need before returning. For unwrapping native entities, see [Native entity conversion](api-modules.md#native-entity-conversion).
