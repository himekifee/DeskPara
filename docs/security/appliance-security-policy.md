# Appliance Security and Privacy Policy

## Deployment Boundary

This build is a continuously supervised Pixel appliance. The two-second admin gesture limits accidental discovery; it is not authentication. App-private plaintext credentials are an explicit demo-only exception and cannot be used for public, unattended, multi-user, managed-fleet, or untrusted-device deployment.

The app runs interaction capture only while its activity is visible. It does not retain session content, permit Android backup or device transfer, place credentials in DataStore, expose credentials through diagnostics, or enable cleartext networking. Active conversations and the complete admin session set `FLAG_SECURE`; content-free idle is the only state that clears it.

## Configuration and Credential Store

Non-secret mode, endpoint, model, dock, and threshold settings use the single DataStore file in `noBackupFilesDir`. Model and optional TTS credentials use `service-credentials.v1`, a separate owner-only file in `noBackupFilesDir`. The credential repository writes a same-directory temporary file, replaces atomically where supported, reports only configured booleans and fixed masks, returns literal values only to the LIVE runtime startup path, and deletes both final and temporary files on explicit clear-all.

Credential text is restricted to the provider-token alphabet, 512 bytes maximum, with no whitespace, control characters, or log-safe delimiter ambiguity. Storage exceptions are content-free. Admin fields use secure password controls without autofill metadata; editable values are cleared on admin exit, reset, backgrounding, and process destruction. The file is plaintext by product-owner decision and is not a substitute for Android Keystore or server-side credential isolation.

## Network Policy

Only canonical HTTPS endpoints are accepted. User info, query, fragment, percent-encoding, dot segments, empty path segments, uppercase or trailing-dot hostnames, and explicit default port 443 are rejected. The manifest disables cleartext traffic and trusts only system certificate roots. Model and TTS clients disable automatic HTTP and HTTPS redirects; cross-origin or effective-port changes are classified separately and no redirect response is followed.

Release builds do not log request or response bodies, authorization values, prompts, transcripts, replies, water names, media, or credentials. Debug builds deliberately log model response envelopes, normalized JSON, TTS request text, textual TTS error bodies, and typed failure details under `DeskParaFlow` for supervised diagnosis; authorization headers and binary WAV bodies are never logged. LIVE cannot silently bind a fake when its endpoint, model, or credential is unavailable.

## Trust Enrollment

`docs/release/role-roots-v1.json` is the only trust source for production assets, production audio, hotword, legacy ears, direction hardware, and release artifacts. Artifact manifests cannot provide, override, or select a key.

Before the registry is created, the owner enrollment public key must match the protected `DESKPARA_OWNER_ENROLLMENT_ROOT_SHA256`. Each role then requires its own protected `DESKPARA_<ROLE>_ROOT_SHA256`, public key file, and exact `owner-authorization-v1.json` binding `role`, `keySha256`, `approver: "Grider"`, and canonical UTC `approvedAt`. The authorization is JCS-canonicalized and verified with the owner enrollment key. The evidence key may seal the resulting registry but is explicitly rejected as the owner enrollment key.

Enrollment is one-shot. Missing roles are committed as `null` under `enrollment_state: "locked"`; they cannot be late-enrolled from an artifact or environment variable in the same release execution. The final verifiers load literal public-key text and hashes only from the evidence-sealed committed registry.

## Backup Qualification

The target manifest sets `allowBackup=false` and `fullBackupContent=false`; cloud backup and device transfer exclude the root. The separately installed control APK sets `allowBackup=true`.

`scripts/qa/backup-policy.sh` selects and wipes AOSP LocalTransport, then runs independent A and B cycles. Cycle A proves automatic restore of control sentinel A and target absence. After reset, Cycle B requires a restore-set token distinct from A, proves disabled BackupManager restores neither package, then explicitly restores token B and again proves control B and target absence. Missing transport, missing or repeated token, unexpected `bmgr` output, or restored target content fails. A physical device without LocalTransport can prove static policy only and remains externally blocked for the two-cycle gate.

## Completion Tiers

`docs/release/release-tier-policy-v1.json` is monotonic:

- `ANDROID_COMPLETE` requires all local aggregates, API 34 managed-device coverage, both backup APIs, an externally QA-signed artifact, and Pixel 9 Pro functional and performance qualification.
- `APPLIANCE_APK_READY` additionally requires frozen and Pixel-qualified live services, licensed hotword, admitted production art and audio, qualified legacy ears, and production signing.
- `EMBODIED_P0_ACCEPTED` additionally requires qualified direction firmware and physical hardware.

Missing gates are `blocked_external`; an explicit failure propagates to every dependent tier. Unit, fake, and emulator evidence cannot satisfy physical qualification.

## Threat Summary

| Threat | Enforced response |
| --- | --- |
| Secret in backup, transfer, UI semantics, logs, or evidence | No-backup storage, secure field, `FLAG_SECURE`, fixed diagnostics allowlist, content-free exceptions and scans |
| Malicious or ambiguous endpoint | Canonical HTTPS parser, no cleartext, no followed redirects, origin and effective-port classification |
| Manifest supplies its own verification key | Rejected; committed role registry is the only key source |
| Evidence signer authorizes a release role | Rejected before enrollment |
| Late role-key injection after Task 5 | Locked `null` role remains blocked for the execution |
| Fake/emulator result elevates hardware tier | Tier evaluator accepts only explicit gate `pass`; physical scripts require signed manifests and instruments |
| Process death or late media writer retains content | Generation invalidation, bounded teardown, startup orphan sweep, disarmed recovery |
| Public deployment reuses supervised-demo credentials | Unsupported by policy; requires a new credential architecture and security review |
