#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR

bash "$ROOT_DIR/scripts/qa/schema-validation.sh" >/dev/null

stale_schema="$(mktemp /tmp/deskpara-stale-turn-schema.XXXXXX.json)"
trap 'rm -f "$stale_schema"' EXIT
jq '.properties.reply.pattern = ".*"' \
    "$ROOT_DIR/docs/protocols/turn-response-v1.schema.json" > "$stale_schema"
set +e
stale_output="$(TURN_SCHEMA_OVERRIDE="$stale_schema" \
    bash "$ROOT_DIR/scripts/qa/schema-validation.sh" 2>&1)"
stale_exit=$?
set -e
[[ "$stale_exit" -ne 0 ]]
[[ "$stale_output" == *"SCHEMA_PARITY=FAIL"* ]]

valid_output="$(bash "$ROOT_DIR/scripts/qa/contract-probe.sh" \
    --valid "$ROOT_DIR/docs/protocols/fixtures/turn-terminal-valid.json")"
[[ "$valid_output" == CONTRACT_PROBE=PASS*canonical_sha256=* ]]

set +e
invalid_output="$(bash "$ROOT_DIR/scripts/qa/contract-probe.sh" \
    --invalid "$ROOT_DIR/docs/protocols/fixtures/turn-illegal-mood.json" 2>&1)"
invalid_exit=$?
set -e
[[ "$invalid_exit" -eq 1 ]]
[[ "$invalid_output" == CONTRACT_PROBE=REJECT*minimized_redacted_sha256=* ]]
[[ "$invalid_output" != *"furious"* ]]

set +e
blocked_output="$(bash "$ROOT_DIR/scripts/qa/downstream-gate.sh" todo-8 placeholder-assets 2>&1)"
blocked_exit=$?
set -e
[[ "$blocked_exit" -eq 3 ]]
[[ "$blocked_output" == *'"status":"blocked_downstream"'* ]]

printf 'CONTRACT_VALIDATION_TEST=PASS stale_exit=%s invalid_exit=%s blocked_exit=%s\n' \
    "$stale_exit" "$invalid_exit" "$blocked_exit"
