#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly LOCK_FILE="${TOOLS_LOCK_FILE:-$ROOT_DIR/tools.lock.json}"

jq -e '
  .schemaVersion == 1 and
  (.repositories | length == 4) and
  (.tools | length == 10) and
  (.ciActions | length == 4) and
  ([.repositories[].id] | unique | length == 4) and
  ([.tools[].id] | unique | length == 10) and
  ([.ciActions[].uses] | unique | length == 4) and
  all(.repositories[]; .url | test("^https://")) and
  all(.tools[]; (.url | test("^https://")) and (.sha256 | test("^[0-9a-f]{64}$"))) and
  all(.ciActions[]; .commitSha | test("^[0-9a-f]{40}$"))
' "$LOCK_FILE" >/dev/null

expected=(
  "gradle=9.5.0"
  "android-command-line-tools=19.0"
  "android-platform=37.0-r02"
  "android-build-tools=36.0.0"
  "android-platform-tools=37.0.0"
  "minisign=0.12"
  "gitleaks=8.28.0"
  "shellcheck=0.10.0"
  "java-json-canonicalization=1.1"
  "sherpa-onnx-android-aar=1.13.4"
)
for entry in "${expected[@]}"; do
  tool_id="${entry%%=*}"
  version="${entry#*=}"
  jq -e --arg id "$tool_id" --arg version "$version" \
    'any(.tools[]; .id == $id and .version == $version)' "$LOCK_FILE" >/dev/null
done

if jq -er '.. | strings' "$LOCK_FILE" | rg -n '(?i)(snapshot|-alpha|-beta|-rc[0-9])'; then
  printf 'TOOLS_LOCK=FAIL preview value\n'
  exit 1
fi

if [[ "${VERIFY_DOWNLOADS:-0}" == "1" ]]; then
  while IFS=$'\t' read -r tool_id url expected_sha; do
    actual_sha="$(curl --fail --location --silent --show-error "$url" | sha256sum | cut -d' ' -f1)"
    if [[ "$actual_sha" != "$expected_sha" ]]; then
      printf 'TOOLS_LOCK=FAIL checksum %s\n' "$tool_id"
      exit 1
    fi
    printf 'TOOLS_LOCK_HASH=PASS %s\n' "$tool_id"
  done < <(jq -r '.tools[] | [.id, .url, .sha256] | @tsv' "$LOCK_FILE")
fi

printf 'TOOLS_LOCK=PASS\n'
