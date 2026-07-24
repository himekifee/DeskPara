#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
media_dir="${repo_root}/docs/protocols/service-v1/fixtures/media"
provenance="${media_dir}/media-provenance-v1.json"
license_file="${media_dir}/LICENSE.txt"

if [[ ! -f "${license_file}" ]]; then
  printf 'FAIL: synthetic fixture license text is missing\n' >&2
  exit 1
fi

jq -e '
  .license.spdx == "CC0-1.0" and
  .license.file == "LICENSE.txt" and
  (.fixtures | length > 0) and
  all(.fixtures[]; .spdx == "CC0-1.0")
' "${provenance}" >/dev/null

grep -Fq 'CC0 1.0 Universal' "${license_file}"
if grep -Fqi "repository's license" "${media_dir}/README.md"; then
  printf 'FAIL: fixture documentation still cites a nonexistent repository license\n' >&2
  exit 1
fi

printf 'PASS: synthetic media fixtures carry explicit CC0-1.0 provenance and terms\n'
