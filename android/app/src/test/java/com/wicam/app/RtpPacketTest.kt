package com.wicam.app

import com.wicam.app.stream.rtsp.RtpPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RtpPacketTest {

    @Test
    fun writesHeaderFieldsCorrectly() {
        val out = ByteArray(64)
        val payload = byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte())
        val len = RtpPacket.write(
            out = out,
            payload = payload,
            payloadOff = 0,
            payloadLen = payload.size,
            marker = true,
            payloadType = 96,
            seq = 0x1234,
            timestampTicks = 0x01020304,
            ssrc = 0x0A0B0C0D,
        )
        assertEquals(RtpPacket.HEADER_SIZE + 3, len)

        // Byte 0: version=2 (10xxxxxx)
        assertEquals(0x80, out[0].toInt() and 0xC0)
        // Byte 1: marker + payload type
        assertTrue((out[1].toInt() and 0x80) != 0)
        assertEquals(96, out[1].toInt() and 0x7F)
        // Sequence number 0x1234
        assertEquals(0x12, out[2].toInt() and 0xFF)
        assertEquals(0x34, out[3].toInt() and 0xFF)
        // Timestamp 0x01020304
        assertEquals(0x01, out[4].toInt() and 0xFF)
        assertEquals(0x02, out[5].toInt() and 0xFF)
        assertEquals(0x03, out[6].toInt() and 0xFF)
        assertEquals(0x04, out[7].toInt() and 0xFF)
        // SSRC 0x0A0B0C0D
        assertEquals(0x0A, out[8].toInt() and 0xFF)
        assertEquals(0x0D, out[11].toInt() and 0xFF)
        // Payload copied after the 12-byte header
        assertEquals(0xAA, out[12].toInt() and 0xFF)
        assertEquals(0xCC, out[14].toInt() and 0xFF)
    }

    @Test
    fun markerBitClearWhenFalse() {
        val out = ByteArray(32)
        RtpPacket.write(out, ByteArray(1), 0, 1, marker = false, payloadType = 96, seq = 1, timestampTicks = 0, ssrc = 1)
        assertFalse((out[1].toInt() and 0x80) != 0)
    }
}
