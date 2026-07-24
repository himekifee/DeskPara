#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly CATEAR_ROOT="${CATEAR_ROOT:-/home/grider/Projects/DeskPara/catear}"
readonly SOURCE_MANIFEST="$ROOT_DIR/docs/protocols/legacy-ear-v0.sources.sha256"
readonly DOC_MANIFEST="$ROOT_DIR/docs/protocols/protocol-docs-v1.sha256"
readonly VECTOR_DIR="$ROOT_DIR/hardware/dock/src/test/resources"
readonly VECTOR_MANIFEST="$VECTOR_DIR/dock-protocol-vectors-v1.json.sha256"
TEMP_DIR="$(mktemp -d /tmp/opencode/dock-protocol-vectors-XXXXXX)"
readonly TEMP_DIR

cleanup() {
    rm -rf "$TEMP_DIR"
}
trap cleanup EXIT

[[ -d "$CATEAR_ROOT" ]]
(
    cd "$CATEAR_ROOT"
    sha256sum --check "$SOURCE_MANIFEST"
)
printf 'LEGACY_SOURCE_HASHES=PASS count=4\n'

(
    cd "$ROOT_DIR"
    sha256sum --check "$DOC_MANIFEST"
)
printf 'PROTOCOL_DOC_HASHES=PASS count=2\n'

(
    cd "$VECTOR_DIR"
    sha256sum --check "$VECTOR_MANIFEST"
)
printf 'VECTOR_HASH=PASS sha256=%s\n' "$(cut -d' ' -f1 "$VECTOR_MANIFEST")"

cp "$VECTOR_DIR/dock-protocol-vectors-v1.json" "$TEMP_DIR/dock-protocol-vectors-v1.json"
cp "$VECTOR_MANIFEST" "$TEMP_DIR/dock-protocol-vectors-v1.json.sha256"
printf '[' | dd of="$TEMP_DIR/dock-protocol-vectors-v1.json" bs=1 count=1 conv=notrunc status=none
set +e
(
    cd "$TEMP_DIR"
    sha256sum --check "dock-protocol-vectors-v1.json.sha256"
) >"$TEMP_DIR/corrupt-hash.log" 2>&1
corrupt_hash_exit=$?
set -e
if [[ "$corrupt_hash_exit" -eq 0 ]]; then
    printf 'CORRUPT_VECTOR_HASH_REJECTION=FAIL result_code=0\n' >&2
    exit 1
fi
printf 'CORRUPT_VECTOR_HASH_REJECTION=PASS result_code=%s\n' "$corrupt_hash_exit"

JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk}" \
ANDROID_HOME="${ANDROID_HOME:-/home/grider/Android/Sdk}" \
    "$ROOT_DIR/gradlew" --no-daemon :hardware:dock:testDebugUnitTest \
    --rerun-tasks \
    --tests 'ai.deskpara.waterbar.dock.LegacyEarProtocolTest' \
    --tests 'ai.deskpara.waterbar.dock.DirectionDockFrameCodecTest' \
    --tests 'ai.deskpara.waterbar.dock.DirectionCorrelationGuardTest' \
    --tests 'ai.deskpara.waterbar.dock.DirectionDockPropertyTest' \
    --tests 'ai.deskpara.waterbar.dock.DockProtocolVectorTest' \
    --tests 'ai.deskpara.waterbar.dock.DockProtocolCommandSurfaceTest'

readonly COMMAND_REPORT="$ROOT_DIR/hardware/dock/build/test-results/testDebugUnitTest/TEST-ai.deskpara.waterbar.dock.DockProtocolCommandSurfaceTest.xml"
readonly REQUIRED_RESULTS=(
    'SEMANTIC_AND_DIRECTION_ROUND_TRIPS=PASS vectors=35'
    'CORRUPT_CRC_REJECTION=PASS result_code=1'
    'CORRUPT_LENGTH_REJECTION=PASS result_code=1'
    'STALE_COMPLETION_REJECTION=PASS result_code=1'
    'SIMULATED_COMPLETION_FIXTURE=PASS physical_claim=0'
)
for result in "${REQUIRED_RESULTS[@]}"; do
    grep -Fq "$result" "$COMMAND_REPORT"
    printf '%s\n' "$result"
done
printf 'DOCK_PROTOCOL_VECTOR_QA=PASS\n'
