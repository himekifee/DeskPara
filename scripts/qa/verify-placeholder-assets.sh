#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly ASSET_DIR="$ROOT_DIR/feature/stage/src/main/assets/character/placeholder_v1"
readonly MANIFEST="$ASSET_DIR/manifest.json"
readonly MAX_BYTES=$((60 * 1024 * 1024))

[[ -f "$MANIFEST" ]] || { printf 'missing placeholder manifest\n' >&2; exit 1; }
mapfile -t pngs < <(find "$ASSET_DIR" -type f -name '*.png' -print | sort)
(( ${#pngs[@]} >= 25 )) || { printf 'placeholder png count is %d, expected at least 25\n' "${#pngs[@]}" >&2; exit 1; }

total=0
for png in "${pngs[@]}"; do
    bytes="$(stat -c '%s' "$png")"
    total=$((total + bytes))
    read -r format depth channels < <(identify -quiet -format '%m %z %[channels]' "$png"; printf '\n')
    [[ "$format" == "PNG" && "$depth" == "8" ]] || { printf 'invalid png format: %s\n' "$png" >&2; exit 1; }
    [[ "$channels" == *a* || "$png" == */background/* ]] || { printf 'missing alpha channel: %s\n' "$png" >&2; exit 1; }
done
(( total <= MAX_BYTES )) || { printf 'placeholder bytes exceed budget: %d\n' "$total" >&2; exit 1; }

python3 - "$MANIFEST" "$ASSET_DIR" <<'PY'
import json
import pathlib
import sys

manifest_path = pathlib.Path(sys.argv[1])
asset_dir = pathlib.Path(sys.argv[2])
document = json.loads(manifest_path.read_text(encoding="utf-8"))
referenced = set()
for layer in document["layers"]:
    referenced.add(layer["default"])
    for sequence in layer["sequences"].values():
        referenced.update(sequence["frames"])
missing = sorted(path for path in referenced if not (asset_dir / path).is_file())
if missing:
    raise SystemExit("missing referenced frames: " + ", ".join(missing))
print(json.dumps({"status": "pass", "assetTier": "placeholder", "pngCount": len(referenced)}, separators=(",", ":")))
PY
