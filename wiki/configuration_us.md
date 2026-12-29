<!-- wiki-page: configuration; locale: us -->

> **English** · [中文](configuration_cn)

<a id="wiki-section-1"></a>
# Configuration

All NekoJS configuration files live in `nekojs/config/` inside the game directory. Most people never need to change anything; the defaults work for normal scripting.

<a id="wiki-section-2"></a>
## Configuration files

| File | What it controls | Details |
|---|---|---|
| `nekojs/config/engine.toml` | Script permissions, module and JSX options, error logs, script pack sync, experimental features | This page |
| `nekojs/config/probe.toml` | How code completion declarations are generated | [Probe type generation](probe-type-generation_us) |
| `nekojs/config/ai.toml` | AI authoring material export and the local HTTP/MCP service | [AI-assisted scripting](ai-support_us) |

`engine.toml` and `probe.toml` are created on first launch. Missing keys are added later automatically, each with a short comment.

By default, Probe writes declaration files to `.neko_probe/` in the game directory. Regenerating them overwrites manual edits to those files. In each script folder's `jsconfig.json`, Probe updates the settings it manages and keeps other custom settings. If it cannot merge the changes safely, it leaves the file unchanged and reports `NEKO-4068`.

<a id="wiki-section-3"></a>
## Default engine.toml

```toml
allowThreads = false
allowReflection = false
allowAsm = false
allowFsWriteOutsideNekojs = false
enableEsmAuthoring = true
conciseScriptErrorLogs = true
jsxAutomaticRuntime = false
scriptMemberValidation = true

[typeChecking]
mode = "warn"

[packSync]
mode = "off"
allowUnsigned = false

[mixinjs]
enabled = false
```

| Key | Default | What it does |
|---|---|---|
| `allowThreads` | `false` | Lets scripts create their own background threads. Can cause lag or resource leaks. |
| `allowReflection` | `false` | Lets scripts use Java reflection to bypass access checks and change private data. |
| `allowAsm` | `false` | Lets scripts manipulate Java bytecode directly. Mistakes can cause severe crashes. |
| `allowFsWriteOutsideNekojs` | `false` | Lets `fs` write and delete anywhere in the game directory instead of only under `nekojs/`. Paths outside the game directory stay blocked, and `nekojs/config/` stays read-only. |
| `enableEsmAuthoring` | `true` | Enables `import` / `export`. Turn it off only if you need pure CommonJS `require` behavior. See [Module system](module-system_us). |
| `conciseScriptErrorLogs` | `true` | Error logs show only the short, source-focused message. Set `false` to log full stack traces when chasing a hard problem. |
| `jsxAutomaticRuntime` | `false` | Compiles JSX with the automatic runtime, importing from the built-in `nekojs/jsx-runtime` module. The default is the classic runtime. See [TypeScript and JSX](typescript-and-jsx_us). |
| `scriptMemberValidation` | `true` | Runs preflight checks. It is not full type checking. Turning it off does not bypass pipeline configuration validation, compilation, authorization or sandbox checks. |
| `typeChecking.mode` | `"warn"` | Warns about local type mismatches when loading TS and TSX. `"off"` disables these warnings. Explicit `Schema.of<T>()` requests still work. |
| `packSync.mode` | `"off"` | Set both sides to `all` to load [server packs](script-packs_us). In `hashOnly` mode a server sends only hashes and a client never runs remote scripts. |
| `packSync.allowUnsigned` | `false` | Servers skip unsigned packs and clients reject them unless both opt in. Invalid signatures always fail. |
| `mixinjs.enabled` | `false` | Enables MixinJS. See [MixinJS](mixinjs_us). |

<a id="wiki-section-4"></a>
## Applying changes

1. Close the game or dedicated server.
2. Edit `nekojs/config/engine.toml`.
3. Start it again.

`engine.toml` is read once at startup. `/nekojs reload` does not re-read it.

After startup, the game log contains `Engine config loaded. Unsafe features enabled: false` (`true` if you turned on a permission switch). That line confirms the file was read.

When editing TOML:

- Write booleans without quotes: `allowThreads = true`, not `"true"`.
- Keys without a table (such as `allowThreads`) must come before the first `[...]` header. Under `[mixinjs]` the key becomes `mixinjs.allowThreads` and has no effect.
- Do not write the same table header twice.
- An unreadable or malformed engine file, an invalid pipeline field or an incompatible selection stops NekoJS script initialization with `NEKO-1030`. The engine does not silently replace it with defaults. This does not itself stop the game process.

After changing `jsxAutomaticRuntime`, run `/nekojs probe` once so the editor's `jsconfig.json` matches.

<a id="language-pipelines"></a>
<a id="wiki-section-5"></a>
## Language pipelines

Each extension has its own `frontend` in `nekojs/config/engine.toml`. The first run writes defaults. Existing files receive missing settings only. Edit the existing tables and restart the game or dedicated server.

For example, to change only JSX, install a mod that registers a JSX frontend and replace `exampleaddon:jsx` with its actual ID.

```toml
[languagePipelines.".ts"]
frontend = "nekojs:typescript"

[languagePipelines.".jsx"]
frontend = "exampleaddon:jsx"

[languagePipelines.".tsx"]
frontend = "nekojs:tsx"
```

The defaults are `nekojs:javascript` for `.js`, `.mjs` and `.cjs`, `nekojs:typescript` for `.ts`, `.mts` and `.cts`, `nekojs:jsx` for `.jsx`, `nekojs:tsx` for `.tsx` and `nekojs:python` for `.py`. Each extension has its own setting. Use `.mts` for an ES module and `.cts` for CommonJS. Installing a plugin leaves these selections in place. Other extensions without a configured ID use the last matching registration. A missing or incompatible ID stops script initialization with `NEKO-1030` and a list of available frontends. Correct the setting and restart.

These settings cover user scripts and MixinJS workspace declarations in development. Plugins can select a frontend for each script module at registration. The bundled Node modules and error dashboard keep their own selections when you change a user script compiler. Offline tools load only bundled plugins by default.

Omitting `sourceChecks` or `outputChecks` keeps the default for that stage. Frontends declaring JavaScript source get source checks by default. Other frontends producing JavaScript get output checks. An empty list disables just that stage. Checks run in list order and must support the declared inputs, capabilities and both scopes. Findings allow execution to continue. A checker exception rejects the reload and preserves the active scripts.

A pipeline can also select a Probe backend by target language. This example keeps the default JavaScript frontend and selects the built-in TypeScript declaration backend.

```toml
[languagePipelines.".js"]
probe = { language = "typescript", backend = "builtin" }
```

The frontend and backend must share an authoring capability. Multiple extensions may select the same pair, but they cannot select different backends for the same target language. Output directories for engine-selected backends cannot overlap. See [Probe commands](probe-type-generation_us#wiki-section-3) for selection order and when a restart is required.

<a id="wiki-section-6"></a>
## Safety advice

- Only run scripts and script packs you trust.
- `allowThreads`, `allowReflection`, `allowAsm` and `allowFsWriteOutsideNekojs` all loosen restrictions. Turn them on only when you really need them, never just to silence an error.
- On clients that join unknown servers, keep `packSync.allowUnsigned = false`.
- MixinJS does not need `allowAsm` or `allowReflection`.
- Scripts cannot modify files in `nekojs/config/`.
- The AI service access token is stored in `nekojs/config/ai.token`. Do not commit it to a repository or ship it in a modpack.

<a id="wiki-section-7"></a>
## Old configuration

**Old file location.** Early versions kept the engine settings in `config/nekojs-engine.toml`. NekoJS reads that file only when `nekojs/config/engine.toml` does not exist, and logs a reminder to migrate. The old file is read-only and is never moved or changed. Copy its contents to `nekojs/config/engine.toml` yourself, then delete the old file.

**Removed dynamic registration.** The `dynamicRegistry.enabled` setting is retired. When the engine writes the configuration back, it removes the entire `[dynamicRegistry]` table. Register content with [StartupEvents.registry](registering-new-content_us) in startup scripts and fully restart the game or dedicated server.

**Removed keys.** `scriptEvaluationTimeoutSeconds`, `scriptStatementLimit`, `scriptRunawayTimeoutSeconds`, `prependRequirePatch`, `useNekoScriptLoader` and `useNativeEsmLoader` are no longer used and are deleted from the file at startup. Scripts now have no execution timeout: an endless loop in a script freezes the game, so avoid writing one.

If a script fails, start with the [FAQ](faq_us) and the [Error reference](error-reference_us).

<!-- wiki-nav -->

---

[Previous: Quick start](quick-start_us) · [Contents](Home) · [Next: FAQ](faq_us)
