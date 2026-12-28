# Script types

| Directory under `nekojs/` | Script Type | Lifecycle and validation |
|---|---|---|
| `startup_scripts` | `STARTUP` | Runs once at game startup; registration changes require a full restart. |
| `server_scripts` | `SERVER` | Loads with the server/world; reload via `/nekojs reload server`. |
| `client_scripts` | `CLIENT` | Client-only APIs; reload via `/nekojs reload client`. |
| `test_scripts` | `TEST` | Explicit test suite; run via `/nekojs test`. |

See [scripting examples](scripting-examples.md) for complete runnable layouts.

- **Languages** include JavaScript, TypeScript, JSX/TSX, CommonJS and a Python subset. Check generated `.pyi` stubs for Python bindings. The [built-in compilers](language-pipelines.md) provide local TS/TSX warnings and explicit JSON validation. Use `tsc --noEmit` for project-wide type checking.
- **Shared memory**: `global` persists across reloads within one Script Type; `shared` is shared across Script Types in the same runtime. Neither syncs over the network or saves to disk.
- **Reload safety**: if a reload fails, the previous active script generation stays running, though external world, Java, network, or file side effects are not rolled back. `STARTUP` cannot be reloaded in place.
- **Header directives**: leading `//` directives (`priority`, `modloaded`, `after`, `disable`) are parsed only before the first code or non-`//` comment line. `disable` is presence-based (even `// disable: false` disables the file). Invalid directive values log `NEKO-1025` and keep the previous/default value; unknown directive names are ignored.
- **`TEST` runs**: `context.testRunReport` tracks each test run separately—check `overallPassed` and `assertionsPassed` (`false` if any assertion failed even when caught; `null` when zero assertions ran), not just script completion. Details: [live runtime results](query-api.md#live-runtime-results-in-mod-only).
