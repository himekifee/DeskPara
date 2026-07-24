#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly OUTPUT_DIR="${1:-$ROOT_DIR/docs/protocols/service-v1/fixtures/media}"

mkdir -p "$OUTPUT_DIR"

cat >"$OUTPUT_DIR/LICENSE.txt" <<'EOF'
SPDX-License-Identifier: CC0-1.0

CC0 1.0 Universal

DeskPara dedicates the synthetic media fixtures in this directory to the
public domain under the Creative Commons CC0 1.0 Universal Public Domain
Dedication. To the extent that the dedication is not legally effective,
DeskPara waives all copyright and related rights it holds in these fixtures
to the fullest extent permitted by law.

The complete legal code is available at:
https://creativecommons.org/publicdomain/zero/1.0/legalcode
EOF

ffmpeg -hide_banner -loglevel error -y \
    -f lavfi -i anullsrc=r=16000:cl=mono -t 0.125 \
    -map_metadata -1 -c:a pcm_s16le "$OUTPUT_DIR/synthetic-silence.wav"

magick -size 16x16 'xc:#228833' -strip -quality 85 \
    "$OUTPUT_DIR/synthetic-image.jpg"

ffmpeg -hide_banner -loglevel error -y \
    -f lavfi -i color=c=0x228833:size=16x16:rate=24 -t 0.5 -an \
    -map_metadata -1 -fflags +bitexact -flags:v +bitexact -threads 1 \
    -c:v libx264 -profile:v baseline -pix_fmt yuv420p -b:v 32k \
    -movflags +faststart "$OUTPUT_DIR/synthetic-video.mp4"

wav_sha="$(sha256sum "$OUTPUT_DIR/synthetic-silence.wav" | cut -d' ' -f1)"
image_sha="$(sha256sum "$OUTPUT_DIR/synthetic-image.jpg" | cut -d' ' -f1)"
video_sha="$(sha256sum "$OUTPUT_DIR/synthetic-video.mp4" | cut -d' ' -f1)"
readonly wav_sha image_sha video_sha

jq -n \
    --arg wav_sha "$wav_sha" \
    --argjson wav_bytes "$(wc -c <"$OUTPUT_DIR/synthetic-silence.wav")" \
    --arg image_sha "$image_sha" \
    --argjson image_bytes "$(wc -c <"$OUTPUT_DIR/synthetic-image.jpg")" \
    --arg video_sha "$video_sha" \
    --argjson video_bytes "$(wc -c <"$OUTPUT_DIR/synthetic-video.mp4")" \
    '{
      schemaVersion: 1,
      classification: "licensed-consented-synthetic-non-user",
      containsUserContent: false,
      containsProviderContent: false,
      license: {spdx:"CC0-1.0", file:"LICENSE.txt"},
      fixtures: [
        {path:"synthetic-silence.wav", mediaType:"audio/wav", spdx:"CC0-1.0", sha256:$wav_sha, bytes:$wav_bytes, generation:"ffmpeg anullsrc 16000 Hz mono 0.125 s PCM16-LE"},
        {path:"synthetic-image.jpg", mediaType:"image/jpeg", spdx:"CC0-1.0", sha256:$image_sha, bytes:$image_bytes, generation:"ImageMagick solid #228833 16x16 strip quality 85"},
        {path:"synthetic-video.mp4", mediaType:"video/mp4", spdx:"CC0-1.0", sha256:$video_sha, bytes:$video_bytes, generation:"ffmpeg solid #228833 16x16 24 fps 0.5 s silent AVC baseline 32 kbps"}
      ]
    }' >"$OUTPUT_DIR/media-provenance-v1.json"

printf 'SYNTHETIC_SERVICE_MEDIA=GENERATED fixtures=3\n'
