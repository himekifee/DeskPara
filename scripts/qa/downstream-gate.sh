#!/usr/bin/env bash
set -euo pipefail

readonly owner="${1:?owner todo is required}"
readonly gate="${2:?gate name is required}"

if [[ "$owner:$gate" == "todo-2:schema-validation" ]]; then
    ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
    readonly ROOT_DIR
    exec bash "$ROOT_DIR/scripts/qa/schema-validation.sh"
fi

if [[ "$owner:$gate" == "todo-8:placeholder-assets" ]]; then
    ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
    readonly ROOT_DIR
    exec bash "$ROOT_DIR/scripts/qa/verify-placeholder-assets.sh"
fi

printf '{"gate":"%s","owner":"%s","status":"blocked_downstream"}\n' "$gate" "$owner"
exit 3
