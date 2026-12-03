# MCP connections: in-mod or standalone

NekoJS offers two MCP modes that share seven snapshot and documentation tools:

- **In-mod MCP** (while the game runs): Streamable HTTP on localhost, plus [live result queries](query-api.md#live-runtime-results-in-mod-only) and opt-in [live controls](live-controls.md).
- **Standalone stdio** ([stdio.md](stdio.md)): separate Java process reading the last exported snapshot, including while the game is stopped.

## In-mod MCP: connect while the game runs

1. In `nekojs/config/ai.toml`, set `[mcp].enabled = true` (default `false`). Leave `host = "127.0.0.1"` and `port = 8767` unless you need another local port (`[http].enabled` can stay `false`).
2. Restart the game completely, then check `.github/neko_ai/connection.json`: confirm `listening` is `true` and note the `mcp` URL (`http://127.0.0.1:8767/mcp`).
3. Configure your MCP client for Streamable HTTP (protocol `2025-11-25`) using that URL and the bearer token from `nekojs/config/ai.token` (never commit or share the token):

```json
{
  "mcpServers": {
    "nekojs": {
      "url": "http://127.0.0.1:8767/mcp",
      "headers": {"Authorization": "Bearer <token>"}
    }
  }
}
```

4. Call `nekojs_context`, `nekojs_capabilities`, and `nekojs_schema` first. Symbol queries require a completed **TypeScript Probe** (`/nekojs probe`).

## Offline files and output directory

Documentation export is enabled by default without opening any network port:

- `[output].directory` in `nekojs/config/ai.toml` sets the game-relative AI root (default `.github/neko_ai`; path traversal outside the game directory is rejected).
- Exported files under that root: `current.json` (active bundle pointer), `bundled/<bundleId>/` (read-only—modified same-ID exports are rejected rather than overwritten), `environment.json`, `connection.json`, `snapshots/` (structured AI index), `agents/`, `AGENTS.md`, and `README.md`. Private config and `ai.token` stay in `nekojs/config/`.
- `agents/` contains reference role files; set `[output].editor_agents = true` if you also want copies written to `.github/agents/`. Existing user-edited `AGENTS.md` and role files are never overwritten.

## Configuration defaults (`nekojs/config/ai.toml`)

```toml
# Generated AI material is contained in a game-relative directory. Restart after changes.
[output]
directory = ".github/neko_ai"
editor_agents = false

# English authoring documentation is exported without scanning classes or opening a port.
[documentation]
enabled = true
agents = "create-if-missing"

[api]
enabled = true

# Both protocols share one loopback listener and the same read-only query core.
[http]
enabled = false

[mcp]
enabled = false
host = "127.0.0.1"
port = 8767

# Live MCP actions require a matching runtime owner and explicit authorization.
[control]
commands = false
reload = false
command_allowlist = []
```

- `[http]` and `[mcp]` share `[mcp].port` and accept only `127.0.0.1` (`1`–`65535`).
- `documentation.agents` accepts `"create-if-missing"` or `"off"`.
- `[api].enabled = false` disables `resolve`/`members`/`query`/`batch` while keeping `context`, `capabilities`, `schema`, and bundled docs available.
- Changes to `ai.toml` require a full game restart (invalid settings or port conflicts log `NEKO-1019` without crashing the game).

## Advanced: ordinary HTTP routes

When `[http].enabled = true`, authenticated routes are served under `http://127.0.0.1:8767/api/v1/authoring` (`tokenFile` in `connection.json` is relative to the game directory):

```sh
TOKEN="$(tr -d '\r\n' < nekojs/config/ai.token)"
BASE='http://127.0.0.1:8767/api/v1/authoring'
curl --fail-with-body -H "Authorization: Bearer $TOKEN" "$BASE/context"
curl --fail-with-body -H "Authorization: Bearer $TOKEN" "$BASE/capabilities"
curl --fail-with-body -H "Authorization: Bearer $TOKEN" "$BASE/schema"
# Save a request from query-api.md as request.json and replace its discovered IDs.
curl --fail-with-body -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' --data-binary @request.json "$BASE/resolve"
unset TOKEN
```

- `GET`: `context`, `capabilities`, `schema`.
- `POST` (JSON body only; query strings are rejected): `resolve`, `members`, `query`, `batch`, plus in-mod `errors` and `operation_status`. Ordinary HTTP is always read-only (live controls require MCP). See [query requests](query-api.md).

## Advanced: raw MCP JSON-RPC over HTTP

Normal MCP clients handle sessions automatically. If debugging raw HTTP calls against `http://127.0.0.1:8767/mcp`:

1. `POST` `initialize` with `Content-Type: application/json`, `Accept: application/json, text/event-stream`, and `Authorization: Bearer <token>`:

```json
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"local-authoring-client","version":"1"}}}
```

2. Read `Mcp-Session-Id` from the response headers and send it with `MCP-Protocol-Version: 2025-11-25` on subsequent requests.
3. `POST` `{"jsonrpc":"2.0","method":"notifications/initialized"}` (returns HTTP `202`), then call `tools/list`, `resources/list`, or `tools/call`:

```json
{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"nekojs_context","arguments":{}}}
```

4. `resources/read` accepts only `nekojs://docs/<bundleId>/<path>` URIs from `resources/list`.
5. `DELETE` the MCP endpoint to close the session (up to 32 active sessions, 30-minute idle timeout; `GET /mcp` returns `405`).

## Security and transport limits

- `nekojs/config/ai.token` is created with owner-only file permissions when a listener is enabled. Do not forward the loopback port or expose it through a proxy.
- Only IPv4 loopback connections with matching local `Host` (and `Origin` if present) are accepted.
- Requests and responses are capped at 64 KiB (2 concurrent exchanges, 10-second exchange timeout). Request fewer fields or smaller pages if a response is too large, and read large `.d.ts` files locally.
