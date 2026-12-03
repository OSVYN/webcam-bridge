package com.wicam.app.stream

import android.util.Log
import androidx.camera.core.ImageProxy
import com.wicam.app.codec.EncoderConfig
import com.wicam.app.codec.H264Encoder
import com.wicam.app.codec.StreamQuality
import com.wicam.app.stream.rtsp.RtspServer
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates the encode → RTSP pipeline. Camera frames are pushed in via
 * [onCameraFrame]; encoded access units flow to the [RtspServer]. The encoder
 * is created lazily on the first frame so its dimensions exactly match the
 * actual camera output (CameraX resolution is a request, not a guarantee).
 */
class StreamManager {
    private val tag = "StreamManager"

    private var rtspServer: RtspServer? = null
    private var encoder: H264Encoder? = null
    private var quality: StreamQuality = StreamQuality.DEFAULT
    private var bitrateOverride: Int? = null

    @Volatile var streaming: Boolean = false
        private set

    // Monotonic counters sampled by the service for fps/bitrate stats.
    val totalEncodedFrames = AtomicLong(0)
    val totalEncodedBytes = AtomicLong(0)

    private var baseTimestampUs: Long = -1

    var onClientCountChanged: ((Int) -> Unit)? = null

    fun clientCount(): Int = rtspServer?.clientCount() ?: 0

    private val encoderListener = object : H264Encoder.Listener {
        override fun onCodecConfig(data: ByteArray, offset: Int, length: Int) {
            rtspServer?.onConfig(data, offset, length)
        }

        override fun onEncodedFrame(
            data: ByteArray, offset: Int, length: Int, presentationTimeUs: Long, keyFrame: Boolean
        ) {
            totalEncodedFrames.incrementAndGet()
            totalEncodedBytes.addAndGet(length.toLong())
            rtspServer?.onEncodedFrame(data, offset, length, presentationTimeUs)
        }
    }

    fun start(address: String, quality: StreamQuality, credentials: Set<String>?) {
        if (streaming) stop()
        this.quality = quality
        baseTimestampUs = -1
        totalEncodedFrames.set(0)
        totalEncodedBytes.set(0)

        val server = RtspServer(
            address = address,
            credentials = credentials,
            onRequestKeyFrame = { encoder?.requestKeyFrame() },
        )
        server.onClientCountChanged = { count -> onClientCountChanged?.invoke(count) }
        server.start()
        rtspServer = server
        streaming = true
        Log.i(tag, "streaming started @ rtsp://$address:${server.port}")
    }

    /** Feeds one camera frame. Called on the camera analysis thread. */
    fun onCameraFrame(proxy: ImageProxy) {
        if (!streaming) return
        val tsUs = proxy.imageInfo.timestamp / 1000L
        if (baseTimestampUs < 0) baseTimestampUs = tsUs
        val ptsUs = tsUs - baseTimestampUs

        var enc = encoder
        if (enc == null) {
            // Create encoder to match the real frame size.
            val cfg = EncoderConfig(
                width = proxy.width,
                height = proxy.height,
                fps = quality.fps,
                bitrateBps = bitrateOverride ?: quality.defaultBitrateBps,
            )
            enc = H264Encoder(cfg, encoderListener)
            try {
                enc.start()
                encoder = enc
            } catch (e: Exception) {
                Log.e(tag, "encoder start failed", e)
                return
            }
        }
        enc.encode(proxy, ptsUs)
    }

    fun setBitrate(bitrateBps: Int) {
        bitrateOverride = bitrateBps
        encoder?.setBitrate(bitrateBps)
    }

    /**
     * Applies a new quality. Resolution/fps changes require the camera to be
     * rebound by the caller; this tears down the encoder so it is recreated at
     * the new size on the next frame.
     */
    fun applyQuality(quality: StreamQuality) {
        this.quality = quality
        bitrateOverride = null
        encoder?.stop()
        encoder = null
        baseTimestampUs = -1
    }

    fun updateAddress(address: String) {
        rtspServer?.updateAddress(address)
    }

    fun stop() {
        streaming = false
        encoder?.stop()
        encoder = null
        rtspServer?.stop()
        rtspServer = null
    }
}
