<!-- wiki-page: ai-support-protocol; locale: us -->

> **English** · [中文](ai-support-protocol_cn)

<a id="wiki-section-1"></a>
# AI query protocol and low-level API

This page covers the MCP and HTTP query protocol for editor extensions, MCP clients and command-line tools. Most AI tools build these requests automatically. For setup and live controls, see [AI-assisted authoring](ai-support_us).

<a id="wiki-section-2"></a>
## 1. API tools and request bodies

In-game MCP, the offline `authoring-stdio.jar` helper and the plain HTTP routes share the same read-only queries. Call `nekojs_context` first. Check that `indexState` is `ready` and read `environmentId` and `snapshotId`. Check the supported operations and fields with `nekojs_capabilities` and `nekojs_schema`, then use the tools below. HTTP paths in this table are relative to `/api/v1/authoring`.

| Tool | HTTP route | Purpose |
|---|---|---|
| `nekojs_resolve` | `POST /resolve` | Find a symbol by name, such as the `Item` Binding or a class of the same name. Use `exact` (default) or `prefix` |
| `nekojs_members` | `POST /members` | List methods, properties and overloads for the symbol identified by `ownerSymbolId` |
| `nekojs_query` | `POST /query` | Filter symbols, members or events by combining conditions with `all`, `any`, `not` and `some` |
| `nekojs_batch` | `POST /batch` | Send 1–10 queries at once under the same `scope` |

<a id="wiki-section-3"></a>
### Find a symbol with `resolve` and list its `members`

First, use `resolve` to find the `Item` Binding. A Binding and a class can share a name, so check `kind`. Set `scope` to the current `environmentId`, an uppercase `scriptType` (`STARTUP`, `SERVER`, `CLIENT` or `TEST`) and `language: "typescript"`. You can omit `snapshotId` on the first lookup. Pin the same snapshot for subsequent queries. The only supported `memberView` is `declared`.

```json
{
  "scope": {
    "environmentId": "<environmentId>",
    "snapshotId": "<snapshotId>",
    "scriptType": "SERVER",
    "language": "typescript",
    "memberView": "declared"
  },
  "name": "Item",
  "kind": "binding",
  "match": "exact",
  "select": ["symbolId", "name", "kind", "coverage", "source"],
  "page": { "size": 20 }
}
```

Put the chosen result’s `symbolId` in `scope.ownerSymbolId` to find `of` methods that accept one argument. Use the ID here, even if you know the name. `arity` matches the number of arguments a call accepts, including optional and variadic parameters. Each overload has its own record.

```json
{
  "scope": {
    "environmentId": "<environmentId>",
    "snapshotId": "<snapshotId>",
    "scriptType": "SERVER",
    "language": "typescript",
    "memberView": "declared",
    "ownerSymbolId": "<ownerSymbolId>"
  },
  "name": "of",
  "kind": "method",
  "arity": { "min": 1, "max": 1 },
  "select": ["symbolId", "name", "parameters", "returnType", "callArity", "coverage"],
  "page": { "size": 20 }
}
```

<a id="wiki-section-4"></a>
### Combine conditions with `query` and group requests with `batch`

Use `query` to search `symbols`, `members`, `events`, `inputAdapters` or `declarations`. Check `nekojs_schema` for the available fields and operators. Misspellings cause an error. Use `some` to require that the same parameter meets several conditions. This example finds `of` overloads whose first parameter has display type `string`.

```json
{
  "scope": {
    "environmentId": "<environmentId>",
    "snapshotId": "<snapshotId>",
    "scriptType": "SERVER",
    "language": "typescript",
    "memberView": "declared",
    "ownerSymbolId": "<ownerSymbolId>"
  },
  "from": "members",
  "where": {
    "all": [
      { "field": "name", "op": "eq", "value": "of" },
      {
        "some": {
          "path": "parameters",
          "where": {
            "all": [
              { "field": "position", "op": "eq", "value": 0 },
              { "field": "type.display", "op": "eq", "value": "string" }
            ]
          }
        }
      }
    ]
  },
  "select": ["symbolId", "name", "parameters", "returnType", "coverage"],
  "page": { "size": 20 }
}
```

Use `batch` to send several queries at once. All entries share the outer `scope` and cannot specify their own. Check the `status` of every result.

```json
{
  "scope": {
    "environmentId": "<environmentId>",
    "snapshotId": "<snapshotId>",
    "scriptType": "SERVER",
    "language": "typescript",
    "memberView": "declared"
  },
  "queries": [
    { "from": "symbols", "where": { "field": "name", "op": "eq", "value": "Item" }, "select": ["symbolId", "name", "coverage"] },
    { "from": "events", "where": { "field": "group", "op": "eq", "value": "ServerEvents" }, "select": ["symbolId", "name", "group", "coverage"] }
  ]
}
```

<a id="wiki-section-5"></a>
### Limits, pagination and coverage

- Pages contain 20 results by default and at most 100. Copy `page.nextCursor` into `page.cursor` of the next request and keep the rest of the query unchanged. Cursors expire 15 minutes after issue.
- Select at most 32 fields with `select`. Each `batch` accepts 1–10 queries. Requests and responses are each limited to 64 KiB. Select fewer fields or use smaller pages if you hit the limit.
- Index queries are read-only and cover TypeScript declarations only. They cannot look up Python members, run scripts, write files or perform arbitrary Java reflection.
- Some hand-written declarations, inherited members and event signatures are only partially indexed. Check `coverage` even after HTTP 200. If coverage is incomplete, an empty result does not prove that an API is missing. Read the generated `.d.ts` files locally.

<a id="wiki-section-6"></a>
## 2. Offline `authoring-stdio.jar` process

Use Java 21 or newer and a helper matching the installed mod version. See [AI-assisted authoring](ai-support_us) for a launch example.

- Use UTF-8 with one JSON-RPC object per line, up to 64 KiB per frame. Follow the MCP initialization steps below without HTTP headers. Do not send batch arrays or write wrapper logs to `stdout`.
- Set `--game-dir` to the game directory. The helper checks the game-relative `--ai-dir` override first, then `[output].directory` in `nekojs/config/ai.toml`. With no configuration it looks for `.github/neko_ai/environment.json`. Only if that file is also missing does it try the legacy `nekojs/ai/environment.json`.
- `--help` prints usage to `stderr` and exits with code 0. Bad arguments or a missing or invalid exported `environment.json` produce a message on `stderr` and exit code 2. If only the snapshot is missing, the handbook and context are still available and the index state is `not-ready`.

<a id="wiki-section-7"></a>
## 3. Plain HTTP JSON routes

Set `[http].enabled = true` in `nekojs/config/ai.toml` and restart the game. The plain HTTP routes use `[mcp].port` and support read-only queries. Live controls require MCP. Send `Authorization: Bearer <token>` with every request.

| Method | Paths relative to `/api/v1/authoring/` |
|---|---|
| `GET` | `context`, `capabilities`, `schema` |
| `POST` (`Content-Type: application/json`) | `resolve`, `members`, `query`, `batch`, `errors`, `operation_status` |

> The server rejects URL query parameters. Put filters in the JSON body of a POST request.

Run these commands from the game directory in a POSIX shell. Use the current environment and snapshot IDs to replace the placeholders in the `resolve` example above. Save it as `request.json` before sending the last request.

```sh
TOKEN="$(tr -d '\r\n' < nekojs/config/ai.token)"
BASE='http://127.0.0.1:8767/api/v1/authoring'

curl --fail-with-body -H "Authorization: Bearer $TOKEN" "$BASE/context"
curl --fail-with-body -H "Authorization: Bearer $TOKEN" "$BASE/capabilities"
curl --fail-with-body -H "Authorization: Bearer $TOKEN" "$BASE/schema"
curl --fail-with-body -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' --data-binary @request.json "$BASE/resolve"

unset TOKEN
```

<a id="wiki-section-8"></a>
## 4. Debugging a Streamable HTTP MCP session

In-game MCP uses **MCP 2025-11-25** over Streamable HTTP with JSON responses. Legacy SSE, `prompts` and resource subscriptions are unsupported. `GET /mcp` returns `405`.

1. Send a `POST` request to `http://127.0.0.1:8767/mcp` to call `initialize`. Include `Authorization: Bearer <token>`, `Content-Type: application/json` and `Accept: application/json, text/event-stream` with every POST.
   ```json
   {
     "jsonrpc": "2.0",
     "id": 1,
     "method": "initialize",
     "params": {
       "protocolVersion": "2025-11-25",
       "capabilities": {},
       "clientInfo": { "name": "local-authoring-client", "version": "1" }
     }
   }
   ```
2. Save the `Mcp-Session-Id` response header. Send it together with `MCP-Protocol-Version: 2025-11-25` on every subsequent request.
3. Send `{"jsonrpc":"2.0","method":"notifications/initialized"}`. After `HTTP 202`, use `tools/list` to discover tools or call a tool as shown below.
   ```json
   {
     "jsonrpc": "2.0",
     "id": 2,
     "method": "tools/call",
     "params": { "name": "nekojs_context", "arguments": {} }
   }
   ```
   > Check `isError` and any `structuredContent`. Error details may also be in `content`. To read the handbook with `resources/read`, use a `nekojs://docs/<bundleId>/<path>` URI returned by `resources/list`.
4. Send `DELETE` to `/mcp` with the authorization, session and protocol version headers when finished. A successful close returns `204`. The server allows up to 32 sessions. Sessions expire after 30 idle minutes.

<!-- wiki-nav -->

---

[Previous: JSX advanced controls and workspace](jsx-client-ui-advanced_us) · [Contents](Home)
