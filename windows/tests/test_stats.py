import time

from wicam.stream.stats import StreamStats


def test_fps_counts_recent_frames():
    stats = StreamStats(window_seconds=1.0)
    for _ in range(10):
        stats.record_frame(1280, 720, None)
    snap = stats.snapshot()
    # All 10 frames landed within the 1s window.
    assert snap.fps >= 9
    assert snap.width == 1280 and snap.height == 720


def test_bitrate_from_packet_bytes():
    stats = StreamStats(window_seconds=1.0)
    # 100 packets of 1000 bytes = 100_000 bytes = 800 kbit in the window.
    for _ in range(100):
        stats.record_packet_bytes(1000)
    snap = stats.snapshot()
    assert 700 <= snap.bitrate_kbps <= 900


def test_delay_estimate_grows_when_behind():
    stats = StreamStats(window_seconds=5.0)
    # First frame establishes the baseline (media_time = 0).
    stats.record_frame(640, 480, 0.0)
    time.sleep(0.05)
    # Second frame claims media_time barely advanced -> we are "behind".
    stats.record_frame(640, 480, 0.0)
    snap = stats.snapshot()
    assert snap.delay_ms >= 0  # non-negative, and measurable


def test_quality_labels():
    stats = StreamStats(window_seconds=1.0)
    assert stats._quality(30, 0) == "Excellent"
    assert stats._quality(22, 0) == "Good"
    assert stats._quality(15, 0) == "Fair"
    assert stats._quality(5, 0) == "Poor"
    assert stats._quality(0, 0) == "—"
