#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR

required_files=(
  "settings.gradle.kts"
  "build.gradle.kts"
  "gradle.properties"
  "gradle/libs.versions.toml"
  "gradle/wrapper/gradle-wrapper.properties"
  "tools.lock.json"
  "app/build.gradle.kts"
  "core/domain/build.gradle.kts"
  "core/contracts/build.gradle.kts"
  "core/storage/build.gradle.kts"
  "core/gateway/build.gradle.kts"
  "feature/stage/build.gradle.kts"
  "feature/conversation/build.gradle.kts"
  "hardware/dock/build.gradle.kts"
  "benchmark/build.gradle.kts"
  "test/backup-probe/build.gradle.kts"
  "docs/architecture/module-graph.md"
  "docs/architecture/integration-topology-v1.json"
  "docs/release/evidence-v1.schema.json"
  "external-inputs/trust/evidence.pub"
)

missing=0
for relative_path in "${required_files[@]}"; do
  if [[ ! -f "$ROOT_DIR/$relative_path" ]]; then
    printf 'MISSING %s\n' "$relative_path"
    missing=1
  fi
done

if (( missing != 0 )); then
  printf 'FOUNDATION_CONTRACT=FAIL\n'
  exit 1
fi

required_modules=(
  ":app"
  ":core:domain"
  ":core:contracts"
  ":core:storage"
  ":core:gateway"
  ":feature:stage"
  ":feature:conversation"
  ":hardware:dock"
  ":benchmark"
  ":test:backup-probe"
)
for module in "${required_modules[@]}"; do
  if ! rg -Fq "\"$module\"" "$ROOT_DIR/settings.gradle.kts"; then
    printf 'INVALID missing module %s\n' "$module"
    exit 1
  fi
done

required_tasks=(
  "jvmTest"
  "backupPolicyApi34"
  "backupPolicyApi37"
  "buildQaCandidate"
  "verifyProductionAssets"
  "verifyProductionAudio"
  "verifyHotwordModel"
  "verifyQualifiedEars"
  "licenseCheck"
  "generateSbom"
  "validateEvidence"
  "sealEvidence"
  "verifyReleasePolicy"
)
for task_name in "${required_tasks[@]}"; do
  if ! rg -Fq "\"$task_name\"" "$ROOT_DIR/build.gradle.kts"; then
    printf 'INVALID missing task %s\n' "$task_name"
    exit 1
  fi
done

required_pins=(
  'agp = "9.3.0"'
  'kotlin = "2.2.10"'
  'compose-bom = "2026.06.01"'
  'hilt = "2.60.1"'
  'camera-x = "1.6.1"'
  'data-store = "1.2.1"'
  'okhttp = "5.4.0"'
  'kotlin-serialization = "1.9.0"'
  'sherpa-onnx = "v1.13.4"'
  'jcs = "1.1"'
)
for pin in "${required_pins[@]}"; do
  if ! rg -Fq "$pin" "$ROOT_DIR/gradle/libs.versions.toml"; then
    printf 'INVALID missing pin %s\n' "$pin"
    exit 1
  fi
done

if rg -n --glob '*.gradle.kts' --glob '*.toml' \
    '(?i)(-alpha|-beta|-rc[0-9]|version[[:space:]]*=[^\n]*snapshot|:[0-9][^":)]*-snapshot|mavenLocal\(|jcenter\(|org\.jetbrains\.kotlin\.android|androidx\.room|provider.*sdk)' \
    "$ROOT_DIR"; then
  printf 'INVALID preview repository, preview artifact, or forbidden dependency\n'
  exit 1
fi

for pure_module in core/domain core/contracts; do
  if rg -n --glob '*.kt' '^import android\.' "$ROOT_DIR/$pure_module" ||
      rg -n --glob 'build.gradle.kts' 'libs\.plugins\.android\.(application|library|test)' "$ROOT_DIR/$pure_module"; then
    printf 'INVALID Android dependency in pure module %s\n' "$pure_module"
    exit 1
  fi
done

if ! rg -Fq 'applicationId = "ai.deskpara.waterbar"' "$ROOT_DIR/app/build.gradle.kts" ||
    ! rg -Fq 'namespace = "ai.deskpara.waterbar"' "$ROOT_DIR/app/build.gradle.kts" ||
    ! rg -Fq 'compileSdk = 37' "$ROOT_DIR/app/build.gradle.kts" ||
    ! rg -Fq 'targetSdk = 37' "$ROOT_DIR/app/build.gradle.kts" ||
    ! rg -Fq 'minSdk = 34' "$ROOT_DIR/app/build.gradle.kts" ||
    ! rg -Fq 'abiFilters += "arm64-v8a"' "$ROOT_DIR/app/build.gradle.kts" ||
    ! rg -Fq 'isDebuggable = false' "$ROOT_DIR/app/build.gradle.kts"; then
  printf 'INVALID application identity, SDK, release, or ABI contract\n'
  exit 1
fi

if ! rg -Fq 'android:allowBackup="false"' "$ROOT_DIR/app/src/main/AndroidManifest.xml" ||
    ! rg -Fq 'android:usesCleartextTraffic="false"' "$ROOT_DIR/app/src/main/AndroidManifest.xml" ||
    ! rg -Fq 'android:allowBackup="true"' "$ROOT_DIR/test/backup-probe/src/main/AndroidManifest.xml"; then
  printf 'INVALID backup or network policy contract\n'
  exit 1
fi

printf 'FOUNDATION_CONTRACT=PASS\n'
