package app.aaps.plugins.source.libre2.nfc

import app.aaps.plugins.source.libre2.decoding.SENSOR_EPOCH_SECONDS
import app.aaps.plugins.source.libre2.decoding.bytesOf
import app.aaps.plugins.source.libre2.decoding.hex
import app.aaps.plugins.source.libre2.nfc.ScriptedNfcSensor.Fault
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The commands that [Libre2Nfc] sends to a sensor. Some of them change the sensor for good: they start it, or they end its
 * pairing with another phone. So the tests check the whole list of commands, and how often each one is sent.
 */
class Libre2NfcTest {

    /** Gen 1. The commands for this uid and [CODE] are from `libre2-calls.txt`. */
    private fun gen1(state: Int = 3, age: Int = 5000) = ScriptedNfcSensor(bytesOf("c1dd4c7267f0768b"), bytesOf("42333073465a"), state, age)
    private fun gen2(state: Int = 3, age: Int = 5000) = ScriptedNfcSensor(bytesOf("a1a2a3a4a5a67ae0"), bytesOf("2c0a3a080000"), state, age)

    // ---- gen 1 ----

    @Test
    fun `a gen 1 sensor is only read when nothing else is asked`() = runTest {
        val sensor = gen1()
        val nfc = ScanOverNfc(sensor)

        val scan = nfc.scan()

        assertEquals(listOf(INFO) + GEN1_READ, sensor.commands)
        assertEquals(hex(sensor.fram()), hex(scan.fram))
        assertEquals("c1dd4c7267f0768b", hex(scan.uid))
        assertEquals("42333073465a", hex(scan.info))
        assertEquals(1, scan.generation)
        assertEquals(3, scan.family)
        assertEquals(3, scan.sensorState)
        assertEquals(60, scan.warmupMinutes)
        assertEquals(14 * 24 * 60, scan.wearMinutes)
        assertFalse(scan.activated)
        assertFalse(scan.needsActivation)
        assertNull(scan.streaming)
        assertEquals(1, nfc.connects)
        assertEquals(1, nfc.closes)
    }

    @Test
    fun `a gen 1 sensor is paired with the code of the phone time`() = runTest {
        val sensor = gen1()

        val streaming = checkNotNull(ScanOverNfc(sensor).scan(enableStreaming = true, nowMillis = CODE_MILLIS).streaming)

        assertEquals(listOf(INFO) + GEN1_READ + GEN1_ENABLE, sensor.commands)
        assertEquals("61:52:43:34:25:16", streaming.address)
        assertEquals(CODE, streaming.enableCode)
        assertNull(streaming.provisioning)
    }

    @Test
    fun `a new gen 1 sensor is not written to without the consent to start it`() = runTest {
        val sensor = gen1(state = 1, age = 0)

        val scan = ScanOverNfc(sensor).scan(enableStreaming = true, nowMillis = CODE_MILLIS)

        assertEquals(listOf(INFO) + GEN1_READ, sensor.commands)
        assertTrue(scan.needsActivation)
        assertFalse(scan.activated)
        assertNull(scan.streaming)
        assertEquals(1, sensor.state)
    }

    @Test
    fun `a new gen 1 sensor is started and read again and paired`() = runTest {
        val sensor = gen1(state = 1, age = 0)

        val scan = ScanOverNfc(sensor).scan(enableStreaming = false, allowActivation = true, nowMillis = CODE_MILLIS)

        assertEquals(listOf(INFO) + GEN1_READ + GEN1_ACTIVATE + GEN1_READ + GEN1_ENABLE, sensor.commands)
        assertTrue(scan.activated)
        assertFalse(scan.needsActivation)
        assertEquals(2, scan.sensorState)
        assertEquals(CODE, scan.streaming?.enableCode)
    }

    @Test
    fun `the consent to start a sensor does nothing to one that runs`() = runTest {
        val sensor = gen1()

        val scan = ScanOverNfc(sensor).scan(allowActivation = true)

        assertEquals(listOf(INFO) + GEN1_READ, sensor.commands)
        assertFalse(scan.activated)
    }

    @Test
    fun `a sensor that is over or failed is not paired`() = runTest {
        for (state in 4..6) {
            val sensor = gen1(state = state)

            val scan = ScanOverNfc(sensor).scan(enableStreaming = true, nowMillis = CODE_MILLIS)

            assertEquals(listOf(INFO) + GEN1_READ, sensor.commands, "state $state")
            assertEquals(state, scan.sensorState)
            assertNull(scan.streaming)
        }
    }

    @Test
    fun `the recorder gets the memory as the sensor sent it`() = runTest {
        val sensor = gen1()
        val nfc = ScanOverNfc(sensor)

        nfc.scan()

        val (uid, info, fram) = nfc.raw.single()
        assertEquals("c1dd4c7267f0768b", hex(uid))
        assertEquals("42333073465a", hex(info))
        assertEquals(hex(sensor.rawFram()), hex(fram))
    }

    // ---- gen 2 ----

    @Test
    fun `a gen 2 sensor is only read when nothing else is asked`() = runTest {
        val sensor = gen2()
        val nfc = ScanOverNfc(sensor)

        val scan = nfc.scan()

        assertEquals(listOf("info") + GEN2_LOGIN + "authenticate" + GEN2_READ, sensor.gen2Commands())
        assertEquals(hex(sensor.fram()), hex(scan.fram))
        assertEquals(2, scan.generation)
        assertNull(scan.streaming)
        assertEquals(emptyList(), nfc.raw)
        assertEquals(1, nfc.closes)
    }

    @Test
    fun `a gen 2 sensor is paired with a login of its own`() = runTest {
        val sensor = gen2()

        val streaming = checkNotNull(ScanOverNfc(sensor).scan(enableStreaming = true, nowMillis = CODE_MILLIS).streaming)

        assertEquals(listOf("info") + GEN2_LOGIN + "authenticate" + GEN2_READ + GEN2_LOGIN + "enable streaming", sensor.gen2Commands())
        assertEquals("61:52:43:34:25:16", streaming.address)
        assertEquals(0, streaming.enableCode)
        // Prefix and salt of the login, three bytes from the sensor, and the number of its root key.
        assertEquals(hex(sensor.streamPrefix + sensor.salt + sensor.streamingBytes + byteArrayOf(1, 0)), hex(checkNotNull(streaming.provisioning)))
    }

    @Test
    fun `a new gen 2 sensor is not written to without the consent to start it`() = runTest {
        val sensor = gen2(state = 1, age = 0)

        val scan = ScanOverNfc(sensor).scan(enableStreaming = true)

        assertEquals(listOf("info") + GEN2_LOGIN + "authenticate" + GEN2_READ, sensor.gen2Commands())
        assertTrue(scan.needsActivation)
        assertEquals(1, sensor.state)
    }

    @Test
    fun `a new gen 2 sensor is started and read again and paired`() = runTest {
        val sensor = gen2(state = 1, age = 0)

        val scan = ScanOverNfc(sensor).scan(allowActivation = true)

        val read = GEN2_LOGIN + "authenticate" + GEN2_READ
        assertEquals(listOf("info") + read + GEN2_LOGIN + "activate" + read + GEN2_LOGIN + "enable streaming", sensor.gen2Commands())
        assertTrue(scan.activated)
        assertEquals(2, scan.sensorState)
        assertEquals(12, scan.streaming?.provisioning?.size)
    }

    // ---- faults ----

    @Test
    fun `a command without an answer is sent up to five times`() = runTest {
        val sensor = gen1()
        sensor.failFirst(4, GEN1_READ.first()) { Fault.NO_ANSWER }

        ScanOverNfc(sensor).scan()

        assertEquals(listOf(INFO) + List(5) { GEN1_READ.first() } + GEN1_READ.drop(1), sensor.commands)
    }

    @Test
    fun `a command that the sensor refuses is sent up to five times`() = runTest {
        val sensor = gen1()
        sensor.failFirst(4, INFO) { Fault.ERROR_STATUS }

        ScanOverNfc(sensor).scan()

        assertEquals(List(5) { INFO } + GEN1_READ, sensor.commands)
    }

    @Test
    fun `after five failed reads the scan ends`() = runTest {
        val sensor = gen1()
        sensor.failFirst(5, GEN1_READ[3]) { Fault.NO_ANSWER }
        val nfc = ScanOverNfc(sensor)

        assertFailsWith<NfcFailure.ReadFailed> { nfc.scan(enableStreaming = true) }

        assertEquals(listOf(INFO) + GEN1_READ.take(3) + List(5) { GEN1_READ[3] }, sensor.commands)
        assertEquals(1, nfc.closes)
    }

    @Test
    fun `a gen 1 start that got no answer is sent again`() = runTest {
        val sensor = gen1(state = 1, age = 0)
        sensor.failFirst(1, GEN1_ACTIVATE) { Fault.NO_ANSWER }

        val scan = ScanOverNfc(sensor).scan(allowActivation = true, nowMillis = CODE_MILLIS)

        assertEquals(2, sensor.commands.count { it == GEN1_ACTIVATE })
        assertTrue(scan.activated)
    }

    @Test
    fun `a gen 2 start is sent only once`() = runTest {
        // Its login is good for one command, so the same bytes again would only be refused.
        for (fault in listOf(Fault.NO_ANSWER, Fault.ERROR_STATUS)) {
            val sensor = gen2(state = 1, age = 0)
            sensor.fault = { command -> fault.takeIf { command.startsWith("02a1071b") } }

            assertFailsWith<NfcFailure.ReadFailed> { ScanOverNfc(sensor).scan(allowActivation = true) }

            assertEquals(1, sensor.gen2Commands().count { it == "activate" }, "$fault")
            assertEquals("activate", sensor.gen2Commands().last())
        }
    }

    @Test
    fun `a pairing that the sensor does not take leaves the read values`() = runTest {
        val sensor = gen1()
        sensor.failFirst(5, GEN1_ENABLE) { Fault.ERROR_STATUS }

        val scan = ScanOverNfc(sensor).scan(enableStreaming = true, nowMillis = CODE_MILLIS)

        assertEquals(5, sensor.commands.count { it == GEN1_ENABLE })
        assertNull(scan.streaming)
        assertEquals(hex(sensor.fram()), hex(scan.fram))
    }

    @Test
    fun `a tag that left the field ends the scan at once`() = runTest {
        val sensor = gen1()
        sensor.failFirst(1, GEN1_READ[1]) { Fault.TAG_LOST }
        val nfc = ScanOverNfc(sensor)

        assertFailsWith<NfcFailure.TagLost> { nfc.scan() }

        assertEquals(listOf(INFO) + GEN1_READ.take(2), sensor.commands)
        assertEquals(1, nfc.closes)
    }

    @Test
    fun `a memory with a wrong checksum is refused`() = runTest {
        val sensor = gen1()
        sensor.memoryDamaged = true
        val nfc = ScanOverNfc(sensor)

        assertFailsWith<NfcFailure.ReadFailed> { nfc.scan(enableStreaming = true, nowMillis = CODE_MILLIS) }

        // Nothing is written to a sensor whose memory cannot be trusted.
        assertEquals(listOf(INFO) + GEN1_READ, sensor.commands)
        assertEquals(1, nfc.closes)
    }

    // ---- not a Libre 2 ----

    @Test
    fun `a tag of another kind is not a Libre sensor`() = runTest {
        val sensor = gen1()
        val nfc = ScanOverNfc(sensor, isNfcV = false)

        assertFailsWith<NfcFailure.NotLibre> { nfc.scan() }

        assertEquals(emptyList(), sensor.commands)
        assertEquals(0, nfc.connects)
    }

    @Test
    fun `a uid of another size is not a Libre sensor`() = runTest {
        val sensor = ScriptedNfcSensor(bytesOf("c1dd4c7267f076"), bytesOf("42333073465a"), 3, 5000)

        assertFailsWith<NfcFailure.NotLibre> { ScanOverNfc(sensor).scan() }

        assertEquals(emptyList(), sensor.commands)
    }

    @Test
    fun `without patch info only a chip of a Libre maker is asked again`() = runTest {
        for ((uid, isLibre) in listOf("c1dd4c7267f007e0" to true, "c1dd4c7267f07ae0" to true, "c1dd4c7267f004e0" to false, "c1dd4c7267f0078b" to false)) {
            val sensor = ScriptedNfcSensor(bytesOf(uid), bytesOf("42333073465a"), 3, 5000)
            sensor.fault = { Fault.ERROR_STATUS }

            val error = runCatching { ScanOverNfc(sensor).scan() }.exceptionOrNull()

            assertEquals(isLibre, error is NfcFailure.ReadFailed, uid)
            assertEquals(!isLibre, error is NfcFailure.NotLibre, uid)
            assertEquals(List(5) { INFO }, sensor.commands)
        }
    }

    @Test
    fun `a sensor type that is no Libre 2 is not read`() = runTest {
        val sensor = ScriptedNfcSensor(bytesOf("c1dd4c7267f0768b"), bytesOf("a20800000000"), 3, 5000)

        assertFailsWith<NfcFailure.Unsupported> { ScanOverNfc(sensor).scan(enableStreaming = true, allowActivation = true) }

        assertEquals(listOf(INFO), sensor.commands)
    }

    private fun ScriptedNfcSensor.failFirst(times: Int, command: String, with: () -> Fault) {
        var left = times
        fault = { if (it == command && left > 0) with().also { left-- } else null }
    }

    /** The commands of a gen 2 scan by name: their login bytes are other ones in each scan. */
    private fun ScriptedNfcSensor.gen2Commands(): List<String> = commands.map { command ->
        when {
            command == INFO                  -> "info"
            command == "02a17a22"            -> "root slot"
            command == "02a17a20"            -> "challenge"
            command.startsWith("02a10721")   -> command
            command.length != 2 * 19         -> "unknown $command"
            command.startsWith("02a1071f")   -> "authenticate"
            command.startsWith("02a1071b")   -> "activate"
            command.startsWith("02a1071e")   -> "enable streaming"
            else                             -> "unknown $command"
        }
    }

    private companion object {

        const val INFO = "02a107"
        const val CODE = 1612668295
        const val CODE_MILLIS = (CODE + SENSOR_EPOCH_SECONDS) * 1000
        const val GEN1_ACTIVATE = "02a1071b4b3d4a81"
        const val GEN1_ENABLE = "02a1071e875d1f60a97495d0"

        /** The 43 blocks, three in each command, and the last one alone. */
        val GEN1_READ = (0 until 43 step 3).map { "0223" + hex(byteArrayOf(it.toByte(), (minOf(3, 43 - it) - 1).toByte())) }
        val GEN2_READ = (0 until 43 step 3).map { "02a10721" + hex(byteArrayOf(it.toByte(), (minOf(3, 43 - it) - 1).toByte())) }
        val GEN2_LOGIN = listOf("root slot", "challenge")
    }
}
