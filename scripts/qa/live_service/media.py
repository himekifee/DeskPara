from __future__ import annotations

import subprocess
from pathlib import Path
from typing import ClassVar, Final

from pydantic import BaseModel, ConfigDict, ValidationError

from .models import Classification
from .vectors import compact_json, read_json_object

AUDIO_MAX_BYTES: Final = 512 * 1024
IMAGE_MAX_BYTES: Final = 1536 * 1024
VIDEO_MAX_BYTES: Final = 4 * 1024 * 1024
COMBINED_VIDEO_MAX_BYTES: Final = 3584 * 1024
COMBINED_MEDIA_MAX_BYTES: Final = 4 * 1024 * 1024
JSON_MAX_BYTES: Final = 6 * 1024 * 1024
RESPONSE_MAX_BYTES: Final = 6 * 1024 * 1024
FFPROBE: Final = "/usr/bin/ffprobe"
IDENTIFY: Final = "/usr/bin/identify"
TOOL_ENV: Final = {
    "HOME": "/nonexistent",
    "LANG": "C.UTF-8",
    "LC_ALL": "C.UTF-8",
    "PATH": "/usr/bin:/bin",
}


class ProbeModel(BaseModel):
    model_config: ClassVar[ConfigDict] = ConfigDict(
        strict=True, frozen=True, extra="ignore"
    )


class ProbeStream(ProbeModel):
    codec_name: str
    codec_type: str
    sample_fmt: str | None = None
    sample_rate: str | None = None
    channels: int | None = None
    width: int | None = None
    height: int | None = None
    r_frame_rate: str | None = None
    bit_rate: str | None = None
    duration: str | None = None


class ProbeFormat(ProbeModel):
    format_name: str
    duration: str | None = None
    bit_rate: str | None = None


class ProbeOutput(ProbeModel):
    streams: list[ProbeStream]
    format: ProbeFormat


def run_tool(arguments: tuple[str, ...]) -> subprocess.CompletedProcess[bytes]:
    return subprocess.run(
        arguments,
        check=False,
        capture_output=True,
        timeout=10,
        env=TOOL_ENV,
    )


def media_tools_supported() -> bool:
    ffprobe = run_tool((FFPROBE, "-version"))
    if ffprobe.returncode != 0 or not ffprobe.stdout.startswith(
        b"ffprobe version n8.1.2 "
    ):
        return False
    identify = run_tool((IDENTIFY, "-version"))
    return identify.returncode == 0 and identify.stdout.startswith(
        b"Version: ImageMagick 7.1.2-27 "
    )


def probe_json(arguments: tuple[str, ...]) -> ProbeOutput | None:
    result = run_tool(arguments)
    if result.returncode != 0:
        return None
    try:
        return ProbeOutput.model_validate_json(result.stdout)
    except ValidationError:
        return None


def classify_audio(path: Path) -> bool:
    if not media_tools_supported() or path.stat().st_size > AUDIO_MAX_BYTES:
        return False
    signature = path.read_bytes()[:12]
    if len(signature) != 12 or signature[:4] != b"RIFF" or signature[8:] != b"WAVE":
        return False
    probe = probe_json(
        (
            FFPROBE,
            "-v",
            "error",
            "-show_entries",
            "stream=codec_name,codec_type,sample_fmt,sample_rate,channels",
            "-show_entries",
            "format=format_name",
            "-of",
            "json",
            str(path),
        )
    )
    if probe is None or len(probe.streams) != 1:
        return False
    stream = probe.streams[0]
    return (
        probe.format.format_name == "wav"
        and stream.codec_type == "audio"
        and stream.codec_name == "pcm_s16le"
        and stream.sample_fmt == "s16"
        and stream.sample_rate == "16000"
        and stream.channels == 1
    )


def classify_image(path: Path) -> bool:
    if not media_tools_supported() or path.stat().st_size > IMAGE_MAX_BYTES:
        return False
    result = run_tool((IDENTIFY, "-format", "%m %w %h %Q", str(path)))
    if result.returncode != 0:
        return False
    fields = result.stdout.decode("ascii").split()
    if len(fields) != 4:
        return False
    image_format, width, height, quality = fields
    return (
        image_format == "JPEG"
        and int(width) <= 1280
        and int(height) <= 1280
        and int(quality) == 85
    )


def rate_value(rate: str) -> float:
    numerator, denominator = rate.split("/", maxsplit=1)
    return int(numerator) / int(denominator)


def classify_video(path: Path, combined: bool) -> bool:
    max_bytes = COMBINED_VIDEO_MAX_BYTES if combined else VIDEO_MAX_BYTES
    if not media_tools_supported() or path.stat().st_size > max_bytes:
        return False
    signature = path.read_bytes()[4:12]
    if signature[:4] != b"ftyp" or signature[4:] not in {
        b"isom",
        b"iso2",
        b"mp41",
        b"mp42",
        b"avc1",
        b"M4V ",
    }:
        return False
    probe = probe_json(
        (
            FFPROBE,
            "-v",
            "error",
            "-show_entries",
            "stream=codec_name,codec_type,width,height,r_frame_rate,bit_rate,duration",
            "-show_entries",
            "format=format_name,duration,bit_rate",
            "-of",
            "json",
            str(path),
        )
    )
    if probe is None or len(probe.streams) != 1:
        return False
    stream = probe.streams[0]
    bit_rate = stream.bit_rate or probe.format.bit_rate
    duration = stream.duration or probe.format.duration
    required = (
        stream.width,
        stream.height,
        stream.r_frame_rate,
        bit_rate,
        duration,
    )
    if any(value is None for value in required):
        return False
    return (
        "mp4" in probe.format.format_name.split(",")
        and stream.codec_type == "video"
        and stream.codec_name == "h264"
        and stream.width is not None
        and stream.width <= 1280
        and stream.height is not None
        and stream.height <= 720
        and stream.r_frame_rate is not None
        and rate_value(stream.r_frame_rate) <= 24
        and bit_rate is not None
        and int(bit_rate) <= 2_000_000
        and duration is not None
        and float(duration) <= 10
    )


def validate_compact_json(path: Path) -> bool:
    content = path.read_bytes()
    if len(content) > JSON_MAX_BYTES:
        return False
    try:
        value = read_json_object(path)
    except ValidationError:
        return False
    return content == compact_json(value)


def classify_wav_response(content: bytes) -> Classification:
    if not content:
        return Classification.EMPTY_WAV
    result = subprocess.run(
        (
            FFPROBE,
            "-v",
            "error",
            "-show_entries",
            "format=format_name",
            "-of",
            "default=nw=1:nk=1",
            "pipe:0",
        ),
        input=content,
        check=False,
        capture_output=True,
        timeout=10,
        env=TOOL_ENV,
    )
    if result.returncode != 0 or result.stdout.strip() != b"wav":
        return Classification.MALFORMED_WAV
    return Classification.PASS
