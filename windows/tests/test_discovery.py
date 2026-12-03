from wicam.discovery import _decode_txt


def test_decode_txt_bytes():
    props = {b"path": b"/tok123", b"name": b"Pixel"}
    assert _decode_txt(props, "path") == "/tok123"
    assert _decode_txt(props, "name") == "Pixel"


def test_decode_txt_missing_returns_default():
    assert _decode_txt({}, "path", "/") == "/"


def test_decode_txt_handles_non_utf8():
    props = {b"name": b"\xff\xfe"}
    # Should not raise; returns the default on decode error.
    assert _decode_txt(props, "name", "fallback") == "fallback"
