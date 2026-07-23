#!/usr/bin/env bash
set -euo pipefail

readonly owner="${1:?owner todo is required}"
readonly gate="${2:?gate name is required}"
printf '{"gate":"%s","owner":"%s","status":"blocked_downstream"}\n' "$gate" "$owner"
exit 3
