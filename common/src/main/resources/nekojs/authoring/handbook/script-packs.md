# Script packs

- **Manifest-driven layout**: a versioned script pack defines its own entry paths, Script Types, and module root in its manifest—read the manifest before editing instead of assuming flat `nekojs/*_scripts` folders.
- **Pack isolation**: each pack runs in its own module context. Top-level variables are not shared across packs, and relative imports resolve only within the pack's allowed sources.
- **Never edit signed or synced caches**: signed packs and downloaded `server-cache` packs are read-only outputs. Edit the source pack and rebuild/re-sign it through its normal workflow.
- **Inspecting packs**: use `/nekojs packs` in-game (check `/help` or command suggestions for subcommands, since `.d.ts` declarations only cover script APIs, not chat commands).
