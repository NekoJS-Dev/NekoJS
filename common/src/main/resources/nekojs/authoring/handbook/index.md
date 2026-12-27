# NekoJS authoring handbook

Offline reference bundled with NekoJS. Use it together with the current instance's generated declarations.

1. Read `[output].directory` in `nekojs/config/ai.toml` (default `.github/neko_ai`) relative to the game directory, then read `environment.json` and `current.json` to find the active bundle and API snapshot.
2. To query APIs via MCP while the game runs, enable [in-mod MCP](connections.md) and connect with its URL and bearer token. For offline snapshots, use the [standalone stdio helper](stdio.md).
3. Choose the right Script Type in [script types](script-types.md).
4. Open the relevant topic guide below and verify unfamiliar signatures against this instance's snapshot or declarations.
5. Follow [validation](validation.md) and report what was actually checked.

| Task | Reference |
|---|---|
| Start from runnable scenarios | [Scripting examples](scripting-examples.md) |
| Subscribe to events | [Events](events.md) |
| Prepare experimental native hooks and bind callbacks | [MixinJS](mixinjs.md) |
| Import stable/version helpers or plugin module exports | [API modules](api-modules.md) |
| Call helpers or pass item strings | [Bindings and adapters](bindings-and-adapters.md) |
| Save nested PData and control entity sync | [Persistent data](bindings-and-adapters.md#persistent-data-pdata) |
| Upgrade scripts from beta-1 | [Beta-2 changes for pack authors](beta-2.md) |
| Change recipes or tags | [Recipes and tags](recipes-and-tags.md) |
| Register content | [Registry builders](registry-builders.md) |
| Work in a script pack | [Script packs](script-packs.md) |
| Draw a HUD, world lines, or post effects | [Client rendering](client-rendering.md) |
| Build CLIENT Screens, workspaces, forms, dialogs, or item icons | [JSX UI](jsx-ui.md) |
| Configure frontends, preflight checks, or a Probe backend | [Script language pipelines](language-pipelines.md) |
| Investigate an error | [Diagnostics](diagnostics.md) |
| Query classes, overloads, and live runtime results | [Query API](query-api.md) |
| Connect to the running game | [In-mod MCP setup](connections.md) |
| Read offline snapshots through MCP | [Standalone stdio](stdio.md) |
| Enable commands or script reloads | [Live controls](live-controls.md) |

Structured API coverage may be incomplete for some mods; fall back to the local declaration files when needed.
