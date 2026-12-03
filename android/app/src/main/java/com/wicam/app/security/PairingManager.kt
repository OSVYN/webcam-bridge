package com.wicam.app.security

import java.security.SecureRandom

/**
 * Manages the optional pairing credential used to authorise clients.
 *
 * - A short numeric PIN (shown on the phone, typed into the desktop) and
 * - An opaque stream token embedded in the RTSP path (rtsp://ip:port/<token>).
 *
 * Pairing is LAN-only; it is a light gate against other devices on the same
 * Wi-Fi casually connecting, not a replacement for transport encryption.
 */
class PairingManager {
    private val random = SecureRandom()

    var enabled: Boolean = true
        private set

    var pin: String = ""
        private set

    var token: String = ""
        private set

    init {
        regenerate()
    }

    fun regenerate() {
        pin = (random.nextInt(900_000) + 100_000).toString() // 6 digits, 100000..999999
        token = buildString {
            val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
            repeat(TOKEN_LENGTH) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
    }

    fun setEnabled(value: Boolean) {
        enabled = value
    }

    /** The token actually enforced by the RTSP server (null disables path auth). */
    fun activeToken(): String? = if (enabled) token else null

    /**
     * Credentials accepted in the RTSP path. Includes both the opaque token
     * (used by QR-paired clients) and the PIN (typed manually on the desktop).
     * Returns null when pairing is disabled (open stream).
     */
    fun activeCredentials(): Set<String>? = if (enabled) setOf(token, pin) else null

    /**
     * Builds the QR payload consumed by the desktop app. Encodes everything the
     * PC needs to connect without typing.
     */
    fun buildQrPayload(ip: String, port: Int, deviceName: String): String {
        val t = if (enabled) token else ""
        return "wicam://connect?ip=$ip&port=$port&token=$t&pin=${if (enabled) pin else ""}&name=$deviceName"
    }

    companion object {
        const val TOKEN_LENGTH = 10
    }
}
