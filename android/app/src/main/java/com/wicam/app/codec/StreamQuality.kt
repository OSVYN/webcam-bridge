package com.wicam.app.codec

/**
 * The streaming presets exposed in the UI. Bitrates are chosen as sensible
 * defaults for local Wi-Fi H.264; they can be overridden at runtime.
 *
 * 1080p60 is *offered* but must be validated against the device's encoder and
 * camera capabilities before use (see CameraController/H264Encoder) — it is
 * never assumed to work.
 */
enum class StreamQuality(
    val label: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val defaultBitrateBps: Int,
) {
    SD_480P_30("480p · 30 fps", 640, 480, 30, 1_500_000),
    HD_720P_30("720p · 30 fps", 1280, 720, 30, 4_000_000),
    FHD_1080P_30("1080p · 30 fps", 1920, 1080, 30, 8_000_000),
    FHD_1080P_60("1080p · 60 fps", 1920, 1080, 60, 12_000_000);

    val requiresHighFrameRate: Boolean get() = fps > 30

    companion object {
        val DEFAULT = HD_720P_30
    }
}
