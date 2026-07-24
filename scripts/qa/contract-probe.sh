#!/usr/bin/env bash
set -euo pipefail

readonly mode="${1:?--valid or --invalid is required}"
readonly fixture="${2:?fixture path is required}"
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly VALIDATOR="$ROOT_DIR/scripts/qa/contract-validator.jq"

case "$mode" in
    --valid|--invalid) ;;
    *)
        printf 'CONTRACT_PROBE=ERROR reason=invalid_mode\n' >&2
        exit 2
        ;;
esac

if jq -e 'type == "object" and has("reply")' "$fixture" >/dev/null 2>&1; then
    contract="turn"
elif jq -e 'type == "object" and has("status")' "$fixture" >/dev/null 2>&1; then
    contract="perception"
else
    printf 'CONTRACT_PROBE=REJECT reason=unclassified minimized_redacted_sha256=%s\n' \
        "$(sha256sum "$fixture" | cut -d' ' -f1)" >&2
    exit 1
fi
readonly contract

set +e
jq -e --arg contract "$contract" -f "$VALIDATOR" "$fixture" >/dev/null 2>&1
validation_exit=$?
set -e

if [[ "$validation_exit" -eq 0 && "$mode" == "--valid" ]]; then
    canonical_sha="$(jq -cS . "$fixture" | sha256sum | cut -d' ' -f1)"
    printf 'CONTRACT_PROBE=PASS contract=%s canonical_sha256=%s\n' "$contract" "$canonical_sha"
    exit 0
fi

if [[ "$validation_exit" -eq 0 ]]; then
    printf 'CONTRACT_PROBE=UNEXPECTED_ACCEPT contract=%s\n' "$contract" >&2
    exit 2
fi

printf 'CONTRACT_PROBE=REJECT contract=%s minimized_redacted_sha256=%s\n' \
    "$contract" "$(sha256sum "$fixture" | cut -d' ' -f1)" >&2
exit 1
