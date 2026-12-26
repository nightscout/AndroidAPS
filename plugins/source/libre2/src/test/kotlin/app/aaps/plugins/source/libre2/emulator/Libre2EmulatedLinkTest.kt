package app.aaps.plugins.source.libre2.emulator

import app.aaps.core.interfaces.source.emulator.EmulatedCgmRequest
import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.ble.Libre2BleListener
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.plugins.source.libre2.ble.Libre2SensorLink
import app.aaps.plugins.source.libre2.ports.Libre2Link
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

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
        fun pair(): Libre2Sensor {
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
            assertThat(uid).isEqualTo(sensor.uid)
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
            assertThat(rig.minutes).containsExactly(rig.emulator.sensorMinute())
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
        assertThat(rig.minutes).isEqualTo((first..first + 10).toList())
        assertThat(rig.link.state.value).isEqualTo(Libre2ConnectionState.STREAMING)
        assertThat(rig.emulator.control.state().links).isEqualTo(1)
    }

    @Test
    fun outOfRangeAndBack() = run { rig ->
        rig.emulator.control.setOutOfRange(true)
        pass(10 * MINUTE)
        assertThat(rig.minutes).hasSize(1)
        assertThat(rig.link.state.value).isEqualTo(Libre2ConnectionState.CONNECTING)

        rig.emulator.control.setOutOfRange(false)
        pass(2_000)
        assertThat(rig.minutes.last()).isEqualTo(rig.emulator.sensorMinute())
        // The minutes without a link are missing.
        assertThat(rig.minutes).hasSize(2)
        assertThat(rig.pairingLost).isEqualTo(0)
    }

    @Test
    fun bluetoothOffAndOn() = run { rig ->
        rig.emulator.control.setBluetoothOn(false)
        pass(10 * MINUTE)
        assertThat(rig.minutes).hasSize(1)
        assertThat(rig.link.state.value).isEqualTo(Libre2ConnectionState.WAITING)

        rig.emulator.control.setBluetoothOn(true)
        pass(1_000)
        assertThat(rig.minutes.last()).isEqualTo(rig.emulator.sensorMinute())
        assertThat(rig.minutes).hasSize(2)
        assertThat(rig.pairingLost).isEqualTo(0)
    }

    @Test
    fun aBrokenLinkComesBack() = run { rig ->
        val first = rig.minutes.single()
        rig.emulator.control.breakLinkAt(EmulatedCgmRequest.READING)
        pass(3 * MINUTE)
        assertThat(rig.emulator.control.state().links).isEqualTo(2)
        assertThat(rig.minutes).containsExactly(first, first + 2, first + 3).inOrder()
    }

    @Test
    fun aLostFrameKeepsTheLink() = run { rig ->
        val first = rig.minutes.single()
        rig.emulator.control.loseAnswer(EmulatedCgmRequest.READING)
        pass(3 * MINUTE)
        assertThat(rig.emulator.control.state().links).isEqualTo(1)
        assertThat(rig.minutes).containsExactly(first, first + 2, first + 3).inOrder()
    }

    @Test
    fun aSensorThatForgotThePhoneIsPairedAgain() = run { rig ->
        rig.emulator.control.forgetPhone()
        pass(MINUTE)
        assertThat(rig.pairingLost).isEqualTo(1)
        assertThat(rig.link.state.value).isEqualTo(Libre2ConnectionState.IDLE)
        val before = rig.minutes.size

        rig.link.connect(rig.pair())
        pass(MINUTE)
        assertThat(rig.minutes.size).isGreaterThan(before)
        assertThat(rig.pairingLost).isEqualTo(1)
    }

    /** The old sensor is off the body: its link ends and brings nothing any more. */
    @Test
    fun aNewSensorEndsTheLinkOfTheOneBefore() = run { rig ->
        rig.emulator.newSensor()
        pass(20 * MINUTE)
        assertThat(rig.minutes).hasSize(1)
        assertThat(rig.link.state.value).isEqualTo(Libre2ConnectionState.CONNECTING)
        assertThat(rig.pairingLost).isEqualTo(0)
    }

    private companion object {

        const val START = 1_800_000_000_000L
        const val MINUTE = Libre2Emulator.MINUTE_MS
    }
}
