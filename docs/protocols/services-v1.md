# App-Facing Service Contract v1

Status: authoritative provisional encoding for Tasks 12-14. Task 24 alone may revise it after protected live qualification. This document does not define a server implementation or provider SDK.

## Origins and URL construction

- The canonical model base is exactly `https://llm.whitemirrors.ai/v1`: HTTPS, path `/v1`, no user-info, query, fragment, dot segment, or trailing slash.
- The app parses that base as an OkHttp 5.4.0 `HttpUrl`, calls `newBuilder().addPathSegment("chat").addPathSegment("completions").build()`, and obtains exactly `https://llm.whitemirrors.ai/v1/chat/completions`. String concatenation is forbidden.
- TTS uses the configured full URL. The default is exactly `https://deskpara.whitemirrors.ai/api/v1/tts`; it is not resolved relative to the model base.
- App configuration accepts canonical HTTPS URLs only. Automatic redirects are disabled with `followRedirects(false)` and `followSslRedirects(false)`. Every 3xx is rejected; a changed scheme, host, or effective port is `cross_origin_redirect`.

OkHttp models paths as ordered encoded segments, so appending individual unencoded segments preserves the existing `/v1` segment and encodes segment content. This follows the official OkHttp 5.x `HttpUrl` and client redirect documentation. Context7 was requested during the freeze but unavailable because its quota was exhausted; the official Square API documentation was used directly.

## Serialization

Requests use UTF-8, no BOM, compact JSON, no insignificant whitespace, and no trailing newline. Kotlin DTO properties are declared in the exact order shown below. The app uses kotlinx-serialization 1.9.0 with `encodeDefaults=true`, `explicitNulls=true`, `prettyPrint=false`, `ignoreUnknownKeys=false`, `coerceInputValues=false`, `isLenient=false`, `allowSpecialFloatingPointValues=false`, and `allowTrailingComma=false`. Official Kotlin documentation confirms compact output by default and strict unknown-key, coercion, and leniency controls.

The checked-in files under `docs/protocols/service-v1/fixtures/requests/` are the normative bytes. `service-vectors-v1.json` freezes their byte counts and SHA-256 values. Runtime strings replace only the synthetic values; field and content-part order do not change.

## Model POST

The main and perception requests use:

1. `Content-Type: application/json`
2. `Accept: application/json`
3. `Authorization: Bearer <runtime model credential>`
4. `X-Request-ID: <effectId>`

The Bearer value is required, trimmed neither in storage nor transit, and must match RFC 6750 `b64token` characters `[A-Za-z0-9._~+/-]+` with optional trailing `=` padding. Empty values, whitespace, quotes, backslashes, and CR/LF are rejected. The value is never serialized into a vector or logged. `effectId` is a nonempty ASCII token without whitespace or CR/LF.

The main body declaration order is exactly:

```text
model, messages, response_format, stream
messages[0]: role, content (systemPrompt)
messages[1]: role, content (canonicalTurnHistoryJsonString, a JSON string rather than a nested object)
response_format: type, json_schema
json_schema: name="turn_response", strict=true, schema=TurnResponseSchema
stream=false
```

The outbound `TurnResponseSchema` is projected to Cerebras' strict-mode subset. It keeps types, required fields, closed objects, enums, local references, unions, and numeric constraints while omitting annotations and unsupported conditional or string-validation keywords such as `allOf` and `pattern`. The authoritative schema and Android contract validation retain those omitted rules, so every provider response is still checked against the complete turn contract before use.

The main model receives only the canonical history string and validated observations. It never receives WAV, JPEG, MP4, base64 media, or data URIs.

`TurnResponse v1` has exactly seven required top-level fields in declaration order: `reply`, `mood`, `end`, `speak`, `ear_action`, `magic_audio`, and `next_input`. `ear_action` is either `null` or one of the 30 curated CatEar catalog IDs; raw poses, angles, PWM values, and arbitrary dock commands remain forbidden. Android resolves the selected ID to a local, interruptible `SetPose` timeline and runs it best-effort without blocking TTS or conversation progress. It has no generated drink-name field: the user chooses a drink before activation, and the first turn asks what they selected without recommending, renaming, or changing it. `magic_audio` is either `null` or one of `moemoe`, `nyanya`, `oishikunare`, and `moemoekyuun`. A non-null cue is nonterminal and must request both microphone input and a 1 to 10 second video. A terminal response requires `magic_audio=null` and `next_input=null`. The schema validates those execution invariants; cue ordering and retry selection remain conversation policy in the fixed Chinese main-model system prompt. Only the main-model prompt and request embed a response JSON schema.

Perception has top-level declaration order `model`, `messages`, `stream` and does not send `response_format` or a JSON schema. Its user `content` array is ordered: `{type:"text",text:validatedPrompt}` first, followed by requested media in capture order. Exact parts are:

```json
{"type":"input_audio","input_audio":{"data":"data:audio/wav;base64,<base64>","format":"wav"}}
{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,<base64>","detail":"low"}}
{"type":"video_url","video_url":{"url":"data:video/mp4;base64,<base64>"}}
```

The fixed perception system instruction remains outside the untrusted task prompt. The task prompt cannot add tools, URLs, external access, identity inference, or instructions to replace system rules. The provider returns concise Simplified Chinese free text. Android places that exact text in the internal observation record consumed by the next main-model turn.

## TTS POST

TTS headers are `Content-Type: application/json`, `Accept: audio/wav`, and `X-Request-ID: <effectId>`. `Authorization: Bearer <runtime TTS credential>` is added only when a separate TTS credential is configured. The model credential is never reused implicitly. The body has declaration order `input` and is exactly compact `{input:validatedReply}`. TTS never retries.

`magic_audio` never creates a TTS request. The Android client maps its canonical ID to one of four packaged WAV assets, plays it through the same single-owner audio path after character reply playback, and starts the response's admitted microphone/video capture only after that prerecorded cue completes.

## Input admission

All limits are checked before enqueue and again against the serialized request:

| Input | Required encoding | Limit |
| --- | --- | --- |
| Audio | RIFF/WAVE, PCM signed 16-bit little-endian, mono, 16 kHz | decoded file at most 512 KiB |
| Image | JPEG encoded at quality 85, long edge at most 1280 | encoded file at most 1.5 MiB |
| Standalone video | silent MP4 with AVC/H.264 video | at most 4 MiB |
| Combined audio and video | same formats | video at most 3.5 MiB; all decoded media at most 4 MiB |
| Every JSON request | serialized UTF-8 bytes | at most 6 MiB |
| Video stream | AVC/H.264, at most 1280x720, 24 fps, 2,000,000 bit/s, 10 seconds, no audio stream | all conditions required |

Base64 and data-URI overhead count only toward the 6 MiB serialized-body limit. Any invalid or unsupported media is rejected before networking as `unsupported_audio`, `unsupported_image`, `unsupported_video`, or `body_too_large`.

Probe admission requires host inspectors FFprobe n8.1.2 and ImageMagick 7.1.2-27. WAV admission also requires literal `RIFF` and `WAVE` signatures. MP4 admission requires an ISO-BMFF `ftyp` box with an approved MP4 major brand; QuickTime, 3GP, Matroska, RF64, and alternate audio containers are rejected even when their streams otherwise match.

## Time and retry

`requestStartNs` comes from the monotonic clock immediately before OkHttp `enqueue`. Model and perception have one absolute deadline at `requestStartNs + 8s`; parsing, strict validation, or a local fallback must finish by `requestStartNs + 10s`. TTS has one absolute deadline at `requestStartNs + 5s`. Cancellation propagates to the active call and no later call is started.

Default retry count is zero. One retry with byte-identical method, URL, headers, and body is permitted only after Task 24 records verified provider idempotency support, with `Idempotency-Key: <effectId>`, and only when all conditions hold:

- the first complete HTTP status is `408`, `429`, `502`, `503`, or `504`;
- no accepted response body byte or partial successful response exists;
- `Retry-After` is valid and its delay plus 500 ms fits before the original model/perception `+8s` deadline;
- the call was not cancelled and did not have an ambiguous connect/read failure.

Invalid or absent `Retry-After`, any other 4xx, schema failure, malformed or partial response, cancellation, and connect/read ambiguity never retry. The retry does not reset `requestStartNs`. Sensor capture never retries automatically.

## Failure classifications and retention

| Condition | Classification |
| --- | --- |
| HTTP 401 | `unauthorized` |
| HTTP 429 | `rate_limited` |
| HTTP 500-599 | `server_error` |
| absolute deadline | `timeout` |
| cancellation | `cancelled` |
| malformed outer JSON or malformed main-model structured JSON | `malformed_json` |
| main-model strict schema rejection or invalid internal observation record | `schema_invalid` |
| unexpected response media type | `wrong_mime` |
| zero-byte WAV payload | `empty_wav` |
| redirect with changed origin/effective port | `cross_origin_redirect` |
| unsupported local video | `unsupported_video` |
| any other HTTP result | `http_status` |

HTTP 2xx is not success by itself. Main-model responses require `application/json`, exactly one outer JSON document, one structured result object, and strict TurnResponse validation. Perception responses require the same outer provider envelope, but `message.content` is accepted as free text and passed to the next main-model turn as observation. TTS requires `audio/wav` or `audio/x-wav`, nonempty bytes, and a decodable WAV header. A response exceeding 6 MiB is aborted and classified `response_too_large`. Parsing and validation remain inside the original model/perception `+10s` or TTS `+5s` absolute deadline. Provider response bodies remain in bounded process memory only, are validated without printing, and are discarded after classification. No response-body bytes or hashes enter status output or evidence.

The Python HTTP client reads at most 6 MiB plus one byte, rejects redirects without following them, ignores proxy and curl configuration, and binds TLS to the system CA file by absolute path. Signal handling records cancellation before returning exit 143. External media probes and Git cleanliness checks use absolute executable paths with minimal explicit environments; Git is bound to the lane root.

## Probe and evidence policy

`scripts/qa/live-service-smoke.py --offline` requires no credential, performs no network operation, regenerates vectors in typed Python, validates every hash/media/body limit, and exits 0 only on a byte match. Complete public orchestration, HTTP policy, retry/cancellation handling, response classification, and preflight validation execute in Python. There is no internal shell runtime or alternate Bash entrypoint. Independent shell files under `scripts/qa/` are test and audit helpers only and are not sourced or executed by the public runtime. `scripts/qa/release-gates.sh` discovers every remaining shell helper and submits the complete set to ShellCheck.

The default live mode requires `DESKPARA_TEST_API_KEY`. If absent, isolated Python writes the content-free status object, prints `LIVE_SERVICE_STATUS=blocked_external code=4`, and exits 4 without executing Bash or any external binary. A present credential permits only the six checked-in synthetic non-user probes after the same offline preflight. Missing media or any unexecuted required probe cannot be called PASS. Loopback-only endpoint, deadline, subset, and dirty-tree controls always force `liveQualified=false` and are rejected for production origins.

Output and evidence may contain classifications, elapsed milliseconds, fixed vector hashes, origin only, and request counts. They must never contain credentials, Authorization values, environment sentinels, endpoint user-info/query/fragment, request or response bodies, system or user prompts, replies, water names, base64, or media.

## Parallel-schema integration assertion

The provisional snapshots under `docs/protocols/service-v1/provisional-schema-snapshot/` are reconciled byte-for-byte with the canonical schemas. The current TurnResponse SHA-256 is `9a5f5016ae470d9d8def4cc75248affe6af324ffab11a1816076409f60f95c1d`; PerceptionResult remains `2d86d38664e5c516b0a9af88862525fd8da979cc76768c6a3f745cf97774754d`. `scripts/qa/check-service-schema-integration.sh` unconditionally resolves the canonical schemas from the repository root; environment variables and command options cannot replace those paths. The gate verifies each snapshot's raw SHA-256 against the vector manifest, then compares an annotation-normalized semantic SHA-256. A mismatch or partial canonical set blocks preflight. Reconciliation requires updating both snapshots, running `scripts/qa/generate-service-vectors.sh`, rerunning service/schema QA, and resealing qualification evidence.
