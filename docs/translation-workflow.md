# Translation workflow

Use this workflow when adding a Wiki topic or syncing a language pair. Read [translation-guide.md](translation-guide.md) first for formatting, audience, and terminology rules; topic order lives in [wiki-pages.json](wiki-pages.json).

## 1. Check status

```bash
node scripts/wiki-docs.mjs check
```

Fix `MISSING`, `ORPHANED`, link, structure, or anchor errors. `STALE OR UNSTAMPED` means the Chinese body changed since the last stamp (or was never stamped); a translation-digest failure means the English file changed after stamping.

Always read and edit the canonical pair (`wiki/<topic>_cn.md` and `wiki/<topic>_us.md`), not legacy Chinese-named or `wiki/en_us/` redirect stubs. For routine updates, read the full source and diff first, then update only the changed sections and affected cross-links.

## 2. Translate or update

Follow [translation-guide.md](translation-guide.md) for structure, links, terminology, and Python example rules.

- **New topic**: add its kebab-case ID, section, and bilingual titles to `wiki-pages.json`, then create both `wiki/<topic>_cn.md` and `wiki/<topic>_us.md`.
- **Uncertain behavior**: check the implementation and tests rather than guessing. If the Chinese source itself is wrong, fix both languages together; if ambiguous, translate literally and leave a `TRANSLATION-NOTE` comment.

## 3. Sync navigation and anchors

```bash
node scripts/wiki-docs.mjs sync
node scripts/wiki-docs.mjs check --structure-only --strict
```

`sync` regenerates `wiki/Home.md`, `wiki/_Sidebar.md`, per-page language headers, positional `#wiki-section-N` anchors, and prev/next links. Whenever headings are added or removed, review cross-page section links too.

## 4. Review and stamp

Compare meaning, platform limits, commands, config keys, and examples between both languages, then stamp the reviewed topic:

```bash
node scripts/wiki-docs.mjs stamp <topic>
node scripts/wiki-docs.mjs check --strict
```

Only run `stamp` after reviewing the translation—never stamp just to clear a drift warning. Use `stamp --all` only after reviewing the full set.

## 5. Verify

```bash
git diff --check
node --test scripts/wiki-docs.test.mjs
node scripts/wiki-docs.mjs check --strict
```

Preserve unrelated working changes and do not commit or push unless asked. GitHub Wiki publishing is automated separately from the main build; after publishing, spot-check language links, sidebar, and anchors on the live Wiki.

## 6. Publish to GitHub Wiki

The **Publish GitHub Wiki** Actions workflow publishes the committed `main/wiki/` tree to the repository's separate GitHub Wiki. It runs when `wiki/`, the manifest, or its publishing configuration changes on `main`; maintainers can also run it manually from Actions.

- Edit `main/wiki/` as the source of truth. Direct edits to corresponding live Wiki pages will be overwritten by the next sync.
- The workflow reports the normal documentation check as advisory, but refuses to publish if any canonical language pair or shared navigation file is missing. Continue to run the strict checks when reviewing documentation.
- The publisher retains destination-only pages and never force-pushes or deletes them. It confirms the new remote Wiki commit after publication; consult the Actions log to verify the sync.

## Legacy pages

Old Chinese filenames and `wiki/en_us/` stubs exist only as migration redirects. Do not edit them as content sources, and remove them only when explicitly approved. `wiki/Home.md` and `wiki/_Sidebar.md` are shared generated files.
