# NekoJS Scripting Workspace

1. Check `[output].directory` in `nekojs/config/ai.toml` (default `.github/neko_ai`, relative to the game directory).
2. Read `environment.json` and `current.json` in that directory to locate this instance's active bundle (`bundled/<bundleId>/`) and API snapshot.
3. Read the active bundle's `skills/nekojs-scripting/SKILL.md` before writing or editing scripts.

Hard rules (full details in `SKILL.md`):

- Verify every API against this instance's snapshot or declarations—never guess from KubeJS or another Minecraft version.
- Import Java and built-in Event Groups from virtual modules (`nekojs:event/versioned` or `nekojs:event/stable`), not globals.
- Live commands and reloads require both explicit user approval and opt-in switches in `nekojs/config/ai.toml`.
