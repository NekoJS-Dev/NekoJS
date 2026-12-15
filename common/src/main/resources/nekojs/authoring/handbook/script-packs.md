# Script packs

- **Manifest-driven layout**: a versioned script pack defines its own entry paths, Script Types, and module root in its manifest—read the manifest before editing instead of assuming flat `nekojs/*_scripts` folders.
- **Pack isolation**: each pack runs in its own module context. Top-level variables are not shared across packs, and relative imports resolve only within the pack's allowed sources.
- **Never edit signed or synced caches**: signed packs and downloaded `server-cache` packs are read-only outputs. Edit the source pack and rebuild/re-sign it through its normal workflow.
- **Inspecting packs**: use `/nekojs packs` in-game (check `/help` or command suggestions for subcommands, since `.d.ts` declarations only cover script APIs, not chat commands).

## Loading and distribution

- For mixed packs, put type-specific `provides` and `requires` under `capabilities.server`, `capabilities.client`, `capabilities.startup` or `capabilities.test`. Shared declarations apply to every entry. Each type needs matching `entries`.
- Use `/nekojs packs plan server` for execution order and `/nekojs packs validate GLOBAL:example` to diagnose missing entries. Targeted reloads can replay shared declaration callbacks without rerunning unrelated entry scripts.
- Both peers must enable `packSync.mode = "all"` to run remote packs. Keep private code outside `client_scripts/` and `assets/`. A pack with `clientSync` set to `false` stays local.
- Use the repository's `sign-client` tool for mixed packs. Re-sign after any change to the distributed files, public manifest, ID or scope. Keep signing keys outside the pack.
