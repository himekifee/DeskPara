# Android Release SOP

## Current Outcome

The repository can produce a reproducible unsigned release APK. An unsigned APK is an inspection artifact and is not claimed to be installable. Current Pixel 9 Pro, live-service, production-asset, legacy-ear, direction-hardware, and signing requirements remain blocked or deferred as recorded in `external-qualification-status.md`.

## Unsigned Build

From a clean committed checkout with JDK 17 and the pinned Android SDK:

```bash
./gradlew --no-daemon :app:assembleRelease
scripts/qa/prepare-unsigned-release.sh \
  app/build/outputs/apk/release/app-release-unsigned.apk \
  build/release-status.json
```

Validate `build/release-status.json` against `release-status-v1.schema.json`. Rebuild from a second clean checkout with identical pinned inputs and compare the APK SHA-256 before making a reproducibility statement.

## Deferred Steps

QA signing, production signing, signed asset/audio admission, secret scanning, signed evidence sealing, Pixel 9 Pro installation, live-service qualification, and physical HIL qualification are intentionally not performed in the current security-deferred execution. None of the three completion tiers may be marked `pass` until its required evidence exists.
