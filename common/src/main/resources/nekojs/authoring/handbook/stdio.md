# Connect an AI client over stdio

Use the standalone MCP stdio JAR when you want offline API queries (including while the game is stopped) or prefer a client-managed process. For a running game, [in-mod MCP](connections.md) only needs a URL and bearer token—no helper JAR or `--game-dir` argument.

## Prerequisites

1. **Java 21+** on the host running the helper (independent of which Java version Minecraft itself uses).
2. **Matching helper JAR**: `nekojs-1.1.0-preview3-authoring-stdio.jar` from the same NekoJS release/build as the installed mod (in a source build, `./gradlew :common:authoringStdioJar` outputs `common/build/libs/nekojs-1.1.0-preview3-authoring-stdio.jar`).
3. **Exported environment and snapshot**: start the game at least once so NekoJS writes `environment.json` under the AI output directory (default `.github/neko_ai`), and run `/nekojs probe` (TypeScript) to publish an API snapshot. You can close the game afterward.

## Client configuration

Launch command:

```sh
java -jar /absolute/path/nekojs-1.1.0-preview3-authoring-stdio.jar --game-dir /absolute/game/directory
```

For MCP clients that use an `mcpServers` config object:

```json
{
  "mcpServers": {
    "nekojs": {
      "command": "java",
      "args": [
        "-jar",
        "/absolute/path/nekojs-1.1.0-preview3-authoring-stdio.jar",
        "--game-dir",
        "/absolute/game/directory"
      ]
    }
  }
}
```

- `--game-dir` must point to the **game directory containing `nekojs/`** (not `nekojs/` itself or a world save). Use absolute paths; on Windows, forward slashes like `D:/Minecraft/instance` work without escaping.
- Optional `--ai-dir <game-relative-path>` overrides `[output].directory` from `nekojs/config/ai.toml`.
- The AI client starts and stops this process directly—no `ai.toml` switch, port, or bearer token is needed.

## Discovery and offline behavior

1. Complete MCP initialization (protocol `2025-11-25`) and send `notifications/initialized`.
2. Call `nekojs_context`, `nekojs_capabilities`, and `nekojs_schema` first, then use `nekojs_resolve`, `nekojs_members`, `nekojs_query`, or `nekojs_batch` (see [query requests](query-api.md)).
3. `resources/list` and `resources/read` serve the helper's bundled English handbook (`context.documentation.bundleId`).

How root discovery works:

- Priority: `--ai-dir` override -> `[output].directory` in `nekojs/config/ai.toml` (up to 64 KiB) -> `.github/neko_ai/environment.json` -> legacy `nekojs/ai/environment.json` (only when both config and default export are absent). Invalid or escaping paths fail instead of falling back.
- The helper is strictly **read-only and offline**: it reads the last exported snapshot and validates hashes on each request, but cannot run Probe, inspect live errors (`LIVE_STATE_UNAVAILABLE`), or execute commands/reloads (`LIVE_RUNTIME_REQUIRED`). Re-run the game and TypeScript Probe after changing mods or scripts that affect declarations.

## Troubleshooting

- **CLI flags**: `--help` prints usage to stderr (exit `0`). Bad arguments or missing/corrupt environment exports write to stderr and exit `2`.
- **`not-ready`**: run a TypeScript Probe in-game (`context`, `schema`, and bundled docs still work without a snapshot).
- **`disabled` / `INDEX_DISABLED`**: set `[api].enabled = true` in `nekojs/config/ai.toml` and restart the game once to re-export `environment.json`.
- **`unavailable` / `INDEX_UNAVAILABLE`**: snapshot hash or path check failed—re-run TypeScript Probe, or restart the helper if the environment ID changed.
- **Transport limits**: UTF-8 newline-delimited JSON-RPC on stdin/stdout (one message per line, no batch arrays), 64 KiB max per frame. Keep stdout clean (do not redirect stderr or shell banners into stdout).
