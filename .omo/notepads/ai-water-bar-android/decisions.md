# Decisions

- 2026-07-23T19:17:22Z: Freeze the dependency direction as contracts <- domain <- Android adapters/features <- app. Domain and contracts remain pure JVM modules; `com.android.lint` analyzes them without adding an Android framework API dependency.
- 2026-07-23T19:17:22Z: Treat `:test:backup-probe` as a separately installed control APK, not a project dependency of `:app`.
- 2026-07-23T19:17:22Z: Use the exact plan pin AGP 9.3.0 even though 9.3.1 exists, and suppress only lint's update suggestions plus the plan-required landscape/arm64 appliance warnings.
- 2026-07-23T19:17:22Z: Resolve sherpa-onnx `v1.13.4` from a module-filtered JitPack repository while independently pinning the official release AAR SHA-256 in `tools.lock.json` and Gradle verification metadata.
- 2026-07-23T19:17:22Z: Allow AGP's own version-locked Unified Test Platform `0.0.9-alpha04` transitive artifacts because stable AGP 9.3.0 requires them for managed-device hooks; no preview dependency or repository is declared by this project.
- 2026-07-23T19:17:22Z: Keep task evidence and the mutable start-work ledger ignored. Track the evidence schema and public key, then bind external receipts to the immutable commit without amending.
- 2026-07-23T19:40:55Z: Complete strict verification metadata only from the pinned exact aggregate in a newly empty cache, and retain every newly resolved checksum: Guava parent POMs 33.3.1-android, 33.4.0-jre, and 33.6.0-jre; IntelliJ coroutines BOM POM 1.8.0-intellij-14; and JUnit BOM metadata for 5.11.0-M2, 5.13.4, and 5.9.2.
- 2026-07-23T21:12:36Z: Invalidate and archive rejected seal `5c6d53c` rather than treating a cryptographically valid signature as an accepted base; signature authenticity does not override a failed independent verification disposition.
- 2026-07-23T21:12:36Z: Keep `licenseCheck`, `generateSbom`, and release-gate wiring predeclared, but return nonzero `blocked_downstream` until Todo 22 implements resolved-dependency inventory, license verification, and SBOM generation. Catalog hashing is not a substitute.
