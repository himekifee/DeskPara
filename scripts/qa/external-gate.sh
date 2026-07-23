#!/usr/bin/env bash
set -euo pipefail

readonly gate="${1:?gate name is required}"
printf '{"gate":"%s","status":"blocked_external","reason":"trusted external input is not enrolled"}\n' "$gate"
