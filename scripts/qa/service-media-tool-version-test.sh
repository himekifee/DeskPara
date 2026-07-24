#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
fixture_dir="${repo_root}/scripts/qa/test-fixtures"

# shellcheck disable=SC1091
source "${repo_root}/scripts/qa/service-contract-lib.sh"

expect_rejected() {
  local name="$1"
  shift
  if "$@" >/dev/null 2>&1; then
    printf 'FAIL: %s was accepted\n' "${name}" >&2
    exit 1
  fi
}

run_with_media_tools() {
  FFPROBE_BIN="$1" IDENTIFY_BIN="$2" require_media_tools
}

FFPROBE_BIN="${fixture_dir}/ffprobe-version-good.sh" \
IDENTIFY_BIN="${fixture_dir}/identify-version-good.sh" \
  require_media_tools

expect_rejected wrong-ffprobe-version run_with_media_tools \
  "${fixture_dir}/ffprobe-version-wrong.sh" \
  "${fixture_dir}/identify-version-good.sh"

expect_rejected missing-ffprobe run_with_media_tools \
  "${fixture_dir}/missing-ffprobe" \
  "${fixture_dir}/identify-version-good.sh"

expect_rejected wrong-imagemagick-version run_with_media_tools \
  "${fixture_dir}/ffprobe-version-good.sh" \
  "${fixture_dir}/identify-version-wrong.sh"

expect_rejected missing-imagemagick run_with_media_tools \
  "${fixture_dir}/ffprobe-version-good.sh" \
  "${fixture_dir}/missing-identify"

printf 'PASS: FFprobe and ImageMagick availability and versions fail independently\n'
