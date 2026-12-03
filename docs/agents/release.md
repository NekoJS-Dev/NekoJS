# Release and bundled AI documentation checklist

Run through this before any version bump or release. Wiki updates do not replace the bundled AI documentation shipped inside the mod.

1. **Sync bundled AI docs** under `common/src/main/resources/nekojs/authoring/` (`handbook/`, `examples/`, `skills/nekojs-scripting/SKILL.md`, and `templates/AGENTS.md`) for every behavior, API, config, platform, or limitation changed since the last release.
2. **Bump the version** in [gradle.properties](../../gradle.properties) (`mod_version`) and update the matching `nekojs-<version>-authoring-stdio.jar` filenames in [stdio.md](../../common/src/main/resources/nekojs/authoring/handbook/stdio.md) (enforced by `AuthoringBundleTest`). `:common:generateAuthoringManifest` updates `manifest.json` and `bundleId` automatically.
3. **Rebuild and verify** the bundled docs and standalone companion jar:
   ```bash
   ./gradlew :common:generateAuthoringManifest :common:authoringStdioJar :common:check
   ```
4. **Trigger CI release** (when publishing): push to `main`/`master` with a commit title matching `update <version>`, `update beta <version>`, or `update alpha <version>` (see [ci-build.yml](../../.github/workflows/ci-build.yml)).
