package com.wicam.app.stream

import com.wicam.app.camera.CameraController
import com.wicam.app.codec.StreamQuality

/** Single source of truth for the UI, published by the streaming service. */
data class WiCamState(
    val serviceReady: Boolean = false,
    val streaming: Boolean = false,
    val quality: StreamQuality = StreamQuality.DEFAULT,
    val useFrontCamera: Boolean = false,
    val ipAddress: String? = null,
    val port: Int = 8554,
    val clientCount: Int = 0,
    val measuredFps: Int = 0,
    val bitrateKbps: Int = 0,
    val torchOn: Boolean = false,
    val exposureIndex: Int = 0,
    val autoFocus: Boolean = true,
    val manualFocusDiopters: Float = 0f,
    val capabilities: CameraController.Capabilities = CameraController.Capabilities(),
    val pairingEnabled: Boolean = true,
    val pin: String = "",
    val token: String = "",
) {
    /** The rtsp:// URL clients use (includes the token path when pairing is on). */
    val rtspUrl: String?
        get() = ipAddress?.let { ip ->
            if (pairingEnabled && token.isNotEmpty()) "rtsp://$ip:$port/$token"
            else "rtsp://$ip:$port/"
        }
}
