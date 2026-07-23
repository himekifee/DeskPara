#!/usr/bin/env bash
set -euo pipefail

readonly mode="${1:?mode is required}"
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR

if rg -n '(?i)(snapshot|-alpha|-beta|-rc[0-9]|\+\")' \
    "$ROOT_DIR/gradle/libs.versions.toml"; then
  printf 'DEPENDENCY_POLICY=FAIL preview or dynamic version\n'
  exit 1
fi

case "$mode" in
    licenses)
        printf 'DEPENDENCY_POLICY=blocked_downstream mode=licenses owner=todo-22 reason=resolved-dependency-license-inventory-not-implemented\n'
        exit 3
        ;;
    sbom)
        printf 'DEPENDENCY_POLICY=blocked_downstream mode=sbom owner=todo-22 reason=resolved-dependency-sbom-not-implemented\n'
        exit 3
        ;;
    *)
        printf 'unknown dependency policy mode: %s\n' "$mode" >&2
        exit 2
        ;;
esac
