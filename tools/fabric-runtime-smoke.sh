#!/usr/bin/env bash
# The CI fixture requests a normal server shutdown after testing lightning in a ticking chunk.
set -euo pipefail
node=$1
shift
console="fabric-runtime-smoke-$node.log"
log_dir="versions/$node/run-server/logs"
wrapper=./gradlew
if [[ ${OS:-} == Windows_NT && -f ./gradlew.bat ]]; then
  wrapper=./gradlew.bat
fi

# A reused server directory can contain untouched logs and files that are appended in place.
# Record file identity and prefix checksums before launch without moving the user's logs.
shopt -s globstar nullglob
declare -A before checksum
for file in "$log_dir"/**/*.log; do
  [[ -f $file && $file != */old/* ]] || continue
  before["$file"]=$(stat -c '%s %d:%i %y' -- "$file")
  checksum["$file"]=$(cksum < "$file")
done

# A busy development host can opt into a longer boot window. CI retains its three-minute limit.
timeout --foreground --signal=TERM --kill-after=15s "${NEKOJS_FABRIC_SMOKE_TIMEOUT:-180s}" \
  "$wrapper" ":$node:runServer" --console=plain "$@" > "$console" 2>&1 || {
  status=$?
  echo "Fabric runtime smoke failed for $node (exit $status)" >&2
  cat "$console"
  exit "$status"
}

# Only the current launch can supply evidence. Rotated logs can appear under old/ during boot.
current=$(mktemp)
trap 'rm -f -- "$current"' EXIT
for file in "$log_dir"/**/*.log; do
  [[ -f $file && $file != */old/* ]] || continue
  latest=$(stat -c '%s %d:%i %y' -- "$file")
  prior=${before["$file"]-}
  [[ $latest != "$prior" ]] || continue
  start=1
  if [[ -n $prior ]]; then
    read -r size identity _ <<< "$prior"
    read -r new_size new_identity _ <<< "$latest"
    if [[ $identity == "$new_identity" && $new_size -gt $size ]] &&
        [[ $(head -c "$size" -- "$file" | cksum) == "${checksum["$file"]}" ]]; then
      start=$((size + 1))
    fi
  fi
  tail -c "+$start" -- "$file" >> "$current"
  printf '\n' >> "$current"
done
logs=("$console" "$current")

# Check the same files for positive and negative evidence, including errors during shutdown.
# Word boundaries keep benign debug messages about methods like exitOnError out of the match.
if grep -iEn 'Critical injection|FAILED during|Mixin.*\b(failed|error)\b|MixinApplyError|Could not find required mod|FABRIC-CI-SMOKE: (spawnLightning rejected|spawnLightning ok, bolt=false)' "${logs[@]}"; then
  echo "Fabric runtime smoke found a startup, Mixin or lightning failure" >&2
  exit 1
elif [[ $? -ne 1 ]]; then
  echo "Failed to read Fabric smoke logs for $node" >&2
  exit 1
fi

for marker in 'startup bindings ok' 'recipe input filters ok' 'recipe JSON schema ok' \
    'server started' 'NBT binary round-trip ok' 'spawnLightning ok, bolt=true' 'shutdown requested'; do
  if ! grep -Eq "FABRIC-CI-SMOKE: $marker$" "${logs[@]}"; then
    echo "Missing Fabric smoke marker for $node: $marker" >&2
    cat "$console"
    exit 1
  fi
done
echo "Fabric smoke passed for $node"
