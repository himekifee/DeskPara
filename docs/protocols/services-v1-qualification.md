# Service v1 Qualification Status

Status: `blocked_external` (formal release qualification)

Recorded: 2026-07-25

A supplemental hackathon check used the attached Pixel 9 Pro and an app-private demo credential. The debug app completed DeepSeek text generation, TTS WAV playback, microphone capture, Qwen audio perception, a terminal DeepSeek turn, and cleanup without a runtime failure. The observed DeepSeek calls took about 40 and 27 seconds. A synthetic host-side Qwen image request also returned HTTP 200. The provider requires `input_audio.data` to be a complete `data:audio/wav;base64,...` URI; the request vectors now freeze that encoding.

This is not formal release qualification: the credential was not admitted through the release evidence lane, the APK was debug-signed, video was not exercised live, no response bodies or credential are retained as evidence, and intermittent upstream latency was observed. `APPLIANCE_APK_READY` remains false.

| Input | SHA-256 |
| --- | --- |
| `docs/protocols/services-v1.md` | `7f41575127942ab395d974ccf74867c11cab94159617cfa7e6f3bf7561948b24` |
| `docs/protocols/service-v1/service-vectors-v1.json` | `9a979837d7b86f3469c9545dc4b0ce9aec7bad839d3ad67c6d0dd7a8e65fa6c6` |
| `docs/protocols/turn-response-v1.schema.json` | `96ca886fc7412774b668837d1dd249d31055e693544ac983ac84e56fdbb6fa3f` |
| `docs/protocols/perception-result-v1.schema.json` | `2d86d38664e5c5160a9af88862525fd8da979cc76768c6a3f745cf97774754d` |

Required to resume formal qualification: a rotated test credential admitted through the release lane, a signed candidate, and live image/video/TTS timing and failure-matrix evidence on the Pixel 9 Pro.
