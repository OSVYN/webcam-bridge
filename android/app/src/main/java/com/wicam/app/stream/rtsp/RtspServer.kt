package com.wicam.app.stream.rtsp

import android.util.Log
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A minimal RTSP server that streams a single live H.264 track to one or more
 * clients (FFmpeg, OBS, VLC, or the WiCam Windows app).
 *
 * Lifecycle:
 *   1. [start] binds the TCP socket and accepts clients.
 *   2. The encoder calls [onConfig] once with the codec-config buffer
 *      (SPS/PPS) and then [onEncodedFrame] for every access unit.
 *   3. Each [RtspSession] negotiates transport and, once PLAYing, receives the
 *      fan-out of encoded frames and sends RTP.
 */
class RtspServer(
    private var address: String,
    val port: Int = DEFAULT_PORT,
    /** Accepted path credentials (token and/or PIN). null disables path auth. */
    private var credentials: Set<String>? = null,
    private val onRequestKeyFrame: () -> Unit = {},
) {
    private val tag = "RtspServer"
    private val sessions = CopyOnWriteArrayList<RtspSession>()
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null

    @Volatile private var sps: ByteArray? = null
    @Volatile private var pps: ByteArray? = null

    /** Invoked whenever the number of connected clients changes. */
    var onClientCountChanged: ((Int) -> Unit)? = null

    /** Context handed to each session so it can read server state without a back-reference cycle. */
    interface Context {
        val sps: ByteArray?
        val pps: ByteArray?
        val serverAddress: String
        val requiredCredentials: Set<String>?
        fun requestKeyFrame()
        fun onSessionClosed(session: RtspSession)
    }

    private val context = object : Context {
        override val sps: ByteArray? get() = this@RtspServer.sps
        override val pps: ByteArray? get() = this@RtspServer.pps
        override val serverAddress: String get() = this@RtspServer.address
        override val requiredCredentials: Set<String>? get() = this@RtspServer.credentials
        override fun requestKeyFrame() = onRequestKeyFrame()
        override fun onSessionClosed(session: RtspSession) {
            sessions.remove(session)
            onClientCountChanged?.invoke(clientCount())
        }
    }

    fun updateAddress(newAddress: String) { address = newAddress }
    fun updateCredentials(newCredentials: Set<String>?) { credentials = newCredentials }

    fun clientCount(): Int = sessions.count { it.isPlaying }

    fun start() {
        if (running.getAndSet(true)) return
        val ss = ServerSocket(port)
        ss.reuseAddress = true
        serverSocket = ss
        acceptThread = Thread({
            Log.i(tag, "RTSP server listening on rtsp://$address:$port")
            while (running.get()) {
                try {
                    val client = ss.accept()
                    client.tcpNoDelay = true // critical for low latency over TCP
                    val session = RtspSession(client, context)
                    sessions.add(session)
                    session.start()
                    onClientCountChanged?.invoke(clientCount())
                } catch (e: SocketException) {
                    if (running.get()) Log.w(tag, "accept error", e)
                } catch (e: Exception) {
                    Log.w(tag, "accept error", e)
                }
            }
        }, "rtsp-accept").apply { isDaemon = true }
        acceptThread?.start()
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        for (s in sessions) s.close()
        sessions.clear()
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        sps = null
        pps = null
        Log.i(tag, "RTSP server stopped")
    }

    /** Called once by the encoder with the codec-config (SPS/PPS) buffer in Annex-B. */
    fun onConfig(configAnnexB: ByteArray, offset: Int, length: Int) {
        val nals = RtpH264Packetizer.splitNalUnits(configAnnexB, offset, length)
        for (nal in nals) {
            val type = configAnnexB[nal.start].toInt() and 0x1F
            val copy = configAnnexB.copyOfRange(nal.start, nal.start + nal.length)
            when (type) {
                7 -> sps = copy // Sequence Parameter Set
                8 -> pps = copy // Picture Parameter Set
            }
        }
        Log.i(tag, "codec config set (sps=${sps?.size} bytes, pps=${pps?.size} bytes)")
    }

    /**
     * Fan-out of one encoded access unit to all PLAYing sessions.
     * @param presentationTimeUs the MediaCodec presentation time in microseconds
     */
    fun onEncodedFrame(data: ByteArray, offset: Int, length: Int, presentationTimeUs: Long) {
        if (sessions.isEmpty()) return
        val rtpTimestamp = (presentationTimeUs * 90L) / 1000L // us -> 90 kHz ticks
        for (s in sessions) {
            s.sendEncodedFrame(data, offset, length, rtpTimestamp)
        }
    }

    companion object {
        const val DEFAULT_PORT = 8554
    }
}
