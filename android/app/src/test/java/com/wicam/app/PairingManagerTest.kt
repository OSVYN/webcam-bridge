package com.wicam.app

import com.wicam.app.security.PairingManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingManagerTest {

    @Test
    fun pinIsSixDigits() {
        val pm = PairingManager()
        assertTrue(pm.pin.matches(Regex("\\d{6}")))
    }

    @Test
    fun tokenHasExpectedLength() {
        val pm = PairingManager()
        assertEquals(PairingManager.TOKEN_LENGTH, pm.token.length)
        assertTrue(pm.token.matches(Regex("[a-z0-9]+")))
    }

    @Test
    fun regenerateChangesCredentials() {
        val pm = PairingManager()
        val oldPin = pm.pin
        val oldToken = pm.token
        pm.regenerate()
        // Extremely unlikely to collide; assert both changed.
        assertNotEquals(oldToken, pm.token)
        assertNotEquals(oldPin, pm.pin)
    }

    @Test
    fun activeTokenNullWhenDisabled() {
        val pm = PairingManager()
        pm.setEnabled(false)
        assertNull(pm.activeToken())
    }

    @Test
    fun qrPayloadContainsConnectionInfo() {
        val pm = PairingManager()
        val payload = pm.buildQrPayload("192.168.1.50", 8554, "Pixel")
        assertTrue(payload.startsWith("wicam://connect?"))
        assertTrue(payload.contains("ip=192.168.1.50"))
        assertTrue(payload.contains("port=8554"))
        assertTrue(payload.contains("token=${pm.token}"))
    }
}
