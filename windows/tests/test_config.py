from pathlib import Path

from wicam.config import AppConfig, ConnectionInfo


def test_rtsp_url_with_credential():
    c = ConnectionInfo(host="192.168.1.50", port=8554, credential="abc123")
    assert c.rtsp_url() == "rtsp://192.168.1.50:8554/abc123"


def test_rtsp_url_without_credential():
    c = ConnectionInfo(host="10.0.0.2", port=8554, credential="")
    assert c.rtsp_url() == "rtsp://10.0.0.2:8554/"


def test_is_valid():
    assert ConnectionInfo(host="1.2.3.4", port=8554).is_valid()
    assert not ConnectionInfo(host="", port=8554).is_valid()
    assert not ConnectionInfo(host="1.2.3.4", port=0).is_valid()


def test_from_wicam_uri_full():
    uri = "wicam://connect?ip=192.168.0.10&port=8554&token=tok123&pin=654321&name=Pixel%207"
    c = ConnectionInfo.from_wicam_uri(uri)
    assert c is not None
    assert c.host == "192.168.0.10"
    assert c.port == 8554
    # token preferred over pin as the path credential
    assert c.credential == "tok123"


def test_from_wicam_uri_pin_only():
    uri = "wicam://connect?ip=192.168.0.10&port=8554&token=&pin=654321&name=Phone"
    c = ConnectionInfo.from_wicam_uri(uri)
    assert c is not None
    assert c.credential == "654321"


def test_from_wicam_uri_rejects_bad_scheme():
    assert ConnectionInfo.from_wicam_uri("http://example.com") is None
    assert ConnectionInfo.from_wicam_uri("wicam://connect?port=8554") is None  # no ip


def test_config_roundtrip(tmp_path: Path):
    path = tmp_path / "config.json"
    cfg = AppConfig()
    cfg.rtsp_transport = "udp"
    cfg.enable_virtual_camera = True
    cfg.last_connection = ConnectionInfo(host="192.168.1.9", port=8554, credential="z")
    cfg.save(path)

    loaded = AppConfig.load(path)
    assert loaded.rtsp_transport == "udp"
    assert loaded.enable_virtual_camera is True
    assert loaded.last_connection.host == "192.168.1.9"
    assert loaded.last_connection.credential == "z"


def test_config_load_missing_returns_defaults(tmp_path: Path):
    loaded = AppConfig.load(tmp_path / "does_not_exist.json")
    assert loaded.rtsp_transport == "tcp"
    assert loaded.auto_reconnect is True
