#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR

if rg -n --glob '*.gradle.kts' \
    'project\(":(app|feature:|hardware:|core:(storage|gateway))' \
    "$ROOT_DIR/core/domain" "$ROOT_DIR/core/contracts"; then
  printf 'MODULE_GRAPH=FAIL outward dependency from pure core\n'
  exit 1
fi

if rg -n --glob '*.kt' '^import android\.' \
    "$ROOT_DIR/core/domain" "$ROOT_DIR/core/contracts"; then
  printf 'MODULE_GRAPH=FAIL Android import in pure core\n'
  exit 1
fi

required_edges=(
  'core/domain/build.gradle.kts|project(":core:contracts")'
  'core/storage/build.gradle.kts|project(":core:domain")'
  'core/gateway/build.gradle.kts|project(":core:contracts")'
  'feature/stage/build.gradle.kts|project(":core:domain")'
  'feature/conversation/build.gradle.kts|project(":core:gateway")'
  'hardware/dock/build.gradle.kts|project(":core:domain")'
  'app/build.gradle.kts|project(":feature:stage")'
)
for edge in "${required_edges[@]}"; do
  path="${edge%%|*}"
  dependency="${edge#*|}"
  if ! rg -Fq "$dependency" "$ROOT_DIR/$path"; then
    printf 'MODULE_GRAPH=FAIL missing %s in %s\n' "$dependency" "$path"
    exit 1
  fi
done

printf 'MODULE_GRAPH=PASS\n'
