# Script language pipelines

Each extension has an independent frontend in `<gamedir>/nekojs/config/engine.toml`. New files include these defaults. Existing files retain their choices and gain any missing defaults.

| Built-in frontend ID | Extensions |
|---|---|
| `nekojs:javascript` | `.js`, `.mjs`, `.cjs` |
| `nekojs:typescript` | `.ts` |
| `nekojs:jsx` | `.jsx` |
| `nekojs:tsx` | `.tsx` |
| `nekojs:python` | `.py` |

## Configure a pipeline (`nekojs/config/engine.toml`)

Edit existing tables. Quote dotted keys. To switch JSX alone, replace `exampleaddon:jsx` with a frontend ID provided by an installed mod.

```toml
[languagePipelines.".ts"]
frontend = "nekojs:typescript"

[languagePipelines.".jsx"]
frontend = "exampleaddon:jsx"

[languagePipelines.".tsx"]
frontend = "nekojs:tsx"
```

- **Omitting `frontend`** keeps the NekoJS default above. Other extensions use the last matching registration. A missing ID or an unsupported extension fails with `NEKO-1027` during configuration validation.
- These settings select frontends for user scripts and development MixinJS workspace declarations. A plugin selects a frontend for each packaged script module. The bundled Node modules and error dashboard keep their own selections. Offline tools use bundled plugins by default.
- **`sourceChecks` / `outputChecks`**: omitting a list keeps that stage's default check (`nekojs:javascript` runs on declared JavaScript source or, for other languages, JavaScript output, reporting `binding-preflight` and `event-cb-preflight` findings). Setting `[]` disables only that stage.
- **Findings vs. errors**: ordinary check findings (`NEKO-1031`) are logged without blocking script load; a check crash (`NEKO-1029`) fails the reload and keeps the last working scripts running.
- **`scriptMemberValidation = false`** skips preflight checks only (config, compiler, and sandbox checks still run).
- **Restart required**: restart the game or dedicated server after editing `engine.toml`. Invalid pipeline config prevents NekoJS startup (`NEKO-1030`).

## Compiler behavior

- Built-in TS and TSX issue `NEKO-1034` for definite local type mismatches. Warnings do not change values, output or load order. In `engine.toml`, set `mode = "off"` under `[typeChecking]` to disable these warnings. The default is `"warn"`. Dynamic values, imported types and many overloads have no local checks.
- For JSON data, use `import { Schema } from "nekojs:types"` and `const schema = Schema.of<Config>()` in the TS or TSX file that defines the data type. `schema.safeParse(value)` returns a result with an `ok` flag. `schema.parse(value)` throws on invalid data. Export the schema as a value for other scripts to use. Explicit validation stays active when warnings are off. Type assertions have no runtime effect.
- In Automatic JSX, attributes, spreads and `key` run in source order before children. A non-undefined explicit key takes precedence over spread keys. Use ES module exports with the automatic runtime.
- Python lists and tuples both use arrays. Ordinary dictionaries use string keys. List and dictionary equality compares contents, while `is` compares identity. Use positional arguments with JS, Java and imported functions. Local Python functions and methods with known signatures accept named arguments.

## Imports from registered modules

- A public module has a canonical import name and can have aliases. Use `import { join } from "node:path"` in JavaScript or TypeScript, or `from nekojs.modules.node.path import join` in Python. These imports refer to the same module in the current context.
- Probe reads the declared exports before type erasure. Run `/nekojs probe` for TypeScript and `/nekojs probe python` for Python. A module can be written in either language. For a plugin module named `example:math` the Python path is `nekojs.modules.example.math`. Check the generated stubs for escaped names.

## Select a Probe declaration backend

Optionally pin which Probe backend generates editor declarations for an extension:

```toml
[languagePipelines.".js"]
probe = { language = "typescript", backend = "builtin" }
```

- Multiple extensions can point to the same `(language, backend)` pair, but one target language cannot use conflicting backends and output directories must not overlap (`NEKO-1030` / `NEKO-1032`).
- Probe commands (operator permission required):
  - `/nekojs probe`: runs the configured TypeScript backend (or `typescript builtin`).
  - `/nekojs probe <language>`: uses the `engine.toml` reference -> `probe.toml` preference -> highest-priority registered backend (e.g. `/nekojs probe python` for `.pyi` stubs).
  - `/nekojs probe <language> <backend>`: runs that exact pair once.
  - `/nekojs probe all`: runs all registered backends in order.
- NeoForge can auto-run TypeScript Probe after server startup when `runAtStartup = true` and scan mode is not `NONE`; Fabric always uses `/nekojs probe`.
