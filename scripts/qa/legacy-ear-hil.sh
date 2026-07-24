#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly manifest="$ROOT_DIR/external-inputs/legacy-ear/legacy-ear-hardware-v1.json"

if [[ ! -f "$manifest" ]]; then
    printf 'LEGACY_EAR_HIL=blocked_external reason=signed_hardware_manifest_missing\n'
    exit 3
fi

printf 'LEGACY_EAR_HIL=blocked_external reason=powered_device_and_instruments_required\n'
exit 3
