#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly stage_assets="$ROOT_DIR/feature/stage/src/main/assets"
readonly app_assets="$ROOT_DIR/app/src/main/assets"
readonly release_apk="$ROOT_DIR/app/build/outputs/apk/release/app-release-unsigned.apk"

stage_bytes="$(du -sb "$stage_assets" | awk '{print $1}')"
readonly stage_bytes
app_asset_bytes="$(du -sb "$app_assets" | awk '{print $1}')"
readonly app_asset_bytes
readonly asset_bytes="$((stage_bytes + app_asset_bytes))"
readonly asset_limit="$((60 * 1024 * 1024))"
readonly apk_limit="$((130 * 1024 * 1024))"

if ((asset_bytes > asset_limit)); then
    printf 'PERFORMANCE_BUDGET=FAIL metric=assets bytes=%s limit=%s\n' "$asset_bytes" "$asset_limit" >&2
    exit 1
fi

if ! rg -q 'const val MAX_CACHE_BYTES: Long = 96L \* 1024 \* 1024' \
    "$ROOT_DIR/feature/stage/src/main/kotlin/ai/deskpara/waterbar/stage/LayeredCompositor.kt"; then
    printf 'PERFORMANCE_BUDGET=FAIL metric=decoded_cache_contract\n' >&2
    exit 1
fi

apk_bytes=0
if [[ -f "$release_apk" ]]; then
    apk_bytes="$(stat -c %s "$release_apk")"
    if ((apk_bytes > apk_limit)); then
        printf 'PERFORMANCE_BUDGET=FAIL metric=apk bytes=%s limit=%s\n' "$apk_bytes" "$apk_limit" >&2
        exit 1
    fi
fi

printf 'PERFORMANCE_BUDGET=PASS assets_bytes=%s cache_limit_bytes=%s apk_bytes=%s\n' \
    "$asset_bytes" "$((96 * 1024 * 1024))" "$apk_bytes"
