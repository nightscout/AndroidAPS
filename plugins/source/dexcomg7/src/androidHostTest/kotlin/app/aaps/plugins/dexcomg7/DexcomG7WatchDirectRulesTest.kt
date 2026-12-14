package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The phone side rules of direct-to-watch.
 */
class DexcomG7WatchDirectRulesTest {

    private fun paired(mac: String = "AA:BB:CC:DD:EE:01", pin: String = "4826") = G7StoredSession(
        identity = G7SensorIdentity(pin = pin, serial = "SN1"),
        lastMac = mac,
        lastDeviceName = "DXCMAB",
        sharedKey = ByteArray(16) { 1 },
    )

    @Test
    fun `a paired production sensor is handed to the watch when the switch is on`() {
        val wanted = DexcomG7WatchDirectRules.wanted(true, DexcomG7WatchDirectRules.sensorOf(paired()))
        assertTrue(wanted.active)
        assertEquals("AA:BB:CC:DD:EE:01", wanted.address)
        assertEquals("4826", wanted.pairingCode)
        assertEquals("SN1", wanted.serial)
        assertEquals("DXCMAB", wanted.sensorName)
    }

    @Test
    fun `the switch off sends an inactive message`() {
        val wanted = DexcomG7WatchDirectRules.wanted(false, DexcomG7WatchDirectRules.sensorOf(paired()))
        assertFalse(wanted.active)
        assertNull(wanted.pairingCode)
        assertNull(wanted.address)
    }

    @Test
    fun `nothing is handed over while the phone does not hold the phone slot`() {
        // No key: the phone has not authenticated, so it does not hold the phone slot.
        val unpaired = paired().copy(sharedKey = null)
        val sensor = DexcomG7WatchDirectRules.sensorOf(unpaired)
        assertFalse(DexcomG7WatchDirectRules.isAvailable(sensor))
        assertFalse(DexcomG7WatchDirectRules.wanted(true, sensor).active)
    }

    @Test
    fun `a key lost to a refusal of the same sensor keeps the watch on`() {
        // The sensor refused the saved key: the phone deleted it and pairs again. The watch keeps the sensor.
        val lostKey = paired().copy(sharedKey = null)
        val refused = G7AuthRefusals(address = "aa:bb:cc:dd:ee:01", count = 1, lastAtMs = 1L, lastWithSavedKey = true)
        assertTrue(DexcomG7WatchDirectRules.wanted(true, DexcomG7WatchDirectRules.sensorOf(lostKey, refused)).active)
    }

    @Test
    fun `a refusal does not count for another sensor or without a saved key`() {
        val lostKey = paired().copy(sharedKey = null)
        val otherSensor = G7AuthRefusals(address = "AA:BB:CC:DD:EE:02", count = 1, lastAtMs = 1L, lastWithSavedKey = true)
        val neverHadKey = G7AuthRefusals(address = "AA:BB:CC:DD:EE:01", count = 1, lastAtMs = 1L, lastWithSavedKey = false)
        assertFalse(DexcomG7WatchDirectRules.wanted(true, DexcomG7WatchDirectRules.sensorOf(lostKey, otherSensor)).active)
        assertFalse(DexcomG7WatchDirectRules.wanted(true, DexcomG7WatchDirectRules.sensorOf(lostKey, neverHadKey)).active)
        assertFalse(DexcomG7WatchDirectRules.wanted(false, DexcomG7WatchDirectRules.sensorOf(lostKey, otherSensor.copy(address = "AA:BB:CC:DD:EE:01"))).active)
    }

    @Test
    fun `a forgotten sensor revokes the watch`() {
        assertNull(DexcomG7WatchDirectRules.sensorOf(null))
        assertFalse(DexcomG7WatchDirectRules.wanted(true, null).active)
        // A stored identity without an address is no sensor to follow either.
        assertFalse(DexcomG7WatchDirectRules.wanted(true, DexcomG7WatchDirectRules.sensorOf(paired().copy(lastMac = null))).active)
        assertFalse(DexcomG7WatchDirectRules.wanted(true, DexcomG7WatchDirectRules.sensorOf(paired(pin = "12"))).active)
    }

    @Test
    fun `the watch sends its readings back only when the loop may use them`() {
        val sensor = DexcomG7WatchDirectRules.sensorOf(paired())
        assertFalse(DexcomG7WatchDirectRules.wanted(true, sensor).sendReadings)
        assertTrue(DexcomG7WatchDirectRules.wanted(true, sensor, readingsToLoop = true).sendReadings)
        // Direct to watch off: nothing at all, the loop setting alone does nothing.
        assertFalse(DexcomG7WatchDirectRules.wanted(false, sensor, readingsToLoop = true).sendReadings)
        // Turning the loop setting on or off must reach the watch.
        assertTrue(
            DexcomG7WatchDirectRules.changed(
                DexcomG7WatchDirectRules.wanted(true, sensor),
                DexcomG7WatchDirectRules.wanted(true, sensor, readingsToLoop = true)
            )
        )
    }

    /** The watch pairs by itself, so a sensor asks it for the certificates too. */
    @Test
    fun `the watch gets the pairing certificates and new ones are sent at once`() {
        val sensor = DexcomG7WatchDirectRules.sensorOf(paired())
        val without = DexcomG7WatchDirectRules.wanted(true, sensor)
        val with = DexcomG7WatchDirectRules.wanted(true, sensor, pairingCerts = "parts")
        assertEquals("parts", with.pairingCerts)
        assertTrue(DexcomG7WatchDirectRules.changed(without, with))
        // A watch that is already paired works without them, so missing ones must not turn it off.
        assertTrue(without.active)
        // Nothing secret goes out while direct to watch is off.
        assertNull(DexcomG7WatchDirectRules.wanted(false, sensor, pairingCerts = "parts").pairingCerts)
    }

    @Test
    fun `a new production sensor after a promotion is a change`() {
        val before = DexcomG7WatchDirectRules.wanted(true, DexcomG7WatchDirectRules.sensorOf(paired()))
        val after = DexcomG7WatchDirectRules.wanted(true, DexcomG7WatchDirectRules.sensorOf(paired(mac = "AA:BB:CC:DD:EE:02", pin = "5937")))
        assertTrue(DexcomG7WatchDirectRules.changed(before, after))
        assertFalse(DexcomG7WatchDirectRules.changed(before, before.copy(sensorName = "other name")))
        assertTrue(DexcomG7WatchDirectRules.changed(null, before))
        assertTrue(DexcomG7WatchDirectRules.changed(before, EventData.CgmWatchDirect(active = false)))
    }

    @Test
    fun `a watch on the old sensor is out of step and is corrected at most once a minute`() {
        val wanted = DexcomG7WatchDirectRules.wanted(true, DexcomG7WatchDirectRules.sensorOf(paired()))
        val onOld = EventData.CgmWatchStatus(EventData.CgmWatchState.CONNECTED, address = "AA:BB:CC:DD:EE:99")
        val onNew = EventData.CgmWatchStatus(EventData.CgmWatchState.WAITING, address = "AA:BB:CC:DD:EE:01")
        assertFalse(DexcomG7WatchDirectRules.matches(wanted, onOld))
        assertTrue(DexcomG7WatchDirectRules.matches(wanted, onNew))
        assertTrue(DexcomG7WatchDirectRules.shouldCorrect(wanted, onOld, lastCorrectionAtMs = 0L, nowMs = 100_000L))
        assertFalse(DexcomG7WatchDirectRules.shouldCorrect(wanted, onOld, lastCorrectionAtMs = 90_000L, nowMs = 100_000L))
        assertFalse(DexcomG7WatchDirectRules.shouldCorrect(wanted, onNew, lastCorrectionAtMs = 0L, nowMs = 100_000L))
    }

    @Test
    fun `a revoked watch must report off and a watch that cannot run it is left alone`() {
        val off = EventData.CgmWatchDirect(active = false)
        assertTrue(DexcomG7WatchDirectRules.matches(off, EventData.CgmWatchStatus(EventData.CgmWatchState.OFF)))
        assertFalse(DexcomG7WatchDirectRules.matches(off, EventData.CgmWatchStatus(EventData.CgmWatchState.CONNECTED, address = "AA")))
        assertTrue(DexcomG7WatchDirectRules.matches(off, EventData.CgmWatchStatus(EventData.CgmWatchState.NOT_SUPPORTED)))
    }

    @Test
    fun `the sensor never prints its pairing code`() {
        val sensor = DexcomG7WatchDirectRules.sensorOf(paired(pin = "4826"))
        assertFalse(sensor.toString().contains("4826"))
    }
}
