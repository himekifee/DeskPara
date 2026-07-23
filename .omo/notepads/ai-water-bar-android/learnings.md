# Learnings

- 2026-07-23T19:17:22Z: AGP 9.3.0 is stable and fixes the compatibility tuple at Gradle 9.5.0, JDK 17, API 37, Build Tools 36.0.0, and AGP built-in Kotlin 2.2.10. Gradle's Kotlin DSL independently embeds Kotlin 2.3.20.
- 2026-07-23T19:17:22Z: KSP 2.2.10-2.0.2 mutates `kotlin.sourceSets` and is incompatible with AGP built-in Kotlin. Stable KSP 2.3.6 uses the AGP variant integration and preserves the required Android Kotlin compiler version.
- 2026-07-23T19:17:22Z: Gradle 9.5 requires `junit-platform-launcher` on the test runtime when `useJUnitPlatform()` is selected explicitly.
- 2026-07-23T19:17:22Z: Release `ndk.abiFilters` correctly leaves debug multi-ABI for managed devices while the unsigned release APK contains only `arm64-v8a` native libraries.
- 2026-07-23T19:17:22Z: The backup control needs both `allowBackup=true` and Android 12+ data-extraction rules; the target uses explicit root exclusions with `allowBackup=false`.
- 2026-07-23T19:40:55Z: Gradle dependency verification generated from a warm cache can omit POM or module metadata already cached before `--write-verification-metadata`. A genuinely empty `GRADLE_USER_HOME` exposed seven required metadata artifacts; their downloaded-byte SHA-256 values now match the XML exactly.
- 2026-07-23T21:12:36Z: jq represents every JSON number as `number`; integer-schema parity requires `type == "number" and floor == .` plus explicit exact-key, enum, length, range, and nested predicates. A table-driven valid fixture now fails before the correction and passes alongside 21 malformed variants afterward.
- 2026-07-23T21:12:36Z: Precommit binary evidence must come from a commit object with the exact tested tree, not an adjacent dirty or staged checkout. Two independent clones and fresh Gradle homes are the required provenance check for the recorded APK hash.
