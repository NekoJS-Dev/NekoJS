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
  - `target.inject(selector, id, build => ...)`: supports `at = "HEAD" | "TAIL" | "RETURN" | "INVOKE" | "FIELD"`, plus `build.priority` (default `1000`). When `at = "INVOKE"`, set `build.target = "Lowner;name(args)ret"` and optionally `build.shift = "BEFORE" | "AFTER"` and `build.ordinal` (`-1` for all matches). When `at = "FIELD"`, set `build.target = "Lowner;field:desc"`, `build.opcode = "GETFIELD" | "PUTFIELD" | "GETSTATIC" | "PUTSTATIC"`, and optionally `build.shift` / `build.ordinal`. `RETURN` also supports `build.ordinal`.
  - `target.modifyArg(selector, id, build => ...)`: modifies one argument before method entry (`at = "HEAD"`) or before a nested call (`at = "INVOKE"` with `build.target` and optional `build.ordinal`). Set `build.index` (0-based argument index) and optional `build.priority`; `modifyArg` is non-cancellable.
  - `target.modifyConstant(selector, id, build => ...)`: modifies a literal constant inside the method by setting one of `intValue`, `longValue`, `floatValue`, `doubleValue`, or `stringValue`, plus optional `build.ordinal` and `build.priority` (non-cancellable).
  - `target.redirect(selector, id, build => ...)`: intercepts a nested call (`build.target = "Lowner;name(args)ret"`, non-`<init>`) with optional `build.ordinal`, `build.invokeStatic`, `build.invokeInterface`, and `build.priority` (non-cancellable in declaration; callback replaces or cancels the call).
- **Target specificity**: hooks match the exact declared method or constructor (`<init>(...)V`) on that class (`staticMethod = true` for static methods; constructors do not support `at = "HEAD"`). Subclass overrides that do not call `super` will not trigger the hook.
- **NeoForge 26.1.2 / 26.2.0 / 26.3.0 / 26.4.0**: startup automatically compiles `nekojs/mixins/` into `mods/nekojs-mixins-auto-<hash>.jar`. First-time generation or structural edits stop boot with `NEKO-4090` so you can restart cleanly into the new hook plan.
- **NeoForge 1.21.1 & Fabric (carrier JAR)**: build a carrier mod offline with `:common:packTool` (`mixins validate` or `mixins build` with `--source`, `--classes`, `--minecraft`, `--loader`, `--loader-version`, `--side`, `--output`), place it in `mods/`, and restart (note: the `26.2.0` / `26.3.0` / `26.4.0` repo nodes report runtime `--minecraft 26.2` / `26.3` / `26.4`).

## 3. Bind callbacks and refresh Probe

Once the hook plan is loaded at startup, bind callbacks in local `SERVER` or `CLIENT` scripts (remote/untrusted sources cannot bind Mixin hooks; one callback per hook ID):

```js
MixinEvents.inject("demo:max_health", event => {
    event.returnValue = 40;
});
MixinEvents.modifyArg("demo:scale_damage", event => {
    event.value = event.value * 2;
});
MixinEvents.modifyConstant("demo:max_stack", event => {
    event.value = 99;
});
MixinEvents.redirect("demo:redirect_scale", event => {
    event.returnValue = event.args[0] * 2n;
});
```

- **Lifecycle**: callback bodies hot-reload via `/nekojs reload server` or `client`, while adding/changing hook targets or descriptors in `nekojs/mixins/` requires a full restart. World exit clears active `SERVER`/`CLIENT` callbacks until reloaded.
- **Probe declarations**: `/nekojs probe` writes `mixins/jsconfig.json` + `typescript/@mixin/index.d.ts` for `nekojs/mixins/` authoring (works even while `enabled = false`), and emits typed `MixinEvents.inject`, `MixinEvents.modifyArg`, `MixinEvents.modifyConstant`, and `MixinEvents.redirect` overloads for `SERVER`/`CLIENT` once hooks are admitted at runtime.
- **Callback & ABI limits**:
  - Callbacks must run synchronously and return `undefined` (`self`, `target`, and `args` are read-only; unhandled errors or invalid writes discard all mutations from that call).
  - Non-void cancellable `inject` hooks set `event.returnValue` (non-null at `RETURN`/`TAIL`); void cancellable non-terminal `inject` hooks (`HEAD`/`INVOKE`/`FIELD`) call `event.cancel()`; `modifyArg` and `modifyConstant` hooks assign `event.value`; `redirect` hooks expose `self`, `target` (`null` if `invokeStatic`), `args`, plus `event.returnValue` (non-void) or `event.cancel()` (void).
  - Supported types: `boolean`, single-code-unit `char`, `byte`/`short`/`int`, `long` (`BigInt`, including `long[]`), finite `float`/`double`, `String`, assignable host object references, and native arrays. Constructors (`<init>(...)V`, except `HEAD`) are supported; `<clinit>` and `abstract`/`native`/`synthetic`/`bridge` methods are unsupported.
