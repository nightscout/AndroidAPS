package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.LittleEndianBytes
import app.aaps.plugins.dexcomg7.driver.parse.G7ExtendedVersionRx
import app.aaps.plugins.dexcomg7.driver.warmup.G7WarmupClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The sensor says how long it warms up (0x52) only after its first glucose message. The end of the warm-up on the screen
 * must be right at once, not with the next message five minutes later (iPhone test, 2026-12-25: a 15-day sensor showed
 * 30 minutes first and 62 minutes later).
 */
class G7EgvWarmupLengthTest {

    private val states = mutableListOf<G7WarmupState>()
    private var info: G7ExtendedVersionRx? = null

    private fun run(vararg packets: ByteArray) {
        val gatt = FakeG7Gatt().apply {
            connected = true
            closeLinkWhenControlRunsOut = true
            controlPackets.addAll(packets)
        }
        G7EgvSession(
            gatt = gatt,
            onWarmup = { states += it },
            askSensorInfo = { info == null },
            onSensorInfo = { info = it },
            onLongWarmup = { if (info == null) info = it },
            warmupMs = { info?.warmupMs ?: G7WarmupClock.DEFAULT_WARMUP_MS },
        ).run(shouldContinue = { true }, notifyTimeoutMs = 1L)
    }

    @Test
    fun `the warm-up is reported again when the sensor has said how long it is`() {
        run(glucose(ageSeconds = 60, state = WARMING_UP), hex(ANSWER_15_DAYS))

        assertEquals(listOf(29 * MINUTE, 61 * MINUTE), states.map { it.remainingMs })
        // The same message again: the sensor did not start at another time.
        assertNotNull(states.first().sensorStartEpochMs)
        assertEquals(1, states.map { it.sensorStartEpochMs }.distinct().size)
        assertEquals(states.first().sensorStartEpochMs!! + 62 * MINUTE, states.last().endsAtEpochMs)
        assertEquals(1, states.map { it.sensorStateCode }.distinct().size)
    }

    @Test
    fun `the warm-up is reported again when the sensor does not answer and warms up for long`() {
        run(glucose(ageSeconds = 50 * 60, state = WARMING_UP))

        assertEquals(listOf(0L, 12 * MINUTE), states.map { it.remainingMs })
    }

    @Test
    fun `a warm-up of known length is reported once`() {
        info = G7ExtendedVersionRx.FIFTEEN_DAY

        run(glucose(ageSeconds = 60, state = WARMING_UP), hex(ANSWER_15_DAYS))

        assertEquals(listOf(61 * MINUTE), states.map { it.remainingMs })
    }

    /** The answer can come after another glucose message. Then it must not bring back a warm-up that is over. */
    @Test
    fun `a sensor that has failed is not reported as warming up again`() {
        run(glucose(ageSeconds = 1_700, state = WARMING_UP), glucose(ageSeconds = 1_720, state = SENSOR_FAILED), hex(ANSWER_15_DAYS))

        assertNotNull(info)
        assertEquals(listOf(G7WarmupState.Phase.WARMING, G7WarmupState.Phase.FAILED), states.map { it.phase })
        assertNull(states.last().endsAtEpochMs)
    }

    /** A glucose message (0x4e) of a sensor that was started [ageSeconds] ago. */
    private fun glucose(ageSeconds: Int, state: Int): ByteArray {
        val buf = LittleEndianBytes(ByteArray(19))
        buf.put(0x4e.toByte())
        buf.put(0x00)
        buf.putInt(ageSeconds)
        buf.putShort(1) // sequence
        buf.putShort(0)
        buf.putShort(5) // age of the value
        buf.putShort(120)
        buf.put(state.toByte())
        buf.put(0) // trend
        buf.putShort(0) // predicted
        buf.put(0)
        return buf.array()
    }

    private fun hex(text: String): ByteArray =
        text.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private companion object {

        const val MINUTE = 60_000L
        const val WARMING_UP = 0x02
        const val SENSOR_FAILED = 0x19

        /** The real answer of a 15-day G7, see [G7ExtendedVersionRx]. */
        const val ANSWER_15_DAYS = "52 00 406f1400 880e 00010a04 ff 1100"
    }
}
