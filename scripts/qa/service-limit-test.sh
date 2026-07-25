#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
# shellcheck disable=SC1091
source "$ROOT_DIR/scripts/qa/service-contract-lib.sh"

readonly MEDIA_ROOT="$ROOT_DIR/docs/protocols/service-v1/fixtures/media"
TEMP_DIR="$(mktemp -d /tmp/opencode/task3-limit-test-XXXXXX)"
readonly TEMP_DIR

cleanup() {
    rm -rf "$TEMP_DIR"
}
trap cleanup EXIT

expect_classification() {
    local expected="$1"
    shift
    set +e
    actual="$("$@")"
    actual_exit=$?
    set -e
    [[ "$actual_exit" != 0 && "$actual" == "$expected" ]]
}

[[ "$(classify_audio "$MEDIA_ROOT/synthetic-silence.wav")" == "pass" ]]
[[ "$(classify_image "$MEDIA_ROOT/synthetic-image.jpg")" == "pass" ]]
[[ "$(classify_video "$MEDIA_ROOT/synthetic-video.mp4" standalone)" == "pass" ]]
[[ "$(classify_video "$MEDIA_ROOT/synthetic-video.mp4" combined)" == "pass" ]]

cp "$MEDIA_ROOT/synthetic-silence.wav" "$TEMP_DIR/audio-oversize.wav"
truncate -s $((512 * 1024 + 1)) "$TEMP_DIR/audio-oversize.wav"
expect_classification unsupported_audio classify_audio "$TEMP_DIR/audio-oversize.wav"

magick -size 1281x1 'xc:#228833' -strip -quality 85 "$TEMP_DIR/image-wide.jpg"
expect_classification unsupported_image classify_image "$TEMP_DIR/image-wide.jpg"
magick -size 16x16 'xc:#228833' -strip -quality 84 "$TEMP_DIR/image-quality.jpg"
expect_classification unsupported_image classify_image "$TEMP_DIR/image-quality.jpg"
cp "$MEDIA_ROOT/synthetic-image.jpg" "$TEMP_DIR/image-oversize.jpg"
truncate -s $((1536 * 1024 + 1)) "$TEMP_DIR/image-oversize.jpg"
expect_classification unsupported_image classify_image "$TEMP_DIR/image-oversize.jpg"

ffmpeg -hide_banner -loglevel error -y -f lavfi -i color=size=16x16:rate=24 -t 0.25 -an \
    -c:v libx265 -pix_fmt yuv420p "$TEMP_DIR/video-hevc.mp4"
expect_classification unsupported_video classify_video "$TEMP_DIR/video-hevc.mp4" standalone
ffmpeg -hide_banner -loglevel error -y -f lavfi -i anullsrc=r=16000:cl=mono -t 0.125 \
    -c:a pcm_s16le "$TEMP_DIR/audio-wrong-container.caf"
expect_classification unsupported_audio classify_audio "$TEMP_DIR/audio-wrong-container.caf"
ffmpeg -hide_banner -loglevel error -y -f lavfi -i anullsrc=r=16000:cl=mono -t 0.125 \
    -c:a pcm_s16le -rf64 always "$TEMP_DIR/audio-rf64.wav"
expect_classification unsupported_audio classify_audio "$TEMP_DIR/audio-rf64.wav"
ffmpeg -hide_banner -loglevel error -y -f lavfi -i color=size=16x16:rate=24 -t 0.25 -an \
    -c:v libx264 -pix_fmt yuv420p "$TEMP_DIR/video-wrong-container.mkv"
expect_classification unsupported_video classify_video "$TEMP_DIR/video-wrong-container.mkv" standalone
ffmpeg -hide_banner -loglevel error -y -f lavfi -i color=size=16x16:rate=24 -t 0.25 -an \
    -c:v libx264 -pix_fmt yuv420p -f mov "$TEMP_DIR/video-quicktime.mov"
expect_classification unsupported_video classify_video "$TEMP_DIR/video-quicktime.mov" standalone
ffmpeg -hide_banner -loglevel error -y -f lavfi -i color=size=16x16:rate=24 -t 0.25 -an \
    -c:v libx264 -pix_fmt yuv420p -f 3gp "$TEMP_DIR/video-mobile.3gp"
expect_classification unsupported_video classify_video "$TEMP_DIR/video-mobile.3gp" standalone
ffmpeg -hide_banner -loglevel error -y -f lavfi -i color=size=1296x16:rate=24 -t 0.25 -an \
    -c:v libx264 -pix_fmt yuv420p "$TEMP_DIR/video-wide.mp4"
expect_classification unsupported_video classify_video "$TEMP_DIR/video-wide.mp4" standalone
ffmpeg -hide_banner -loglevel error -y -f lavfi -i color=size=16x16:rate=25 -t 0.25 -an \
    -c:v libx264 -pix_fmt yuv420p "$TEMP_DIR/video-fast.mp4"
expect_classification unsupported_video classify_video "$TEMP_DIR/video-fast.mp4" standalone
ffmpeg -hide_banner -loglevel error -y -f lavfi -i color=size=16x16:rate=24 -t 10.1 -an \
    -c:v libx264 -pix_fmt yuv420p "$TEMP_DIR/video-long.mp4"
expect_classification unsupported_video classify_video "$TEMP_DIR/video-long.mp4" standalone

mkdir "$TEMP_DIR/high-bitrate-bin"
cp "$ROOT_DIR/scripts/qa/test-fixtures/ffprobe-high-bitrate.sh" "$TEMP_DIR/high-bitrate-bin/ffprobe"
chmod 0755 "$TEMP_DIR/high-bitrate-bin/ffprobe"
set +e
bitrate_classification="$(PATH="$TEMP_DIR/high-bitrate-bin:$PATH" classify_video "$MEDIA_ROOT/synthetic-video.mp4" standalone)"
bitrate_exit=$?
set -e
[[ "$bitrate_exit" != 0 && "$bitrate_classification" == "unsupported_video" ]]

cp "$MEDIA_ROOT/synthetic-video.mp4" "$TEMP_DIR/video-combined-oversize.mp4"
truncate -s $((3584 * 1024 + 1)) "$TEMP_DIR/video-combined-oversize.mp4"
expect_classification unsupported_video classify_video "$TEMP_DIR/video-combined-oversize.mp4" combined
cp "$MEDIA_ROOT/synthetic-video.mp4" "$TEMP_DIR/video-standalone-oversize.mp4"
truncate -s $((4 * 1024 * 1024 + 1)) "$TEMP_DIR/video-standalone-oversize.mp4"
expect_classification unsupported_video classify_video "$TEMP_DIR/video-standalone-oversize.mp4" standalone

truncate -s $((512 * 1024)) "$TEMP_DIR/combined-audio.bin"
truncate -s $((3584 * 1024 + 1)) "$TEMP_DIR/combined-video.bin"
expect_classification combined_media_too_large validate_combined_media_size \
    "$TEMP_DIR/combined-audio.bin" "$TEMP_DIR/combined-video.bin"

truncate -s $((6 * 1024 * 1024 + 1)) "$TEMP_DIR/body-too-large.json"
expect_classification body_too_large validate_compact_json "$TEMP_DIR/body-too-large.json"

printf 'SERVICE_LIMIT_TEST=PASS limits=audio,image,video,combined,json,resolution,fps,bitrate,duration\n'
