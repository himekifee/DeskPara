#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly REPORT_DIR="$ROOT_DIR/build/reports/dependency-policy"

expect_blocked() {
    local mode="$1"
    local output exit_code
    set +e
    output="$(bash "$ROOT_DIR/scripts/qa/dependency-policy.sh" "$mode" 2>&1)"
    exit_code=$?
    set -e
    [[ "$exit_code" == 3 ]]
    [[ "$output" == *"DEPENDENCY_POLICY=blocked_downstream mode=$mode owner=todo-22"* ]]
    [[ "$output" != *"PASS"* && "$output" != *"status=pass"* ]]
    printf 'DOWNSTREAM_POLICY_CASE=PASS mode=%s exit=%s\n' "$mode" "$exit_code"
}

rm -rf "$REPORT_DIR"
expect_blocked licenses
expect_blocked sbom
[[ ! -e "$REPORT_DIR" ]]

set +e
release_output="$(
    SHELLCHECK_BIN=true GITLEAKS_BIN=true \
        bash "$ROOT_DIR/scripts/qa/release-gates.sh" --source-only 2>&1
)"
release_exit=$?
set -e
[[ "$release_exit" == 3 ]]
[[ "$release_output" == *"RELEASE_SOURCE_GATES=blocked_downstream blocked=2 owner=todo-22"* ]]
[[ "$release_output" != *"RELEASE_SOURCE_GATES=PASS"* ]]
printf 'DOWNSTREAM_POLICY_CALLER=PASS exit=%s\n' "$release_exit"
