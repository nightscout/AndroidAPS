package app.aaps.plugins.source.libre2.emulator

import app.aaps.core.interfaces.source.emulator.EmulatedCgmRequest
import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.ble.Libre2BleListener
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.plugins.source.libre2.ble.Libre2SensorLink
import app.aaps.plugins.source.libre2.ports.Libre2Link
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The real [Libre2SensorLink] with the emulated Libre 2, in virtual time: the same link and the same emulated Bluetooth as
 * in the scenario tests of the app (`_docs/CGM_DRIVER_ACCEPTANCE.md`, T2 and S4).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Libre2EmulatedLinkTest {

    private class Rig(test: TestScope) : Libre2BleListener {

        val clock = { START + test.testScheduler.currentTime }
        val emulator = Libre2Emulator(null, test.backgroundScope, clock).also { it.control.setAgeOfLastReading(30_000L) }
        val link = Libre2SensorLink(emulator.central, this, timer = { delay(it) }, now = clock, dispatcher = StandardTestDispatcher(test.testScheduler))

        /** The sensor minute of each frame. */
        val minutes = mutableListOf<Int>()
        var pairingLost = 0
        private var unlockCount = 0

        /** An NFC scan that pairs the sensor on the body, as `Libre2Manager` does it. */
        suspend fun pair(): Libre2Sensor {
            val scan = EmulatedLibre2Reader(emulator).scan(EmulatedLibre2Tag(emulator.tagId()), enableStreaming = true, allowActivation = true, nowMillis = clock())
            val streaming = checkNotNull(scan.streaming)
            unlockCount = 0
            return Libre2Sensor(
                uid = scan.uid, info = scan.info, generation = scan.generation, serial = scan.serial, sensorState = scan.sensorState,
                address = streaming.address, enableCode = streaming.enableCode
            )
        }

        override fun gen1UnlockPayload(sensor: Libre2Sensor): ByteArray =
            EmulatedLibre2Algorithm(emulator).streamingUnlockPayload(sensor.uid, sensor.info, sensor.enableCode, ++unlockCount)

        override fun onFrame(sensor: Libre2Sensor, frame: ByteArray, plaintext: Boolean) {
            val (uid, minute) = checkNotNull(EmulatedLibre2Format.readFrame(frame))
            assertContentEquals(sensor.uid, uid)
            minutes += minute
        }

        override fun onPairingLost(link: Libre2Link, sensor: Libre2Sensor) {
            pairingLost++
        }
    }

    /** With a sensor that is paired and has sent its first frame. */
    private fun run(body: suspend TestScope.(Rig) -> Unit) = runTest {
        val rig = Rig(this)
        try {
            rig.link.connect(rig.pair())
            pass(1_000)
            assertEquals(listOf(rig.emulator.sensorMinute()), rig.minutes)
            body(rig)
        } finally {
            rig.link.close()
        }
    }

    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun aFrameComesEachMinute() = run { rig ->
        val first = rig.minutes.single()
        pass(10 * MINUTE)
        assertEquals((first..first + 10).toList(), rig.minutes)
        assertEquals(Libre2ConnectionState.STREAMING, rig.link.state.value)
        assertEquals(1, rig.emulator.control.state().links)
    }

    @Test
    fun outOfRangeAndBack() = run { rig ->
        rig.emulator.control.setOutOfRange(true)
        pass(10 * MINUTE)
        assertEquals(1, rig.minutes.size)
        assertEquals(Libre2ConnectionState.CONNECTING, rig.link.state.value)

        rig.emulator.control.setOutOfRange(false)
        pass(2_000)
        assertEquals(rig.emulator.sensorMinute(), rig.minutes.last())
        // The minutes without a link are missing.
        assertEquals(2, rig.minutes.size)
        assertEquals(0, rig.pairingLost)
    }

    @Test
    fun bluetoothOffAndOn() = run { rig ->
        rig.emulator.control.setBluetoothOn(false)
        pass(10 * MINUTE)
        assertEquals(1, rig.minutes.size)
        assertEquals(Libre2ConnectionState.WAITING, rig.link.state.value)

        rig.emulator.control.setBluetoothOn(true)
        pass(1_000)
        assertEquals(rig.emulator.sensorMinute(), rig.minutes.last())
        assertEquals(2, rig.minutes.size)
        assertEquals(0, rig.pairingLost)
    }

    @Test
    fun aBrokenLinkComesBack() = run { rig ->
        val first = rig.minutes.single()
        rig.emulator.control.breakLinkAt(EmulatedCgmRequest.READING)
        pass(3 * MINUTE)
        assertEquals(2, rig.emulator.control.state().links)
        assertEquals(listOf(first, first + 2, first + 3), rig.minutes)
    }

    @Test
    fun aLostFrameKeepsTheLink() = run { rig ->
        val first = rig.minutes.single()
        rig.emulator.control.loseAnswer(EmulatedCgmRequest.READING)
        pass(3 * MINUTE)
        assertEquals(1, rig.emulator.control.state().links)
        assertEquals(listOf(first, first + 2, first + 3), rig.minutes)
    }

    @Test
    fun aSensorThatForgotThePhoneIsPairedAgain() = run { rig ->
        rig.emulator.control.forgetPhone()
        pass(MINUTE)
        assertEquals(1, rig.pairingLost)
        assertEquals(Libre2ConnectionState.IDLE, rig.link.state.value)
        val before = rig.minutes.size

        rig.link.connect(rig.pair())
        pass(MINUTE)
        assertTrue(rig.minutes.size > before, "${rig.minutes.size}")
        assertEquals(1, rig.pairingLost)
    }

    /** The old sensor is off the body: its link ends and brings nothing any more. */
    @Test
    fun aNewSensorEndsTheLinkOfTheOneBefore() = run { rig ->
        rig.emulator.newSensor()
        pass(20 * MINUTE)
        assertEquals(1, rig.minutes.size)
        assertEquals(Libre2ConnectionState.CONNECTING, rig.link.state.value)
        assertEquals(0, rig.pairingLost)
    }

    private companion object {

        const val START = 1_800_000_000_000L
        const val MINUTE = Libre2Emulator.MINUTE_MS
    }
}
