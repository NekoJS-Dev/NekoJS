# Experimental MixinJS

MixinJS is an **experimental, development-only** feature (rejected in production environments) that pairs startup bytecode hook declarations with reloadable JS callbacks.

## 1. Enable in `nekojs/config/engine.toml`

MixinJS is off by default. Enable it in `<game>/nekojs/config/engine.toml` and **fully restart** the game or server (script reload and Probe do not toggle it):

```toml
[mixinjs]
enabled = true
```

## 2. Declare hooks (`nekojs/mixins/`)

Place `.mixin.js` or `.mixin.ts` files under `nekojs/mixins/` (isolated from normal scripts: only static `nekojs/mixin` and relative side-effect imports are allowed—no exports, top-level `await`, Java lookups, I/O, or network APIs):

```js
import { Mixin } from "nekojs/mixin";
Mixin.target("net.minecraft.world.entity.LivingEntity", target => {
    target.inject("getMaxHealth()F", "demo:max_health", build => {
        build.at = "RETURN";
        build.cancellable = true;
        build.scriptType = "SERVER";
        build.thread = "SERVER_MAIN";
        build.require = 1;
    });
});
```

- **Hook kinds & injection points**:
  - `target.inject(selector, id, build => ...)`: supports `at = "HEAD" | "RETURN" | "INVOKE"`. When `at = "INVOKE"`, set `build.target = "Lowner;name(args)ret"` and optionally `build.ordinal` (0-based call index, or `-1` for all matches).
  - `target.modifyArg(selector, id, build => ...)`: modifies one argument before method entry (`at = "HEAD"`) or before a nested call (`at = "INVOKE"` with `build.target` and optional `build.ordinal`). Set `build.index` (0-based argument index); `modifyArg` is non-cancellable.
- **Target specificity**: hooks match the exact declared method on that class (`set staticMethod = true` for static methods); subclass overrides that do not call `super` will not trigger the hook.
- **NeoForge 26.1.2 / 26.2.0 / 26.3.0**: startup automatically compiles `nekojs/mixins/` into `mods/nekojs-mixins-auto-<hash>.jar`. First-time generation or structural edits stop boot with `NEKO-4090` so you can restart cleanly into the new hook plan.
- **NeoForge 1.21.1 & Fabric (carrier JAR)**: build a carrier mod offline with `:common:packTool` (`mixins validate` or `mixins build` with `--source`, `--classes`, `--minecraft`, `--loader`, `--loader-version`, `--side`, `--output`), place it in `mods/`, and restart (note: the `26.2.0` / `26.3.0` repo nodes report runtime `--minecraft 26.2` / `26.3`).

## 3. Bind callbacks and refresh Probe

Once the hook plan is loaded at startup, bind callbacks in local `SERVER` or `CLIENT` scripts (remote/untrusted sources cannot bind Mixin hooks; one callback per hook ID):

```js
MixinEvents.inject("demo:max_health", event => {
    event.returnValue = 40;
});
MixinEvents.modifyArg("demo:scale_damage", event => {
    event.value = event.value * 2;
});
```

- **Lifecycle**: callback bodies hot-reload via `/nekojs reload server` or `client`, while adding/changing hook targets or descriptors in `nekojs/mixins/` requires a full restart. World exit clears active `SERVER`/`CLIENT` callbacks until reloaded.
- **Probe declarations**: `/nekojs probe` writes `mixins/jsconfig.json` + `typescript/@mixin/index.d.ts` for `nekojs/mixins/` authoring (works even while `enabled = false`), and emits typed `MixinEvents.inject` and `MixinEvents.modifyArg` overloads for `SERVER`/`CLIENT` once hooks are admitted at runtime.
- **Callback & ABI limits**:
  - Callbacks must run synchronously and return `undefined` (`self` and `args` are read-only; unhandled errors or invalid writes discard all mutations from that call).
  - Non-void cancellable `inject` hooks set `event.returnValue`; void cancellable `HEAD`/`INVOKE` hooks call `event.cancel()`; `modifyArg` hooks assign `event.value`.
  - Supported types: `boolean`, single-code-unit `char`, `byte`/`short`/`int`, `long` (`BigInt`, including `long[]`), finite `float`/`double`, `String`, assignable host object references, and native arrays (`HEAD`/`RETURN`/`INVOKE` for `inject`, `HEAD`/`INVOKE` for `modifyArg`; constructors, `<clinit>`, and `abstract`/`native`/`synthetic`/`bridge` methods are unsupported).
