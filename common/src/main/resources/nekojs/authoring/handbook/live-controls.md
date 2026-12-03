# Opt-in live controls

Read [connection setup](connections.md) first. Live controls work **only over in-mod MCP**—ordinary HTTP routes, batch queries, and the [standalone stdio helper](stdio.md) are always read-only (`LIVE_RUNTIME_REQUIRED` on stdio).

## Enable only what you need

1. Test on a disposable world/instance, back up scripts and saves, and get **explicit user approval** before running any command or reload.
2. In `nekojs/config/ai.toml`, set `[mcp].enabled = true` and opt in under `[control]` (`commands = false`, `reload = false`, `command_allowlist = []` by default—e.g. `commands = true` + `command_allowlist = ["list"]`, or `reload = true`). Turn unused switches back off when done.
3. Restart the game and connect with the URL and bearer token. Commands, `server` reload, and `test` reload need a running integrated or dedicated server; `client` reload needs a client process (unavailable on dedicated servers).
4. Refresh `tools/list` and check `context.liveControls` (`liveControls.reloadTypes` lists currently available targets among `server`, `client`, `test`; `readOnly: false` in `connection.json` only reflects config).

## Execute one allowlisted command

Call `nekojs_execute_game_command`:

```json
{"command":"list","timeoutMs":5000}
```

- **Input**: single command line (optional leading `/`), max 2048 chars, no newlines, control chars, or outer whitespace.
- **Allowlist**: exact root match after stripping optional `/` (`list` and `minecraft:list` are distinct; up to 128 entries of `[a-z0-9_.-]` with optional `namespace:`). Arguments are **not** sandboxed—avoid broad roots like `execute`, and never pass secrets in arguments.
- **Execution**: runs as a non-player server source at permission level 2 (gamemaster) at the overworld origin. Output is captured as plain text up to 64 lines / 8192 chars (`outputTruncated` indicates truncation).

## Reload one full script generation

Call `nekojs_reload_scripts` with `"server"`, `"client"`, or `"test"`:

```json
{"type":"server","timeoutMs":5000}
```

| Type | Target runtime | Behavior |
|---|---|---|
| `server` | Integrated/dedicated server thread | Reloads `SERVER` scripts, replays recipes, and runs script-datapack follow-ups |
| `client` | Client thread | Reloads `CLIENT` scripts (returns `RELOAD_UNAVAILABLE` on dedicated servers) |
| `test` | Integrated/dedicated server thread | Reloads and runs `TEST` scripts, drains ready timers, and returns `testRunReport` |

- Single-file reload, `all`, vanilla `/reload`, Probe generation, and `STARTUP` reload (`RESTART_REQUIRED`) are not supported (`UNSUPPORTED_RELOAD`). Tag edits on NeoForge may still need a vanilla `/reload` (see [scripting examples](scripting-examples.md)).
- Check both `committed` and `postprocessingSucceeded`: if candidate loading fails, the previous generation stays active; if scripts commit but recipe/datapack postprocessing fails, you get `committed: true`, `postprocessingSucceeded: false`, and `RELOAD_POSTPROCESSING_FAILED`.
- For `test`, check `testRunReport` (`TEST_ASSERTIONS_FAILED` when assertions fail even if `committed` is `true`; zero assertions yield `assertionsPassed: null`, not a pass).

## Timeouts, concurrency, and error codes

Every admitted call returns `operationId`, `status`, `code`, `effects`, `retryable`, `output`, and `outputTruncated`:

- **`timeoutMs`** (`1`–`8000`, default `5000`) only bounds how long your MCP request waits—it does **not** cancel or roll back work once started.
- **Before vs. after start**: if the wait expires while queued, nothing ran (`CONTROL_TIMEOUT`, `effects: "none"`, `retryable: true`; or `STALE_RUNTIME` if the owner restarted). Once started, a timeout returns `effects: "unknown"`—do **not** retry blindly; poll `nekojs_operation_status` with `operationId` (see [live runtime results](query-api.md#live-runtime-results-in-mod-only)).
- **Single slot**: commands and reloads share one active slot per runtime owner (`CONTROL_BUSY` until the running operation finishes; an infinite loop or unresolved top-level `await` holds the slot until shutdown).
- **Other rejection codes**: `CONTROL_DISABLED`, `COMMAND_NOT_ALLOWED`, `LIVE_RUNTIME_REQUIRED`, `RELOAD_UNAVAILABLE`.
