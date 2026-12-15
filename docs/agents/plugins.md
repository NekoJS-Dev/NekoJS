# NekoJS Java plugin guide

Reference for Java contributors and addon authors implementing `NekoJSPlugin` hooks. For general engine invariants and verification commands, see [coding.md](coding.md).

## Publishing Bindings to explicit modules

Register module-scoped Bindings in `registerBinding(BindingRegistry)` with an explicit public view interface (`NEKO-4057` on missing owner, duplicate export, or invalid target):

```java
registry.register(Binding.of("Widget", helper, WidgetView.class), expose -> expose.stable());
```

- `expose.stable()` publishes to `nekojs/plugins/<owner>/api/stable` (built-in owner uses `nekojs/api/stable`).
- `expose.versioned()` publishes native-dependent helpers to `nekojs/plugins/<owner>/api/version` (note `/api/version`, not `versioned`).
- Registering with the `expose` overload is module-only; call the plain `registry.register(Binding.of(...))` overload too only when a global Binding is also intended.

## Publishing Event Groups

- Plain `group.server(name, type)`, `client(...)`, and `startup(...)` publish to `nekojs:event/versioned` (or `/<owner>` for plugins) by default.
- A trailing `api -> { ... }` callback overrides the default (`group.add(...)` without a callback stays internal). Place the callback last, after any dispatch key or bus.

```java
var group = EventGroup.of("MachineEvents");
var changed = group.server("changed", ChangedEvent.class, api -> {
    api.versioned();
    api.stable().view(ChangedView.class, event -> new ChangedView(event.getCount()))
            .scriptTypes(ScriptType.SERVER);
});
var ready = group.server("ready", ReadyEvent.class, api -> api.stable());
// In registerEvents / registerClientEvents:
registry.register(group);
```

- `api.stable()` without `.view(...)` uses the declared payload directly; both payload and any dispatch key must pass portable-type validation.
- `.view(View.class, converter)` projects the source event for that target only (rejected on cancellable buses unless control mapping is supported). Projected callbacks must run synchronously.
- `.scriptTypes(...)` narrows visibility within the source event's allowed Script Types.
- Register each group once; disjoint events under the same owner and group name merge, while duplicate event names fail.
- Probe writes `@special/api-modules.json` so `ApiModuleBaseline` can detect accidental `stable` removals or signature contractions.

## Adding a named STARTUP builder

For an [already open registry](../../src/main/java/com/tkisor/nekojs/wrapper/registry/gen/NekoRegistryPointsPlugin.java), implement `RegistryTypesPoint.Contributor` on your `@RegisterNekoJSPlugin` class. The [test addon](../../src/test/java/com/tkisor/nekojs/wrapper/registry/gen/StartupRegistryScriptFixture.java) reuses the villager builder under a new name:

```java
@Override
public void registerRegistryTypes(RegistryTypesPoint.RegistryTypesCollector collector) {
    collector.registerType(Registries.VILLAGER_TYPE, "art", VillagerTypeBuilder.class, VillagerTypeBuilder::new);
}
```

```js
import { StartupEvents } from "nekojs:event/versioned";
StartupEvents.registry("villager_type", event => {
    event.create("mymod:scholar_variant", "art", build => {});
});
```

The builder class supplies the TypeScript and Python declarations; the factory creates each builder. Call `setDefault` only to change what unnamed calls create.

A factory alone does not make a registry writable. For a new static registry, the host must install it and a `RegistryInfosPoint.Contributor` must call `collector.openStartupRegistry(key)`.

## Customizing TypeScript output (`@ScriptOutput`)

Use `@ScriptOutput("TypeScript expression")` on Java methods or getters when reflection cannot express the returned JS shape:

- Affects generated TypeScript declarations only (does not convert runtime values or auto-discover extra type dependencies; explicit Probe type edits still take precedence).
- Use resolvable inline `import(...)` types for external references, and intersect with the Java type when host methods remain callable.

## Registering language frontends and preflight checks

### Language frontends (`registerScriptCompilers`)

Call `registrar.registerFrontend(id, implementationRevision, languageId, extensions, compiler, semantics)` on `ScriptCompilerRegistrar` with an `IScriptCompiler` (named registration also makes it an automatic candidate; legacy `register` / `registerLanguage` / `replaceLanguage` stay unnamed):

```java
var semantics = new FrontendSemantics(
        FrontendSemantics.JAVASCRIPT_SOURCE,
        FrontendSemantics.JAVASCRIPT_OUTPUT,
        Set.of());
registrar.registerFrontend("example:js", "1", "javascript", Set.of(".js"), compiler, semantics);
```

- Use a unique lowercase `namespace:path` ID and bump `implementationRevision` when pipeline-visible behavior changes (`NEKO-1026` on invalid registration, `NEKO-1027` on unknown ID or unsupported extension).
- Built-in IDs: `nekojs:javascript` (`.js`, `.mjs`, `.cjs`), `nekojs:typescript` (`.ts`), `nekojs:jsx` (`.jsx`), `nekojs:tsx` (`.tsx`), `nekojs:python` (`.py`).
- Probe backends referenced from `engine.toml` must share an authoring capability via `ProbeBackend.authoringCapabilities()` (built-ins: `nekojs:typescript-authoring/v1`, `nekojs:python-authoring/v1`).

### Preflight checks (`registerScriptPreflights`)

Register a root-owned `ScriptPreflight` provider on `nekojs:script_preflights` (`NEKO-1028` on invalid registration/request, `NEKO-1029` on worker failure):

```java
@Override
public void registerScriptPreflights(ScriptPreflightRegistry registry) {
    registry.register(new ScriptPreflight() {
        @Override
        public Descriptor descriptor() {
            return new Descriptor("example:js-output", "1",
                    Map.of(Stage.OUTPUT, Set.of(FrontendSemantics.JAVASCRIPT_OUTPUT)),
                    Set.of(Scope.FULL, Scope.BINDINGS_ONLY), Set.of());
        }

        @Override
        public Worker open() {
            return request -> List.of();
        }
    });
}
```

- `Worker` instances are shared across `ScriptType` owner threads: keep state thread-safe, return `Diagnostic` values (1-based line/column, optional 0-based UTF-16 offset or `-1`), and release resources in `close()`.
