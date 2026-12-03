---
name: nekojs-translate
description: Translate or update NekoJS wiki pages from Simplified Chinese to English. Use when asked to translate a NekoJS wiki page, update stale English translations, sync translations after upstream changes, or act on the translation drift report.
---

# NekoJS wiki translation

1. Read **`docs/translation-guide.md`** first for bilingual structure, plain-language audience rules, and context-dependent terms (e.g. `降级` = "lower" in compiler text vs. "degrade" in platform text).
2. Follow **`docs/translation-workflow.md`** step by step (`check` -> translate/update -> `sync` -> review & `stamp` -> verify).

Key rules:

- **Stale pages: translate only the upstream diff.** Do not re-translate unchanged sections.
- **Never guess behavior.** Check the code/tests if source meaning is unclear; if still ambiguous, translate literally, add a `TRANSLATION-NOTE` comment, and report it.
- Do not commit or push unless asked.
