#!/usr/bin/env bash
# The CI fixture requests a normal server shutdown after testing lightning in a ticking chunk.
set -euo pipefail
node=$1
shift
console="fabric-runtime-smoke-$node.log"
logs=("$console" "versions/$node/run-server/logs")
wrapper=./gradlew
if [[ ${OS:-} == Windows_NT && -f ./gradlew.bat ]]; then
  wrapper=./gradlew.bat
fi

# A busy development host can opt into a longer boot window. CI retains its three-minute limit.
timeout --foreground --signal=TERM --kill-after=15s "${NEKOJS_FABRIC_SMOKE_TIMEOUT:-180s}" \
  "$wrapper" ":$node:runServer" --console=plain "$@" > "$console" 2>&1 || {
  status=$?
  echo "Fabric runtime smoke failed for $node (exit $status)" >&2
  cat "$console"
  exit "$status"
}

# Check the same files for positive and negative evidence, including errors during shutdown.
# Word boundaries keep benign debug messages about methods like exitOnError out of the match.
if grep -riEn 'Critical injection|FAILED during|Mixin.*\b(failed|error)\b|MixinApplyError|Could not find required mod|FABRIC-CI-SMOKE: (spawnLightning rejected|spawnLightning ok, bolt=false)' "${logs[@]}"; then
  echo "Fabric runtime smoke found a startup, Mixin or lightning failure" >&2
  exit 1
elif [[ $? -ne 1 ]]; then
  echo "Failed to read Fabric smoke logs for $node" >&2
  exit 1
fi

for marker in 'startup bindings ok' 'recipe input filters ok' 'recipe JSON schema ok' \
    'server started' 'NBT binary round-trip ok' 'spawnLightning ok, bolt=true' 'shutdown requested'; do
  if ! grep -rEq "FABRIC-CI-SMOKE: $marker$" "${logs[@]}"; then
    echo "Missing Fabric smoke marker for $node: $marker" >&2
    cat "$console"
    exit 1
  fi
done
echo "Fabric smoke passed for $node"
