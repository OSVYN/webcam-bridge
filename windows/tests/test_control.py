"""Tests the desktop control client against a fake phone control server that
implements the same line protocol as the Android ControlServer."""
import socket
import threading

import pytest

from wicam.stream import control


class FakePhoneControlServer:
    def __init__(self):
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.sock.bind(("127.0.0.1", 0))
        self.sock.listen(1)
        self.port = self.sock.getsockname()[1]
        self.received: list[str] = []
        self._thread = threading.Thread(target=self._serve, daemon=True)
        self._running = True

    def start(self):
        self._thread.start()

    def _serve(self):
        while self._running:
            try:
                conn, _ = self.sock.accept()
            except OSError:
                break
            with conn:
                data = conn.recv(256).decode("utf-8").strip()
                self.received.append(data)
                conn.sendall((self._reply(data) + "\n").encode("utf-8"))

    @staticmethod
    def _reply(line: str) -> str:
        parts = line.split(" ")
        if parts[:1] != ["WICAM"]:
            return "ERR bad_prefix"
        cmd = parts[1].upper() if len(parts) > 1 else ""
        if cmd == "PING":
            return "PONG"
        if cmd == "QUALITY":
            known = {"480p30", "720p30", "1080p30", "1080p60"}
            return "OK" if (len(parts) > 2 and parts[2] in known) else "ERR unknown_quality"
        if cmd == "BITRATE":
            return "OK" if (len(parts) > 2 and parts[2].isdigit()) else "ERR bad_bitrate"
        return "ERR unknown_command"

    def stop(self):
        self._running = False
        self.sock.close()


@pytest.fixture
def phone():
    server = FakePhoneControlServer()
    server.start()
    yield server
    server.stop()


def test_ping(phone):
    assert control.ping("127.0.0.1", phone.port) is True


def test_set_quality_ok(phone):
    ok, resp = control.set_quality("127.0.0.1", phone.port, "720p30")
    assert ok is True
    assert resp == "OK"
    assert phone.received[-1] == "WICAM QUALITY 720p30"


def test_set_quality_unknown(phone):
    ok, resp = control.set_quality("127.0.0.1", phone.port, "999p99")
    assert ok is False
    assert "unknown_quality" in resp


def test_set_bitrate(phone):
    ok, resp = control.set_bitrate("127.0.0.1", phone.port, 4000)
    assert ok is True
    assert phone.received[-1] == "WICAM BITRATE 4000"


def test_connection_refused_is_graceful():
    # Nothing listening on this port -> returns (False, message), no exception.
    ok, resp = control.set_quality("127.0.0.1", 1, "720p30")
    assert ok is False
    assert resp  # non-empty error message
