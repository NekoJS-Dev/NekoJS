# Diagnostics

Start from the concrete error: script path, line, Script Type, and `[NEKO-xxxx]` code. Check `/nekojs view_all_errors` in-game (or `nekojs_errors` over in-mod MCP) and `logs/nekojs/` on disk, keeping the original root cause when investigating.

- **Classify the failure first**: syntax/transpile error, `.d.ts` type error, runtime exception, type-adapter conversion failure, or world/registry state issue. Remember that an empty query with incomplete index coverage does not mean an API is missing—check the local declaration file.
- **Language pipelines** ([language-pipelines.md](language-pipelines.md)):
  - `NEKO-1030`: invalid engine/pipeline startup config or overlapping Probe output paths; fix config and restart.
  - `NEKO-1029`: preflight provider execution failure.
  - `NEKO-1031`: finding reported by a third-party preflight check (does not block script loading on its own).
  - `NEKO-1032`: Probe generation rejected due to invalid or overlapping paths in `probe.toml`.
- **Missing ICU classes at startup**: host dependency issue, not a script bug. Both loaders require **GraalMC 25.5.0+**, which supplies relocated ICU for GraalJS (not unshaded `com.ibm.icu` for unrelated mods; NekoJS itself does not bundle ICU4J).
- **Hangs and log limits**: normal script execution has no automatic timeout, statement cap, or runaway watchdog—an infinite loop or unresolved top-level `await` can block its owner thread. Check the hanging promise or loop directly (`NEKO-2004` only caps log output lines; `NEKO-2001`–`2003` and `2005` are retired, and `WATCHDOG` appears only as a compatibility label when a Polyglot context is cancelled or interrupted).
