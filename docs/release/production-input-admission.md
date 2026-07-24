# Production Input Admission

Production art and fallback audio remain outside Git. Their signatures are accepted only when the corresponding `assets` or `audio` role is non-null in the locked `role-roots-v1.json`. The pack cannot contain a public key, key hash field, alternate trust registry, or unlisted file.

## Character Pack

Pass `-PproductionAssetsDir=/absolute/path/to/pack`. The directory contains canonical `production-assets-v1.json`, its `.minisig`, `character/manifest.json`, and only the PNG files listed by both manifests. The runtime manifest uses the fixed 2856x1280/12 fps canvas, layer order, component geometry, complete sequence matrix, recipe matrix, and idle fallback.

The admission gate verifies the registry seal, role signature, JCS bytes, provenance, sorted exact file inventory, hashes and sizes, safe names, 8-bit sRGB PNG metadata, alpha requirements, fixed dimensions, 60 MiB source budget, 96 MiB active decoded budget, and face-mask alpha continuity. Admitted bytes are copied to `build/generated/production-assets/character/production_v1`; the runtime selects that complete manifest or the packaged placeholder, never a mixture.

## Audio Pack

Pass `-PproductionAudioDir=/absolute/path/to/pack`. The directory contains canonical `production-audio-v1.json`, its `.minisig`, and exactly:

```text
demo/production/fallback.wav
demo/production/opening.wav
```

Both WAVs must be PCM16-LE, mono, 16 kHz, 0.2 to 15 seconds. The signed approval fixes `voice_id=deskpara_catgirl`, `system_tts=false`, licensed non-user classification, owner approval, rights holder, and consent-record hash. Admitted bytes are copied to `build/generated/production-audio`; runtime fallback prefers the admitted WAV and otherwise uses the placeholder.

## Gate Modes

Without inputs, `verifyProductionAssets` and `verifyProductionAudio` return a successful `blocked_external` result so placeholder Android work remains buildable. `-PrequireProductionAssets=true` or `-PrequireProductionAudio=true` converts absence, null enrollment, or any validation error into a failing appliance gate. A clean checkout with the same committed registry and byte-identical pack produces byte-identical generated inputs.
