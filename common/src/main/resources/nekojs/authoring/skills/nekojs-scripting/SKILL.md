---
name: nekojs-scripting
description: Write or repair NekoJS scripts, migrate scripting examples, or build NekoJS client JSX UI using the installed instance's declarations and bundled handbook.
---

# NekoJS Scripting

All `handbook/` paths below are relative to the active exported bundle directory.

## 1. Identify the instance

Check `[output].directory` in `nekojs/config/ai.toml` (default `.github/neko_ai`, relative to the game directory), then read `environment.json` and `current.json` in that directory to find the active bundle path, API snapshot, Minecraft version, loader, Script Type, and script language.

## 2. Open the right handbook

Start with `handbook/script-types.md` for lifecycle rules and `handbook/scripting-examples.md` for runnable examples, then open the guide for your task (full index in `handbook/index.md`):

- Events, modules & helpers: `handbook/events.md`, `handbook/api-modules.md`, `handbook/bindings-and-adapters.md`
- Recipes, tags & startup registration: `handbook/recipes-and-tags.md`, `handbook/registry-builders.md`
- Script packs, MixinJS & languages: `handbook/script-packs.md`, `handbook/mixinjs.md`, `handbook/language-pipelines.md`
- Client rendering & JSX UI: `handbook/client-rendering.md`, `handbook/jsx-ui.md`
- Errors & troubleshooting: `handbook/diagnostics.md`

## 3. Verify APIs against this instance

Never guess APIs from KubeJS, browser JavaScript, or another Minecraft version. Look up unfamiliar classes, overloads, and properties via `handbook/query-api.md`:

- **Running game**: connect to in-mod MCP (`handbook/connections.md`, URL + bearer token—read-only by default).
- **Offline snapshot**: use the Java 21+ standalone stdio helper (`handbook/stdio.md`, read-only).
- If the structured index does not cover a symbol, read the local `.d.ts` file at `source.path` and flag anything you still cannot verify.

## 4. Write minimal scripts

- **Import Event Groups**: Java and built-in Event Groups are not globals. Import them from `nekojs:event/versioned` or `nekojs:event/stable` (append `/<owner>` for plugins; see `handbook/api-modules.md`).
- **Follow NekoJS patterns**: call helpers through named Bindings, pass Builder options in a trailing `build => {}` callback, and use Bean properties only where declared.
- **Stay scoped**: edit only the scripts needed for the task. Never edit exported bundle files or signed server-cache packs directly.
- For entity PData, set visibility on the server before writing private fields. See `handbook/bindings-and-adapters.md` for list conversion, read-only client mirrors and automatic sync.

## 5. Validate and handle live controls

Follow `handbook/validation.md` and state clearly what passed, failed, or still needs an in-game check or full restart (`STARTUP` registration requires a restart).

- **Live commands and reloads**: read `handbook/live-controls.md` first. Both are off by default in `nekojs/config/ai.toml` and require explicit user approval before running.
- **Errors, `TEST` runs, and timeouts**: see `handbook/query-api.md#live-runtime-results-in-mod-only`. After a timeout, check `nekojs_operation_status` with the returned `operationId` instead of retrying blindly, and check `testRunReport` separately—script completion alone does not mean `TEST` assertions passed.
