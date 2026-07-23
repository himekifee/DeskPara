#!/usr/bin/env bash
set -euo pipefail

readonly api="${1:?API level is required}"
case "$api" in
    34|37) ;;
    *)
        printf 'backup policy API must be 34 or 37\n' >&2
        exit 2
        ;;
esac

printf '{"api":%s,"gate":"backup-policy","status":"blocked_external","reason":"Todo 5 backup-cycle implementation and managed image are not sealed"}\n' "$api"
