# Issues

- 2026-07-23T19:17:22Z: Resolved: KSP 2.2.10-2.0.2 failed AGP built-in Kotlin source-set validation; KSP 2.3.6 passed configuration and compilation.
- 2026-07-23T19:17:22Z: Resolved: the initial JUnit 5 run lacked the platform launcher; the pinned launcher now covers every local test runtime.
- 2026-07-23T19:17:22Z: Resolved: strict lint initially rejected deliberate exact pins, fixed landscape, arm64-only release, and incomplete backup-control metadata; targeted policy exclusions and complete manifests now pass.
- 2026-07-23T19:17:22Z: Tooling note: bash-language-server and Kotlin LSP are not installed. ShellCheck 0.10.0, Gradle compilation, tests, and Android lint provide the available diagnostics.
- 2026-07-23T19:40:55Z: Resolved: the first fresh-cache clone rejected missing `guava-parent-33.4.0-jre.pom` and `junit-bom-5.11.0-M2.module` checksums. A new empty-cache write pass completed the exact aggregate and proved all seven newly added XML checksums against downloaded artifact bytes.
- 2026-07-23T21:12:36Z: Rejected: independent AdversarialVerify classified `5c6d53c` as false-positive because the checked-in evidence validator rejected valid integers and under-validated the schema, dependency placeholders falsely claimed PASS, and the precommit APK hash did not match repeated builds of its claimed tree.
- 2026-07-23T21:12:36Z: Resolved in correction source: exact jq schema predicates and mutation regressions replace sampled validation; license/SBOM placeholders and their enclosing caller now report nonzero `blocked_downstream`. Commit-bound repeated APK evidence remains pending until the corrected candidate tree is staged.
