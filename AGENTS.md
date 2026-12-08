# NekoJS

GraalJS-based Minecraft scripting engine targeting multiple Minecraft versions and loaders from one repository.

## Repo layout

- `common/` & `common-api-processor/`: engine, public contracts (`com.tkisor.nekojs.api.*`), and standalone annotation processor. GraalJS is allowed in `common/`; Minecraft and loader imports are forbidden.
- `src/`, `src/fabric/`, `versions/<node>/`: Stonecutter shared Minecraft code, shared Fabric code, and version/loader overrides (active nodes in [settings.gradle.kts](settings.gradle.kts)). Prefer compat facades over inline guards.
- `addons/nekujs/`: compatibility addon.

## Reference docs

- [docs/agents/coding.md](docs/agents/coding.md) — Script API conventions, runtime invariants, `NEKO-` error codes, and verification matrix (Java plugin hooks in [docs/agents/plugins.md](docs/agents/plugins.md)).
- [docs/agents/release.md](docs/agents/release.md) — version bump and bundled AI docs checklist.
- [docs/translation-workflow.md](docs/translation-workflow.md) — bilingual Wiki check, sync, and stamp workflow (style & glossary in [docs/translation-guide.md](docs/translation-guide.md)).

## Hard boundaries

- **Language & i18n**: write all new or modified code comments (`//`, `///`), `TODO`s, test assertion messages, and `common/src/main/resources/nekojs/authoring/` in **English**—even when the prompt or surrounding legacy comments are in Chinese. For runtime/compile-time messages, **prefer i18n** where localization exists (`Component.translatable` / `TextValue.translatable` with `assets/nekojs/lang/*.json` for player UI, chat, and commands) and **use English otherwise** (developer logs, exceptions, CLI/processor diagnostics)—never hardcode Chinese in Java source. Keep untouched legacy diagnostic strings, exact test fixtures, and protocol constants unchanged.
- **Java doc comments**: use `///` Markdown doc comments (JEP 467) instead of `/** ... */` Javadoc for new or modified Java documentation across all modules—including `common/` and `common-api-processor/`.
- **APIs, Mixins, and reflection**: look for a suitable public vanilla/loader API first; when internals are needed, prefer Mixin (`@Accessor` / `@Invoker` / injection) over reflection, and use NeoForge Access Transformers (`src/main/resources/META-INF/accesstransformer.cfg`) to bridge NeoForge-vs-Fabric visibility differences (paired with `src/fabric/resources/nekojs-fabric.accesswidener` when needed). Avoid reflection unless none of those options work.
- **Script events**: Java and built-in Event Groups are not globals—import them from virtual modules, e.g. `import { ServerEvents } from 'nekojs:event/versioned'` (or `nekojs:event/stable`; append `/<owner>` for plugins).
- **Generated artifacts**: edit canonical sources or generators and regenerate via Gradle—never hand-edit generated output.

## Common commands

On Windows, use `./gradlew.bat`. Full matrix and golden regeneration: [docs/agents/coding.md#verification](docs/agents/coding.md#verification).

```bash
./gradlew :common:check               # engine tests + isolation checks
./gradlew guardLint                   # Stonecutter guards and module boundary lint
./gradlew :1.21.1:build               # build a target node (see settings.gradle.kts)
npm run test:probe-types              # verify generated TS declarations (run after :common:check)
```
