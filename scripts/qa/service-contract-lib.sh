#!/usr/bin/env bash

readonly AUDIO_MAX_BYTES=$((512 * 1024))
readonly IMAGE_MAX_BYTES=$((1536 * 1024))
readonly VIDEO_MAX_BYTES=$((4 * 1024 * 1024))
readonly COMBINED_VIDEO_MAX_BYTES=$((3584 * 1024))
readonly COMBINED_MEDIA_MAX_BYTES=$((4 * 1024 * 1024))
readonly JSON_MAX_BYTES=$((6 * 1024 * 1024))
FFPROBE_BIN="${FFPROBE_BIN:-ffprobe}"
IDENTIFY_BIN="${IDENTIFY_BIN:-identify}"

file_bytes() {
    wc -c <"$1"
}

require_media_tools() {
    local ffprobe_version identify_version
    command -v "$FFPROBE_BIN" >/dev/null 2>&1 || return 1
    IFS= read -r ffprobe_version < <("$FFPROBE_BIN" -version)
    [[ "$ffprobe_version" == "ffprobe version n8.1.2 "* ]] || return 1
    command -v "$IDENTIFY_BIN" >/dev/null 2>&1 || return 1
    IFS= read -r identify_version < <("$IDENTIFY_BIN" -version)
    [[ "$identify_version" == "Version: ImageMagick 7.1.2-27 "* ]] || return 1
}

validate_compact_json() {
    local file="$1"
    local size
    size="$(file_bytes "$file")"
    if (( size > JSON_MAX_BYTES )); then
        printf 'body_too_large\n'
        return 1
    fi
    if ! jq -e . "$file" >/dev/null 2>&1; then
        printf 'malformed_json\n'
        return 1
    fi
    if ! cmp -s "$file" <(jq -jc . "$file"); then
        printf 'noncanonical_json\n'
        return 1
    fi
    printf 'pass\n'
}

classify_audio() {
    local file="$1"
    local probe signature
    require_media_tools || { printf 'unsupported_audio\n'; return 1; }
    if (( $(file_bytes "$file") > AUDIO_MAX_BYTES )); then
        printf 'unsupported_audio\n'
        return 1
    fi
    signature="$(od -An -t x1 -N 12 "$file" 2>/dev/null | tr -d ' \n')"
    if [[ ! "$signature" =~ ^52494646[0-9a-f]{8}57415645$ ]]; then
        printf 'unsupported_audio\n'
        return 1
    fi
    if ! probe="$("$FFPROBE_BIN" -v error \
        -show_entries stream=codec_name,codec_type,sample_fmt,sample_rate,channels \
        -show_entries format=format_name \
        -of json "$file" 2>/dev/null)"; then
        printf 'unsupported_audio\n'
        return 1
    fi
    if ! jq -e '
      (.streams | length) == 1 and
      .format.format_name == "wav" and
      .streams[0].codec_type == "audio" and
      .streams[0].codec_name == "pcm_s16le" and
      .streams[0].sample_fmt == "s16" and
      .streams[0].sample_rate == "16000" and
      .streams[0].channels == 1
    ' <<<"$probe" >/dev/null; then
        printf 'unsupported_audio\n'
        return 1
    fi
    printf 'pass\n'
}

classify_image() {
    local file="$1"
    local metadata
    require_media_tools || { printf 'unsupported_image\n'; return 1; }
    if (( $(file_bytes "$file") > IMAGE_MAX_BYTES )); then
        printf 'unsupported_image\n'
        return 1
    fi
    if ! metadata="$("$IDENTIFY_BIN" -format '%m %w %h %Q' "$file" 2>/dev/null)"; then
        printf 'unsupported_image\n'
        return 1
    fi
    read -r format width height quality <<<"$metadata"
    if [[ "$format" != "JPEG" ]] || (( width > 1280 || height > 1280 || quality != 85 )); then
        printf 'unsupported_image\n'
        return 1
    fi
    printf 'pass\n'
}

classify_video() {
    local file="$1"
    local use="$2"
    local max_bytes probe brand_signature
    require_media_tools || { printf 'unsupported_video\n'; return 1; }
    case "$use" in
        standalone) max_bytes=$VIDEO_MAX_BYTES ;;
        combined) max_bytes=$COMBINED_VIDEO_MAX_BYTES ;;
        *) printf 'unsupported_video\n'; return 1 ;;
    esac
    if (( $(file_bytes "$file") > max_bytes )); then
        printf 'unsupported_video\n'
        return 1
    fi
    brand_signature="$(od -An -t x1 -j 4 -N 8 "$file" 2>/dev/null | tr -d ' \n')"
    if [[ ! "$brand_signature" =~ ^66747970(69736f6d|69736f32|6d703431|6d703432|61766331|4d345620)$ ]]; then
        printf 'unsupported_video\n'
        return 1
    fi
    if ! probe="$("$FFPROBE_BIN" -v error \
        -show_entries stream=codec_name,codec_type,width,height,r_frame_rate,bit_rate,duration \
        -show_entries format=format_name,duration,bit_rate -of json "$file" 2>/dev/null)"; then
        printf 'unsupported_video\n'
        return 1
    fi
    if ! jq -e '
      (.streams | length) == 1 and
      (.format.format_name | split(",") | index("mp4") != null) and
      .streams[0].codec_type == "video" and
      .streams[0].codec_name == "h264" and
      .streams[0].width <= 1280 and
      .streams[0].height <= 720 and
      ((.streams[0].r_frame_rate | split("/") | (.[0] | tonumber) / (.[1] | tonumber)) <= 24) and
      ((.streams[0].bit_rate // .format.bit_rate | tonumber) <= 2000000) and
      ((.streams[0].duration // .format.duration | tonumber) <= 10)
    ' <<<"$probe" >/dev/null; then
        printf 'unsupported_video\n'
        return 1
    fi
    printf 'pass\n'
}

validate_combined_media_size() {
    local audio_file="$1"
    local video_file="$2"
    if (( $(file_bytes "$audio_file") + $(file_bytes "$video_file") > COMBINED_MEDIA_MAX_BYTES )); then
        printf 'combined_media_too_large\n'
        return 1
    fi
    printf 'pass\n'
}
