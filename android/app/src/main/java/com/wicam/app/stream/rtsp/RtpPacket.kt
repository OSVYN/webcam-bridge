package com.wicam.app.stream.rtsp

/**
 * Builds RTP packets (RFC 3550) for a dynamic H.264 payload type.
 *
 * Packet layout (12-byte fixed header, no CSRC, no extension):
 *
 *   0                   1                   2                   3
 *   0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1
 *  +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *  |V=2|P|X|  CC   |M|     PT      |       sequence number         |
 *  +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *  |                           timestamp                           |
 *  +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *  |           synchronization source (SSRC) identifier            |
 *  +-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+-+
 *
 * This class only serialises a packet into a caller-provided buffer; it does not
 * perform any I/O, which keeps it pure and unit-testable on the JVM.
 */
object RtpPacket {

    const val HEADER_SIZE = 12
    const val VERSION = 2

    /**
     * Writes an RTP header + payload into [out] starting at offset 0.
     *
     * @param out          destination buffer, must be at least [HEADER_SIZE] + payloadLength
     * @param payload      source payload bytes
     * @param payloadOff   offset into [payload]
     * @param payloadLen   number of payload bytes to copy
     * @param marker       RTP marker bit (set on the last packet of an access unit)
     * @param payloadType  dynamic payload type (96 for our H.264 stream)
     * @param seq          16-bit sequence number
     * @param timestampTicks 32-bit RTP timestamp (90 kHz clock for H.264)
     * @param ssrc         synchronisation source identifier
     * @return total number of bytes written (header + payload)
     */
    fun write(
        out: ByteArray,
        payload: ByteArray,
        payloadOff: Int,
        payloadLen: Int,
        marker: Boolean,
        payloadType: Int,
        seq: Int,
        timestampTicks: Long,
        ssrc: Int,
    ): Int {
        require(out.size >= HEADER_SIZE + payloadLen) { "output buffer too small" }

        out[0] = (VERSION shl 6).toByte() // V=2, P=0, X=0, CC=0
        out[1] = (((if (marker) 1 else 0) shl 7) or (payloadType and 0x7F)).toByte()
        out[2] = ((seq shr 8) and 0xFF).toByte()
        out[3] = (seq and 0xFF).toByte()
        out[4] = ((timestampTicks shr 24) and 0xFF).toByte()
        out[5] = ((timestampTicks shr 16) and 0xFF).toByte()
        out[6] = ((timestampTicks shr 8) and 0xFF).toByte()
        out[7] = (timestampTicks and 0xFF).toByte()
        out[8] = ((ssrc shr 24) and 0xFF).toByte()
        out[9] = ((ssrc shr 16) and 0xFF).toByte()
        out[10] = ((ssrc shr 8) and 0xFF).toByte()
        out[11] = (ssrc and 0xFF).toByte()

        System.arraycopy(payload, payloadOff, out, HEADER_SIZE, payloadLen)
        return HEADER_SIZE + payloadLen
    }
}
