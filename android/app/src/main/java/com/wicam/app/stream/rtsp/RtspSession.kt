package com.wicam.app.stream.rtsp

import android.util.Log
import java.io.BufferedInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/**
 * Handles one RTSP client connection. Runs its own reader thread, parses RTSP
 * requests, negotiates transport (TCP-interleaved or UDP), and — once PLAYing —
 * receives encoded access units from [RtspServer] and emits RTP packets.
 */
class RtspSession(
    private val socket: Socket,
    private val ctx: RtspServer.Context,
) {
    private val tag = "RtspSession"
    private val sessionId: String = Random.nextLong(10_000_000, 99_999_999).toString()
    private val ssrc: Int = Random.nextInt()
    private val output: OutputStream = socket.getOutputStream()
    private val input = BufferedInputStream(socket.getInputStream())

    private val packetizer = RtpH264Packetizer(ssrc = ssrc)
    private val writeLock = Any()
    private val running = AtomicBoolean(true)

    @Volatile var isPlaying: Boolean = false
        private set
    @Volatile private var authorized: Boolean = false

    // Transport state.
    private enum class Transport { NONE, TCP_INTERLEAVED, UDP }
    @Volatile private var transport: Transport = Transport.NONE
    private var rtpChannel = 0
    private var rtcpChannel = 1
    private var udpSocket: DatagramSocket? = null
    private var clientUdpAddress: InetAddress? = null
    private var clientRtpPort = 0

    // Buffer used to frame interleaved TCP packets ($ + channel + len + rtp).
    private val interleavedHeader = ByteArray(4)

    val remoteAddress: String get() = socket.inetAddress?.hostAddress ?: "?"

    fun start() {
        Thread({ readLoop() }, "rtsp-client-$sessionId").apply { isDaemon = true }.start()
    }

    private fun readLoop() {
        try {
            while (running.get()) {
                val request = readRequestOrSkipInterleaved() ?: break
                handleRequest(request)
            }
        } catch (e: IOException) {
            Log.d(tag, "client ${remoteAddress} disconnected: ${e.message}")
        } catch (e: Exception) {
            Log.w(tag, "session error", e)
        } finally {
            close()
        }
    }

    /**
     * Reads either a full RTSP text request (returned as the raw string) or an
     * interleaved binary frame from the client (RTCP RR), which is discarded.
     * Returns null on EOF.
     */
    private fun readRequestOrSkipInterleaved(): String? {
        val first = input.read()
        if (first == -1) return null

        if (first == '$'.code) {
            // Interleaved: [$][channel][len hi][len lo][payload...]
            val channel = input.read()
            val lenHi = input.read()
            val lenLo = input.read()
            if (channel == -1 || lenHi == -1 || lenLo == -1) return null
            val len = (lenHi shl 8) or lenLo
            var skipped = 0
            while (skipped < len) {
                val n = input.skip((len - skipped).toLong())
                if (n <= 0) { if (input.read() == -1) return null else skipped++ } else skipped += n.toInt()
            }
            return "" // empty => ignored by handleRequest
        }

        // Text request: accumulate until a blank line (CRLF CRLF).
        val sb = StringBuilder(256)
        sb.append(first.toChar())
        var prevWasCr = false
        var lineStart = true
        var consecutiveNewlines = 0
        while (true) {
            val c = input.read()
            if (c == -1) break
            sb.append(c.toChar())
            if (c == '\n'.code) {
                if (consecutiveNewlines >= 1) break // blank line reached => end of headers
                consecutiveNewlines++
            } else if (c != '\r'.code) {
                consecutiveNewlines = 0
            }
        }
        return sb.toString()
    }

    private fun handleRequest(raw: String) {
        if (raw.isEmpty()) return
        val lines = raw.split("\r\n", "\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return
        val requestLine = lines[0].trim()
        val parts = requestLine.split(" ")
        if (parts.size < 2) return
        val method = parts[0].uppercase()
        val url = parts[1]

        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val idx = lines[i].indexOf(':')
            if (idx > 0) {
                headers[lines[i].substring(0, idx).trim().lowercase()] =
                    lines[i].substring(idx + 1).trim()
            }
        }
        val cseq = headers["cseq"] ?: "0"

        Log.d(tag, "[$remoteAddress] $method $url (CSeq=$cseq)")

        when (method) {
            "OPTIONS" -> respondOptions(cseq)
            "DESCRIBE" -> respondDescribe(cseq, url)
            "SETUP" -> respondSetup(cseq, headers)
            "PLAY" -> respondPlay(cseq, url)
            "PAUSE" -> respondPause(cseq)
            "TEARDOWN" -> { respondOk(cseq); running.set(false) }
            "GET_PARAMETER" -> respondOk(cseq) // used as keep-alive
            "SET_PARAMETER" -> respondOk(cseq)
            else -> respondError(cseq, 405, "Method Not Allowed")
        }
    }

    /** Validates the pairing credential (token or PIN) embedded in the stream path. */
    private fun checkAuthorized(url: String): Boolean {
        val required = ctx.requiredCredentials ?: run { authorized = true; return true }
        if (required.isEmpty()) { authorized = true; return true }
        // Accept the credential either as a path segment (rtsp://ip:port/<cred>) or ?token=
        val path = url.substringAfter("://").substringAfter('/', "")
        val pathToken = path.substringBefore('?').substringBefore('/').trim()
        val queryToken = if (url.contains("token=")) url.substringAfter("token=").substringBefore('&') else ""
        authorized = pathToken in required || queryToken in required
        return authorized
    }

    private fun respondOptions(cseq: String) {
        sendResponse(
            "RTSP/1.0 200 OK\r\n" +
                "CSeq: $cseq\r\n" +
                "Public: OPTIONS, DESCRIBE, SETUP, PLAY, PAUSE, TEARDOWN, GET_PARAMETER\r\n\r\n"
        )
    }

    private fun respondDescribe(cseq: String, url: String) {
        if (!checkAuthorized(url)) {
            respondError(cseq, 401, "Unauthorized")
            return
        }
        val sps = ctx.sps
        val pps = ctx.pps
        if (sps == null || pps == null) {
            // Encoder has not produced parameter sets yet; ask client to retry.
            respondError(cseq, 503, "Service Unavailable")
            return
        }
        val sdp = Sdp.build(sps, pps, ctx.serverAddress)
        val body = sdp.toByteArray(Charsets.US_ASCII)
        val header =
            "RTSP/1.0 200 OK\r\n" +
                "CSeq: $cseq\r\n" +
                "Content-Base: $url/\r\n" +
                "Content-Type: application/sdp\r\n" +
                "Content-Length: ${body.size}\r\n\r\n"
        synchronized(writeLock) {
            output.write(header.toByteArray(Charsets.US_ASCII))
            output.write(body)
            output.flush()
        }
    }

    private fun respondSetup(cseq: String, headers: Map<String, String>) {
        if (ctx.requiredCredentials != null && !authorized) {
            respondError(cseq, 401, "Unauthorized")
            return
        }
        val transportHeader = headers["transport"] ?: run {
            respondError(cseq, 400, "Bad Request"); return
        }

        if (transportHeader.contains("RTP/AVP/TCP", ignoreCase = true)) {
            // Interleaved over the RTSP TCP connection.
            transport = Transport.TCP_INTERLEAVED
            val interleaved = Regex("interleaved=(\\d+)-(\\d+)").find(transportHeader)
            if (interleaved != null) {
                rtpChannel = interleaved.groupValues[1].toInt()
                rtcpChannel = interleaved.groupValues[2].toInt()
            }
            sendResponse(
                "RTSP/1.0 200 OK\r\n" +
                    "CSeq: $cseq\r\n" +
                    "Transport: RTP/AVP/TCP;unicast;interleaved=$rtpChannel-$rtcpChannel;ssrc=${"%08x".format(ssrc)}\r\n" +
                    "Session: $sessionId\r\n\r\n"
            )
        } else {
            // UDP unicast.
            transport = Transport.UDP
            val cp = Regex("client_port=(\\d+)-(\\d+)").find(transportHeader)
            if (cp == null) { respondError(cseq, 461, "Unsupported Transport"); return }
            clientRtpPort = cp.groupValues[1].toInt()
            clientUdpAddress = socket.inetAddress
            val ds = DatagramSocket()
            udpSocket = ds
            val serverPort = ds.localPort
            sendResponse(
                "RTSP/1.0 200 OK\r\n" +
                    "CSeq: $cseq\r\n" +
                    "Transport: RTP/AVP;unicast;client_port=${cp.groupValues[1]}-${cp.groupValues[2]};" +
                    "server_port=$serverPort-${serverPort + 1};ssrc=${"%08x".format(ssrc)}\r\n" +
                    "Session: $sessionId\r\n\r\n"
            )
        }
    }

    private fun respondPlay(cseq: String, url: String) {
        if (ctx.requiredCredentials != null && !authorized) {
            respondError(cseq, 401, "Unauthorized")
            return
        }
        isPlaying = true
        ctx.requestKeyFrame() // force an IDR so the new client locks on immediately
        sendResponse(
            "RTSP/1.0 200 OK\r\n" +
                "CSeq: $cseq\r\n" +
                "Session: $sessionId\r\n" +
                "RTP-Info: url=$url/${Sdp.TRACK_CONTROL};seq=0;rtptime=0\r\n\r\n"
        )
    }

    private fun respondPause(cseq: String) {
        isPlaying = false
        respondOk(cseq)
    }

    private fun respondOk(cseq: String) {
        sendResponse("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nSession: $sessionId\r\n\r\n")
    }

    private fun respondError(cseq: String, code: Int, message: String) {
        sendResponse("RTSP/1.0 $code $message\r\nCSeq: $cseq\r\n\r\n")
    }

    private fun sendResponse(text: String) {
        try {
            synchronized(writeLock) {
                output.write(text.toByteArray(Charsets.US_ASCII))
                output.flush()
            }
        } catch (e: IOException) {
            running.set(false)
        }
    }

    /** Called by [RtspServer] on the encoder thread for each access unit. */
    fun sendEncodedFrame(auData: ByteArray, offset: Int, length: Int, rtpTimestamp: Long) {
        if (!isPlaying || !running.get()) return
        try {
            packetizer.packetizeAccessUnit(auData, offset, length, rtpTimestamp) { packet, len ->
                sendRtp(packet, len)
            }
        } catch (e: IOException) {
            Log.d(tag, "send failed, closing session: ${e.message}")
            close()
        }
    }

    private fun sendRtp(packet: ByteArray, len: Int) {
        when (transport) {
            Transport.TCP_INTERLEAVED -> {
                synchronized(writeLock) {
                    interleavedHeader[0] = '$'.code.toByte()
                    interleavedHeader[1] = rtpChannel.toByte()
                    interleavedHeader[2] = ((len shr 8) and 0xFF).toByte()
                    interleavedHeader[3] = (len and 0xFF).toByte()
                    output.write(interleavedHeader)
                    output.write(packet, 0, len)
                    output.flush()
                }
            }
            Transport.UDP -> {
                val ds = udpSocket ?: return
                val addr = clientUdpAddress ?: return
                ds.send(DatagramPacket(packet, len, addr, clientRtpPort))
            }
            Transport.NONE -> { /* not set up yet */ }
        }
    }

    fun close() {
        if (!running.compareAndSet(true, false) && socket.isClosed) return
        running.set(false)
        isPlaying = false
        try { udpSocket?.close() } catch (_: Exception) {}
        try { socket.close() } catch (_: Exception) {}
        ctx.onSessionClosed(this)
    }
}
