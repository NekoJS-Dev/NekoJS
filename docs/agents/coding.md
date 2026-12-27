# NekoJS coding guide

Project-specific conventions, runtime invariants, error codes, and verification commands. See [AGENTS.md](../../AGENTS.md) for repo layout and top-level boundaries.

## Key terms

Only the terms people commonly mix up:

- **Plugin Hook vs. Script Event**: a **Plugin Hook** is a Java method on `NekoJSPlugin` (wrapping an Extension Point or lifecycle callback); a **Script Event** is a JS callback registered on an Event Group (`ServerEvents.xxx(event => {})`).
- **Extension Point vs. Contributor**: an **Extension Point** collects one kind of plugin contribution (e.g. bindings, events, recipe schemas); a **Contributor** is the interface a plugin implements to supply items to that point.
- **`global` vs. `shared` vs. `globalThis`**: `global` is in-memory state shared across scripts of one `ScriptType` (`STARTUP`, `SERVER`, `CLIENT`, `TEST`); `shared` is in-memory state shared across `ScriptType`s in one runtime. Neither is JS `globalThis`, and neither is persisted to saves or synced over the network.

## Script API

Keep existing public names and overloads backwards-compatible unless a breaking migration is planned (document migrations in the wiki, not in runtime error messages).

- **Event groups** (example: [ServerEvents.java](../../src/main/java/com/tkisor/nekojs/bindings/event/ServerEvents.java); Java plugin publication, `@ScriptOutput`, and compiler/preflight hooks: [plugins.md](plugins.md)):
  - Scripts subscribe via `EventGroupName.eventName(event => {})` (lower camel case), with required selectors before the callback. Put event-specific data/actions on `event` and general helpers on a Binding.
  - Define groups in Java with `EventGroup.of(...)`, declare all events before freezing, and register the group once in `registerEvents` (or `registerClientEvents` for client).
  - Plain `group.server(...)` / `client(...)` / `startup(...)` declarations publish to `versioned` by default; `stable` requires a portable declared payload or `.view(...)` converter.
- **Bindings** (example: [NekoJSCorePlugin.java](../../src/main/java/com/tkisor/nekojs/core/NekoJSCorePlugin.java)):
  - Register in `registerBinding(BindingRegistry)`. Third-party Binding modules use `nekojs/plugins/<owner>/api/stable` or `nekojs/plugins/<owner>/api/version` (separate from event virtual modules).
  - For dynamic proxies, pass the exposed interface via `Binding.of(name, value, valueType)` so generated declarations match runtime access.
- **Builders**: put identifying arguments first and the configuration callback last (`event.create(id, build => { build.displayName = "Example"; })`). Keep the event object and builder separate, and don't require a trailing `.build()` unless an existing API already does.
- **Bean properties**: expose JavaBean accessors as properties (`getXxx()` -> `obj.xxx`, `setXxx(v)` -> `obj.xxx = v`) matching actual read/write support, keeping parameterized methods as methods. Verify property access on the actual script-visible wrapper or proxy—a Java getter/setter name alone doesn't guarantee exposure.

## Runtime, threads, and state

Keep these invariants when touching engine lifecycle, reload, threading, or persistence:

- **Root vs. plugin ownership**: [NekoRuntimeRoot](../../common/src/main/java/com/tkisor/nekojs/core/lifecycle/NekoRuntimeRoot.java) owns root-level resources. [NekoPluginRuntime](../../common/src/main/java/com/tkisor/nekojs/core/plugin/NekoPluginRuntime.java) survives ordinary script reloads and is not re-bootstrapped on reload.
- **Generation cleanup**: every per-generation GraalJS `Context`, listener, timer, and handle must belong to [ResourceTracker](../../common/src/main/java/com/tkisor/nekojs/core/lifecycle/ResourceTracker.java) with an explicit cleanup path. Closing an old generation must not tear down root-owned plugin resources.
- **Safe reload handoff**: build and validate the `candidate` generation before swapping it to `active` on the owning thread. Keep live callbacks, timers, bindings, and registry mutations on `active` until the swap. On failure, dispose the candidate and keep `active` running with no duplicate callbacks.
- **Thread confinement**: GraalJS `Context` and guest objects are single-threaded—concurrent collections do not make them thread-safe. Marshal cross-thread calls to the owning thread and serialize `evaluate`, `reload`, and `close` per `ScriptType`, with `close` taking priority.
- **User-file safety**: on error, preserve existing user files (configs, saves, pdata, packs, workspace files) instead of overwriting them or silently falling back to empty defaults. Persistent migrations must back up first and replace atomically.
- **Shared state**: [GlobalStateStores](../../common/src/main/java/com/tkisor/nekojs/core/state/GlobalStateStores.java) tracks top-level keys only for `global` and `shared` during reload—nested object mutations, world/file side effects, and cross-process sync are neither rolled back nor synchronized.

## Accessing Minecraft and loader internals

Follow this order before reaching into non-public classes or members:

1. **Public API first**: check for an existing vanilla, NeoForge, or Fabric API (or shared compat facade) that already exposes the behavior cleanly.
2. **Prefer Mixin**: when no suitable public API exists, use Mixin (`@Inject`, `@Accessor`, `@Invoker`) instead of reflection so target mismatches fail fast at load/compile time (register in the matching `nekojs*.mixins.json` configs).
3. **Access Transformer for visibility gaps**: if NeoForge has stricter member/constructor visibility than Fabric, widen it in [accesstransformer.cfg](../../src/main/resources/META-INF/accesstransformer.cfg) (and mirror in [nekojs-fabric.accesswidener](../../src/fabric/resources/nekojs-fabric.accesswidener) when Fabric is the stricter side).
4. **Avoid reflection**: do not use `java.lang.reflect` or `MethodHandles` for game/loader internals unless public APIs, Mixins, and AT/AW genuinely cannot express the access (e.g. dynamic user-class inspection in Probe/interop).

## Adding a plugin collection point

Keep direct callback hooks separate from collection points. Adding a collection point requires updating four places together:

1. Its `Extension Point` definition.
2. The default hook on [NekoJSPlugin](../../common/src/main/java/com/tkisor/nekojs/api/NekoJSPlugin.java).
3. Registration in [NekoBuiltinPointsPlugin](../../common/src/main/java/com/tkisor/nekojs/core/plugin/NekoBuiltinPointsPlugin.java).
4. Pairing coverage in [PluginHookPairingTest](../../common/src/test/java/com/tkisor/nekojs/core/plugin/PluginHookPairingTest.java).

## Comments and Java doc syntax

Write all new or modified Java/Gradle/script code comments, `///` doc comments, `TODO`s, and test assertion messages in **English**—do not mimic Chinese from surrounding legacy comments or let a Chinese prompt bleed into source files (only untouched legacy comments, localization files, and exact test fixtures stay in Chinese).

For Java documentation comments, use `///` Markdown syntax (JEP 467) instead of `/** ... */` across **every** module—including Java 21 modules like `common/` and `common-api-processor/` (`javac` 21 accepts `///` as line comments, and `///` avoids `/* ... */` block-comment conflicts inside Stonecutter `//? if` guards; example: [Binding.java](../../common/src/main/java/com/tkisor/nekojs/api/data/Binding.java)):

- Use standard Markdown (`` `code` ``, fenced ` ``` ` blocks, lists, and `[Type#member]` / `[param]` references) instead of HTML tags (`<p>`, `<ul>`) or `{@code}` / `{@link}`.
- `@param`, `@return`, and `@throws` tags still work inside `///` when needed; leave untouched `/** ... */` comments as-is unless already editing them.

### What an API doc may promise

Javadoc on a public API type or member is user-facing: treat every sentence in it as something a caller may rely on and a future implementation must keep. Write it accordingly.

- **Promise less, not more.** If a detail is incidental—the walk happens to descend in a fixed order, a cache happens to fill on first use, a collection happens to come back sorted—either leave it out or say explicitly that there's no promise on it. A published guarantee costs every later implementation and is hard to withdraw; omitting it costs the reader nothing as long as the observable behaviour is stated.
- **Do not name internals.** Never link or mention a class, field, or method that exists only to implement the API (package-private helpers, walkers, caches, sentinels). A doc reference reads as an invitation to use it, and it freezes the implementation shape into the contract. Package-private types document their own mechanism instead—that is what they are for.
- **Describe what a caller observes, not how it is achieved.** "The same instance is visited only once" is behaviour—keep it. "The visited set is shared across the walk" is implementation—drop it.
- **Keep implementation notes out of the contract.** Ordering, threading, laziness, and allocation belong in a code comment on the implementing class, or—when the note has to sit next to the contract—in an `@implNote` paragraph, which Javadoc marks as non-contract. Neither belongs in the description a caller reads as a promise.

## Logging, i18n, and diagnostic codes

Prefer i18n whenever the target surface supports localization (`Component.translatable` / `TextValue.translatable` backed by `assets/nekojs/lang/{en_us,zh_cn}.json` for player chat, command feedback, and in-game UI); otherwise write messages in **English** (developer logs, Java exceptions, CLI output, and standalone compile-time/annotation-processor diagnostics)—never hardcode Chinese text in Java code.

Use the module's logger (no `System.out` or `printStackTrace`). Problem logs should state what failed, the outcome, and locating context (file/line, `ScriptType`, generation, phase, owner), attaching the cause once at the reporting layer.

Every developer-facing runtime problem log or exception needs a stable `[NEKO-nnnn]` code (routine progress logs and localized player UI/chat messages have no code):

- **Stability**: never renumber a code when rewording or reuse it for a different failure. Use the same code for the same failure across all call sites and nodes.
- **Areas** (pick the next free code in the wiki table): `1xxx` script loading/reload · `2xxx` log limits & data fallbacks · `3xxx` script sync · `4xxx` registration/bindings · `5xxx` recipes/data · `6xxx` client JSX UI visual/resources · `7xxx` client JSX UI runtime/lifecycle · `8xxx` UI inspector.
- **Message language**: write new or rewritten messages in English (`[NEKO-10xx] Failed to reload SERVER scripts at server_scripts/main.js:42; generation 12 remains active.`). Leave untouched legacy Chinese messages intact, and keep any message asserted verbatim by existing tests unchanged.
- **Wiki sync**: update both [wiki/error-reference_us.md](../../wiki/error-reference_us.md) and [wiki/error-reference_cn.md](../../wiki/error-reference_cn.md) in the same change.

## Verification

[NekoJS CI Build](../../.github/workflows/ci-build.yml) runs when you open a PR against `main` or `master` and whenever you push new commits to that PR. No local verification command or Git hook is required.

Open the PR's **Checks** tab for the latest commit:

- **Behavior change:** Check `Common checks and Probe` for engine failures or the affected `Build node` job, such as `Build node (26.4.0-fabric)`.
- **New stable event:** The common job checks the [portable contract](../../common/src/main/java/com/tkisor/nekojs/api/event/CommonStableEvents.java). Node builds run registration, dispatch and [declaration tests](../../src/test/java/com/tkisor/nekojs/platform/DeclaredEventSurfaceGoldenTest.java) on both loaders.
- **New named builder:** Node builds run named creation tests and compare [builder snapshots](../../src/test/java/com/tkisor/nekojs/wrapper/registry/gen/RegistryBuilderSurfaceGoldenTest.java) from the [production registrations](../../src/main/java/com/tkisor/nekojs/wrapper/registry/gen/NekoRegistryPointsPlugin.java).

Wait for the full run, including `Package artifacts and CI gates`, before merging.

<details>
<summary>Optional: reproduce a failure locally or update a snapshot</summary>

For an intentional node snapshot change, follow the linked test's update instructions and review the diff. `:common:regenerateGoldens` updates only common snapshots.

### Checks by change area

For exact tasks and node names, see the workflow above and [package.json](../../package.json). On Windows, use `gradlew.bat` (or `./gradlew.bat` in PowerShell). CI gate CLI:

```bash
python3 tools/nekojs-ci-gates.py <all|subsets|processor|declaration|nodes|selftest>
python3 tools/nekojs-ci-gates.py source-roots --node <node>
```

| Change area | Commands / checks |
|---|---|
| Common engine, ownership, or isolation | `./gradlew :common:check` (runs isolation checks that `:common:test` skips); add `guardLint` for boundary/import/guard changes. |
| Annotation processor | `./gradlew :common-api-processor:test` plus affected node builds. |
| Version facades, guards, or source roots | `./gradlew guardLint`, affected `:<node>:build`, and `python3 tools/nekojs-ci-gates.py <subsets\|nodes\|all>` + `source-roots --node <node>`. |
| NBT codec | `./gradlew :1.21.1:nbtSmokeTest :26.1.2:nbtSmokeTest :26.2.0:nbtSmokeTest :26.3.0:nbtSmokeTest :26.4.0:nbtSmokeTest` (NeoForge nodes only). |
| Plugin API or collection channels | `PluginHookPairingTest` and relevant plugin tests under `:common:check`. |
| Script API, declarations, or Probe | `ApiManifestGoldenTest`, relevant surface tests, and `npm run test:probe-types` (after `:common:check`); add `npm run test:probe-recipe-filter` (after `:1.21.1:nativeRecipeProbeTest`) or `npm run test:probe-native-jsx` when touching those surfaces. For intentional golden updates, run `./gradlew :common:regenerateGoldens`, review the diff, and rerun `:common:check`. |
| Runtime reload, state, persistence, or threading | Targeted lifecycle/state/reload tests under `:common:check`; add `:26.1.2:runGameTestServer` when crossing into Minecraft. |
| Loader startup, Mixin, GUI/chat, or game behavior | Affected `:<node>:build`, Fabric `:<node>:runServer` smoke, and `./gradlew :26.1.2:runGameTestServer` (check `All <N> required tests passed` in `versions/26.1.2/run/logs/`). |

### Registry-dependent tests on NeoForge 26.x

Bare JUnit skips tests that need a populated Minecraft registry. Run the same test classes on a GameTest server with the target node's codecs and frozen registries.

```bash
./gradlew -I tools/nekojs-registry-tests.init.gradle :26.4.0:runRegistryTests
```

Replace `26.4.0` with the target 26.x NeoForge node. The run uses `versions/<node>/build/registry-test-server/` and writes per-method results to `junit-summary.txt` there. Missing results, empty runs, failures, skipped tests and aborts fail the task. Add new registry-dependent suites to [RegistryChecks](../../tools/registry-tests/RegistryChecks.java). For 1.21.1, use `:1.21.1:nativeRecipeProbeTest`.

### Optional TypeScript 7 comparison

```bash
./gradlew :common:typescript7Oracle -Ptsc7=/absolute/path/to/lib/tsc
```

Use the **native** executable, not a Node wrapper. The task checks its SHA-256 before launch and requires exactly 7.0.2. The default pin is for `@typescript/typescript-linux-x64@7.0.2`; on other platforms pass `-Ptsc7Sha256=<lowercase-hex>` for the executable from an independently verified 7.0.2 release, not the package archive.

The oracle compares emitted bindings, calls and enum assignments in isolated ESNext modules, plus diagnostics for malformed numbers. It uses `noCheck` and never runs the JavaScript. Normal `:common:test` and `:common:check` do not run the oracle. The oracle never downloads TypeScript or searches `PATH` for it.

</details>
