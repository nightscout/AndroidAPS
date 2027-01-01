package app.aaps.pump.omnipod.emulator

import app.aaps.pump.omnipod.common.bledriver.comm.DashBleManager
import app.aaps.pump.omnipod.common.bledriver.comm.central.PacketQueue
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommand
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandHello
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandRTS
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandSuccess
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandType
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleCharacteristicIO
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleConfirmError
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleConfirmIncorrectData
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleConfirmResult
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleConfirmSuccess
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleSendErrorSending
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleSendResult
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleSendSuccess
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.CmdBleIO
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.DataBleIO
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * One Bluetooth link between the phone and the emulated pod: the CMD and the DATA characteristic, each in both
 * directions. What one side writes, the other side reads. A link that went down stays down; a new connect makes a new one.
 */
internal class PodLink {

    val cmdToPod = PacketQueue()
    val cmdToPhone = PacketQueue()
    val dataToPod = PacketQueue()
    val dataToPhone = PacketQueue()

    @Volatile var up = true
}

/** The radio of the emulated pod. A test reaches the pod behind it. */
interface EmulatedPodRadio {

    val emulator: PodEmulator
}

/** One end of one characteristic. A write on a link that is down fails, and a read on it gets nothing. */
internal open class PipeIO(
    private val link: PodLink,
    protected val incoming: PacketQueue,
    private val outgoing: PacketQueue
) : BleCharacteristicIO {

    override fun receivePacket(timeoutMs: Long): ByteArray? {
        val end = TimeSource.Monotonic.markNow() + timeoutMs.milliseconds
        while (link.up) {
            val left = -end.elapsedNow()
            if (!left.isPositive()) return null
            // In slices, so a read ends soon after the link went down.
            incoming.poll(minOf(left, SLICE))?.let { return it }
        }
        return null
    }

    override fun sendAndConfirmPacket(payload: ByteArray): BleSendResult =
        if (link.up) {
            outgoing.add(payload.copyOf())
            BleSendSuccess
        } else BleSendErrorSending("The link is down")

    override fun flushIncomingQueue(): Boolean {
        var foundRts = false
        while (true) {
            val packet = incoming.poll() ?: break
            if (packet.isNotEmpty() && packet[0] == BleCommandRTS.data[0]) foundRts = true
        }
        return foundRts
    }

    override fun readyToRead(): BleSendResult = BleSendSuccess

    private companion object {

        val SLICE = 50.milliseconds
    }
}

/** The CMD characteristic, with the flow control helpers of the driver's own `CmdBleIO`. */
internal class PipeCmdIO(link: PodLink, incoming: PacketQueue, outgoing: PacketQueue) :
    PipeIO(link, incoming, outgoing), CmdBleIO {

    private var confirmation: ByteArray? = null

    /**
     * The confirmation of a message waits for [confirmMessage]: a real Omnipod 5 pod (firmware 9.0.2, 2026-12-31) did not
     * confirm a command that it closed the link for, see `PodEmulator.SIGNED_COMMANDS`.
     */
    override fun sendAndConfirmPacket(payload: ByteArray): BleSendResult {
        if (!payload.contentEquals(BleCommandSuccess.data)) return super.sendAndConfirmPacket(payload)
        confirmation = payload
        return BleSendSuccess
    }

    /** Sends the confirmation that waits, if there is one and the link is still up. */
    fun confirmMessage() {
        confirmation?.let { super.sendAndConfirmPacket(it) }
        confirmation = null
    }

    override fun peekCommand(): ByteArray? = incoming.peek()

    override fun hello(): BleSendResult = sendAndConfirmPacket(BleCommandHello(DashBleManager.CONTROLLER_ID).data)

    override fun expectCommandType(expected: BleCommand, timeoutMs: Long): BleConfirmResult {
        val end = TimeSource.Monotonic.markNow() + timeoutMs.milliseconds
        while (true) {
            val leftMs = (-end.elapsedNow()).inWholeMilliseconds
            if (leftMs <= 0) return BleConfirmError("Error reading packet")
            val received = receivePacket(leftMs) ?: return BleConfirmError("Error reading packet")
            when {
                received.isEmpty()                              -> return BleConfirmIncorrectData(received)
                received[0] == expected.data[0]                 -> return BleConfirmSuccess
                received[0] == BleCommandType.PAIR_STATUS.value -> Unit
                else                                            -> return BleConfirmIncorrectData(received)
            }
        }
    }
}

/** The DATA characteristic. */
internal class PipeDataIO(link: PodLink, incoming: PacketQueue, outgoing: PacketQueue) :
    PipeIO(link, incoming, outgoing), DataBleIO
