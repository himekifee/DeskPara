#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly apk="${1:?unsigned APK path is required}"
readonly output="${2:?status output path is required}"

if [[ -n "$(git -C "$ROOT_DIR" status --porcelain)" ]]; then
    printf 'UNSIGNED_RELEASE=FAIL reason=dirty_source_tree\n' >&2
    exit 1
fi
if [[ ! -f "$apk" || "$(basename "$apk")" != *-unsigned.apk ]]; then
    printf 'UNSIGNED_RELEASE=FAIL reason=unsigned_apk_missing\n' >&2
    exit 1
fi

sha="$(sha256sum "$apk" | awk '{print $1}')"
readonly sha
size="$(stat -c %s "$apk")"
readonly size
commit="$(git -C "$ROOT_DIR" rev-parse HEAD)"
readonly commit
tree="$(git -C "$ROOT_DIR" rev-parse 'HEAD^{tree}')"
readonly tree
((size <= 130 * 1024 * 1024)) || {
    printf 'UNSIGNED_RELEASE=FAIL reason=apk_size_limit bytes=%s\n' "$size" >&2
    exit 1
}

mkdir -p "$(dirname "$output")"
jq -n \
    --arg commit "$commit" \
    --arg tree "$tree" \
    --arg filename "$(basename "$apk")" \
    --arg sha "$sha" \
    --argjson size "$size" \
    '{
      schema_version: 1,
      source_commit: $commit,
      source_tree: $tree,
      artifact: {
        kind: "unsigned_apk",
        filename: $filename,
        sha256: $sha,
        size_bytes: $size,
        installable: false
      },
      tiers: {
        android_complete: {
          status: "blocked_external",
          reason: "Required Pixel 9 Pro functional and performance qualification is unavailable"
        },
        appliance_apk_ready: {
          status: "deferred_security",
          reason: "Signed production inputs, live qualification, ear HIL, and production signing are incomplete"
        },
        embodied_p0_accepted: {
          status: "blocked_external",
          reason: "Direction firmware, hardware, and instrumented HIL evidence do not exist"
        }
      }
    }' > "$output"

printf 'UNSIGNED_RELEASE=PASS sha256=%s size_bytes=%s installable=false\n' "$sha" "$size"
