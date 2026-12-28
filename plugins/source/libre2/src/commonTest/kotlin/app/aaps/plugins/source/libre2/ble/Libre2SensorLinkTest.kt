package app.aaps.plugins.source.libre2.ble

import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedPeripheral
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.PeripheralLink
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.decoding.bytesOf
import app.aaps.plugins.source.libre2.decoding.goldenLines
import app.aaps.plugins.source.libre2.decoding.hex
import app.aaps.plugins.source.libre2.ports.Libre2Link
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The rules of [Libre2SensorLink] in virtual time (`_docs/CGM_DRIVER_ACCEPTANCE.md`, T3 and D4), over the emulated
 * Bluetooth. The sensor of these tests does what the test says, also what the emulated Libre 2 cannot do.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Libre2SensorLinkTest {

    /** A sensor that takes every login, until a test changes that. */
    private class TestSensor(address: String, private val clock: () -> Long) : EmulatedPeripheral {

        override val device = DeviceId(address)
        override val services = GattServices(
            mapOf(
                Libre2SensorLink.LOGIN to setOf(CharacteristicProperty.WRITE, CharacteristicProperty.NOTIFY),
                Libre2SensorLink.DATA to setOf(CharacteristicProperty.NOTIFY)
            )
        )

        var near = true

        /** The time of each connect. */
        val connects = mutableListOf<Long>()

        /** The connects and the ends of the links, in their order. */
        val events = mutableListOf<String>()

        /** What was written to the login characteristic, as hex. */
        val writes = mutableListOf<String>()
        var link: PeripheralLink? = null

        /** The answer to a write. Null: none. */
        var onLogin: suspend (link: PeripheralLink, data: ByteArray) -> BleResult<Unit>? = { _, _ -> BleResult.Ok(Unit) }
        var onDataOn: (link: PeripheralLink) -> Unit = {}

        override fun advertisement(): Advertisement? = null

        override suspend fun onConnect(link: PeripheralLink): Boolean {
            connects += clock()
            if (!near) return false
            events += "up"
            this.link = link
            return true
        }

        override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit>? {
            assertEquals(Libre2SensorLink.LOGIN, characteristic)
            assertEquals(WriteType.WITH_RESPONSE, type)
            writes += hex(data)
            return onLogin(link, data)
        }

        override suspend fun onSubscribe(link: PeripheralLink, characteristic: CharacteristicId): BleResult<Unit> {
            if (characteristic == Libre2SensorLink.DATA) onDataOn(link)
            return BleResult.Ok(Unit)
        }

        override fun onDisconnect(link: PeripheralLink) {
            events += "down"
        }

        fun send(frame: ByteArray) {
            val link = checkNotNull(link)
            for (part in listOf(frame.copyOfRange(0, 20), frame.copyOfRange(20, 38), frame.copyOfRange(38, 46)))
                assertTrue(link.send(Libre2SensorLink.DATA, part))
        }
    }

    private class TestListener : Libre2BleListener {

        var payload: () -> ByteArray? = { ByteArray(12) { 7 } }
        var onFrame: () -> Unit = {}
        val frames = mutableListOf<String>()
        val plaintext = mutableListOf<Boolean>()
        val lost = mutableListOf<Libre2Link>()

        override fun gen1UnlockPayload(sensor: Libre2Sensor): ByteArray? = payload()

        override fun onFrame(sensor: Libre2Sensor, frame: ByteArray, plaintext: Boolean) {
            frames += hex(frame)
            this.plaintext += plaintext
            onFrame()
        }

        override fun onPairingLost(link: Libre2Link, sensor: Libre2Sensor) {
            lost += link
        }
    }

    /** The emulated Bluetooth closes a link at once. A phone can need some time for it. */
    private class SlowToClose(private val central: BleCentral, private val closeTakes: () -> Long) : BleCentral by central {

        override suspend fun connect(device: DeviceId, options: ConnectOptions): BleResult<BleLink> =
            when (val result = central.connect(device, options)) {
                is BleResult.Ok     -> BleResult.Ok(Link(result.value))
                is BleResult.Failed -> result
            }

        private inner class Link(private val link: BleLink) : BleLink by link {

            override suspend fun close() {
                delay(closeTakes())
                link.close()
            }
        }
    }

    private class Rig(test: TestScope, random: ByteArray) {

        val central = EmulatedBleCentral(scope = test.backgroundScope)

        /** How long the phone needs to close a link, in ms. */
        var closeTakes = 0L
        val sensor = TestSensor(ADDRESS) { test.testScheduler.currentTime }.also { central.add(it) }
        val listener = TestListener()
        val link = Libre2SensorLink(
            SlowToClose(central) { closeTakes }, listener,
            timer = { delay(it) },
            now = { START + test.testScheduler.currentTime },
            random = { random },
            dispatcher = StandardTestDispatcher(test.testScheduler)
        )
    }

    private fun run(random: ByteArray = ByteArray(7), body: suspend TestScope.(Rig) -> Unit) = runTest {
        val rig = Rig(this, random)
        try {
            body(rig)
        } finally {
            rig.link.close()
        }
    }

    /** Lets [ms] pass, with what happens at its end. */
    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private val gen1 = Libre2Sensor(uid = ByteArray(8) { 1 }, info = ByteArray(6), generation = 1, serial = "TESTSENSOR", address = ADDRESS, enableCode = 1, sensorState = 3)
    private val frame = ByteArray(46) { it.toByte() }

    private fun refused() = BleResult.Failed(BleFailure(BleFailure.Kind.REFUSED, platformStatus = 3))

    // ---- a link that works ----

    @Test
    fun aGen1SensorIsUnlockedAndItsFramesAreGiven() = run { rig ->
        rig.link.connect(gen1)
        runCurrent()
        assertEquals(Libre2ConnectionState.STREAMING, rig.link.state.value)
        assertEquals(listOf("07".repeat(12)), rig.sensor.writes)
        assertEquals(0L, rig.link.lastFrameTime.value)

        pass(MINUTE)
        rig.sensor.send(frame)
        runCurrent()
        assertEquals(listOf(hex(frame)), rig.listener.frames)
        assertEquals(listOf(false), rig.listener.plaintext)
        assertEquals(START + MINUTE, rig.link.lastFrameTime.value)
    }

    /** One frame each minute keeps the link. */
    @Test
    fun aLinkWithFramesStaysUp() = run { rig ->
        rig.link.connect(gen1)
        repeat(30) {
            pass(MINUTE)
            rig.sensor.send(frame)
        }
        runCurrent()
        assertEquals(30, rig.listener.frames.size)
        assertEquals(1, rig.sensor.connects.size)
    }

    /** An error of the driver costs one frame or one link, never the values for good. */
    @Test
    fun anErrorInTheDriverDoesNotEndTheLink() = run { rig ->
        rig.listener.payload = { throw IllegalStateException("test") }
        rig.link.connect(gen1)
        runCurrent()
        rig.listener.payload = { ByteArray(12) }
        rig.listener.onFrame = { throw IllegalStateException("test") }
        pass(5_000)
        assertEquals(Libre2ConnectionState.STREAMING, rig.link.state.value)
        rig.sensor.send(frame)
        rig.sensor.send(frame)
        runCurrent()
        assertEquals(2, rig.listener.frames.size)
        assertEquals(Libre2ConnectionState.STREAMING, rig.link.state.value)
    }

    // ---- a link that is lost ----

    @Test
    fun aLinkThatBroughtDataIsReplacedAtOnce() = run { rig ->
        rig.link.connect(gen1)
        repeat(5) {
            pass(MINUTE)
            rig.sensor.send(frame)
            runCurrent()
            checkNotNull(rig.sensor.link).drop(LINK_TIMEOUT)
            runCurrent()
        }
        assertEquals(listOf(0L, MINUTE, 2 * MINUTE, 3 * MINUTE, 4 * MINUTE, 5 * MINUTE), rig.sensor.connects)
        assertEquals(Libre2ConnectionState.STREAMING, rig.link.state.value)
    }

    @Test
    fun linksWithoutDataAreTriedLessOften() = run { rig ->
        rig.sensor.onDataOn = { it.drop(LINK_TIMEOUT) }
        rig.link.connect(gen1)
        pass(200_000)
        assertEquals(listOf(0L, 0L, 5_000L, 15_000L, 35_000L, 75_000L, 135_000L, 195_000L), rig.sensor.connects)
        assertEquals(Libre2ConnectionState.WAITING, rig.link.state.value)
        assertEquals(emptyList(), rig.listener.lost)
    }

    /** The phone does not always report the end of a link. */
    @Test
    fun aSilentLinkIsReplacedAfterThreeMinutes() = run { rig ->
        rig.link.connect(gen1)
        pass(MINUTE)
        rig.sensor.send(frame)
        runCurrent()
        pass(Libre2SensorLink.FRAME_LIMIT_MS - 1)
        assertEquals(1, rig.sensor.connects.size)
        pass(1)
        assertEquals(listOf(0L, MINUTE + Libre2SensorLink.FRAME_LIMIT_MS), rig.sensor.connects)
        assertEquals(listOf("up", "down", "up"), rig.sensor.events)
    }

    /** Parts that never make a frame are no sign of life. */
    @Test
    fun partsWithoutAFrameDoNotKeepTheLink() = run { rig ->
        rig.link.connect(gen1)
        repeat(3) {
            runCurrent()
            assertTrue(checkNotNull(rig.sensor.link).send(Libre2SensorLink.DATA, ByteArray(8)))
            pass(MINUTE)
        }
        assertEquals(2, rig.sensor.connects.size)
    }

    /** Android can drop a background connect and not say so. */
    @Test
    fun aConnectThatDoesNotEndIsMadeAgain() = run { rig ->
        rig.sensor.near = false
        rig.link.connect(gen1)
        pass(2 * Libre2SensorLink.CONNECT_LIMIT_MS + 5_000)
        assertEquals(listOf(0L, Libre2SensorLink.CONNECT_LIMIT_MS, 2 * Libre2SensorLink.CONNECT_LIMIT_MS + 5_000), rig.sensor.connects)
        assertEquals(Libre2ConnectionState.CONNECTING, rig.link.state.value)
    }

    // ---- Bluetooth of the phone ----

    @Test
    fun bluetoothOffAndOnMakesTheLinkAgainAtOnce() = run { rig ->
        rig.link.connect(gen1)
        pass(MINUTE)
        rig.central.setAdapterState(AdapterState.OFF)
        pass(10 * MINUTE + 1_234)
        assertEquals(Libre2ConnectionState.WAITING, rig.link.state.value)
        assertEquals(1, rig.sensor.connects.size)

        rig.central.setAdapterState(AdapterState.ON)
        runCurrent()
        assertEquals(listOf(0L, 11 * MINUTE + 1_234), rig.sensor.connects)
        assertEquals(Libre2ConnectionState.STREAMING, rig.link.state.value)
        assertEquals(emptyList(), rig.listener.lost)
    }

    @Test
    fun withoutThePermissionTheLinkWaits() = run { rig ->
        rig.central.setAdapterState(AdapterState.UNAUTHORIZED)
        rig.link.connect(gen1)
        pass(MINUTE)
        assertEquals(Libre2ConnectionState.WAITING, rig.link.state.value)
        rig.central.setAdapterState(AdapterState.ON)
        runCurrent()
        assertEquals(Libre2ConnectionState.STREAMING, rig.link.state.value)
    }

    // ---- a pairing that is lost ----

    @Test
    fun twoRefusedUnlocksMeanThatThePairingIsLost() = run { rig ->
        rig.sensor.onLogin = { _, _ -> refused() }
        rig.link.connect(gen1)
        pass(60 * MINUTE)
        assertEquals(listOf<Libre2Link>(rig.link), rig.listener.lost)
        assertEquals(2, rig.sensor.connects.size)
        assertEquals(Libre2ConnectionState.IDLE, rig.link.state.value)
    }

    @Test
    fun anAcceptedUnlockForgetsARefusedOne() = run { rig ->
        val answers = ArrayDeque(listOf(false, true, false, true))
        rig.sensor.onLogin = { _, _ -> if (answers.removeFirstOrNull() != false) BleResult.Ok(Unit) else refused() }
        rig.sensor.onDataOn = { if (answers.isNotEmpty()) it.drop(LINK_TIMEOUT) }
        rig.link.connect(gen1)
        pass(5 * MINUTE)
        assertEquals(emptyList(), answers)
        assertEquals(emptyList(), rig.listener.lost)
    }

    /** Only an answer counts. A weak signal must not end the pairing. */
    @Test
    fun aLinkLostInTheUnlockIsNoRefusal() = run { rig ->
        rig.sensor.onLogin = { link, _ ->
            link.drop(LINK_TIMEOUT)
            null
        }
        rig.link.connect(gen1)
        pass(10 * MINUTE)
        assertTrue(rig.sensor.connects.size > 5, "${rig.sensor.connects.size}")
        assertEquals(emptyList(), rig.listener.lost)
    }

    @Test
    fun anUnlockWithoutAnAnswerIsNoRefusal() = run { rig ->
        rig.sensor.onLogin = { _, _ -> null }
        rig.link.connect(gen1)
        pass(10 * MINUTE)
        assertEquals(listOf(0L, 30_000L, 65_000L), rig.sensor.connects.take(3))
        assertEquals(emptyList(), rig.listener.lost)
    }

    /** The unlock count could not be saved: nothing is written, and it is tried again. */
    @Test
    fun withoutAnUnlockPayloadNothingIsWritten() = run { rig ->
        rig.listener.payload = { null }
        rig.link.connect(gen1)
        pass(4_999)
        assertEquals(2, rig.sensor.connects.size)
        assertEquals(emptyList(), rig.sensor.writes)
        rig.listener.payload = { ByteArray(12) }
        pass(1)
        assertEquals(Libre2ConnectionState.STREAMING, rig.link.state.value)
        assertEquals(emptyList(), rig.listener.lost)
    }

    @Test
    fun aSensorThatHangsUpBeforeTheFirstFrameHasLostThePairing() = run { rig ->
        rig.link.connect(gen1)
        pass(1_000)
        checkNotNull(rig.sensor.link).drop(HUNG_UP)
        pass(10 * MINUTE)
        assertEquals(listOf<Libre2Link>(rig.link), rig.listener.lost)
        assertEquals(1, rig.sensor.connects.size)
    }

    /** As Juggluco: the flag stays set over a new link, until data comes. */
    @Test
    fun theFirstFrameIsWaitedForOverANewLink() = run { rig ->
        rig.link.connect(gen1)
        pass(1_000)
        checkNotNull(rig.sensor.link).drop(LINK_TIMEOUT)
        rig.sensor.onLogin = { link, _ ->
            link.drop(HUNG_UP)
            null
        }
        pass(10 * MINUTE)
        assertEquals(listOf<Libre2Link>(rig.link), rig.listener.lost)
        assertEquals(2, rig.sensor.connects.size)
    }

    @Test
    fun aSensorThatHangsUpAfterAFrameIsConnectedAgain() = run { rig ->
        rig.link.connect(gen1)
        runCurrent()
        rig.sensor.send(frame)
        runCurrent()
        checkNotNull(rig.sensor.link).drop(HUNG_UP)
        runCurrent()
        assertEquals(emptyList(), rig.listener.lost)
        assertEquals(2, rig.sensor.connects.size)
    }

    // ---- the end of a link ----

    @Test
    fun closeReturnsWhenTheLinkIsClosed() = run { rig ->
        rig.link.connect(gen1)
        runCurrent()
        val before = checkNotNull(rig.sensor.link)
        assertTrue(before.isUp)

        rig.link.close()
        assertFalse(before.isUp)
        assertEquals(Libre2ConnectionState.IDLE, rig.link.state.value)
        rig.link.connect(gen1)
        pass(60 * MINUTE)
        assertEquals(1, rig.sensor.connects.size)
        assertEquals(emptyList(), rig.listener.lost)
    }

    @Test
    fun closeEndsAConnectThatWaits() = run { rig ->
        rig.sensor.near = false
        rig.link.connect(gen1)
        pass(1_000)
        rig.link.close()
        rig.sensor.near = true
        pass(60 * MINUTE)
        assertEquals(1, rig.sensor.connects.size)
        assertEquals(Libre2ConnectionState.IDLE, rig.link.state.value)
    }

    /** Two links to one sensor disturb each other. */
    @Test
    fun aSecondConnectStartsAfterTheEndOfTheFirstLink() = run { rig ->
        rig.closeTakes = 5_000
        rig.link.connect(gen1)
        runCurrent()
        rig.link.connect(gen1.copy(enableCode = 2))
        pass(4_999)
        assertEquals(listOf("up"), rig.sensor.events)
        pass(1)
        assertEquals(listOf("up", "down", "up"), rig.sensor.events)
        assertEquals(Libre2ConnectionState.STREAMING, rig.link.state.value)
    }

    // ---- gen 2 ----

    /** One login over Bluetooth from the golden file: made-up bytes, with the results of the C++ code of Juggluco. */
    private object Gen2Golden {

        private const val UID = "8123cc067b5007e0"
        private val lines = goldenLines("libre2-gen2.txt").dropWhile { it.name != "open" || it.arguments[2] != UID }.let { all ->
            all.take(1) + all.drop(1).takeWhile { it.name != "open" }
        }
        private val login = lines.first { it.arguments[0] == "6505" }
        private val data = lines.first { it.arguments[0] == "773" && it.arguments[2].length == 92 }

        val random = bytesOf(login.arguments[4])
        val challenge = bytesOf(login.arguments[3].drop(20))
        val request = login.results[0]
        val answer = bytesOf(lines.first { it.arguments[0] == "29465" && it.arguments[2] == "01" && it.results[0] == "0" }.arguments[3])
        val frame = bytesOf(data.arguments[2])
        val plainFrame = data.results[0]
        val sensor = Libre2Sensor(
            uid = bytesOf(UID), info = ByteArray(6), generation = 2, serial = "TESTGEN2", address = ADDRESS, sensorState = 3,
            // The first 10 bytes, and the number of the root key.
            provisioning = bytesOf(login.arguments[3].take(20)) + byteArrayOf(lines.first().arguments[1].toByte(), 0)
        )
    }

    /** The sensor's side of the login. [answer] is what it sends for a request. */
    private fun gen2Login(answer: ByteArray): suspend (PeripheralLink, ByteArray) -> BleResult<Unit>? = { link, data ->
        if (data.size == 1) link.send(Libre2SensorLink.LOGIN, Gen2Golden.challenge)
        else {
            link.send(Libre2SensorLink.LOGIN, answer.copyOfRange(0, 7))
            link.send(Libre2SensorLink.LOGIN, answer.copyOfRange(7, 25))
        }
        BleResult.Ok(Unit)
    }

    @Test
    fun aGen2SensorIsLoggedInAndItsFramesAreDecrypted() = run(Gen2Golden.random) { rig ->
        rig.sensor.onLogin = gen2Login(Gen2Golden.answer)
        rig.link.connect(Gen2Golden.sensor)
        runCurrent()
        assertEquals(listOf("20", Gen2Golden.request), rig.sensor.writes)
        assertEquals(Libre2ConnectionState.STREAMING, rig.link.state.value)

        rig.sensor.send(Gen2Golden.frame)
        runCurrent()
        assertEquals(listOf(Gen2Golden.plainFrame), rig.listener.frames)
        assertEquals(listOf(true), rig.listener.plaintext)
    }

    @Test
    fun fiveGen2LoginsThatTheSensorEndsMeanThatThePairingIsLost() = run { rig ->
        rig.sensor.onLogin = { link, _ ->
            link.drop(HUNG_UP)
            null
        }
        rig.link.connect(Gen2Golden.sensor)
        pass(34_999)
        assertEquals(4, rig.sensor.connects.size)
        assertEquals(emptyList(), rig.listener.lost)
        pass(60 * MINUTE)
        assertEquals(5, rig.sensor.connects.size)
        assertEquals(listOf<Libre2Link>(rig.link), rig.listener.lost)
    }

    /** The answer of a sensor with another key, which then hangs up: one refusal, not two. */
    @Test
    fun anAnswerThatIsNotAcceptedCountsOnce() = run(Gen2Golden.random) { rig ->
        val login = gen2Login(ByteArray(25))
        rig.sensor.onLogin = { link, data ->
            login(link, data).also { if (data.size > 1) link.drop(HUNG_UP) }
        }
        rig.link.connect(Gen2Golden.sensor)
        pass(60 * MINUTE)
        assertEquals(5, rig.sensor.connects.size)
        assertEquals(listOf<Libre2Link>(rig.link), rig.listener.lost)
    }

    @Test
    fun aGen2LoginWithoutAChallengeIsTriedAgain() = run { rig ->
        rig.link.connect(Gen2Golden.sensor)
        pass(2 * Libre2SensorLink.LOGIN_LIMIT_MS + 5_000)
        assertEquals(listOf(0L, Libre2SensorLink.LOGIN_LIMIT_MS, 2 * Libre2SensorLink.LOGIN_LIMIT_MS + 5_000), rig.sensor.connects)
        assertEquals(emptyList(), rig.listener.lost)
    }

    @Test
    fun aChallengeOfAnotherLengthIsNotAnswered() = run { rig ->
        rig.sensor.onLogin = { link, _ ->
            link.send(Libre2SensorLink.LOGIN, ByteArray(13))
            BleResult.Ok(Unit)
        }
        rig.link.connect(Gen2Golden.sensor)
        pass(10 * MINUTE)
        assertEquals(setOf("20"), rig.sensor.writes.toSet())
        assertEquals(emptyList(), rig.listener.lost)
    }

    private companion object {

        const val ADDRESS = "E0:00:00:00:00:01"
        const val START = 1_800_000_000_000L
        const val MINUTE = 60_000L

        /** GATT_CONN_TIMEOUT */
        const val LINK_TIMEOUT = 8

        /** GATT_CONN_TERMINATE_PEER_USER */
        const val HUNG_UP = 19
    }
}
