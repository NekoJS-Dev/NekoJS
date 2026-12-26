<!-- wiki-page: ai-support; locale: us -->

> **English** · [中文](ai-support_cn)

<a id="wiki-section-1"></a>
# AI-assisted authoring

When you ask Claude Code, Cursor or GitHub Copilot to write modpack scripts, it may suggest APIs from another version or ones your instance does not have.

NekoJS helps in two ways.

1. **Documentation export is on by default.** At startup, NekoJS writes the English handbook, examples and AI instructions for your version to the game directory, under `.github/neko_ai/` by default.
2. **In-game MCP is off by default.** AI tools can look up events, methods and parameter types in your modpack’s snapshot and check script errors. You can also enable reloads or specific commands separately.

> NekoJS does not include an AI model. Point your AI tool at the exported instructions or configure an MCP connection.

<a id="wiki-section-2"></a>
## 1. Connect in three steps

Start with the documentation and snapshot for the instance you play.

1. **Generate an API snapshot.** In a world, run `/nekojs probe` and wait for the built-in TypeScript backend to finish. If the engine selects a different backend, explicitly run `/nekojs probe typescript builtin`. Restart the game and generate again after installing mods or changing startup registrations. Neither `/nekojs reload` nor `/nekojs probe python` refreshes the snapshot. See [Probe type generation](probe-type-generation_us).
2. **Point the AI at the instructions.** Reference `.github/neko_ai/AGENTS.md` in your AI tool or export editor instructions as described below.
3. **Connect over MCP.** Choose the in-game service or the offline helper below. Both support API queries. Live errors require the in-game service.

NeoForge can also run TypeScript Probe when the server starts. Enable Probe in `nekojs/config/probe.toml`, set `runAtStartup = true` and choose a `scan.mode` other than `NONE`. On Fabric, run the command manually. Once connected, call `nekojs_context` and check that `indexState` is `ready`. If the log reports `NEKO-1019` during snapshot publication, queries may still use the previous snapshot.

<a id="wiki-section-3"></a>
## 2. Exported files

These paths are relative to the game directory. Change `[output].directory` to use a folder other than `.github/neko_ai/`. Changing it does not move or delete old exports.

| Path | Contents |
|---|---|
| `nekojs/config/ai.toml` | AI settings. **Restart the game** after changing them |
| `nekojs/config/ai.token` | Access token for the in-game HTTP or MCP service. Created only when a service is enabled. Treat it like a password |
| `.github/neko_ai/AGENTS.md` | Starting instructions for writing NekoJS scripts and finding references |
| `.github/neko_ai/current.json` | Points to the current documentation bundle using relative paths |
| `.github/neko_ai/bundled/<bundleId>/` | English handbook, 15 example scenarios and the Skill. Do not edit this folder |
| `.github/neko_ai/environment.json` | Environment details such as the game version and loader |
| `.github/neko_ai/connection.json` | In-game HTTP and MCP addresses and listener status, without secrets |
| `.github/neko_ai/snapshots/` | API snapshots published by the built-in TypeScript Probe |

**Tips**

- AI tools may not discover `AGENTS.md` or `agents/` under `.github/neko_ai/`. For VS Code or Copilot, set `[output].editor_agents = true` in `ai.toml` to also write role files to `.github/agents/`.
- If a bundle with the same ID was edited, NekoJS refuses to overwrite it and reports an error. Back up your changes, move the edited bundle aside and restart the game to export it again.
- See `handbook/scripting-examples.md` for how to install, trigger, check and clean up each example. The files are in the bundle’s `examples/` folder. Try one scenario at a time in a test world.

<a id="wiki-section-4"></a>
### Bundled examples

Copy server examples to `nekojs/server_scripts/authoring-examples/`. For other script types, use the same subfolder in their respective script folders. Keep relative paths intact for multi-file examples.

| Scenario | File in bundle | How to trigger | What you should see |
|---|---|---|---|
| Login welcome | `server/player-login.js` | `/nekojs reload server`, then log in again | A welcome message on login |
| Recipes | `server/recipes.js` | `/nekojs reload server` | The stick recipe is replaced; flint and glass recipes are added |
| Item tags | `server/item-tags.js` | `/nekojs reload server`, then vanilla `/reload` | The `nekojs_example:stones` item tag contains stone but not granite |
| Block tags | `server/block-tags.js` | `/nekojs reload server`, then vanilla `/reload` | The `nekojs_example:stones` block tag contains stone |
| Registering content | `startup/registry.js` | Match client and server startup scripts and restart | A ruby item and block |
| Item components | `server/item-components.js` | `/nekojs reload server`, check the log | Logs an iron sword with damage 2 and a stack of 4 stone without giving them to players |
| Shared state and timers | `startup/shared-config.js` + `server/state-and-timer.js` | Restart once, then `/nekojs reload server` | A shared greeting, a rising counter and a delayed log line |
| Client UI | `client/counter.tsx` | NeoForge 26.x only, `/nekojs reload client` | A counter screen whose number rises when you click |
| Controls | `client/controls.tsx` | NeoForge 26.x only, `/nekojs reload client` | A toggle, slider, selector and text field |
| Forms and dialogs | `client/forms-and-dialogs.tsx` | NeoForge 26.x only, `/nekojs reload client` | Input validation, a confirm dialog and a read-only preview |
| Multiple windows | `client/workspace.tsx` | NeoForge 26.x only, `/nekojs reload client` | Notes/Tools/Preview windows that can be minimized |
| CommonJS | `modules/hello.cjs` + `modules/lib/message.cjs` | `/nekojs reload server`, keeping relative paths | `Hello, NekoJS!` in the log |
| Assertion tests | `test/assertions.js` | `/nekojs test` | Three assertions pass |
| Logging | `greeting.js` | `/nekojs reload server` | One load message in the log |
| Event subscription | `event-subscription.js` | `/nekojs reload server` | The recipe event is observed; no recipes change |

**Login welcome**

Save this example as `nekojs/server_scripts/authoring-examples/player-login.js`. On Fabric, change `event.entity` to `event.player`.

```javascript
import { PlayerEvents } from "nekojs:event/versioned";

PlayerEvents.loggedIn(event => {
    event.entity.sendMessage("Welcome to NekoJS!");
});
```

Run `/nekojs reload server`, then log in again. Joining players receive `Welcome to NekoJS!`. Players already online receive no message.

**Replace the stick recipe and add new recipes**

In a test world, save this example as `nekojs/server_scripts/authoring-examples/recipes.js`.

```javascript
import { ServerEvents } from "nekojs:event/versioned";

ServerEvents.recipes(event => {
    event.remove({ id: "minecraft:stick" });
    event.shaped(Item.of("minecraft:stick", 4), ["P", "P"], {
        P: Ingredient.of("minecraft:oak_planks")
    }).id("nekojs_example:sticks");
    event.shapeless(Item.of("minecraft:flint"), [
        Ingredient.of("minecraft:gravel"),
        Ingredient.of("minecraft:gravel")
    ]).id("nekojs_example:flint");
    event.smelting(Item.of("minecraft:glass"), Ingredient.of("minecraft:sand"), 0.1, 200)
        .id("nekojs_example:glass");
});
```

Run `/nekojs reload server`. Two oak planks stacked vertically make 4 sticks. Two gravel make 1 flint in any arrangement. A furnace smelts sand into glass. Delete the file and rerun the command to restore the vanilla stick recipe.

<a id="wiki-section-5"></a>
## 3. Choose an MCP connection

Both options provide seven read-only tools. Start with `nekojs_context`, `nekojs_capabilities` and `nekojs_schema` to check the environment and supported queries. Use `nekojs_resolve` to find a symbol, `nekojs_members` to list members and overloads, `nekojs_query` to filter by conditions or `nekojs_batch` to send multiple queries.

<a id="wiki-section-6"></a>
### Option 1. Connect while the game runs

Connect directly to the built-in MCP service. Nothing else needs installing. Choose this option for live errors and optional reloads.

1. Enable the service under `[mcp]` in `nekojs/config/ai.toml`.
   ```toml
   [mcp]
   enabled = true
   ```
2. **Restart the game** and keep it running. Open `.github/neko_ai/connection.json`, check for `"listening": true` and note the `mcp` URL. The default is `http://127.0.0.1:8767/mcp`.
3. Replace `<token>` in the example below with the key from `nekojs/config/ai.token`.
4. Add an MCP server of type **Streamable HTTP** in your AI tool. If your client uses `mcpServers`, follow this example.

```json
{
  "mcpServers": {
    "nekojs": {
      "url": "http://127.0.0.1:8767/mcp",
      "headers": {
        "Authorization": "Bearer <token>"
      }
    }
  }
}
```

> Once connected, tools such as `nekojs_context` should appear in the MCP tool list. The service stops when the game closes.

<a id="wiki-section-7"></a>
### Option 2. Query offline over stdio

Your AI tool starts the standalone `authoring-stdio` helper on demand. It reads the last exported snapshot and serves its own bundled English handbook. It works with the game closed and needs no port or token.

**Prerequisites**

- **Java 21 or newer**.
- A `nekojs-<version>-authoring-stdio.jar` matching the installed mod version. Keep it out of `mods/`. In a source build, `:common:authoringStdioJar` produces it in `common/build/libs/`.
- Start the game at least once to export `environment.json`. To query APIs, also run `/nekojs probe` successfully.

You can start the helper with this command. Replace both paths with the absolute paths to your JAR and game directory.

```sh
java -jar D:/Tools/nekojs-1.2.0-beta-1-authoring-stdio.jar --game-dir D:/Games/MyModpackInstance
```

For a client that uses `mcpServers`, configure the same launch arguments.

```json
{
  "mcpServers": {
    "nekojs": {
      "command": "java",
      "args": [
        "-jar",
        "D:/Tools/nekojs-1.2.0-beta-1-authoring-stdio.jar",
        "--game-dir",
        "D:/Games/MyModpackInstance"
      ]
    }
  }
}
```

**Paths and snapshots**

- Point `--game-dir` to **the game directory containing the `nekojs/` folder**. Avoid specifying `nekojs/` itself or a save under `saves/`. On Windows, use forward slashes `/` to avoid JSON escaping.
- If your AI tool cannot find `java`, set `"command"` to the full path to `java.exe` from Java 21 or newer.
- Offline queries use the last exported snapshot. After changing mods or startup registrations, run `/nekojs probe` in game again. Restart the helper if the export directory in `ai.toml`, the `--ai-dir` override or the game environment changes.

<a id="wiki-live-results"></a>
<a id="wiki-section-8"></a>
## 4. Check live errors and reload scripts

In-game MCP supports live diagnostics and optional controls. The standalone stdio helper does not provide them.

<a id="wiki-section-9"></a>
### Read live errors and test results

These read-only queries need neither an API snapshot nor live controls. After connecting to in-game MCP, check `liveQueries` in `nekojs_context` for availability.

| Tool | Example arguments | Result |
|---|---|---|
| `nekojs_errors` | `{"scriptType":"SERVER","limit":25}` | Current errors with an error ID, Script Type, file, line, column and short message. Both arguments are optional. The limit defaults to 25 and cannot exceed 100 |
| `nekojs_operation_status` | `{"operationId":"<UUID>"}` | The latest status of a reload or command. Supply the full UUID. Checking status never runs the action again |

With `[http].enabled` turned on, you can also POST to the `errors` and `operation_status` HTTP routes.

The `testRunReport` field in `nekojs_context` shows the latest test result, including `passed` and `failed`. It is `null` before a report is available. If no assertions ran, `assertionsPassed` is `null` and `overallPassed` is `false`. An `overallPassed` value of `true` requires successful execution, at least one passing assertion and no failed assertions.

<a id="wiki-live-controls"></a>
<a id="wiki-section-10"></a>
### Allow reloads or commands (off by default)

Under `[control]` in `nekojs/config/ai.toml`, enable only the actions you need. This example permits script reloads and the `list` command. Plain HTTP routes cannot run these actions.

> **Back up scripts and saves first.** Commands and reloads can change your current world. Use a test world whenever possible.

```toml
[mcp]
enabled = true

[control]
reload = true
commands = true
command_allowlist = ["list"]
```

Restart the game and reconnect after making changes. Use `tools/list` to check available tools. Read `liveControls.reloadTypes` in `nekojs_context` to see which script types you can reload now.

| Tool | Example arguments | Action |
|---|---|---|
| `nekojs_reload_scripts` | `{"type":"server","timeoutMs":5000}` | Fully reload one Script Type, either `server`, `client` or `test` |
| `nekojs_execute_game_command` | `{"command":"list","timeoutMs":5000}` | Run one allowlisted server command |

- **Availability.** Commands and `server` or `test` reloads require a running server. A single-player world counts. A `client` reload needs an available game client. Single-file reloads are unsupported. Restart the game after changing `startup` scripts.
- **Reload results.** A `server` reload reapplies recipes and handles changes to script data packs. After editing tags, also run vanilla `/reload`. Check `committed` to see if scripts took effect and `postprocessingSucceeded` to see if follow-up work succeeded.
- **Command allowlist.** After an optional leading `/`, the first word must match exactly. `list` and `minecraft:list` are distinct. Commands run at permission level 2 without a player entity. Commands that require a player or higher permissions fail. The allowlist does not restrict arguments. Allowing `execute` also permits the subcommands it can run. Choose roots carefully.
- **Concurrency and timeouts.** Only one control action runs at a time. Set `timeoutMs` to an integer from 1 to 8000. The default wait is 5000 milliseconds. After a timeout, check `effects`. A value of `"none"` means the wait expired in the queue and the action never started. A value of `"unknown"` means the action may still be running or may already have finished. Check `nekojs_operation_status` with the `operationId` or look in game before retrying.

Turn off unused switches and restart the game when done. See `handbook/live-controls.md` in the bundle for details.

<a id="wiki-section-11"></a>
## 5. Settings and common status codes

<a id="wiki-section-12"></a>
### Default `nekojs/config/ai.toml`

```toml
[output]
directory = ".github/neko_ai"
editor_agents = false

[documentation]
enabled = true
agents = "create-if-missing"

[api]
enabled = true

[http]
enabled = false

[mcp]
enabled = false
host = "127.0.0.1"
port = 8767

[control]
commands = false
reload = false
command_allowlist = []
```

- `[output].directory` must be a relative path inside the game directory. `[documentation].enabled` controls the export of the handbook, examples and Skill. Set `agents` to `"create-if-missing"` or `"off"`.
- `[api].enabled = false` disables the `resolve`, `members`, `query` and `batch` index queries. The handbook, `context`, `capabilities` and `schema` remain available.
- Enable `[http]` and `[mcp]` separately. They share `[mcp].port` and neither affects the offline helper. The only allowed `host` is `127.0.0.1`. The port range is 1 to 65535. Check the log for `NEKO-1019` if settings are invalid or the port is busy. Restart the game after changing settings.

<a id="wiki-section-13"></a>
### Troubleshooting

| Code or state | Cause | What to do |
|---|---|---|
| `INDEX_NOT_READY` / `not-ready` | No API snapshot is available | Run `/nekojs probe` successfully in game |
| `INDEX_DISABLED` / `disabled` | API index queries are off | Set `[api].enabled = true` in `ai.toml`, restart the game and run `/nekojs probe` |
| `INDEX_UNAVAILABLE` / `unavailable` | The snapshot is damaged or the game environment changed | Run `/nekojs probe` in game again and restart the offline helper if using stdio |
| `SCOPE_CONFLICT` / `SNAPSHOT_EXPIRED` | The client used an old environment ID or snapshot | Call `nekojs_context` again to refresh the IDs |
| `RESPONSE_TOO_LARGE` | The response exceeds 64 KiB | Select fewer fields, request a smaller page or read local `.d.ts` declaration files |
| `CONTROL_DISABLED` | This action is disabled | Check `reload` or `commands` under `[control]` in `ai.toml` and restart the game after changing it |
| `COMMAND_NOT_ALLOWED` | The command root is missing from the allowlist | Check `command_allowlist`, allow only the commands you need and restart after editing |
| `CONTROL_BUSY` | Another operation is running | Wait or check progress with `nekojs_operation_status` |
| `CONTROL_TIMEOUT` | The wait for a result expired | Check `effects` and confirm the action’s status with `nekojs_operation_status` before retrying |
| `LIVE_RUNTIME_REQUIRED` | A command or reload has no running target, or the request came through stdio | Connect to in-game MCP and start a server before running commands or reloading server scripts |
| `LIVE_STATE_UNAVAILABLE` | The offline stdio helper received a live error or operation history query | Connect to in-game MCP |
| `STALE_RUNTIME` | The world closed or the runtime changed during the operation | Reconnect and check the current state before retrying |
| `RELOAD_UNAVAILABLE` / `RESTART_REQUIRED` | No client is available, or a `startup` reload was requested | Run `client` on a game client. Restart the game for `startup` |
| `UNSUPPORTED_RELOAD` | The reload type is unsupported | Choose `server`, `client` or `test` |
| `RELOAD_NOT_COMMITTED` | The new scripts did not commit | Check `/nekojs error` and script logs. The previous scripts are still active |
| `RELOAD_POSTPROCESSING_FAILED` | The new scripts took effect but follow-up work such as recipes or resources failed | Check `/nekojs error` and the logs, then verify recipes and resources |
| `TEST_ASSERTIONS_FAILED` | `/nekojs test` finished with failed assertions | Check the test report and fix the failing assertions |

> **Missing a method?** The index may omit hand-written declarations or inherited members. When `coverage` is incomplete, an empty result does not prove that an API is missing. Check the `.d.ts` files in your local TypeScript output directory.

<a id="wiki-section-14"></a>
## 6. Security and protocol reference

- The service listens on `127.0.0.1` for local use only. It offers no TLS or multi-user authentication. Never expose it through port forwarding, a tunnel or a public proxy.
- Any local program that can read `nekojs/config/ai.token` can use the enabled service. Add the token file to `.gitignore` and keep it out of chats, screenshots, logs and public repositories.
- If you are writing an editor extension, building a command-line tool or debugging requests, see [AI query protocol and low-level API](ai-support-protocol_us).

After the AI writes a script, check the result in game. See also [Script basics](script-basics_us), [TypeScript and JSX](typescript-and-jsx_us), [Commands](commands_us) and [Error and log reference](error-reference_us).

<!-- wiki-nav -->

---

[Previous: Event reference](event-reference_us) · [Contents](Home) · [Next: Commands](commands_us)
