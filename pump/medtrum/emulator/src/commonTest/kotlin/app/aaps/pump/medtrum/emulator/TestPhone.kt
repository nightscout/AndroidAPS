package app.aaps.pump.medtrum.emulator

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.pump.medtrum.comm.ReadDataPacket
import app.aaps.pump.medtrum.comm.WriteCommandPackets
import app.aaps.pump.medtrum.encryption.Crypt
import app.aaps.pump.medtrum.extension.toByteArray
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.Volatile
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

/** The phone's side of a link to a [MedtrumPumpSide]: it sends whole requests and keeps what comes back. */
class TestPhone(val pump: MedtrumPumpSide = MedtrumPumpSide()) {

    private val lock = AapsLock()
    private var number = 0
    private var open: ReadDataPacket? = null

    // New lists each time: the pump side sends from threads of its own while the test reads them
    @Volatile var answers: List<ByteArray> = emptyList()
        private set

    @Volatile var notifications: List<ByteArray> = emptyList()
        private set

    init {
        pump.speed = EmulatorSpeed.FAST
    }

    fun connect() {
        number = 0
        open = null
        assertNotNull(pump.linkUp(send = ::take, drop = {}))
    }

    private fun take(isAnswer: Boolean, data: ByteArray): Boolean {
        if (!isAnswer) {
            lock.withLock { notifications = notifications + data.copyOf() }
            return true
        }
        val packet = open?.also { it.addData(data) } ?: ReadDataPacket(data)
        open = packet
        if (packet.allDataReceived()) {
            assertFalse(packet.failed())
            lock.withLock { answers = answers + packet.getData() }
            open = null
        }
        return true
    }

    fun forgetNotifications() = lock.withLock { notifications = emptyList() }

    /** Sends the command and gives its answer, or null when none came. */
    fun send(vararg request: Byte): ByteArray? {
        val before = answers.size
        val parts = WriteCommandPackets(request, number++)
        generateSequence { parts.getNextPacket() }.forEach { pump.received(it) }
        pump.awaitPendingPackets()
        return answers.getOrNull(before)
    }

    fun logIn() = send(5, 2, 1, 2, 3, 4, *Crypt().keyGen(pump.patch.serial).toByteArray(4))

    /** The login, the clock and the subscribe command, as the driver does it on each link. */
    fun openSession() {
        connect()
        logIn()
        send(10, 2, *((MedtrumPumpEmulator.nowMs() - MedtrumPumpEmulator.PUMP_EPOCH_MS) / 1000).toByteArray(4))
        send(12, 60, 0, 0, 0, 0, 0)
        send(4, -1, 15)
    }

    /** A filled patch is primed and activated with 0.8 U/h, the basal of the recorded patch. */
    fun activate() {
        openSession()
        send(16)
        waitUntil { notifications.any { it[0].toInt() == 6 } }
        send(18, 0, 12, 0, 7, 0, 0, 30, 8, 2, 64, 6, -48, 1, 1, 1, 0, 0, 1)
    }

    fun waitUntil(condition: () -> Boolean) = runBlocking {
        repeat(500) {
            if (condition()) return@runBlocking
            delay(10)
        }
        throw AssertionError("it did not come: ${notifications.map { it.contentToString() }}")
    }
}
