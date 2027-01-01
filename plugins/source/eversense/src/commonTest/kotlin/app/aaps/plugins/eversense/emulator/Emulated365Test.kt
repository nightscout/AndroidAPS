package app.aaps.plugins.eversense.emulator

import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.plugins.eversense.EversenseDriver
import app.aaps.plugins.eversense.EversenseDriver.ConnectionState
import app.aaps.plugins.eversense.FakeNetwork
import app.aaps.plugins.eversense.MemoryStore
import app.aaps.plugins.eversense.RecordingWatcher
import app.aaps.plugins.eversense.advance
import app.aaps.plugins.eversense.enums.EversenseAlarm
import app.aaps.plugins.eversense.models.EversenseSecureState
import app.aaps.plugins.eversense.packets.AlarmOptions365
import app.aaps.plugins.eversense.packets.e365.LogType
import app.aaps.plugins.eversense.protocol.PacketTime
import app.aaps.plugins.eversense.util.EversenseCrypto365Util
import app.aaps.plugins.eversense.util.StorageKeys
import app.aaps.shared.tests.AAPSLoggerTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The real driver against the emulated 365, over the emulated Bluetooth, in virtual time. The phone is registered with
 * the transmitter already (the sign-in shortcut), so no Eversense server is needed: the sign-in is the start alone,
 * and everything after it is encrypted with the session key both sides agreed. On iOS this runs the platform's own
 * crypto (ECDH, HKDF, AES) against the emulator's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Emulated365Test {

    private val store = MemoryStore()
    private val watcher = RecordingWatcher()

    private class Rig(val driver: EversenseDriver, val transmitter: EversenseTransmitterEmulator, val peripheral: Eversense365Peripheral)

    private fun run(prepare: (EversenseTransmitterEmulator) -> Unit = {}, body: suspend TestScope.(Rig) -> Unit) {
        val dispatcher = StandardTestDispatcher()
        PacketTime.withClock({ START + dispatcher.scheduler.currentTime }) {
            runTest(dispatcher) {
                val transmitter = EversenseTransmitterEmulator(name = "D3650001", address = "00:EE:00:36:50:01", now = { START + testScheduler.currentTime })
                prepare(transmitter)
                val peripheral = Eversense365Peripheral(transmitter, scope = backgroundScope, keepAliveInterval = 5.minutes)
                val central = EmulatedBleCentral(scope = backgroundScope).also { it.add(peripheral) }
                registeredPhone(transmitter)
                val driver = EversenseDriver(central, store, AAPSLoggerTest(), FakeNetwork(), dispatcher)
                driver.addWatcher(watcher)
                try {
                    body(Rig(driver, transmitter, peripheral))
                } finally {
                    driver.stop()
                }
            }
        }
    }

    /** A 365 paired with a login, and this phone registered with it: its keys made, the shortcut allowed */
    private fun registeredPhone(transmitter: EversenseTransmitterEmulator) {
        store.values[StorageKeys.SECURE_STATE] = Json.encodeToString(EversenseSecureState().apply {
            username = "user@example.com"
            password = "secret"
            model = "E365_OTHER"
        })
        EversenseCrypto365Util(store, AAPSLoggerTest()).generateKeyPairIfNotExists()
        EversenseCrypto365Util(store, AAPSLoggerTest()).allowUseShortcut()
        store.values[StorageKeys.REMOTE_DEVICE_KEY] = transmitter.address
        store.values[StorageKeys.REMOTE_DEVICE_NAME] = transmitter.name
    }

    private fun readings() = watcher.reads.flatten()

    @Test fun signsInWithTheShortcutAndDeliversTheReading() = run { rig ->
        rig.driver.start()
        advance(10_000)

        assertEquals(ConnectionState.READY, rig.driver.connectionState.value)
        assertTrue(rig.peripheral.signedIn)
        val newest = readings().maxBy { it.datetime }
        assertEquals(rig.transmitter.latestReading().timestamp, newest.datetime)
        assertEquals(rig.transmitter.latestReading().glucoseMgDl, newest.glucoseInMgDl)
        val state = rig.driver.getCurrentState()
        assertEquals(85, state.batteryPercentage)
        assertEquals("D3650001", state.transmitterName)
        assertEquals("E0123456789ABCDE", state.sensorSerialNumber)
    }

    @Test fun theFirst365UploadStartsInTheLast24HoursOfTheGlucoseLog() = run { rig ->
        rig.driver.start()
        advance(10_000)
        rig.peripheral.notificationFragmentDelay = 300.milliseconds
        val serial = rig.driver.getCurrentState().transmitterSerialNumber
        val cutoff = START - 24.hours.inWholeMilliseconds
        val first = rig.driver.read365UploadPage(serial, LogType.GLUCOSE, null, null, cutoff)

        assertEquals(first.lastAvailable - 288, first.glucose.first().recordNumber)
        assertEquals(5, first.glucose.size)
        assertEquals(ConnectionState.READY, rig.driver.connectionState.value)
        assertTrue(first.glucose.all { it.datetime >= cutoff })

        val lastUploaded = requireNotNull(first.lastRecord)
        val resumed = rig.driver.read365UploadPage(serial, LogType.GLUCOSE, lastUploaded, null, null)
        assertEquals(lastUploaded + 1, resumed.glucose.first().recordNumber)
        assertEquals(ConnectionState.READY, rig.driver.connectionState.value)
    }

    @Test fun theKeepAliveBringsTheNextReadingWhenThePollingWindowEnds() = run { rig ->
        rig.peripheral.keepAliveInterval = 375.seconds
        rig.driver.start()
        advance(10_000)
        val first = readings().maxOf { it.datetime }
        rig.transmitter.setClock(PacketTime.nowMillis() - 72_000L, 0)

        advance(357_000)
        assertEquals(first, readings().maxOf { it.datetime })

        advance(20_000)
        assertEquals(first + 300_000L, readings().maxOf { it.datetime })
        assertEquals(ConnectionState.READY, rig.driver.connectionState.value)
    }

    @Test fun theLiveReadKeepsPollingAfterSixSeconds() = run { rig ->
        rig.peripheral.keepAliveInterval = 345.seconds
        rig.driver.start()
        advance(10_000)
        val first = readings().maxOf { it.datetime }
        rig.transmitter.setClock(PacketTime.nowMillis() - 23_000L, 0)

        advance(313_000)
        assertEquals(first, readings().maxOf { it.datetime })
        advance(4_000)
        assertEquals(listOf(first + 300_000L), readings().filter { it.datetime > first }.map { it.datetime })

        advance(40_000)
        assertEquals(1, readings().count { it.datetime == first + 300_000L })
        assertEquals(ConnectionState.READY, rig.driver.connectionState.value)
    }

    @Test fun theLiveReadGetsTheSampleBeforeALateKeepAlive() = run { rig ->
        rig.peripheral.keepAliveInterval = 345.seconds
        rig.driver.start()
        advance(10_000)
        val first = readings().maxOf { it.datetime }

        advance(292_000)
        assertEquals(listOf(first + 300_000L), readings().filter { it.datetime > first }.map { it.datetime })

        advance(50_000)
        assertEquals(1, readings().count { it.datetime == first + 300_000L })
        assertEquals(ConnectionState.READY, rig.driver.connectionState.value)
    }

    @Test fun theLiveReadRetriesWhenTheSampleIsNotYetAvailable() = run { rig ->
        rig.peripheral.keepAliveInterval = 345.seconds
        rig.driver.start()
        advance(10_000)
        val first = readings().maxOf { it.datetime }
        rig.transmitter.setClock(PacketTime.nowMillis() - 4_000L, 0)

        advance(293_000)
        assertEquals(first, readings().maxOf { it.datetime })

        advance(4_000)
        assertEquals(first + 300_000L, readings().maxOf { it.datetime })
    }

    /** After half an hour without a link, the readings of the gap come from the history log, each once. */
    @Test fun aGapIsFilledFromTheHistory() = run { rig ->
        rig.driver.start()
        advance(10_000)
        val before = readings().maxOf { it.datetime }

        rig.driver.stop()
        advance(30.minutes.inWholeMilliseconds)
        rig.driver.start()
        advance(10_000)

        val gap = readings().map { it.datetime }.filter { it > before }
        assertTrue(gap.size >= 5, "only ${gap.size} readings of the gap")
        assertEquals(gap.size, gap.toSet().size, "duplicates in $gap")
    }

    /** A transmitter clock a minute off is set at the full sync, to the second the 365 keeps. */
    @Test fun theFullSyncSetsTheClock() = run(prepare = { it.setClock(START + 60_000, 0) }) { rig ->
        rig.driver.start()
        advance(10_000)

        assertTrue(abs(rig.transmitter.clock() - PacketTime.nowMillis()) <= 1_000L, "clock ${rig.transmitter.clock()}, phone ${PacketTime.nowMillis()}")
    }

    @Test fun alarmThresholdsAreReadWrittenAndVerified() = run { rig ->
        rig.driver.start()
        advance(10_000)
        val before = requireNotNull(rig.driver.readAlarmThresholds())
        assertEquals(65, before.low)
        assertEquals(250, before.high)

        val rejected = rig.driver.writeAlarmThresholds(before, low = 100, high = 260, highEnabled = false)
        assertEquals(before, rejected)
        assertEquals(65, rig.transmitter.lowGlucoseAlarm)
        assertEquals(250, rig.transmitter.highGlucoseAlarm)

        val confirmed = requireNotNull(rig.driver.writeAlarmThresholds(before, low = 75, high = 260, highEnabled = false))
        assertEquals(75, confirmed.low)
        assertEquals(260, confirmed.high)
        assertEquals(false, confirmed.highEnabled)

        val stale = rig.driver.writeAlarmThresholds(before, low = 70, high = 250, highEnabled = true)
        assertEquals(confirmed, stale)
        assertEquals(75, rig.transmitter.lowGlucoseAlarm)
        assertEquals(260, rig.transmitter.highGlucoseAlarm)
        assertEquals(false, rig.transmitter.highGlucoseAlarmEnabled)

        val enabled = requireNotNull(rig.driver.writeAlarmThresholds(confirmed, low = 75, high = 260, highEnabled = true))
        assertEquals(confirmed.copy(highEnabled = true), enabled)
        assertTrue(rig.transmitter.highGlucoseAlarmEnabled)
    }

    @Test fun highSnoozeAndDoNotDisturbAreWrittenAndReadBack() = run { rig ->
        rig.driver.start()
        advance(10_000)
        val before = requireNotNull(rig.driver.readAlarmThresholds())
        assertEquals(AlarmOptions365(doNotDisturb = false, highSnoozeMinutes = 30), before.options365)

        val rejected = rig.driver.writeAlarmThresholds(
            before, before.low, before.high, before.highEnabled, AlarmOptions365(doNotDisturb = true, highSnoozeMinutes = 16)
        )
        assertEquals(before, rejected)
        assertEquals(false, rig.transmitter.doNotDisturb)
        assertEquals(30, rig.transmitter.highGlucoseSnoozeMinutes)

        val enabled = AlarmOptions365(doNotDisturb = true, highSnoozeMinutes = 180)
        val confirmed = requireNotNull(rig.driver.writeAlarmThresholds(before, before.low, before.high, before.highEnabled, enabled))
        assertEquals(before.copy(options365 = enabled), confirmed)
        assertTrue(rig.transmitter.doNotDisturb)
        assertEquals(180, rig.transmitter.highGlucoseSnoozeMinutes)

        val disabled = AlarmOptions365(doNotDisturb = false, highSnoozeMinutes = 15)
        assertEquals(
            before.copy(options365 = disabled),
            rig.driver.writeAlarmThresholds(confirmed, confirmed.low, confirmed.high, confirmed.highEnabled, disabled)
        )
        assertEquals(false, rig.transmitter.doNotDisturb)
        assertEquals(15, rig.transmitter.highGlucoseSnoozeMinutes)
    }

    @Test fun aCalibrationReachesTheTransmitter() = run { rig ->
        rig.driver.start()
        advance(10_000)

        assertTrue(rig.driver.sendCalibration(110))
        assertEquals(listOf(110), rig.transmitter.calibrations)
    }

    @Test fun theSignalIsReadForThePlacementGuide() = run { rig ->
        rig.driver.start()
        advance(10_000)

        assertEquals(60, rig.driver.readSignalStrength())
    }

    @Test fun anAlarmTheTransmitterPushesReachesThePlugin() = run { rig ->
        rig.driver.start()
        advance(10_000)

        rig.peripheral.pushAlarm(rig.peripheral.link!!, EversenseAlarm.LOW_GLUCOSE.code)
        advance(1_000)

        assertTrue(EversenseAlarm.LOW_GLUCOSE in watcher.alarms.map { it.code })
    }

    private companion object {

        /** The wall clock at virtual time 0 */
        const val START = 1_800_000_000_000L
    }
}
