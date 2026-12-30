package app.aaps.plugins.dexcomg7.driver.identity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pure part of the session-start anchoring (the store itself needs a Context).
 * Decides whether an explicit sensor start restarts the sensor age.
 */
class G7SensorStoreTest {

    private val sensorA = "AA:BB:CC:DD:EE:01"
    private val sensorB = "AA:BB:CC:DD:EE:02"

    @Test
    fun `nothing stored yet starts a new session`() {
        assertTrue(G7SensorStore.startsNewSession(
                storedStartMs = 0L,
                storedOwnerMac = null,
                previousMac = null,
                deviceAddress = sensorA,
            ),)
    }

    @Test
    fun `re-connecting the same sensor keeps its age`() {
        assertFalse(G7SensorStore.startsNewSession(
                storedStartMs = 1_000L,
                storedOwnerMac = sensorA,
                previousMac = sensorA,
                deviceAddress = sensorA,
            ),)
        // MAC case must not matter (stored uppercase, scan results may differ).
        assertFalse(G7SensorStore.startsNewSession(
                storedStartMs = 1_000L,
                storedOwnerMac = sensorA.lowercase(),
                previousMac = null,
                deviceAddress = sensorA,
            ),)
    }

    @Test
    fun `another sensor restarts the age`() {
        assertTrue(G7SensorStore.startsNewSession(
                storedStartMs = 1_000L,
                storedOwnerMac = sensorA,
                previousMac = sensorA,
                deviceAddress = sensorB,
            ),)
    }

    @Test
    fun `a session anchored before the owner key existed falls back to the last stored MAC`() {
        // Sensor started by an older build: session start present, no owner MAC. Without the
        // fallback the same sensor would look new — resetting its age and logging a sensor change.
        assertFalse(G7SensorStore.startsNewSession(
                storedStartMs = 1_000L,
                storedOwnerMac = null,
                previousMac = sensorA,
                deviceAddress = sensorA,
            ),)
        assertTrue(G7SensorStore.startsNewSession(
                storedStartMs = 1_000L,
                storedOwnerMac = null,
                previousMac = sensorA,
                deviceAddress = sensorB,
            ),)
    }

    @Test
    fun `an unknown owner with no previous MAC starts a new session`() {
        assertTrue(G7SensorStore.startsNewSession(
                storedStartMs = 1_000L,
                storedOwnerMac = null,
                previousMac = "",
                deviceAddress = sensorA,
            ),)
    }

    @Test
    fun `a serial in a log line shows only its last three characters`() {
        assertEquals("***2C3", G7SensorStore.maskSerial("3MH0A1B2C3"))
        assertEquals("***", G7SensorStore.maskSerial("AB"))
        assertEquals("-", G7SensorStore.maskSerial(""))
        assertEquals("-", G7SensorStore.maskSerial(null))
    }
}
