package app.aaps.plugins.source.libre2.decoding

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The decoder must not throw, whatever a sensor or an old state file gives it. All inputs are random. */
class Libre2DecoderInputTest {

    private val random = Random(1)
    private val uid = random.nextBytes(8)

    /** Later than every start that a random state can have, and a normal time for the others. */
    private val times = longArrayOf(0L, 1_700_000_000_000L, 1_800_000_000_000L, 5_000_000_000_000L)

    private fun info(type: Int) = random.nextBytes(6).also { it[2] = type.toByte() }

    /** A memory with right checksums and with pointers that fit the age. The rest is random. */
    private fun memory(age: Int): ByteArray {
        val fram = random.nextBytes(FRAM_SIZE)
        fram[4] = random.nextInt(2, 5).toByte()
        fram.putU16(316, age)
        val lastAge = if (random.nextBoolean()) 0 else random.nextInt(65536)
        fram.putU16(0x146, lastAge)
        fram[26] = ((if (lastAge != 0 && age >= lastAge) lastAge else age) and 15).toByte()
        fram[27] = random.nextInt(32).toByte()
        for ((from, to) in listOf(0 to 24, 24 to 320, 320 to FRAM_SIZE)) fram.putU16(from, crc16(fram, from + 2, to))
        return fram
    }

    private fun frame(minute: Int): ByteArray {
        val payload = random.nextBytes(PAYLOAD_SIZE)
        payload.putU16(40, minute)
        payload.putU16(42, crc16(payload, 0, 42))
        return random.nextBytes(2) + payload
    }

    /** A state with a right header and checksum, for a sensor of 15 days. What is in it is random. */
    private fun randomState(from: ByteArray): ByteArray {
        val state = from.copyOf()
        val settings = random.nextBytes(SETTINGS_SIZE)
        settings.putU16(Libre2State.WEAR_MINUTES, LIBRE_PLUS_WEAR_MINUTES)
        // The minute of the last result, or nearly every call would be older than it.
        settings.putU16(Libre2State.RESULT, random.nextInt(200))
        settings.putI32(Libre2State.START, sensorSeconds(1_700_000_000_000L) - random.nextInt(1, 1_300_000))
        settings.putU16(SETTINGS_SIZE - 2, crc16(settings, 0, SETTINGS_SIZE - 2))
        settings.copyInto(state, 12)
        return state
    }

    @Test
    fun `random memories and frames and states never throw`() {
        val info = info(0x31)
        val first = checkNotNull(Libre2Decoder.processScan(info, memory(600), null, times[1], 0)).state
        var accepted = 0

        repeat(20_000) {
            val age = if (it % 2 == 0) random.nextInt(200, 22_000) else random.nextInt(65536)
            val state = randomState(first)
            val now = times[if (it % 4 == 0) random.nextInt(times.size) else 1]
            val result =
                if (random.nextBoolean()) Libre2Decoder.processScan(info, memory(age), state, now, 0)
                else Libre2Decoder.processStream(uid, info, frame(age), state, now, plaintext = true)
            if (result != null) accepted++
        }

        // Most must get through to the calculation, or this tests nothing.
        assertTrue(accepted > 10_000, "$accepted")
    }

    @Test
    fun `bytes of a wrong length give nothing`() {
        val info = info(0x31)
        val memory = memory(600)
        val state = checkNotNull(Libre2Decoder.processScan(info, memory, null, times[1], 0)).state
        for (size in listOf(0, 1, 5, 7, 45, 47, 343, 345)) {
            val wrong = ByteArray(size)
            assertEquals(-1, Libre2Decoder.securityGeneration(wrong))
            assertNull(Libre2Decoder.patchMetadata(wrong))
            assertFalse(Libre2Decoder.needsActivation(wrong))
            assertNull(Libre2Decoder.decryptFram(wrong, info, memory))
            assertNull(Libre2Decoder.decryptFram(uid, wrong, memory))
            assertNull(Libre2Decoder.decryptFram(uid, info, wrong))
            assertNull(Libre2Decoder.activationPayload(wrong, info))
            assertNull(Libre2Decoder.enableStreamingPayload(wrong, info, 1))
            assertNull(Libre2Decoder.streamingUnlockPayload(uid, wrong, 1, 1))
            assertNull(Libre2Decoder.processScan(wrong, memory, null, times[1], 0))
            assertNull(Libre2Decoder.processScan(info, wrong, null, times[1], 0))
            assertNull(Libre2Decoder.processStream(uid, info, wrong, state, times[1], false))
            assertNull(Libre2Decoder.processStream(uid, info, frame(601), wrong, times[1], true))
        }
    }

    @Test
    fun `messages of a wrong length do not log in`() {
        val session = checkNotNull(Libre2Gen2Session.open(1, uid))
        for (size in 0..40) {
            val wrong = random.nextBytes(size)
            assertNull(session.nfcRequest(0x1f, wrong))
            if (size != 14) assertNull(session.bleRequest(0x1f, ByteArray(12), wrong))
            assertFalse(session.acceptNfc(wrong))
            assertFalse(session.acceptBle(wrong))
            assertNull(session.readNfcReply(wrong, 9))
            assertNull(session.decryptNfc(0, 3, wrong))
            assertNull(session.decryptBle(wrong))
        }
    }
}
