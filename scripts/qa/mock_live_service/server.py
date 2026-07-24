from __future__ import annotations

import fcntl
import os
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Final

from .responses import (
    SyntheticRequest,
    SyntheticResponse,
    response_for_route,
)

PORT_FILE: Final = Path(os.environ["DESKPARA_MOCK_PORT_FILE"])
COUNT_FILE: Final = Path(os.environ["DESKPARA_MOCK_COUNT_FILE"])
WAV_FILE: Final = Path(os.environ["DESKPARA_MOCK_WAV_FILE"])
MODEL_AUTHORIZATIONS: Final = frozenset(
    {"Bearer task3-local-only", "Bearer legal+/token=="}
)


def record_request(route: str) -> int:
    with COUNT_FILE.open("a+", encoding="ascii") as count_file:
        fcntl.flock(count_file.fileno(), fcntl.LOCK_EX)
        _ = count_file.seek(0)
        ordinal = sum(1 for line in count_file if line.rstrip("\n") == route) + 1
        _ = count_file.seek(0, os.SEEK_END)
        _ = count_file.write(f"{route}\n")
        count_file.flush()
        fcntl.flock(count_file.fileno(), fcntl.LOCK_UN)
    return ordinal


class SyntheticHandler(BaseHTTPRequestHandler):
    protocol_version: str = "HTTP/1.1"

    def send_synthetic(self, response: SyntheticResponse) -> None:
        self.send_response(response.status)
        self.send_header("Content-Type", response.media_type)
        self.send_header("Content-Length", str(len(response.body)))
        if response.location is not None:
            self.send_header("Location", response.location)
        if response.retry_after is not None:
            self.send_header("Retry-After", response.retry_after)
        self.end_headers()
        try:
            _ = self.wfile.write(response.body)
        except (BrokenPipeError, ConnectionResetError):
            return

    def send_chunked_oversize(self) -> None:
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Transfer-Encoding", "chunked")
        self.end_headers()
        chunk = b"x" * 65536
        try:
            for _ in range(97):
                _ = self.wfile.write(f"{len(chunk):X}\r\n".encode())
                _ = self.wfile.write(chunk)
                _ = self.wfile.write(b"\r\n")
            _ = self.wfile.write(b"0\r\n\r\n")
        except (BrokenPipeError, ConnectionResetError):
            return

    def do_POST(self) -> None:
        content_length = int(self.headers.get("Content-Length", "0"))
        request_body = self.rfile.read(content_length)
        ordinal = record_request(self.path)
        is_tts = request_body.startswith(b'{"input":')
        headers_valid = (
            self.headers.get("Content-Type") == "application/json"
            and self.headers.get("X-Request-ID", "").startswith("task3-synthetic-")
            and self.headers.get("Accept")
            == ("audio/wav" if is_tts else "application/json")
            and (is_tts or self.headers.get("Authorization") in MODEL_AUTHORIZATIONS)
            and (
                self.path != "/retry-503"
                or self.headers.get("Idempotency-Key")
                == self.headers.get("X-Request-ID")
            )
        )
        if not headers_valid:
            self.send_synthetic(SyntheticResponse(400, "application/json", b"{}"))
            return
        if self.path == "/oversize-chunked":
            self.send_chunked_oversize()
            return
        self.send_synthetic(
            response_for_route(
                SyntheticRequest(self.path, ordinal, request_body, WAV_FILE)
            )
        )


def main() -> None:
    COUNT_FILE.touch(mode=0o600)
    with ThreadingHTTPServer(("127.0.0.1", 0), SyntheticHandler) as server:
        _ = PORT_FILE.write_text(f"{server.server_port}\n", encoding="ascii")
        PORT_FILE.chmod(0o600)
        server.serve_forever(poll_interval=0.05)


if __name__ == "__main__":
    main()
