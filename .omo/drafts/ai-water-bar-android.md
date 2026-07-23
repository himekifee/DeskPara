---
slug: ai-water-bar-android
status: plan-complete
intent: clear
review_required: false
plan_path: .omo/plans/ai-water-bar-android.md
plan_sha256: d9394317e387f75667fbaa5c62b0cdac9c08a57903bd5e5cb16ac730ab857594
review_round_id: ai-water-bar-android-r5-d9394317
round_status: cancelled_by_user
pending-action: execute .omo/plans/ai-water-bar-android.md with /start-work
review_history:
  - round_id: ai-water-bar-android-r1-d0041778
    plan_sha256: d00417784f55cc5b57073cca4420761c59057e750896fe27a2a4dbf1aabda975
    result: changes_requested
    momus: OKAY; session ses_0704e6f3dffedrMBB8Kg6nV0uk; pid:4023451
    independent: CHANGES_REQUESTED; session ses_0704e6f31ffeacPJ5Tc1TVA6dm; pid:4030210; 33 issues
    fixes: Added provisional media encoding; corrected dependencies and file ownership; moved media/evidence foundations earlier; bounded cleanup ordering and process-death semantics; canonical URL/backup/admin threat rules; objective corpus/performance/HIL thresholds; legacy bench qualification; signed JCS/Minisign provenance; full-history secret scan; unified asset path; split unsigned Android and signed appliance artifacts; clean-commit rebuild.
  - round_id: ai-water-bar-android-r2-69445310
    plan_sha256: 69445310c0dab3f8d990efd60140efa0dd5cfce9bf14993f769f34abffc36d9f
    result: changes_requested
    momus: OKAY; session ses_0703aa23affe6X8taq6805f8w9; pid:4177470
    independent: CHANGES_REQUESTED; session ses_0703aa229ffeNXDWmnXCXim3nD; pid:4161974; 14 issues after interrupted-session continuation
    fixes: Split unsigned reproducibility and ephemeral-test-signed Pixel artifacts; predeclared build graph/tasks; isolated parallel worktrees; generated real evidence key and pinned tools early; signed external-input injection; live contract revision loop; exact encoded/decoded media and retry rules; CLEAR_FAULT/COMPLETED protocol definitions; calibrated identity-bound HIL; numeric cleanup deadlines; explicit MediaCodec transcode; executable backup restore; per-condition corpus floors; deterministic feedback/soak/seam metrics.
  - round_id: ai-water-bar-android-r3-de77c742
    plan_sha256: de77c7427b884fa0e3a873bde17463ff6d1fda7b9eeca0ee1a7b052981ac0b73
    result: changes_requested
    momus: OKAY; session ses_06ffa4490ffeDb3P2mH7ET5BJd; pid:167829
    independent: CHANGES_REQUESTED; session ses_06ffa43dbffeWDymTfUHTZNmzQ; process:198278; 12 issues
    fixes: Added decoder/EGL/encoder transcode; literal direction UUID/frame/CRC/opcodes; canonical service methods/headers/envelopes/vectors/deadlines; API34+37 backup control lanes; exact corpus integers/acoustics; concurrent absolute cleanup; numeric benchmark/memory/seam preconditions; fixed HIL electrical/motion/stimulus schedules and identity binding; non-rewriting sealed wave bases; mandatory live qualification commit; single pre-enrolled trust registry and deterministic external inputs; bench-source allowlist plus final production-APK HIL.
  - round_id: ai-water-bar-android-r4-5afe25c9
    plan_sha256: 5afe25c9b665cac3dc9a848d45cc6bff77b767813bddbc8999fcbc560d015aec
    result: changes_requested
    momus: OKAY; session ses_06fe60708ffefSamv745xQzKbi
    independent: CHANGES_REQUESTED; session ses_06fe6062affeGwtZoEenq7fz8x; pid:287412; 12 issues
    fixes: Interleaved decoder/EGL/encoder/muxer drain; immutable legacy source hashes and byte vectors; canonical full service URL/envelopes/deadline; independent automatic/explicit backup cycles; exact five hotword tuples; mutually exclusive cleanup terminals; exact p95/PSS/RGBA/seam math; owner-authorized legacy engineering contract and schedule; task20 depends on TTS+seam predecessor; split F4 source/artifact phases; externally pinned owner-authorized role roots and final-source registry; explicit bench manifest fields and final production-APK HIL receipt.
review:
  momus:
    status: cancelled
    workspace_root: /home/grider/Projects/DeskPara/android-client
    runtime_home: null
    target: .omo/plans/ai-water-bar-android.md
    round_id: ai-water-bar-android-r5-d9394317
    plan_sha256: d9394317e387f75667fbaa5c62b0cdac9c08a57903bd5e5cb16ac730ab857594
    launch_id: ai-water-bar-android-r5-momus-01
    session: ses_06fd01abfffemcDem0cUe0g4Gs
    result: round 5 cancelled at user request; no verdict used
  independent:
    status: cancelled
    workspace_root: /home/grider/Projects/DeskPara/android-client
    runtime_home: null
    target: .omo/plans/ai-water-bar-android.md
    round_id: ai-water-bar-android-r5-d9394317
    plan_sha256: d9394317e387f75667fbaa5c62b0cdac9c08a57903bd5e5cb16ac730ab857594
    launch_id: ai-water-bar-android-r5-oracle-01
    session: ses_06fd01aa9ffei5irGaVFlYmdLY
    result: round 5 cancelled at user request; no verdict used
approach: Greenfield, test-first Kotlin/Compose Android appliance using a pure reducer plus lifecycle-scoped effect handlers, strict local validation and safety gates, provider-neutral adapters, deterministic presentation, and hardware/service fakes before real integrations.
---

# Draft: ai-water-bar-android

## Components (topology ledger)
<!-- Lock the SHAPE before depth. One row per top-level component that can succeed or fail independently. -->
<!-- id | outcome (one line) | status: active|deferred | evidence path -->
1 | Platform/build foundation and dedicated-device stage produce a signed, landscape, installable application with configuration, permissions, diagnostics, and release gates | active | docs/AI_WATER_BAR_MASTER_PLAN.md:872-917,1288-1315
2 | Conversation domain and gateway contracts enforce the complete session lifecycle, strict schemas, limits, fallbacks, cleanup, and offline stories | active | docs/AI_WATER_BAR_MASTER_PLAN.md:519-742,920-1008
3 | Hotword/audio/TTS detects the Mandarin wake phrase locally, prevents self-wake, captures requested speech, and plays character audio with WAV/subtitle fallback | active | docs/AI_WATER_BAR_MASTER_PLAN.md:278-299,546-586,727-742
4 | Camera and privacy controls capture only requested image/video media with visible consent state, cancellation, limits, failure observations, and deletion | active | docs/AI_WATER_BAR_MASTER_PLAN.md:546-561,689-701,996-1023
5 | Layered character presentation renders the fixed 2856x1280 asset contract, deterministic mood recipes, state overrides, subtitles, water names, and bounded bitmap memory | active | docs/AI_WATER_BAR_MASTER_PLAN.md:332-515,842-858
6 | Dock integration and release verification provide versioned BLE/DOA behavior, safe degradation, admin calibration, observability, demo modes, and physical-device evidence | active | docs/AI_WATER_BAR_MASTER_PLAN.md:755-868,1178-1315

## Open assumptions (announced defaults)
<!-- Record any default you adopt instead of asking, so the user can veto it at the gate. -->
<!-- assumption | adopted default | rationale | reversible? -->
Architecture style | Pure reducer for State/Event/Effect plus coroutine effect handlers and immutable StateFlow UI | Matches the document's reducer constraint and keeps Android resources, permissions, media, network, and BLE outside pure domain logic | yes
Module granularity | Preserve all eleven documented responsibility boundaries but initially consolidate them into a moderate Gradle module graph rather than eleven Android library modules | Avoids greenfield build overhead while maintaining package/API boundaries and future extraction points | yes
Network stack | HTTPS-only OkHttp/Retrofit with a generic OpenAI-compatible model adapter and JSON-to-WAV TTS adapter; endpoint/model/credential are entered through a protected on-device configuration screen and never compiled, logged, exported, or backed up | The user chose direct configurable endpoints for the supervised appliance; this is an explicit demo-only variance from the server-side secret boundary | yes, must move server-side before public pilot
Persistence | DataStore for non-sensitive configuration; no Room and no conversation-content database | The product forbids persistent conversation history and needs only small configuration/anonymous counters | yes
Runtime scope | Activity-visible, screen-on operation; no foreground service unless the owner requires background or reboot-resilient listening | Satisfies the foreground-only privacy model and avoids unnecessary background privileges | yes
Contract failure policy | Any invalid TurnResponse, including an illegal mood, rejects the complete response and selects a schema-valid local fallback; do not silently coerce fields | Preserves schema integrity and makes failures observable | yes
Capture failure policy | Permission denial, no input, or capture failure becomes a failed PerceptionResult and permits at most one bounded natural closing turn; explicit user cancel immediately invalidates the session, cancels I/O, deletes media, and performs local closing with no further model call | Reconciles contradictory source requirements while making cancellation privacy-safe | yes
Silent reply policy | speak=false bypasses playback and emits a deterministic reply-completed event after subtitle presentation, allowing terminal cleanup without TTS_FINISHED | Resolves the quiet-mode deadlock | yes
Closing policy | Closing performs cleanup/terminal presentation only; it does not synthesize or play a second sentence after a terminal TurnResponse | Matches the real-time flow and avoids duplicate closing speech | yes
Water-name invariant | A successful terminal conversation must contain a valid drink_name; forced/local fallback supplies a local name when the model did not | Makes the P0 requirement executable | yes
Performance SLO | Use the stricter acceptance targets: model/perception target under 5 seconds, hard fallback at 8 seconds | Acceptance criteria should dominate earlier narrative targets | yes
Locale | P0 is zh-CN Simplified Chinese and Mandarin, with all user-visible strings externalized | All fixed content, reply constraints, TTS, and hotword requirements are Chinese | yes
Asset dependency | Build and test against manifest-conforming placeholder assets; final art replaces them only after provenance and manifest validation | No production assets exist yet; this prevents art from blocking architecture | yes
Dependency versions | Resolve and pin current stable compatible versions on execution day rather than freezing research-day versions in the plan | Android/AndroidX versions are date-sensitive | yes
Target appliance | Pixel 9 Pro only; minSdk 34, arm64-v8a release, native 2856x1280 landscape canvas, current stable compileSdk/targetSdk at execution | Google specifications confirm 16 GB RAM, Tensor G4, 1280x2856 display, and Android 14 launch; the user selected a single known phone | no for this release
Distribution | Signed sideloaded release APK, manual foreground launch, immersive mode, keep-screen-on, and operator recovery SOP; no Device Owner/EMM or reboot-autostart requirement | The user selected a supervised hackathon appliance and signed sideload deployment | yes in a later pilot
Hotword | sherpa-onnx on-device KWS for 猫娘猫娘, with a checked-in keyword configuration, selected model manifest/checksum/license record, Pixel 9 Pro corpus tests, and screen-start fallback | The user selected sherpa-onnx; it avoids account-key activation but requires native/model packaging and model-license due diligence | yes behind HotwordEngine
Direction protocol | Define a placeholder binary GATT protocol-v1 for the future microphone ESP32: RX write-with-response, TX notify, version/capability handshake, command IDs, ACK/NACK/completion, DOA sector/confidence, TURN/HOME, priority STOP, and typed faults | The user selected binary GATT evolution and assigned microphone, DOA, base motor, and safety ownership to the new ESP32 | only before new firmware lock
Quiet mode | P0 persistent normal/quiet site mode; quiet suppresses TTS and noisy dock actions while preserving subtitles, activation, capture indicators, cancellation, and the conversation state machine | The user selected configurable P0 quiet behavior | yes
Content retention | No raw media, transcripts, prompts, replies, water names, or other conversation content survives session cleanup in any build; diagnostics retain only redacted non-content metadata | The user selected no content retention, including diagnostics | no without a new privacy decision
Credential persistence | Store operator-entered API credentials as plaintext in app-private, non-exported, non-backed-up storage; redact them from UI after entry, logs, crash output, tests, screenshots, and release artifacts; provide explicit clear/reset | The user explicitly selected app-private plaintext for the supervised hackathon appliance despite the documented security tradeoff | must be replaced before any public pilot
Visual assets | Build the compositor and all tests with manifest-conforming placeholder assets, then admit `cat_barista_v1` only through checksum, provenance/license, schema, alignment, memory, and visual-regression gates | The user selected placeholder-first development with a gated production-asset swap | yes
Test strategy | Full TDD wherever deterministic boundaries permit; reducer/contracts/profiles/parsers/storage/adapters start with failing tests, while framework integrations add instrumentation harnesses before vertical-slice completion and retain mandatory Pixel/hardware/live-service gates | The user selected full TDD where possible | no for this plan
Schedule | Produce a dependency-correct implementation plan without compressing scope or quality to the July 25/26 event deadline; retain the document's cutlines only as optional operational guidance | The user explicitly said not to let the immediate demo deadline shape the implementation plan | yes
Live service configuration | Record the supplied model/TTS URLs, model ID, request examples, and configuration fields, but use `<DESKPARA_TEST_API_KEY>` placeholders in artifacts; a rotated/operator-entered credential is required for live tests | The user requested endpoint recording and direct app configuration; persisting an exposed live secret in docs would violate the source security boundary and normal credential hygiene | no for secrets
Hardware topology | Use two independently degradable BLE clients: existing catear ear controller via its current binary write-only protocol, plus a placeholder binary GATT contract/fake for a separately purchased microphone ESP32 that emits DOA events | The user stated the dedicated microphone has its own ESP32/firmware and asked Android to use a placeholder until it exists | no for this hardware generation
Base ownership | The new microphone ESP32 owns DOA, rotating-base TURN/HOME, command completion, range/overcurrent fault reporting, and priority STOP; Android never infers physical completion from elapsed time | The user selected the microphone ESP32 as the base controller | no for this hardware generation
Admin entry | Enter configuration/calibration through a hidden long-press gesture with no PIN; separate destructive calibration confirmation and never reveal a saved key in full | The user selected long-press-only access for the continuously supervised appliance | must change before public pilot
Source control/CI | Initialize `android-client` as a standalone Git repository; add GitHub Actions for lint, unit/property/contract tests, debug/release assembly, secret scanning, dependency verification, and fake integration gates; Grider owns the release gate | The user selected standalone Git plus CI; Pixel, live-service, and hardware evidence remains local/secured | no for this plan
Async identity | Every timer, permission result, capture, network response, TTS callback, and BLE event carries `sessionGeneration`, `turnOrdinal`, and `effectId`; stale callbacks are reducer no-ops | Prevents cancelled/previous sessions from mutating a new session | yes internally
Audio ownership | One `AudioInputCoordinator` exclusively owns AudioRecord and arbitrates hotword versus requested conversational capture; TTS suppresses both and P0 CameraX video is silent | Prevents recorder contention, self-wake, and unsupported concurrent microphone clients | yes internally
Release semantics | Distinguish Android-deliverable completion from embodied-system P0 acceptance; fake direction proves Android behavior but cannot pass physical DOA/turn/STOP HIL | Future microphone/base firmware is explicitly a placeholder external dependency | no until hardware exists

## Findings (cited - path:lines)
- The repository has no Android project, source, tests, assets, gateway contract, firmware, or release infrastructure; the master document is the only product artifact. The linked stage1.pdf and stage2.pdf are absent (docs/AI_WATER_BAR_MASTER_PLAN.md:1355-1360).
- The document defines eleven responsibility modules and strict cross-module boundaries (docs/AI_WATER_BAR_MASTER_PLAN.md:887-917), but these are logical ownership boundaries rather than a mandate for eleven Gradle modules.
- The P0 contract requires a fixed landscape stage, local wake word, deterministic mood presentation, strict multi-turn JSON, bounded sensor requests, dedicated TTS fallback, cleanup, and offline demo behavior (docs/AI_WATER_BAR_MASTER_PLAN.md:278-299).
- The formal state diagram omits operational paths for silent replies, cancellation, permission failures, timeouts, turn limits, network errors, dock errors, and session closure (docs/AI_WATER_BAR_MASTER_PLAN.md:920-1008).
- The source conflicts on capture-failure behavior, invalid-mood handling, gateway/client ownership, Closing semantics, recipe names, and 5-second versus 6-second targets; the announced defaults above resolve reversible internal contradictions.
- The Android-facing gateway request envelopes, authentication, TTS media contract, BLE UUID/framing/version negotiation, final target device, hotword engine/model/license, and deployment model are absent and require owner decisions.
- Official Android guidance supports UDF/StateFlow, lifecycle-bound camera/media, DataStore for small settings, modern BLE permission handling, HTTPS Network Security Configuration, and fully managed lock-task provisioning for a true kiosk. A pure reducer is a project choice layered on UDF, not an Android requirement.
- Current primary-source research identifies Porcupine as the fastest/smallest Mandarin custom-wake-word integration if AccessKey/vendor terms are acceptable, and sherpa-onnx as the open/offline alternative with a much larger native/model footprint and model-license due diligence.
- Google lists the Pixel 9 Pro as a 1280x2856 LTPO device with 16 GB RAM, Tensor G4, and Android 14 at launch; this exactly matches the document's native-canvas target (https://store.google.com/product/pixel_9_pro_specs).

## Decisions (with rationale)
- The plan covers the complete Android application and its test doubles/contracts. It will identify gateway, firmware, hardware, art, and operations deliverables as dependencies but will not implement those external systems.
- Provider-specific payload handling stays inside the Android `core:gateway` adapter module; domain modules receive only validated app-facing contracts and playable audio. External gateway-server implementation remains out of scope.
- All AI, media, BLE, and timer outputs enter the domain as typed events; only effect handlers touch Android framework or I/O APIs.
- Tests are implementation work, not a later phase. Use full TDD for deterministic boundaries and create framework/HIL harnesses before completing Android integrations, followed by agent-executed device/fake/physical QA.
- P1 and P2 features remain outside the implementation plan unless the user explicitly expands scope beyond the full documented P0 Android application.
- The first release is a supervised hackathon appliance for one Pixel 9 Pro, not an unattended public-space pilot.
- Distribution is a signed sideloaded APK with manual immersive launch; managed lock task, EMM/DPC provisioning, automatic boot launch, and public-fleet updates are future pilot work.
- Local wake-word detection uses sherpa-onnx; the plan must include model-weight license/provenance verification, package-size checks, deterministic WAV corpus tests, threshold tuning on Pixel 9 Pro, and a screen activation fallback.
- BLE is split by hardware responsibility. `EarClient` supports the current catear binary write-only capability and semantic local mappings; `DirectionClient` uses a separately versioned binary GATT placeholder/fake for the future microphone ESP32 and its DOA notifications. Each connection and failure degrades independently.
- The user supplied `https://llm.whitemirrors.ai/v1` as the OpenAI-compatible model base URL, model ID `qwen3.5-omni-flash`, and `https://deskpara.whitemirrors.ai/api/v1/tts` as the JSON-to-WAV TTS endpoint. The pasted credential is deliberately not persisted and must be rotated before use.
- The supervised appliance includes a protected configuration screen for chat/perception model IDs, base URLs, API credentials, TTS settings, operating mode, and dock selection. Direct credential use is intentionally limited to this hackathon release and is not a public-pilot security design.
- Quiet mode is P0 and site-configurable. No diagnostic mode may retain conversation content; cleanup behavior is invariant across build types.
- API credentials are stored plaintext only inside app-private, backup-disabled storage by explicit owner choice. This is acceptable solely within the supervised-appliance boundary and is a release blocker for any unattended/public deployment.
- Production character art is not an implementation prerequisite: placeholder assets establish the contract, and final art cannot enter the release until automated manifest/provenance/performance checks and Pixel visual QA pass.
- Tests are written first for every pure or deterministic boundary. Framework, live-service, and hardware work must expose test harnesses early and pass real Pixel 9 Pro evidence gates before release.
- The sibling `catear` project is not the master plan's finished dock. Current firmware uses service UUID `6e400001-b5a3-f393-e0a9-e50e24dcca9e`, a single write characteristic `6e400002-b5a3-f393-e0a9-e50e24dcca9e`, unversioned 4/6-byte binary packets, and ear-only presets (`/home/grider/Projects/DeskPara/catear/firmware/src/main.cpp:20-23,175-194`; `/home/grider/Projects/DeskPara/catear/firmware/lib/catears_core/src/command_packet.cpp:42-90`).
- Current `catear` has no notify path, protocol ACK/NACK, DOA input/events, base-turn motor, correlated completion, or priority STOP. Android must model both a strict dock-v1 fake and a legacy ear-only capability profile; full dock HIL is blocked until firmware/hardware implements and bench-tests the shared contract.
- Existing firmware safety is limited to angle/travel clamping, neutralization on disconnect/queue overload, and preset cancellation. It lacks slew limits, current/temperature sensing, physical limit input, powered-servo evidence, and base safety (`/home/grider/Projects/DeskPara/catear/firmware/lib/catears_core/src/motion_controller.cpp:112-189,336-350`; `/home/grider/Projects/DeskPara/catear/firmware/README.md:71-97`).
- The future microphone ESP32 is the authoritative orientation controller. Its placeholder contract must distinguish transport ACK, accepted command, physical completion, and latched safety faults; STOP is idempotent, highest priority, and invalidates stale completions.
- All asynchronous effects are generation-bound; cleanup first invalidates the generation, then cancels/joins producers and playback, closes media/BLE resources, deletes the per-session directory, and performs an orphan sweep before rearming after process restart.
- One `AudioInputCoordinator` is the only microphone owner. Hotword and conversation recording never overlap, TTS suppresses both, and P0 video is recorded without CameraX audio to avoid dual-recorder behavior.
- Evidence is explicitly classified as unit, fake, emulator, Pixel, live-service, legacy-ear HIL, or direction-dock HIL. Fake success, HTTP 2xx, GATT transport confirmation, logs, and screenshots alone cannot satisfy physical or end-to-end acceptance.
- Release decoding validates image dimensions before allocation, forbids full-canvas dynamic parts, measures decoded allocation/native/GPU pressure, never recycles in-use bitmaps, and enforces the 96 MB decoded-cache budget plus a 20-minute plateau test.
- Hotword qualification defaults to at least 90% detection on a representative positive Pixel corpus, at most 1% false activation on negative/near-phrase samples, no activation from one `猫娘` or app TTS playback, and visible feedback within 500 ms of detection. Thresholds remain configuration values.
- Cooldown is fixed at 15 seconds for P0, within the source's 10-20 second range.

## Scope IN
- Complete P0 Android application from project bootstrap through signed APK, automated tests, target-device QA, demo/offline configurations, install/permission/operations documentation, and release evidence.
- App-facing gateway contract and fake server; hotword, camera, audio/TTS, animation, BLE/dock, storage, diagnostics, protected admin/calibration, privacy cleanup, and deterministic fallback flows.
- Machine-readable schemas/manifests/profiles and representative placeholder/mock media needed to develop and verify the Android application independently.

## Scope OUT (Must NOT have)
- Gateway provider implementation, model hosting/training, ESP32 firmware, mechanical/electrical hardware, or production character-art generation.
- P1/P2 additions such as continuous tracking, identity recognition, long-term user memory, remote asset updates, multiple skins, or always-on background monitoring.
- Direct model-provider SDKs, API keys in the APK, raw servo controls in production UI, conversation-content persistence, system-TTS voice substitution, or hidden capture.
- Deprecated Stage 1/2 keyboard, pet-game, full-body, ExoPlayer character-video, generated-runtime-media, and ritual flows.

## Open questions
None. All discoverable facts, reversible defaults, and owner decisions required for the Android implementation plan are resolved.

## Approval gate
status: plan-complete
Approach approved at this gate will produce one complete Android work plan covering project/bootstrap, strict contracts and reducer, offline vertical slice, real media/model/TTS integrations, layered presentation, split BLE clients, diagnostics/privacy, Pixel qualification, CI, signed release, and explicit external HIL/art blockers.
Plan written: `.omo/plans/ai-water-bar-android.md` with 27 implementation+test todos and four final verifiers.
Metis receipt: session `ses_07063222effeaSMjQJPsFR7lDq`; all source-precedence, contract-freeze, secret-redaction, fake-vs-physical evidence, lifecycle, cleanup, and three-tier release directives were folded into the plan.
Structural self-check: 27 column-zero implementation rows, 4 column-zero final-verifier rows, all eight template headers in order, 27 References/Acceptance/QA/Commit blocks, no unresolved scaffold placeholder, and no live API key in project Markdown.
Next workflow action: user chooses `/start-work` or the optional dual high-accuracy review.
<!-- When exploration is exhausted and unknowns are answered, set status: awaiting-approval. -->
<!-- That durable record is the loop guard: on a later turn read it and resume at the gate instead of re-running exploration. -->
