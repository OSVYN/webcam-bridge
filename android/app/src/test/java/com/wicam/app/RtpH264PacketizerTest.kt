package com.wicam.app

import com.wicam.app.stream.rtsp.RtpH264Packetizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RtpH264PacketizerTest {

    private fun annexB(vararg nals: ByteArray): ByteArray {
        val out = ArrayList<Byte>()
        for (nal in nals) {
            out.add(0); out.add(0); out.add(0); out.add(1) // 4-byte start code
            nal.forEach { out.add(it) }
        }
        return out.toByteArray()
    }

    @Test
    fun splitsMultipleNalUnits() {
        val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1f)
        val pps = byteArrayOf(0x68, 0xCE.toByte(), 0x3c, 0x80.toByte())
        val idr = byteArrayOf(0x65, 1, 2, 3, 4)
        val buf = annexB(sps, pps, idr)

        val ranges = RtpH264Packetizer.splitNalUnits(buf, 0, buf.size)
        assertEquals(3, ranges.size)
        assertEquals(0x67, buf[ranges[0].start].toInt() and 0xFF) // SPS
        assertEquals(0x68, buf[ranges[1].start].toInt() and 0xFF) // PPS
        assertEquals(0x65, buf[ranges[2].start].toInt() and 0xFF) // IDR
        assertEquals(4, ranges[0].length)
        assertEquals(4, ranges[1].length)
        assertEquals(5, ranges[2].length)
    }

    @Test
    fun singleNalUnitPacketCarriesMarkerOnLastNal() {
        val packetizer = RtpH264Packetizer(ssrc = 0x11223344, maxPayload = 1400)
        val nal = ByteArray(20) { (it + 1).toByte() }.also { it[0] = 0x65 } // small IDR
        val au = annexB(nal)
        val packets = ArrayList<ByteArray>()
        packetizer.packetizeAccessUnit(au, 0, au.size, rtpTimestamp = 9000) { p, len ->
            packets.add(p.copyOf(len))
        }
        assertEquals(1, packets.size)
        val marker = (packets[0][1].toInt() and 0x80) != 0
        assertTrue("marker bit must be set on last packet of AU", marker)
        // payload type 96
        assertEquals(96, packets[0][1].toInt() and 0x7F)
    }

    @Test
    fun largeNalFragmentsWithFuA() {
        val maxPayload = 100
        val packetizer = RtpH264Packetizer(ssrc = 1, maxPayload = maxPayload)
        // NAL of 350 bytes (1 header + 349) -> fragments of (maxPayload-2)=98 bytes each.
        val nal = ByteArray(350) { 0x01 }
        nal[0] = 0x65 // IDR header: F=0 NRI=3 type=5
        val au = annexB(nal)
        val packets = ArrayList<ByteArray>()
        packetizer.packetizeAccessUnit(au, 0, au.size, rtpTimestamp = 0) { p, len ->
            packets.add(p.copyOf(len))
        }
        assertTrue("should fragment into multiple packets", packets.size > 1)

        // First fragment: FU-A indicator type 28, FU header S bit set.
        val first = packets.first()
        val fuIndicator = first[12].toInt() and 0x1F
        val fuHeaderFirst = first[13].toInt()
        assertEquals(28, fuIndicator)
        assertTrue("start bit set on first fragment", (fuHeaderFirst and 0x80) != 0)
        assertEquals("original NAL type preserved", 5, fuHeaderFirst and 0x1F)

        // Last fragment: E bit set + RTP marker set.
        val last = packets.last()
        val fuHeaderLast = last[13].toInt()
        assertTrue("end bit set on last fragment", (fuHeaderLast and 0x40) != 0)
        assertTrue("marker set on last packet", (last[1].toInt() and 0x80) != 0)

        // Sequence numbers increment by 1.
        val seq0 = ((packets[0][2].toInt() and 0xFF) shl 8) or (packets[0][3].toInt() and 0xFF)
        val seq1 = ((packets[1][2].toInt() and 0xFF) shl 8) or (packets[1][3].toInt() and 0xFF)
        assertEquals(seq0 + 1, seq1)
    }
}
