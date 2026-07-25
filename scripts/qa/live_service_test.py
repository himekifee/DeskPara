from __future__ import annotations

import json
import unittest

from scripts.qa.live_service.http_probe import header_value, same_origin
from scripts.qa.live_service.models import (
    Classification,
    HttpResponse,
    ResultKind,
)
from scripts.qa.live_service.schema import classify_json_response


class HttpPolicyTest(unittest.TestCase):
    def test_same_origin_when_redirect_uses_relative_path(self) -> None:
        # Given
        source = "https://service.example/v1/turn"

        # When
        matches = same_origin(source, "/v1/retry")

        # Then
        self.assertTrue(matches)

    def test_cross_origin_when_redirect_changes_port(self) -> None:
        # Given
        source = "http://127.0.0.1:8080/v1/turn"

        # When
        matches = same_origin(source, "http://127.0.0.1:8081/v1/turn")

        # Then
        self.assertFalse(matches)

    def test_last_header_when_response_repeats_name(self) -> None:
        # Given
        response = HttpResponse(
            200,
            (("Content-Type", "text/plain"), ("content-type", "application/json")),
            b"",
        )

        # When
        content_type = header_value(response, "Content-Type")

        # Then
        self.assertEqual(content_type, "application/json")

    def test_missing_header_when_only_final_response_is_available(self) -> None:
        # Given
        response = HttpResponse(200, (("Content-Type", "application/json"),), b"")

        # When
        retry_after = header_value(response, "Retry-After")

        # Then
        self.assertIsNone(retry_after)


class SchemaClassificationTest(unittest.TestCase):
    def test_pass_when_perception_envelope_contains_free_text(self) -> None:
        # Given
        envelope = {
            "choices": [
                {"message": {"content": "用户完成了动作，画面证据清晰。"}}
            ]
        }

        # When
        classification = classify_json_response(
            json.dumps(envelope, separators=(",", ":")).encode(),
            ResultKind.PERCEPTION,
        )

        # Then
        self.assertIs(classification, Classification.PASS)

    def test_pass_when_turn_envelope_matches_contract(self) -> None:
        # Given
        turn = {
            "reply": "Ready",
            "mood": "neutral",
            "end": False,
            "speak": True,
            "ear_action": None,
            "magic_audio": None,
            "next_input": {
                "mic_seconds": 1,
                "camera": "off",
                "camera_seconds": 0,
                "prompt": "Continue",
            },
        }
        envelope = {
            "choices": [
                {"message": {"content": json.dumps(turn, separators=(",", ":"))}}
            ]
        }

        # When
        classification = classify_json_response(
            json.dumps(envelope, separators=(",", ":")).encode(), ResultKind.TURN
        )

        # Then
        self.assertIs(classification, Classification.PASS)

    def test_schema_invalid_when_turn_contains_extra_field(self) -> None:
        # Given
        turn = {
            "reply": "Ready",
            "mood": "neutral",
            "end": True,
            "speak": True,
            "ear_action": None,
            "magic_audio": None,
            "next_input": None,
            "extra": True,
        }
        envelope = {
            "choices": [
                {"message": {"content": json.dumps(turn, separators=(",", ":"))}}
            ]
        }

        # When
        classification = classify_json_response(
            json.dumps(envelope, separators=(",", ":")).encode(), ResultKind.TURN
        )

        # Then
        self.assertIs(classification, Classification.SCHEMA_INVALID)


if __name__ == "__main__":
    _ = unittest.main()
