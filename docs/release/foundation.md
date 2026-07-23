# Foundation Build And Trust Contract

The foundation is a standalone Android repository pinned to Gradle 9.5.0, AGP 9.3.0, AGP built-in Kotlin 2.2.10, JDK 17, API 37, and Build Tools 36.0.0. Use an installed stable `platforms;android-37.0` package; no preview SDK or dependency repository is accepted.

Run the required source gate with:

```bash
./gradlew --no-daemon clean jvmTest testDebugUnitTest lintDebug assembleDebug assembleRelease
```

The release variant is non-debuggable, unsigned, and filters packaged native libraries to `arm64-v8a`. `buildQaCandidate` preserves those unsigned bytes and signs only a copied APK with an ephemeral QA key that is deleted after use. Production signing is never a foundation fallback.

`pixel2Api34` and `pixel2Api37` are predeclared managed devices. The `backupPolicyApi34` and `backupPolicyApi37` hooks install the backup-disabled target and the independent `allowBackup=true` control. Until Todo 5 supplies the complete two-cycle harness and its managed image, those hooks report `blocked_external` and cannot be interpreted as PASS.

Production assets, fallback audio, the sherpa model pack, powered legacy ears, and direction hardware use explicit external hooks. Missing trusted inputs report `blocked_external` without blocking the placeholder Android foundation. A present but not-yet-implemented downstream gate reports `blocked_downstream` with a nonzero exit rather than claiming success.

The internal evidence private key is `external-inputs/trust/evidence.key`, mode 0600, and ignored by Git. The matching `external-inputs/trust/evidence.pub` is tracked. Evidence is canonicalized with `io.github.erdtman:java-json-canonicalization:1.1`, signed with Minisign 0.12, and verified against that public key. Task receipts remain under ignored `.omo/evidence/` to avoid a provenance cycle.

Official compatibility references used for the bootstrap:

- Android Gradle plugin 9.3.0 release notes: <https://developer.android.com/build/releases/agp-9-3-0-release-notes>
- Built-in Kotlin migration guide: <https://developer.android.com/build/migrate-to-built-in-kotlin>
- Gradle 9.5 compatibility: <https://docs.gradle.org/9.5.0/userguide/compatibility.html>
- Gradle dependency verification: <https://docs.gradle.org/9.5.0/userguide/dependency_verification.html>
