package com.wicam.app.net

import android.util.Log
import com.wicam.app.codec.StreamQuality
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Tiny line-based TCP control channel that lets the desktop app change capture
 * settings on the phone (resolution/fps/bitrate) while streaming.
 *
 * Protocol (one request line, one response line, UTF-8, '\n' terminated):
 *   WICAM QUALITY 720p30   -> OK | ERR <reason>
 *   WICAM BITRATE 4000     -> OK | ERR <reason>   (kbps)
 *   WICAM PING             -> PONG
 *
 * It is intentionally minimal and LAN-only. The same pairing applies at the
 * RTSP layer; this channel only accepts known commands and ignores anything
 * else, so it cannot be used to exfiltrate data.
 */
class ControlServer(
    private val port: Int = DEFAULT_PORT,
    private val onQuality: (StreamQuality) -> Unit,
    private val onBitrateKbps: (Int) -> Unit,
) {
    private val tag = "ControlServer"
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null

    fun start() {
        if (running.getAndSet(true)) return
        val ss = ServerSocket(port)
        ss.reuseAddress = true
        serverSocket = ss
        Thread({
            Log.i(tag, "control server listening on $port")
            while (running.get()) {
                try {
                    val client = ss.accept()
                    client.soTimeout = 3000
                    handle(client)
                } catch (e: SocketException) {
                    if (running.get()) Log.w(tag, "accept error", e)
                } catch (e: Exception) {
                    Log.w(tag, "control error", e)
                }
            }
        }, "control-accept").apply { isDaemon = true }.start()
    }

    private fun handle(client: java.net.Socket) {
        client.use { socket ->
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val out = socket.getOutputStream()
            val line = reader.readLine() ?: return
            val response = process(line.trim())
            out.write((response + "\n").toByteArray(Charsets.UTF_8))
            out.flush()
        }
    }

    private fun process(line: String): String {
        val parts = line.split(" ")
        if (parts.isEmpty() || parts[0] != "WICAM") return "ERR bad_prefix"
        return when (parts.getOrNull(1)?.uppercase()) {
            "PING" -> "PONG"
            "QUALITY" -> {
                val q = parseQuality(parts.getOrNull(2)) ?: return "ERR unknown_quality"
                onQuality(q)
                "OK"
            }
            "BITRATE" -> {
                val kbps = parts.getOrNull(2)?.toIntOrNull() ?: return "ERR bad_bitrate"
                if (kbps < 200 || kbps > 50_000) return "ERR bitrate_out_of_range"
                onBitrateKbps(kbps)
                "OK"
            }
            else -> "ERR unknown_command"
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
    }

    companion object {
        const val DEFAULT_PORT = 8555

        fun parseQuality(token: String?): StreamQuality? = when (token) {
            "480p30" -> StreamQuality.SD_480P_30
            "720p30" -> StreamQuality.HD_720P_30
            "1080p30" -> StreamQuality.FHD_1080P_30
            "1080p60" -> StreamQuality.FHD_1080P_60
            else -> null
        }

        fun qualityToken(q: StreamQuality): String = when (q) {
            StreamQuality.SD_480P_30 -> "480p30"
            StreamQuality.HD_720P_30 -> "720p30"
            StreamQuality.FHD_1080P_30 -> "1080p30"
            StreamQuality.FHD_1080P_60 -> "1080p60"
        }
    }
}
