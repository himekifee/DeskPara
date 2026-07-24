#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly workflow="$ROOT_DIR/.github/workflows/android.yml"
readonly lock="$ROOT_DIR/tools.lock.json"

[[ -f "$workflow" ]] || { printf 'CI_POLICY=FAIL reason=workflow_missing\n' >&2; exit 1; }

while IFS=$'\t' read -r action sha; do
    rg -Fq "uses: $action@$sha" "$workflow" || {
        printf 'CI_POLICY=FAIL reason=action_pin_missing action=%s\n' "$action" >&2
        exit 1
    }
done < <(jq -r '.ciActions[] | [.uses,.commitSha] | @tsv' "$lock")

if rg -n 'uses:[[:space:]]+[^@[:space:]]+@(v[0-9]+|main|master|latest)([[:space:]]|$)' "$workflow"; then
    printf 'CI_POLICY=FAIL reason=mutable_action_ref\n' >&2
    exit 1
fi

for required in \
    'jvmTest' \
    'testDebugUnitTest' \
    'lintDebug' \
    'assembleDebug' \
    'assembleRelease' \
    'testDependencyPolicy' \
    'licenseCheck' \
    'generateSbom' \
    'pixel2Api34DebugAndroidTest'; do
    rg -Fq "$required" "$workflow" || {
        printf 'CI_POLICY=FAIL reason=required_gate_missing gate=%s\n' "$required" >&2
        exit 1
    }
done

if rg -q 'continue-on-error:[[:space:]]*true' "$workflow"; then
    printf 'CI_POLICY=FAIL reason=continue_on_error\n' >&2
    exit 1
fi

printf 'CI_POLICY=PASS\n'
