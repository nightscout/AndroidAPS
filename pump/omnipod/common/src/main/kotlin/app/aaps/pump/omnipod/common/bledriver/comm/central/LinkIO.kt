package app.aaps.pump.omnipod.common.bledriver.comm.central

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.interfaces.pump.ble.Subscription
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.utils.toHex
import app.aaps.pump.omnipod.common.bledriver.comm.OmnipodDashBleManagerImpl
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommand
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandHello
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandRTS
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandType
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleCharacteristicIO
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleConfirmError
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleConfirmIncorrectData
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleConfirmResult
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleConfirmSuccess
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleSendErrorConfirming
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleSendErrorSending
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleSendResult
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.BleSendSuccess
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.CharacteristicType
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.CmdBleIO
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.io.DataBleIO
import kotlinx.coroutines.runBlocking
import java.util.concurrent.BlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds

/**
 * One characteristic of a pod on a [BleLink] of Bluetooth version 2: the CMD or the DATA characteristic.
 *
 * The code above it (`MessageIO`, the pairing, the session) is written for threads that wait. So each call here waits
 * for the result of its link operation.
 *
 * The time limits are those the pod code had on Android Bluetooth: one second for a write and for a subscription.
 * One thing differs: when the Bluetooth stack gives no result in that time, version 2 closes the link. The write is
 * then reported as "sent, not confirmed", as before, and the answer of the pod cannot be read on this link any more.
 * In three days of logs of a real Dash pod (2026-12-08 to 2026-12-10) no write was that late.
 */
open class LinkIO(
    private val aapsLogger: AAPSLogger,
    private val link: BleLink,
    private val characteristic: CharacteristicId,
    protected val incoming: BlockingQueue<ByteArray>,
    private val type: CharacteristicType
) : BleCharacteristicIO {

    /**
     * As Android chose it for the old code: without response when the characteristic offers that. Both characteristics
     * of a real Dash pod and of a real Omnipod 5 pod do.
     */
    private val writeType: WriteType =
        if (CharacteristicProperty.WRITE_WITHOUT_RESPONSE in link.services.characteristics[characteristic].orEmpty()) WriteType.WITHOUT_RESPONSE
        else WriteType.WITH_RESPONSE

    /** A packet from the pod, or null when none came in [timeoutMs]. On a dead link it ends at once. */
    override fun receivePacket(timeoutMs: Long): ByteArray? {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        try {
            while (true) {
                val left = end - System.nanoTime()
                // In slices, so a read ends soon after the link went down.
                incoming.poll(min(left, SLICE_NANOS).coerceAtLeast(0), TimeUnit.NANOSECONDS)?.let { return it }
                if (left <= 0) {
                    aapsLogger.debug(LTag.PUMPBTCOMM, "Timeout reading $type packet")
                    return null
                }
                if (link.state.value != LinkState.Up) return null
            }
        } catch (e: InterruptedException) {
            aapsLogger.debug(LTag.PUMPBTCOMM, "Interrupted while reading packet: $e")
            return null
        }
    }

    override fun sendAndConfirmPacket(payload: ByteArray): BleSendResult {
        aapsLogger.debug(LTag.PUMPBTCOMM, "LinkIO: Sending on $type: ${payload.toHex()}")
        return when (val result = runBlocking { link.write(characteristic, payload, writeType, IO_TIMEOUT) }) {
            is BleResult.Ok     -> BleSendSuccess

            is BleResult.Failed -> when (result.failure.kind) {
                // The phone may have sent it: the pod may have the packet.
                BleFailure.Kind.TIMEOUT,
                BleFailure.Kind.REFUSED        -> BleSendErrorConfirming("Could not confirm the write on $type: ${result.failure}")

                // Nothing was sent.
                BleFailure.Kind.NO_LINK,
                BleFailure.Kind.BLUETOOTH_OFF,
                BleFailure.Kind.NOT_AUTHORIZED,
                BleFailure.Kind.NOT_SUPPORTED  -> BleSendErrorSending("Could not write on $type: ${result.failure}")
            }
        }
    }

    /** Called before a new message is sent. The incoming queue should be empty then, so what is in it is logged. */
    override fun flushIncomingQueue(): Boolean {
        var foundRTS = false
        while (true) {
            val packet = incoming.poll() ?: break
            aapsLogger.warn(LTag.PUMPBTCOMM, "LinkIO: queue not empty, flushing: ${packet.toHex()}")
            if (packet.isNotEmpty() && packet[0] == BleCommandRTS.data[0]) foundRTS = true
        }
        return foundRTS
    }

    /**
     * Subscribes to the characteristic, which tells the pod that it can send. Indications when the characteristic
     * offers them, else notifications, as the old code chose.
     */
    override fun readyToRead(): BleSendResult =
        when (val result = runBlocking { link.subscribe(characteristic, Subscription.AUTO, IO_TIMEOUT) }) {
            is BleResult.Ok     -> BleSendSuccess
            is BleResult.Failed -> throw ConnectException("Could not subscribe to $type: ${result.failure}")
        }

    companion object {

        private val IO_TIMEOUT = BleCharacteristicIO.DEFAULT_IO_TIMEOUT_MS.milliseconds
        private val SLICE_NANOS = TimeUnit.MILLISECONDS.toNanos(50)
    }
}

/** The CMD characteristic, with the flow control helpers `MessageIO` needs. */
class LinkCmdIO(
    private val aapsLogger: AAPSLogger,
    link: BleLink,
    characteristic: CharacteristicId,
    incoming: BlockingQueue<ByteArray>
) : LinkIO(aapsLogger, link, characteristic, incoming, CharacteristicType.CMD), CmdBleIO {

    override fun peekCommand(): ByteArray? = incoming.peek()

    override fun hello(): BleSendResult = hello(OmnipodDashBleManagerImpl.CONTROLLER_ID)

    /**
     * Omnipod 5 sends the controller id of its certificate here, not [OmnipodDashBleManagerImpl.CONTROLLER_ID]. It must
     * be the source id of the pairing messages that follow, or the pod ends the pairing.
     */
    fun hello(controllerId: Int): BleSendResult = sendAndConfirmPacket(BleCommandHello(controllerId).data)

    override fun expectCommandType(expected: BleCommand, timeoutMs: Long): BleConfirmResult {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (true) {
            val leftMs = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime())
            if (leftMs <= 0) return BleConfirmError("Error reading packet")
            val received = receivePacket(leftMs) ?: return BleConfirmError("Error reading packet")
            when {
                received.isEmpty()                              -> return BleConfirmIncorrectData(received)
                received[0] == expected.data[0]                 -> return BleConfirmSuccess

                received[0] == BleCommandType.PAIR_STATUS.value ->
                    aapsLogger.debug(LTag.PUMPBTCOMM, "expectCommandType: skipping intermediate PAIR_STATUS while waiting for $expected")

                else                                            -> return BleConfirmIncorrectData(received)
            }
        }
    }
}

/** The DATA characteristic. */
class LinkDataIO(
    aapsLogger: AAPSLogger,
    link: BleLink,
    characteristic: CharacteristicId,
    incoming: BlockingQueue<ByteArray>,
    type: CharacteristicType
) : LinkIO(aapsLogger, link, characteristic, incoming, type), DataBleIO
