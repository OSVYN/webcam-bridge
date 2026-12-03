package com.wicam.app.codec

/**
 * Immutable encoder parameters derived from a [StreamQuality] (plus any runtime
 * bitrate override).
 */
data class EncoderConfig(
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateBps: Int,
    val iFrameIntervalSec: Int = 2,
) {
    companion object {
        fun from(quality: StreamQuality, bitrateOverrideBps: Int? = null): EncoderConfig =
            EncoderConfig(
                width = quality.width,
                height = quality.height,
                fps = quality.fps,
                bitrateBps = bitrateOverrideBps ?: quality.defaultBitrateBps,
            )
    }
}
