package app.aaps.plugins.dexcomg7.driver.session

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class G7AuthStatusRxTest {

    @Test
    fun parse_auth2_bonded1_isRejected() {
        val status = G7AuthStatusRx.parse(byteArrayOf(0x05, 0x02, 0x01))
        assertNotNull(status)
        assertEquals(2, status!!.authenticated)
        assertEquals(1, status.bonded)
        assertFalse(status.isAuthenticated)
        assertTrue(status.sensorReportsBonded)
        assertFalse(status.needsKeyRefresh)
    }

    @Test
    fun parse_auth1_bonded1_isOk() {
        val status = G7AuthStatusRx.parse(byteArrayOf(0x05, 0x01, 0x01))
        assertTrue(status!!.isAuthenticated)
        assertTrue(status.sensorReportsBonded)
    }

    @Test
    fun parse_bond3_needsKeyRefresh() {
        val status = G7AuthStatusRx.parse(byteArrayOf(0x05, 0x01, 0x03))
        assertTrue(status!!.needsKeyRefresh)
    }

    @Test
    fun parse_ignoresNonAuthStatus() {
        assertNull(G7AuthStatusRx.parse(byteArrayOf(0x04, 0x01, 0x01)))
        assertNull(G7AuthStatusRx.parse(byteArrayOf(0x05)))
    }

    @Test
    fun authResult_invalidateFlag_equals() {
        val a = AuthResult(ok = false, message = "key refresh", invalidateSharedKey = true)
        val b = AuthResult(ok = false, message = "key refresh", invalidateSharedKey = true)
        assertEquals(b, a)
        assertTrue(a.invalidateSharedKey)
    }
}
