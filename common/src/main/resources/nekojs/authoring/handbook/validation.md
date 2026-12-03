# Validation

1. **Check every new API** against this instance's declarations or API snapshot. Flag anything you could not verify as unconfirmed.
2. **Run the workspace type checker** if configured (for example `tsc --noEmit`). Generating `.d.ts` files or transpiling scripts is not a substitute for type checking.
3. **Test in-game at the smallest scope**: reload `SERVER` or `CLIENT` scripts, run `TEST` scripts, or restart the game for `STARTUP` changes. When connected to in-mod MCP, inspect [live runtime results](query-api.md#live-runtime-results-in-mod-only) and distinguish execution completion from passed `TEST` assertions. After a control timeout, check the returned `operationId` before taking another action.
4. **Report clearly** what changed, which checks passed or failed, and what still needs an in-game test or full restart.
