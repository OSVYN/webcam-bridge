"""Integration test for StreamReceiver.

We can't stand up a real RTSP phone here, but `av.open` reads any URL/file, so
we generate a short clip and drive the *actual* receiver pipeline (background
thread, demux, decode, ndarray conversion, stats, state transitions) against it.
This exercises everything except the RTSP socket layer.
"""
import threading
import time

import av
import numpy as np
import pytest

from wicam.stream.receiver import ConnectionState, StreamReceiver


def _make_test_clip(path: str, frames: int = 15, w: int = 320, h: int = 240) -> bool:
    """Writes a short clip. Returns False if no usable encoder is available."""
    for codec in ("mpeg4", "libx264", "h264"):
        try:
            container = av.open(path, mode="w")
            stream = container.add_stream(codec, rate=15)
            stream.width = w
            stream.height = h
            stream.pix_fmt = "yuv420p"
            for i in range(frames):
                img = np.full((h, w, 3), (i * 10 % 255, 80, 160), dtype=np.uint8)
                frame = av.VideoFrame.from_ndarray(img, format="rgb24")
                for packet in stream.encode(frame):
                    container.mux(packet)
            for packet in stream.encode():
                container.mux(packet)
            container.close()
            return True
        except Exception:
            try:
                container.close()
            except Exception:
                pass
            continue
    return False


def test_receiver_decodes_generated_clip(tmp_path):
    clip = str(tmp_path / "clip.mp4")
    if not _make_test_clip(clip):
        pytest.skip("no video encoder available in this PyAV build")

    received = []
    states = []
    done = threading.Event()

    def on_frame(frame: np.ndarray):
        received.append(frame.shape)

    def on_state(state: ConnectionState, msg: str):
        states.append(state)
        if state in (ConnectionState.DISCONNECTED,):
            done.set()

    rx = StreamReceiver(on_frame, on_state, transport="tcp", auto_reconnect=False)
    rx.start(clip)
    done.wait(timeout=10)
    rx.stop()

    assert len(received) > 0, "expected decoded frames"
    # Frames are (H, W, 3) rgb24.
    assert received[0][2] == 3
    assert ConnectionState.CONNECTED in states

    snap = rx.snapshot()
    assert snap.width > 0 and snap.height > 0


def test_av_options_select_transport():
    rx_tcp = StreamReceiver(lambda f: None, lambda s, m: None, transport="tcp")
    assert rx_tcp._av_options()["rtsp_transport"] == "tcp"
    rx_udp = StreamReceiver(lambda f: None, lambda s, m: None, transport="udp")
    assert rx_udp._av_options()["rtsp_transport"] == "udp"
    assert rx_tcp._av_options()["flags"] == "low_delay"
