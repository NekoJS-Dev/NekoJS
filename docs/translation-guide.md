# Wiki translation guide

Naming, structure, style, and terminology rules for bilingual Wiki pages. For the step-by-step commands (`check`, `sync`, `stamp`), see [translation-workflow.md](translation-workflow.md).

## Canonical pages

[wiki-pages.json](wiki-pages.json) defines the single ordered list of topics. Each topic has a pair of files in `wiki/`:

```text
wiki/python-scripts_cn.md
wiki/python-scripts_us.md
```

- `_cn` = Simplified Chinese, `_us` = English (repo filename convention, not runtime locales). Topic IDs are lowercase English kebab-case.
- [Home](../wiki/Home.md) and [_Sidebar](../wiki/_Sidebar.md) are generated from the manifest. Legacy Chinese filenames and `wiki/en_us/` files are redirect stubs only.

A canonical page starts with:

```markdown
<!-- wiki-page: python-scripts; locale: us -->

> **English** · [中文](python-scripts_cn)

# Python scripts
```

## Structure and links

- Keep heading levels, section order, table columns/rows, lists, callouts, and example order aligned across both languages. Translate all sections rather than summarizing.
- Translate explanatory prose and code comments, but keep commands, identifiers, config keys, versions, diagnostic codes/messages, and protocol fixtures literal.
- Link within the current language (`[Python scripts](python-scripts_us)` / `[Python 脚本](python-scripts_cn)`). The top language switch links to the other language of the same topic.
- For cross-page section links, place a stable anchor like `<a id="wiki-recipe-filters"></a>` above the heading in both languages instead of relying on positional `#wiki-section-N` anchors (which shift when headings are added or removed). Generated headers, anchors, and prev/next links are maintained by `wiki-docs.mjs sync`.

## Audience

Write for the target reader of each section in [wiki-pages.json](wiki-pages.json). Script and modpack pages serve players writing scripts, not engine contributors:

- Lead with the task: what to write, where to put it, how to apply it, and how to verify it.
- Use plain language instead of engine jargon—e.g. "the reload is discarded and the last working scripts stay in use" rather than "the candidate generation is discarded and the active generation is preserved".
- Keep class names, Mixins, ticket numbers, and internal file paths out of script/modpack pages (they belong on plugin or contributor pages).
- Mention a limitation only when it affects what the reader should do; skip removed or historical behavior unless users still run into it (such as a removed command).

Use the home, quick start, script basics, commands, and FAQ pages as style references.

## Writing style

Use direct English, active voice, and one idea per sentence. Use sentence-case headings. Match requirement strength accurately: 必须 = must, 应 = should, 可以 = can, 禁止 = must not. Sentence boundaries may differ naturally between languages while section structure stays aligned.

The code is the source of truth—if the Chinese source is wrong, fix both languages together.

## Terminology

Only terms that are project-specific or commonly mistranslated:

| Chinese | English | Usage |
|---|---|---|
| 方块实体 | block entity | Modern `BlockEntity`, not tile entity |
| 原版 / 原生 | vanilla / native | Distinct concepts |
| 标签 | tag | Clarify registry tag vs. NBT |
| 状态效果 / 生物蛋 | status effect / spawn egg | Not potion effect / monster egg |
| 脚本类型 | Script Type | `STARTUP`, `SERVER`, `CLIENT`, `TEST` |
| 事件组 / 事件对象 / 绑定 | Event Group / Event Object / Binding | Follow [coding.md](agents/coding.md#key-terms) |
| 插件钩子 / 扩展点 / 贡献者 | Plugin Hook / Extension Point / Contributor | Not synonyms |
| 补全 / 声明文件 | code completion / declaration file | `.d.ts` or `.pyi` |
| 契约 / 不变量 / 门禁 | contract / invariant / gate | |
| 转译器 / 源码映射 / 擦除 | transpiler / source map / erasure | |
| 实时绑定 | live binding | ES module export semantics |
| 本体内置 | built into NekoJS | Do not translate 本体 literally |

## Context-dependent terms

| Term | Context | English |
|---|---|---|
| 降级 | Compiler transforms syntax | lower / lowering |
| 降级 | Reduced platform behavior | degrade / degradation |
| 解析 | Source to AST | parse |
| 解析 | ID or module lookup | resolve |
| 生成 | Files and declarations | generate |
| 生成 | Entities | spawn |
| 覆盖 | Inherited behavior | override |
| 覆盖 | Stored content | overwrite |
| 覆盖 | Tests or feature surface | coverage |
| 收敛 | Restricting a surface | narrow |
| 收敛 | Combining implementations | consolidate |
| 产物 | Probe declarations | output |
| 产物 | Compiled jars | build artifact |
| 分发 | Event callbacks | dispatch |
| 分发 | Script packs | distribution |

## Python examples

Examples using NekoJS Bindings must show `from nekojs import *` or unaliased named imports, and note that `/nekojs probe python` generates Python stubs (plain `/nekojs probe` generates TypeScript only) while the transpiler strips that special import. Keep these conditions consistent in both languages.
