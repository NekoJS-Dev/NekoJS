# Read-only authoring queries

Symbol and declaration queries read the exported TypeScript Probe snapshot (via [in-mod MCP](connections.md) or [standalone stdio](stdio.md)). In-mod MCP also exposes live runtime error, operation-status, and `TEST` reports without needing a Probe snapshot—see [live runtime results](#live-runtime-results-in-mod-only).

## 1. Check context and snapshot state

Call `nekojs_context`, `nekojs_capabilities`, and `nekojs_schema` first:

- `context` returns `environmentId`, `snapshotId`, and `indexState` (`ready`, `not-ready`, `disabled`, or `unavailable`).
- If `indexState` is `not-ready`, run `/nekojs probe` (TypeScript) in-game—handbook export and script reloads do not generate the API snapshot.
- Every index request requires `scope` with `environmentId`, uppercase `scriptType` (`STARTUP`, `SERVER`, `CLIENT`, or `TEST`), `language: "typescript"`, and `memberView: "declared"`. Pin `snapshotId` once discovered (omit it only on an initial lookup).

## 2. Resolve a symbol, then list members

Call `nekojs_resolve` (or `POST resolve`) to get candidate `symbolId` values (`exact` match by default; `prefix` optional):

```json
{
  "scope": {"environmentId":"<environmentId>","snapshotId":"<snapshotId>","scriptType":"SERVER","language":"typescript","memberView":"declared"},
  "name":"Item", "kind":"binding", "match":"exact",
  "select":["symbolId","name","kind","coverage","source"], "page":{"size":20}
}
```

Check all candidates (a Binding and a Java class can share a short name), then pass the chosen `symbolId` as `scope.ownerSymbolId` to `nekojs_members`:

```json
{
  "scope": {"environmentId":"<environmentId>","snapshotId":"<snapshotId>","scriptType":"SERVER","language":"typescript","memberView":"declared","ownerSymbolId":"<ownerSymbolId>"},
  "name":"of", "kind":"method", "arity":{"min":1,"max":1},
  "select":["symbolId","name","parameters","returnType","callArity","coverage"], "page":{"size":20}
}
```

Each callable row represents one emitted overload. `arity` filters accepted argument-count ranges (accounting for optional parameters and varargs), not raw parameter list length.

## 3. Filter correlated parameters with `query`

Use `nekojs_query` (or `POST query`) when filtering across fields. `some` matches conditions on the **same element** (for example, an `of` overload whose parameter `0` has display type `string`):

```json
{
  "scope": {"environmentId":"<environmentId>","snapshotId":"<snapshotId>","scriptType":"SERVER","language":"typescript","memberView":"declared","ownerSymbolId":"<ownerSymbolId>"},
  "from":"members",
  "where":{"all":[
    {"field":"name","op":"eq","value":"of"},
    {"some":{"path":"parameters","where":{"all":[
      {"field":"position","op":"eq","value":0},
      {"field":"type.display","op":"eq","value":"string"}
    ]}}}
  ]},
  "select":["symbolId","name","parameters","returnType","coverage"], "page":{"size":20}
}
```

- `from` resources: `symbols`, `members`, `events`, `inputAdapters`, `declarations` (check `nekojs_schema` for exact filterable/selectable fields).
- Boolean combinators: `all`, `any`, `not`, and `some` for array elements.
- For `declarations`, select `path`, `sha256`, and `text` (fall back to reading the local `.d.ts` file if `text` exceeds the 64 KiB response limit).

## 4. Coverage and pagination

- **Coverage**: check `coverage.state`, `coverage.unresolvedRecords`, and `warnings`. Authored declarations, literal overloads, event callback types, and adapter aliases may exist only in `.d.ts` text—an empty query with incomplete coverage does not prove a member is missing. Python stubs are not indexed here; read `.pyi` files directly.
- **Pagination**: pass `page.nextCursor` into `page.cursor` while keeping the rest of the request unchanged until `page.endOfResults` is `true`. Cursors expire after 15 minutes (or `SNAPSHOT_EXPIRED` if rotated out of the 3-snapshot cache—re-read `context` and restart the query).

## 5. Batch requests, limits, and error codes

`nekojs_batch` (or `POST batch`) runs 1–10 `query` items sharing one outer `scope`:

```json
{
  "scope": {"environmentId":"<environmentId>","snapshotId":"<snapshotId>","scriptType":"SERVER","language":"typescript","memberView":"declared"},
  "queries":[
    {"from":"symbols","where":{"field":"name","op":"eq","value":"Item"},"select":["symbolId","name","coverage"]},
    {"from":"events","where":{"field":"group","op":"eq","value":"ServerEvents"},"select":["symbolId","name","group","coverage"]}
  ]
}
```

Check each entry's `status` (`ok` or `error`) individually.

- **Limits**: page size default `20` (max `100`), max `32` selected fields, `3` sort keys, `32` filter nodes (depth `4`), `100` items per `in`/`notIn`, and `64 KiB` per HTTP/stdio payload.
- **Common error codes**: `INDEX_NOT_READY` (run TypeScript Probe), `INDEX_DISABLED` (enable `[api]` and restart), `INDEX_UNAVAILABLE` (corrupt/missing snapshot), `SCOPE_CONFLICT` (refresh `context`), `RESPONSE_TOO_LARGE` (request fewer fields/rows or read local `.d.ts` files).

## Live runtime results (in-mod only)

Check `context.liveQueries` when connected to in-mod MCP. In-mod MCP adds `nekojs_errors` and `nekojs_operation_status` (also available via authenticated HTTP `POST`, unavailable on standalone stdio which returns `LIVE_STATE_UNAVAILABLE`).

### Current structured errors

Call `nekojs_errors` (both fields optional; `limit` defaults to `25`, max `100`):

```json
{"scriptType":"SERVER","limit":25}
```

Returns active recorded errors (`errorId`, Script Type, phase, owner, generation/candidate flag, source path, line/column, and message capped at 1024 chars; scans up to 10,000 records / ~20 KiB). Reloading or clearing scripts updates this list; if no diagnostic provider is active, `available` is `false` (`DIAGNOSTICS_UNAVAILABLE`).

### One admitted operation by ID

When a live command or reload ([live controls](live-controls.md)) times out, check its status with `nekojs_operation_status`:

```json
{"operationId":"<operationId from the admitted response>"}
```

- `state` is `queued`, `running`, `timed_out_pending`, or `terminal` (check `found`, `terminal`, `claimed`, `retryable`, `initialResult`, and `latestResult`).
- An operation that already started (`claimed: true`) keeps running until it finishes or its runtime shuts down, so `latestResult` may transition to succeeded/failed after the initial timeout.
- Tracks active operations plus the last 64 state transitions in memory (`found: false` / `unknown_or_expired` means unknown or evicted—do not retry blindly).

### Latest completed TEST attempt

Read `context.testRunReport` from `nekojs_context` (or from a `test` reload response):

- `executionCompleted`: the test run finished (whether it succeeded or threw).
- `executionSucceeded`: script evaluation completed without uncaught errors.
- `passed` / `failed` / `assertionsPassed`: assertion counts for that attempt (`assertionsPassed` is `false` if any assertion failed even if caught, `true` when >=1 passed and 0 failed, and `null` when zero assertions ran).
- `overallPassed`: `true` only when `executionSucceeded` and `assertionsPassed` are both `true`. Covers the run and ready-timer drain window (error codes: `TEST_ASSERTIONS_FAILED`, `TEST_EXECUTION_FAILED`, `TEST_EXECUTION_INCOMPLETE`).
