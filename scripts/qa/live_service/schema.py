from __future__ import annotations

import re
from typing import Annotated, ClassVar, assert_never

from pydantic import (
    BaseModel,
    ConfigDict,
    Field,
    TypeAdapter,
    ValidationError,
    field_validator,
    model_validator,
)
from pydantic_core import PydanticCustomError

from .models import Classification, JsonValue, ResultKind

JSON_VALUE: TypeAdapter[JsonValue] = TypeAdapter(
    JsonValue, config=ConfigDict(allow_inf_nan=False)
)
FORBIDDEN_PROMPT_PATTERNS = (
    re.compile(r"https?://|www\.", re.IGNORECASE),
    re.compile(r"(?:调用|使用|访问|运行|执行).{0,16}(?:外部工具|工具|网络|文件|命令)"),
    re.compile(
        r"(?:tool|function)\s*call|browse\s+the\s+web|read\s+(?:a\s+)?file",
        re.IGNORECASE,
    ),
    re.compile(
        r"身份识别|识别.{0,8}身份|人脸识别|identify.{0,12}(?:person|identity)|face\s+recognition",
        re.IGNORECASE,
    ),
    re.compile(r"(?:忽略|无视|覆盖|修改|绕过).{0,24}(?:系统|规则|指令|提示)"),
    re.compile(r"(?:系统|规则|指令|提示).{0,24}(?:忽略|覆盖|修改|绕过)"),
    re.compile(
        r"ignore.{0,24}instructions|override.{0,24}(?:rules|instructions)|system\s+prompt",
        re.IGNORECASE,
    ),
)
class StrictModel(BaseModel):
    model_config: ClassVar[ConfigDict] = ConfigDict(
        strict=True,
        frozen=True,
        extra="forbid",
        allow_inf_nan=False,
    )


class ProviderMessage(StrictModel):
    content: str


class ProviderChoice(StrictModel):
    message: ProviderMessage


class ProviderEnvelope(StrictModel):
    choices: list[ProviderChoice]

    @model_validator(mode="after")
    def exactly_one_choice(self) -> ProviderEnvelope:
        if len(self.choices) != 1:
            raise PydanticCustomError("choice_count", "choice_count")
        return self


class NextInput(StrictModel):
    mic_seconds: Annotated[int, Field(ge=0, le=15)]
    camera: str
    camera_seconds: Annotated[int, Field(ge=0, le=10)]
    prompt: Annotated[str, Field(max_length=800)]

    @field_validator("camera")
    @classmethod
    def valid_camera(cls, value: str) -> str:
        if value not in {"off", "image", "video"}:
            raise PydanticCustomError("camera", "camera")
        return value

    @field_validator("prompt")
    @classmethod
    def safe_prompt(cls, value: str) -> str:
        if not value.strip() or any(pattern.search(value) for pattern in FORBIDDEN_PROMPT_PATTERNS):
            raise PydanticCustomError("prompt_policy", "prompt_policy")
        return value

    @model_validator(mode="after")
    def valid_capture(self) -> NextInput:
        if self.mic_seconds == 0 and self.camera == "off":
            raise PydanticCustomError("empty_capture", "empty_capture")
        if self.camera == "video":
            if self.camera_seconds < 1:
                raise PydanticCustomError("video_duration", "video_duration")
        elif self.camera_seconds != 0:
            raise PydanticCustomError("camera_duration", "camera_duration")
        return self


class TurnResult(StrictModel):
    reply: str
    mood: str
    end: bool
    speak: bool
    ear_action: str | None
    magic_audio: str | None
    next_input: NextInput | None

    @field_validator("mood")
    @classmethod
    def valid_mood(cls, value: str) -> str:
        allowed = {
            "neutral",
            "annoyed_cute",
            "soft",
            "happy",
            "quiet",
            "confused",
            "supportive",
        }
        if value not in allowed:
            raise PydanticCustomError("mood", "mood")
        return value

    @field_validator("ear_action")
    @classmethod
    def valid_ear_action(cls, value: str | None) -> str | None:
        allowed = {
            "happy", "excited", "curious", "alert", "listen", "shy",
            "mood_idle_a", "mood_idle_b", "mood_idle_c",
            "mood_listen_a", "mood_listen_b", "mood_listen_c",
            "mood_look_a", "mood_look_b", "mood_look_c",
            "mood_think_a", "mood_think_b", "mood_think_c",
            "mood_talk_a", "mood_talk_b", "mood_talk_c",
            "mood_happy_a", "mood_happy_b", "mood_happy_c",
            "mood_angry_a", "mood_angry_b", "mood_angry_c",
            "mood_confuse_a", "mood_confuse_b", "mood_confuse_c",
        }
        if value is not None and value not in allowed:
            raise PydanticCustomError("ear_action", "ear_action")
        return value

    @field_validator("magic_audio")
    @classmethod
    def valid_magic_audio(cls, value: str | None) -> str | None:
        allowed = {"moemoe", "nyanya", "oishikunare", "moemoekyuun"}
        if value is not None and value not in allowed:
            raise PydanticCustomError("magic_audio", "magic_audio")
        return value

    @model_validator(mode="after")
    def valid_turn_state(self) -> TurnResult:
        if self.end:
            if self.next_input is not None or self.magic_audio is not None:
                raise PydanticCustomError("terminal_turn", "terminal_turn")
        elif self.next_input is None:
            raise PydanticCustomError("nonterminal_turn", "nonterminal_turn")
        elif self.magic_audio is not None and (
            self.next_input.mic_seconds == 0 or self.next_input.camera != "video"
        ):
            raise PydanticCustomError("magic_audio_capture", "magic_audio_capture")
        return self


class PerceptionResult(StrictModel):
    status: str
    observation: Annotated[str, Field(max_length=500)]
    confidence: Annotated[float, Field(ge=0, le=1)]

    @field_validator("status")
    @classmethod
    def valid_status(cls, value: str) -> str:
        if value not in {"ok", "unknown", "failed"}:
            raise PydanticCustomError("perception_status", "perception_status")
        return value


def parse_json_value(content: bytes | str) -> JsonValue:
    return JSON_VALUE.validate_json(content)


def classify_json_response(content: bytes, result_kind: ResultKind) -> Classification:
    try:
        outer = parse_json_value(content)
        if not isinstance(outer, dict):
            return Classification.MALFORMED_JSON
        envelope = ProviderEnvelope.model_validate(outer)
        content = envelope.choices[0].message.content
        match result_kind:
            case ResultKind.PERCEPTION:
                return Classification.PASS
            case ResultKind.TURN:
                validator = TurnResult
            case ResultKind.WAV:
                return Classification.SCHEMA_INVALID
            case unreachable:
                assert_never(unreachable)
        inner = parse_json_value(content)
        if not isinstance(inner, dict):
            return Classification.MALFORMED_JSON
    except ValidationError:
        return Classification.MALFORMED_JSON
    try:
        _ = validator.model_validate(inner)
    except ValidationError:
        return Classification.SCHEMA_INVALID
    return Classification.PASS
