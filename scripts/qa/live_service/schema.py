from __future__ import annotations

import re
from typing import Annotated, ClassVar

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
DRINK_NAME = re.compile(r"^[\u3400-\u4DBF\u4E00-\u9FFF]{3,9}水$")
SENTENCE_TERMINATORS = frozenset(".。！？!?")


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
    camera_seconds: Annotated[int, Field(ge=0, le=3)]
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
        if any(pattern.search(value) for pattern in FORBIDDEN_PROMPT_PATTERNS):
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
    reply: Annotated[str, Field(min_length=1, max_length=80)]
    mood: str
    end: bool
    drink_name: str | None
    speak: bool
    next_input: NextInput | None

    @field_validator("reply")
    @classmethod
    def valid_reply(cls, value: str) -> str:
        if not value.strip() or "\r" in value or "\n" in value:
            raise PydanticCustomError("reply_text", "reply_text")
        terminators = [
            index
            for index, character in enumerate(value)
            if character in SENTENCE_TERMINATORS
        ]
        if len(terminators) > 1 or (terminators and terminators[0] != len(value) - 1):
            raise PydanticCustomError("reply_sentences", "reply_sentences")
        return value

    @field_validator("drink_name")
    @classmethod
    def valid_drink_name(cls, value: str | None) -> str | None:
        if value is not None and not DRINK_NAME.fullmatch(value):
            raise PydanticCustomError("drink_name", "drink_name")
        return value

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

    @model_validator(mode="after")
    def valid_turn_state(self) -> TurnResult:
        if self.end:
            if self.next_input is not None or self.drink_name is None:
                raise PydanticCustomError("terminal_turn", "terminal_turn")
        elif self.next_input is None:
            raise PydanticCustomError("nonterminal_turn", "nonterminal_turn")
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


RESULT_MODELS: dict[ResultKind, type[StrictModel] | None] = {
    ResultKind.TURN: TurnResult,
    ResultKind.PERCEPTION: PerceptionResult,
    ResultKind.WAV: None,
}


def parse_json_value(content: bytes | str) -> JsonValue:
    return JSON_VALUE.validate_json(content)


def classify_json_response(content: bytes, result_kind: ResultKind) -> Classification:
    try:
        outer = parse_json_value(content)
        if not isinstance(outer, dict):
            return Classification.MALFORMED_JSON
        envelope = ProviderEnvelope.model_validate(outer)
        inner = parse_json_value(envelope.choices[0].message.content)
        if not isinstance(inner, dict):
            return Classification.MALFORMED_JSON
    except ValidationError:
        return Classification.MALFORMED_JSON
    try:
        validator = RESULT_MODELS[result_kind]
        if validator is None:
            return Classification.SCHEMA_INVALID
        _ = validator.model_validate(inner)
    except ValidationError:
        return Classification.SCHEMA_INVALID
    return Classification.PASS
