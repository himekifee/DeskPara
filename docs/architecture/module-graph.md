# Android Module Graph

Todo 1 freezes the Gradle graph. Later todos may add sources, tests, assets, and QA script implementations, but may not edit root or module build files.

```text
:core:contracts
       ^
       |
:core:domain
   ^      ^
   |      |
:core:storage   :core:gateway
   ^                 ^
   |                 |
:feature:conversation

:feature:stage ------> :core:domain / :core:contracts
:hardware:dock ------> :core:domain / :core:contracts
:app ----------------> all production modules
:benchmark ----------> :app (Android test target)
:test:backup-probe --> separately installed allowBackup=true control APK
```

`:core:domain` and `:core:contracts` are pure Kotlin/JVM modules. They do not apply an Android plugin, contain an Android manifest, or import Android framework classes. Every I/O-capable module points inward toward these pure modules.

Android test fixtures are enabled on the app, storage, gateway, stage, conversation, and dock modules. JVM test fixtures are published by domain and contracts. The backup probe is not a project dependency of the target app; the backup-policy harness installs both APKs and compares their restore behavior.

Hilt and KSP are prewired without selecting an MVI framework. Android modules use AGP 9.3 built-in Kotlin. The separate Kotlin JVM plugin is limited to the two pure modules.
