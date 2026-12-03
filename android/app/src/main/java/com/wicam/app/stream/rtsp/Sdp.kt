package com.wicam.app.stream.rtsp

import android.util.Base64

/**
 * Builds the SDP (Session Description Protocol, RFC 4566) body returned by the
 * RTSP DESCRIBE response, describing a single H.264 video track.
 *
 * The important attributes for interoperability with FFmpeg / OBS / VLC are:
 *   - rtpmap: dynamic payload type 96 -> H264/90000
 *   - fmtp:   packetization-mode=1, profile-level-id, sprop-parameter-sets
 *   - control: per-track control URL used by SETUP
 */
object Sdp {

    const val PAYLOAD_TYPE = 96
    const val TRACK_CONTROL = "trackID=0"

    /**
     * @param sps H.264 sequence parameter set NAL unit (including the 1-byte NAL header, no start code)
     * @param pps H.264 picture parameter set NAL unit (including the 1-byte NAL header, no start code)
     * @param serverAddress the IP address clients connect to (used in the o= and c= lines)
     */
    fun build(sps: ByteArray, pps: ByteArray, serverAddress: String): String {
        // profile-level-id = profile_idc (1) + constraint flags (1) + level_idc (1),
        // taken from the first 3 bytes of the SPS *after* the NAL header byte.
        val profileLevelId = if (sps.size >= 4) {
            String.format("%02x%02x%02x", sps[1].toInt() and 0xFF, sps[2].toInt() and 0xFF, sps[3].toInt() and 0xFF)
        } else {
            "42e01f" // Baseline 3.1 fallback
        }

        val spsB64 = Base64.encodeToString(sps, Base64.NO_WRAP)
        val ppsB64 = Base64.encodeToString(pps, Base64.NO_WRAP)

        // Use \r\n line endings as required by SDP.
        return buildString {
            append("v=0\r\n")
            append("o=- 0 0 IN IP4 $serverAddress\r\n")
            append("s=WiCam\r\n")
            append("c=IN IP4 $serverAddress\r\n")
            append("t=0 0\r\n")
            append("a=tool:WiCam\r\n")
            append("m=video 0 RTP/AVP $PAYLOAD_TYPE\r\n")
            append("a=rtpmap:$PAYLOAD_TYPE H264/90000\r\n")
            append(
                "a=fmtp:$PAYLOAD_TYPE packetization-mode=1;profile-level-id=$profileLevelId;" +
                    "sprop-parameter-sets=$spsB64,$ppsB64\r\n"
            )
            append("a=control:$TRACK_CONTROL\r\n")
        }
    }
}
