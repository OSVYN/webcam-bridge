package com.wicam.app.stream.rtsp

/**
 * Packetises an H.264 Annex-B elementary stream into RTP packets following
 * RFC 6184 (RTP Payload Format for H.264 Video), packetization-mode=1.
 *
 * Two packet types are produced:
 *   - Single NAL Unit packet (NAL size fits in one RTP packet)
 *   - FU-A fragmentation units (NAL larger than the MTU payload budget)
 *
 * The packetiser is stateful (sequence number) and therefore **not** thread
 * safe; create one instance per RTP stream / client session. It performs no
 * I/O: finished RTP packets are handed to [sink] as (buffer, length), and the
 * transport layer (UDP socket or RTSP TCP-interleaved channel) sends them.
 */
class RtpH264Packetizer(
    private val ssrc: Int,
    private val payloadType: Int = 96,
    /** Max RTP *payload* bytes per packet (keep under the Wi-Fi MTU minus IP/UDP/RTP headers). */
    private val maxPayload: Int = 1400,
) {
    /** 90 kHz media clock for H.264 as mandated by RFC 6184. */
    val clockRate: Int = 90_000

    private var sequenceNumber: Int = 0
    // Scratch buffer large enough for a full packet (header + max payload + FU bytes).
    private val packetBuffer = ByteArray(RtpPacket.HEADER_SIZE + maxPayload + 2)

    /** Functional sink: receives a fully-formed RTP packet and its length. */
    fun interface Sink {
        fun onPacket(packet: ByteArray, length: Int)
    }

    /**
     * Packetises one access unit. [auData] is Annex-B encoded (NAL units
     * separated by 00 00 01 or 00 00 00 01 start codes) and may contain
     * several NAL units (e.g. SPS + PPS + IDR). The RTP marker bit is set on
     * the final packet of the access unit.
     */
    fun packetizeAccessUnit(auData: ByteArray, offset: Int, length: Int, rtpTimestamp: Long, sink: Sink) {
        val nals = splitNalUnits(auData, offset, length)
        if (nals.isEmpty()) return
        for (i in nals.indices) {
            val nal = nals[i]
            val isLastNal = i == nals.size - 1
            packetizeNal(auData, nal.start, nal.length, rtpTimestamp, markerOnEnd = isLastNal, sink)
        }
    }

    private fun packetizeNal(
        data: ByteArray,
        nalStart: Int,
        nalLength: Int,
        rtpTimestamp: Long,
        markerOnEnd: Boolean,
        sink: Sink,
    ) {
        if (nalLength <= 0) return

        if (nalLength <= maxPayload) {
            // Single NAL unit packet: the NAL (including its 1-byte header) is the payload.
            val len = RtpPacket.write(
                out = packetBuffer,
                payload = data,
                payloadOff = nalStart,
                payloadLen = nalLength,
                marker = markerOnEnd,
                payloadType = payloadType,
                seq = nextSeq(),
                timestampTicks = rtpTimestamp,
                ssrc = ssrc,
            )
            sink.onPacket(packetBuffer, len)
            return
        }

        // FU-A fragmentation.
        val nalHeader = data[nalStart].toInt() and 0xFF
        val fByte = nalHeader and 0x80          // forbidden_zero_bit
        val nri = nalHeader and 0x60            // nal_ref_idc
        val nalType = nalHeader and 0x1F        // original NAL unit type
        val fuIndicator = (fByte or nri or 28).toByte() // FU-A type = 28

        var dataOff = nalStart + 1              // skip original 1-byte NAL header
        var remaining = nalLength - 1
        val fragmentPayloadMax = maxPayload - 2 // reserve 2 bytes: FU indicator + FU header
        var first = true

        while (remaining > 0) {
            val chunk = if (remaining > fragmentPayloadMax) fragmentPayloadMax else remaining
            val last = remaining - chunk == 0

            val startBit = if (first) 0x80 else 0x00
            val endBit = if (last) 0x40 else 0x00
            val fuHeader = (startBit or endBit or nalType).toByte()

            // Compose the FU payload: [FU indicator][FU header][fragment bytes]
            // We build directly into packetBuffer after the RTP header.
            val payloadStart = RtpPacket.HEADER_SIZE
            packetBuffer[payloadStart] = fuIndicator
            packetBuffer[payloadStart + 1] = fuHeader
            System.arraycopy(data, dataOff, packetBuffer, payloadStart + 2, chunk)

            // Write RTP header in place (payload already sitting in the buffer).
            writeHeaderInPlace(
                marker = last && markerOnEnd,
                seq = nextSeq(),
                rtpTimestamp = rtpTimestamp,
            )
            sink.onPacket(packetBuffer, RtpPacket.HEADER_SIZE + 2 + chunk)

            dataOff += chunk
            remaining -= chunk
            first = false
        }
    }

    /** Writes the 12-byte RTP header directly into [packetBuffer] (payload already present). */
    private fun writeHeaderInPlace(marker: Boolean, seq: Int, rtpTimestamp: Long) {
        val b = packetBuffer
        b[0] = (RtpPacket.VERSION shl 6).toByte()
        b[1] = (((if (marker) 1 else 0) shl 7) or (payloadType and 0x7F)).toByte()
        b[2] = ((seq shr 8) and 0xFF).toByte()
        b[3] = (seq and 0xFF).toByte()
        b[4] = ((rtpTimestamp shr 24) and 0xFF).toByte()
        b[5] = ((rtpTimestamp shr 16) and 0xFF).toByte()
        b[6] = ((rtpTimestamp shr 8) and 0xFF).toByte()
        b[7] = (rtpTimestamp and 0xFF).toByte()
        b[8] = ((ssrc shr 24) and 0xFF).toByte()
        b[9] = ((ssrc shr 16) and 0xFF).toByte()
        b[10] = ((ssrc shr 8) and 0xFF).toByte()
        b[11] = (ssrc and 0xFF).toByte()
    }

    private fun nextSeq(): Int {
        val s = sequenceNumber
        sequenceNumber = (sequenceNumber + 1) and 0xFFFF
        return s
    }

    data class NalRange(val start: Int, val length: Int)

    companion object {
        /**
         * Splits an Annex-B buffer into NAL unit ranges (start code stripped).
         * Handles both 3-byte (00 00 01) and 4-byte (00 00 00 01) start codes.
         */
        fun splitNalUnits(data: ByteArray, offset: Int, length: Int): List<NalRange> {
            val result = ArrayList<NalRange>(4)
            val end = offset + length
            var i = offset
            // Find first start code.
            var nalStart = -1
            while (i + 3 < end) {
                if (data[i].toInt() == 0 && data[i + 1].toInt() == 0) {
                    if (data[i + 2].toInt() == 1) {
                        // 3-byte start code
                        if (nalStart >= 0) result.add(NalRange(nalStart, i - nalStart))
                        nalStart = i + 3
                        i += 3
                        continue
                    } else if (data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1) {
                        // 4-byte start code
                        if (nalStart >= 0) result.add(NalRange(nalStart, i - nalStart))
                        nalStart = i + 4
                        i += 4
                        continue
                    }
                }
                i++
            }
            if (nalStart >= 0 && nalStart < end) {
                result.add(NalRange(nalStart, end - nalStart))
            }
            return result
        }
    }
}
