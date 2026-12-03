package com.wicam.app.codec

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer

/**
 * Hardware-accelerated H.264 encoder built on [MediaCodec] in byte-buffer mode.
 *
 * Frames arrive as CameraX [ImageProxy] (YUV_420_888). They are copied — with
 * correct row/pixel-stride handling — into the encoder's input [Image] (also
 * YUV_420_888 via COLOR_FormatYUV420Flexible), encoded on the device's hardware
 * encoder, and emitted as Annex-B access units through [listener].
 *
 * Why byte-buffer (not a GLES input Surface): it is deterministic and does not
 * depend on a GL render path, at the cost of a CPU YUV copy. This is well within
 * budget for 720p/1080p30; 1080p60 is validated before being offered.
 *
 * Constrained Baseline profile is forced so the stream has **no B-frames**,
 * which keeps PTS == DTS and makes the RTP 90 kHz timestamp mapping correct.
 */
class H264Encoder(
    private val config: EncoderConfig,
    private val listener: Listener,
) {
    private val tag = "H264Encoder"

    interface Listener {
        /** Codec config (SPS/PPS), Annex-B, emitted once after start. */
        fun onCodecConfig(data: ByteArray, offset: Int, length: Int)
        /** One encoded access unit, Annex-B. */
        fun onEncodedFrame(data: ByteArray, offset: Int, length: Int, presentationTimeUs: Long, keyFrame: Boolean)
    }

    private var codec: MediaCodec? = null
    private val bufferInfo = MediaCodec.BufferInfo()
    @Volatile private var running = false

    private fun buildFormat(includeProfile: Boolean): MediaFormat =
        MediaFormat.createVideoFormat(MIME, config.width, config.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, config.bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, config.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, config.iFrameIntervalSec)
            setInteger(
                MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
            )
            if (includeProfile) {
                // Constrained Baseline => no B-frames, broad decoder compatibility.
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Request low-latency encoding where the device supports it.
                setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                setInteger(MediaFormat.KEY_LATENCY, 1)
            }
        }

    fun start() {
        val mc = try {
            MediaCodec.createEncoderByType(MIME).also {
                it.configure(buildFormat(includeProfile = true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        } catch (e: Exception) {
            // Some encoders reject an explicit profile; retry with a fresh codec
            // and a profile-less format (avoids MediaFormat.removeKey, API 29+).
            Log.w(tag, "configure with profile failed, retrying without profile", e)
            MediaCodec.createEncoderByType(MIME).also {
                it.configure(buildFormat(includeProfile = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        }
        mc.start()
        codec = mc
        running = true
        Log.i(tag, "encoder started ${config.width}x${config.height}@${config.fps} ${config.bitrateBps}bps")
    }

    /**
     * Encodes one camera frame. Must be called from a single thread (the CameraX
     * analysis executor). The [proxy] is NOT closed here — the caller owns it.
     */
    fun encode(proxy: ImageProxy, presentationTimeUs: Long) {
        val mc = codec ?: return
        if (!running) return
        try {
            val inIndex = mc.dequeueInputBuffer(INPUT_TIMEOUT_US)
            if (inIndex >= 0) {
                val inputImage = mc.getInputImage(inIndex)
                if (inputImage != null) {
                    copyYuv420(proxy, inputImage, config.width, config.height)
                }
                val size = config.width * config.height * 3 / 2
                mc.queueInputBuffer(inIndex, 0, size, presentationTimeUs, 0)
            }
            drainOutputs(mc)
        } catch (e: IllegalStateException) {
            Log.w(tag, "encode failed (codec state)", e)
        }
    }

    private fun drainOutputs(mc: MediaCodec) {
        while (true) {
            val outIndex = mc.dequeueOutputBuffer(bufferInfo, 0)
            if (outIndex < 0) break
            val outBuf = mc.getOutputBuffer(outIndex)
            if (outBuf != null && bufferInfo.size > 0) {
                val bytes = ByteArray(bufferInfo.size)
                outBuf.position(bufferInfo.offset)
                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                outBuf.get(bytes)

                val isConfig = bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                val isKey = bufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                if (isConfig) {
                    listener.onCodecConfig(bytes, 0, bytes.size)
                } else {
                    listener.onEncodedFrame(bytes, 0, bytes.size, bufferInfo.presentationTimeUs, isKey)
                }
            }
            mc.releaseOutputBuffer(outIndex, false)
            if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
    }

    /** Forces the next frame to be an IDR key frame (used when a client connects). */
    fun requestKeyFrame() {
        val mc = codec ?: return
        try {
            val params = android.os.Bundle()
            params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            mc.setParameters(params)
        } catch (e: Exception) {
            Log.w(tag, "requestKeyFrame failed", e)
        }
    }

    /** Changes the target bitrate at runtime (used for adaptive quality). */
    fun setBitrate(bitrateBps: Int) {
        val mc = codec ?: return
        try {
            val params = android.os.Bundle()
            params.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrateBps)
            mc.setParameters(params)
        } catch (e: Exception) {
            Log.w(tag, "setBitrate failed", e)
        }
    }

    fun stop() {
        running = false
        val mc = codec
        codec = null
        try { mc?.stop() } catch (_: Exception) {}
        try { mc?.release() } catch (_: Exception) {}
        Log.i(tag, "encoder stopped")
    }

    companion object {
        const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        private const val INPUT_TIMEOUT_US = 10_000L

        /**
         * Copies a YUV_420_888 [ImageProxy] into the encoder's input [Image],
         * handling arbitrary row/pixel strides on both sides. Output layout is
         * whatever the encoder's flexible YUV plane strides require.
         */
        fun copyYuv420(src: ImageProxy, dst: Image, width: Int, height: Int) {
            val srcPlanes = src.planes
            val dstPlanes = dst.planes
            for (p in 0 until 3) {
                val planeWidth = if (p == 0) width else width / 2
                val planeHeight = if (p == 0) height else height / 2
                copyPlane(
                    srcBuffer = srcPlanes[p].buffer,
                    srcRowStride = srcPlanes[p].rowStride,
                    srcPixelStride = srcPlanes[p].pixelStride,
                    dstBuffer = dstPlanes[p].buffer,
                    dstRowStride = dstPlanes[p].rowStride,
                    dstPixelStride = dstPlanes[p].pixelStride,
                    width = planeWidth,
                    height = planeHeight,
                )
            }
        }

        private fun copyPlane(
            srcBuffer: ByteBuffer,
            srcRowStride: Int,
            srcPixelStride: Int,
            dstBuffer: ByteBuffer,
            dstRowStride: Int,
            dstPixelStride: Int,
            width: Int,
            height: Int,
        ) {
            srcBuffer.rewind()
            dstBuffer.rewind()
            // Fast path: both tightly packed with pixelStride 1.
            if (srcPixelStride == 1 && dstPixelStride == 1 && srcRowStride == width && dstRowStride == width) {
                val rowBytes = width * height
                val tmp = ByteArray(rowBytes)
                val remaining = minOf(srcBuffer.remaining(), rowBytes)
                srcBuffer.get(tmp, 0, remaining)
                dstBuffer.put(tmp, 0, minOf(remaining, dstBuffer.remaining()))
                return
            }
            val rowTmp = ByteArray(width)
            for (row in 0 until height) {
                val srcPos = row * srcRowStride
                val dstPos = row * dstRowStride
                if (srcPixelStride == 1) {
                    srcBuffer.position(srcPos)
                    val n = minOf(width, srcBuffer.remaining())
                    srcBuffer.get(rowTmp, 0, n)
                } else {
                    for (col in 0 until width) {
                        val sp = srcPos + col * srcPixelStride
                        rowTmp[col] = if (sp < srcBuffer.limit()) srcBuffer.get(sp) else 0
                    }
                }
                if (dstPixelStride == 1) {
                    dstBuffer.position(dstPos)
                    dstBuffer.put(rowTmp, 0, minOf(width, dstBuffer.remaining()))
                } else {
                    for (col in 0 until width) {
                        val dp = dstPos + col * dstPixelStride
                        if (dp < dstBuffer.limit()) dstBuffer.put(dp, rowTmp[col])
                    }
                }
            }
        }
    }
}
