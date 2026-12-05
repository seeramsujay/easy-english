package com.easyenglish.app

import com.easyenglish.app.core.settings.AppSettings
import com.easyenglish.app.feature.call.RoomCode
import com.easyenglish.app.feature.call.Sas
import com.easyenglish.app.feature.call.iceConfigError
import com.easyenglish.app.feature.call.iceServerUrls
import com.easyenglish.app.feature.call.normalizeSignalingUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallLogicTest {
    private val sdpA = "v=0\r\na=fingerprint:sha-256 03:0A:11:18:1F:26:2D:34:3B:42:49:50:57:5E:65:6C:73:7A:81:88:8F:96:9D:A4:AB:B2:B9:C0:C7:CE:D5:DC\r\n"
    private val sdpB = "v=0\r\na=fingerprint:sha-256 C8:D3:DE:E9:F4:FF:0A:15:20:2B:36:41:4C:57:62:6D:78:83:8E:99:A4:AF:BA:C5:D0:DB:E6:F1:FC:07:12:1D\r\n"

    @Test
    fun `SAS matches the browser tester's algorithm (vector computed in Node)`() {
        val sas = Sas.fromSdp(sdpA, sdpB)!!
        assertEquals("8031", sas.digits)
        assertEquals(listOf("🔔", "🏆", "🏆", "🚀"), sas.emojis)
    }

    @Test
    fun `both phones get the same SAS`() {
        assertEquals(Sas.fromSdp(sdpA, sdpB), Sas.fromSdp(sdpB, sdpA))
    }

    @Test
    fun `SDP without a fingerprint yields no SAS`() {
        assertNull(Sas.fromSdp("v=0", sdpB))
        assertEquals(32, Sas.fingerprint(sdpA)!!.size)
    }

    @Test
    fun `room codes are readable and valid`() {
        repeat(200) {
            val code = RoomCode.generate()
            assertEquals(6, code.length)
            assertTrue(code.all { it in RoomCode.ALPHABET })
            assertTrue(RoomCode.isValid(code))
        }
        assertEquals("K7Q4PX", RoomCode.normalize(" k7q-4px "))
        assertFalse(RoomCode.isValid("AB"))
    }

    @Test
    fun `signaling addresses are normalised to websockets`() {
        assertNull(normalizeSignalingUrl("  "))
        assertEquals("wss://x.workers.dev", normalizeSignalingUrl("x.workers.dev/"))
        assertEquals("wss://x.dev", normalizeSignalingUrl("https://x.dev"))
        assertEquals("ws://10.0.2.2:8787", normalizeSignalingUrl("http://10.0.2.2:8787"))
        assertEquals("wss://y.dev", normalizeSignalingUrl("wss://y.dev"))
    }

    @Test
    fun `ice settings are validated`() {
        val s = AppSettings()
        assertEquals(2, iceServerUrls(s).size)
        assertNull(iceConfigError(s))
        assertNotNull(iceConfigError(s.copy(relayOnly = true)))
        assertNotNull(iceConfigError(s.copy(turnUrl = "http://bad")))
        assertNull(iceConfigError(s.copy(turnUrl = "turn:t.example:3478", relayOnly = true)))
    }
}
