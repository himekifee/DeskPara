#!/usr/bin/env bash
set -euo pipefail

readonly mode="${1:?mode is required}"
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
exec python3 -I "$ROOT_DIR/scripts/qa/dependency_policy.py" "$mode"
