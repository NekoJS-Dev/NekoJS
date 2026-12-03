# Script language pipelines

NekoJS selects a language frontend and preflight checks automatically by file extension. Override them only when customizing `<gamedir>/nekojs/config/engine.toml`.

| Built-in frontend ID | Extensions |
|---|---|
| `nekojs:javascript` | `.js`, `.mjs`, `.cjs` |
| `nekojs:typescript` | `.ts` |
| `nekojs:jsx` | `.jsx` |
| `nekojs:tsx` | `.tsx` |
| `nekojs:python` | `.py` |

## Configure a pipeline (`nekojs/config/engine.toml`)

Quote the dotted extension key (`.js`, `.mjs`, and `.cjs` are configured separately):

```toml
[languagePipelines.".py"]
frontend = "nekojs:python"
sourceChecks = []
outputChecks = ["nekojs:javascript"]
```

- **Omitting `frontend`** keeps automatic frontend selection; an unknown ID or unsupported extension fails with `NEKO-1027`.
- **`sourceChecks` / `outputChecks`**: omitting a list keeps that stage's default check (`nekojs:javascript` runs on native JS source or transpiled JS output, reporting `binding-preflight` and `event-cb-preflight` findings). Setting `[]` disables only that stage.
- **Findings vs. errors**: ordinary check findings (`NEKO-1031`) are logged without blocking script load; a check crash (`NEKO-1029`) fails the reload and keeps the last working scripts running.
- **`scriptMemberValidation = false`** skips preflight checks only (config, compiler, and sandbox checks still run).
- **Restart required**: restart the game or dedicated server after editing `engine.toml`. Invalid pipeline config prevents NekoJS startup (`NEKO-1030`).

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
