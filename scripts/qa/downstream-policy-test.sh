#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly REPORT_DIR="$ROOT_DIR/build/reports/dependency-policy"

expect_pass() {
    local mode="$1"
    local output exit_code
    set +e
    output="$(bash "$ROOT_DIR/scripts/qa/dependency-policy.sh" "$mode" 2>&1)"
    exit_code=$?
    set -e
    [[ "$exit_code" == 0 ]]
    [[ "$output" == *"DEPENDENCY_POLICY=PASS mode=$mode components="* ]]
    printf 'DOWNSTREAM_POLICY_CASE=PASS mode=%s exit=%s\n' "$mode" "$exit_code"
}

rm -rf "$REPORT_DIR"
expect_pass licenses
expect_pass sbom
jq -e '.schema_version == 1 and (.components | length > 0)' \
    "$REPORT_DIR/licenses-v1.json" >/dev/null
jq -e '.bomFormat == "CycloneDX" and .specVersion == "1.6" and (.components | length > 0)' \
    "$REPORT_DIR/bom.cdx.json" >/dev/null

set +e
release_output="$(
    SHELLCHECK_BIN=true GITLEAKS_BIN=true \
        bash "$ROOT_DIR/scripts/qa/release-gates.sh" --source-only 2>&1
)"
release_exit=$?
set -e
[[ "$release_exit" == 0 ]]
[[ "$release_output" == *"RELEASE_SOURCE_GATES=PASS"* ]]
printf 'DOWNSTREAM_POLICY_CALLER=PASS exit=%s\n' "$release_exit"
