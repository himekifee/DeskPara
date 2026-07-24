#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly VECTOR_ROOT="$ROOT_DIR/docs/protocols/service-v1"
readonly MANIFEST="$VECTOR_ROOT/service-vectors-v1.json"
TEMP_DIR="$(mktemp -d /tmp/opencode/task3-vector-test-XXXXXX)"
readonly TEMP_DIR

cleanup() {
    rm -rf "$TEMP_DIR"
}
trap cleanup EXIT

require_executable() {
    local path="$1"
    if [[ ! -x "$path" ]]; then
        printf 'RED_MISSING_EXECUTABLE=%s\n' "${path#"$ROOT_DIR/"}" >&2
        return 1
    fi
}

require_file() {
    local path="$1"
    if [[ ! -f "$path" ]]; then
        printf 'RED_MISSING_FILE=%s\n' "${path#"$ROOT_DIR/"}" >&2
        return 1
    fi
}

require_executable "$ROOT_DIR/scripts/qa/generate-service-vectors.sh"
require_executable "$ROOT_DIR/scripts/qa/live-service-smoke.py"
require_file "$MANIFEST"

bash "$ROOT_DIR/scripts/qa/generate-service-vectors.sh" "$TEMP_DIR/generated"
while IFS=$'\t' read -r relative_path expected_sha256 expected_bytes; do
    checked_in="$VECTOR_ROOT/$relative_path"
    generated="$TEMP_DIR/generated/$relative_path"
    [[ -f "$checked_in" && -f "$generated" ]]
    [[ "$(sha256sum "$checked_in" | cut -d' ' -f1)" == "$expected_sha256" ]]
    [[ "$(wc -c <"$checked_in")" == "$expected_bytes" ]]
    cmp "$checked_in" "$generated"
done < <(jq -er '.vectors[] | [.path, .sha256, (.bytes | tostring)] | @tsv' "$MANIFEST")

jq -e '
  .provisionalSchemaSnapshot.turnResponseCanonicalPath == "turn-response-v1.schema.json" and
  .provisionalSchemaSnapshot.perceptionResultCanonicalPath == "perception-result-v1.schema.json" and
  (.provisionalSchemaSnapshot.semanticHashAlgorithm | startswith("SHA-256")) and
  (.provisionalSchemaSnapshot.mismatchPolicy | contains("reseal"))
' \
    "$MANIFEST" >/dev/null
jq -e '.vectors | map(.kind) == ["main","perception_audio","perception_image","perception_video","perception_audio_video","tts"]' \
    "$MANIFEST" >/dev/null

offline_output="$(DESKPARA_SERVICE_STATUS_FILE="$TEMP_DIR/offline-status.json" \
    "$ROOT_DIR/scripts/qa/live-service-smoke.py" --offline)"
[[ "$offline_output" == "LIVE_SERVICE_OFFLINE=PASS vectors=6" ]]
jq -e '.status == "pass" and .mode == "offline" and .networkRequests == 0 and .hashMatch == true' \
    "$TEMP_DIR/offline-status.json" >/dev/null

printf 'SERVICE_VECTOR_TEST=PASS vectors=6\n'
