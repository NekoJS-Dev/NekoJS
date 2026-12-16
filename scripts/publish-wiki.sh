#!/usr/bin/env bash
# Publish the committed wiki/ tree to a separate GitHub Wiki repository.
# Preserve pages that exist only in the destination and never force-push.
set -euo pipefail

if [[ $# -ne 1 ]]; then
  echo "Usage: bash scripts/publish-wiki.sh <wiki-git-remote>" >&2
  exit 2
fi

remote=$1
source_root=$(git rev-parse --show-toplevel)
source_sha=$(git -C "$source_root" rev-parse HEAD)
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
stage="$scratch/source"
checkout="$scratch/wiki"
mkdir -p "$stage"

# Use only committed files, not generated or untracked workspace contents.
git -C "$source_root" archive "$source_sha:wiki" | tar -xf - -C "$stage"
git -C "$source_root" show "$source_sha:docs/wiki-pages.json" > "$scratch/manifest.json"

# The token is supplied to Git only via its credential prompt, not in a URL,
# command-line argument, checkout config, or published file.
export GIT_TERMINAL_PROMPT=0
if [[ -n ${WIKI_TOKEN:-} ]]; then
  umask 077
  cat > "$scratch/askpass" <<'ASKPASS'
#!/usr/bin/env bash
case "$1" in
  *Username*) printf '%s\n' x-access-token ;;
  *Password*) printf '%s\n' "$WIKI_TOKEN" ;;
  *) exit 1 ;;
esac
ASKPASS
  chmod 700 "$scratch/askpass"
  export GIT_ASKPASS="$scratch/askpass"
fi

git clone -- "$remote" "$checkout"
branch=$(git -C "$checkout" symbolic-ref --short HEAD)

# Refuse missing canonical pages and symlink/path conflicts. Copy only regular
# source files and leave remote-only pages (including old redirects) intact.
python3 - "$stage" "$checkout" "$scratch/manifest.json" <<'PY'
import json
import shutil
import sys
from pathlib import Path

source, destination, manifest = map(Path, sys.argv[1:])
pages = json.loads(manifest.read_text(encoding="utf-8"))["pages"]
required = {"Home.md", "_Sidebar.md"}
for page in pages:
    required.update(f"{page['id']}_{locale}.md" for locale in ("cn", "us"))
missing = sorted(name for name in required if not (source / name).is_file())
if missing:
    raise SystemExit("Missing canonical Wiki pages: " + ", ".join(missing))

files = []
for item in sorted(source.rglob("*")):
    relative = item.relative_to(source)
    if ".git" in relative.parts or item.is_symlink():
        raise SystemExit(f"Unsafe source entry: {relative}")
    if item.is_dir():
        continue
    if not item.is_file():
        raise SystemExit(f"Unsupported source entry: {relative}")
    target = destination / relative
    for parent in target.parents:
        if parent == destination:
            break
        if parent.is_symlink() or (parent.exists() and not parent.is_dir()):
            raise SystemExit(f"Unsafe destination parent: {parent.relative_to(destination)}")
    if target.is_symlink() or (target.exists() and not target.is_file()):
        raise SystemExit(f"Unsafe destination entry: {relative}")
    files.append((item, target))

for item, target in files:
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(item, target)
print(f"Copied {len(files)} canonical Wiki files; preserved destination-only pages.")
PY

git -C "$checkout" add --all
if git -C "$checkout" diff --cached --quiet; then
  echo "Wiki already matches source commit $source_sha."
else
  git -C "$checkout" config user.name "github-actions[bot]"
  git -C "$checkout" config user.email "41898282+github-actions[bot]@users.noreply.github.com"
  git -C "$checkout" commit -m "Sync Wiki from $source_sha"
  git -C "$checkout" push origin "HEAD:refs/heads/$branch"
fi

# Confirm the published branch points to exactly the commit just checked.
local_sha=$(git -C "$checkout" rev-parse HEAD)
remote_sha=$(git -C "$checkout" ls-remote --exit-code origin "refs/heads/$branch" | cut -f 1)
if [[ "$local_sha" != "$remote_sha" ]]; then
  echo "Wiki remote changed during publication; rerun against the latest branch." >&2
  exit 1
fi
echo "Verified remote Wiki commit: $remote_sha (main source: $source_sha)"
