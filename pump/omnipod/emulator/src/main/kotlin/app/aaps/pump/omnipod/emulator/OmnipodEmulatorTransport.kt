package app.aaps.pump.omnipod.emulator

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatedPumpState
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import app.aaps.pump.omnipod.common.bledriver.comm.Ids
import app.aaps.pump.omnipod.common.bledriver.comm.command.BleCommandHello
import app.aaps.pump.omnipod.common.bledriver.comm.endecrypt.EnDecrypt
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanException
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.device.BleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.scan.BleDiscoveredDevice
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.scan.PodScanner
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnectionFactory
import app.aaps.pump.omnipod.common.bledriver.comm.message.MessageIO
import app.aaps.pump.omnipod.common.bledriver.comm.session.Connected
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionState
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapSqn
import app.aaps.pump.omnipod.common.bledriver.comm.session.NotConnected
import app.aaps.pump.omnipod.common.bledriver.comm.session.Session
import app.aaps.pump.omnipod.common.bledriver.comm.session.SessionEstablisher
import app.aaps.pump.omnipod.common.bledriver.comm.session.SessionKeys
import app.aaps.pump.omnipod.common.bledriver.comm.session.SessionNegotiationResynchronization
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import kotlin.concurrent.thread

/**
 * The emulated Dash pod behind the driver's own Bluetooth interfaces. The driver gets it in place of the real radio
 * ([BleConnectionFactory] and [BleDeviceManager]), and a test reaches the pod's hooks through [PumpEmulatorControl].
 *
 * Only the radio is replaced. Above it the driver runs as with a real pod: its `MessageIO` splits each message into
 * packets with the RTS/CTS flow control, the pairing makes a long term key, each connection makes session keys with
 * EAP-AKA, and every command is encrypted. Here the pod side of all that runs on its own thread, with the driver's own
 * wire classes: a second `MessageIO` on the other end of a [PodLink], the pod half of the key exchange, and
 * [PodEnDecrypt]. [PodEmulator] then gets each command as the driver built it.
 *
 * What a lost command and a lost answer mean here: in both cases the message reached the pod over the radio and the
 * driver sees it as sent, and no answer comes. After a lost command the pod did nothing; after a lost answer it ran
 * the command. The driver can tell them apart only by the pod's "last programming command" number in a later status.
 */
class OmnipodEmulatorTransport(
    override val emulator: PodEmulator,
    private val aapsLogger: AAPSLogger,
    private val config: Config,
    private val podType: PodType = PodType.DASH,
    /** Told each change of the link, as the real connection writes it into the pod state of the driver. */
    private val onLinkState: (PodLinkState) -> Unit = {},
    /** How the driver builds its session on a link. Omnipod 5 gives one that signs commands, as its real connection does. */
    private val sessionFactory: (MessageIO, Ids, SessionKeys, EnDecrypt) -> Session = { messageIO, ids, keys, enDecrypt ->
        Session(aapsLogger, messageIO, ids, sessionKeys = keys, enDecrypt = enDecrypt)
    }
) : BleConnectionFactory, BleDeviceManager, PumpEmulatorControl, EmulatedPodRadio {

    /** While true, the pod cannot be reached: a scan does not find it and a connect never comes up. */
    @Volatile private var outOfRange = false
    @Volatile private var link: PodLink? = null
    @Volatile private var connection: EmulatorBleConnection? = null

    // ---- PumpEmulatorControl -------------------------------------------------------------------------------------

    /**
     * Only the scan is shorter at FAST. The pod gives each pulse in its real time at both speeds: the driver waits for
     * the end of a bolus and of the priming by its own clock, with the pulse times the pod told it.
     */
    @Volatile override var speed: EmulatorSpeed = EmulatorSpeed.REAL

    override fun breakLink(): Boolean {
        link?.up = false
        // As the Bluetooth callback of the real stack does.
        connection?.onConnectionLost(LINK_LOST_STATUS)
        return true
    }

    override fun setOutOfRange(outOfRange: Boolean): Boolean {
        this.outOfRange = outOfRange
        if (outOfRange) breakLink()
        return true
    }

    override fun loseCommand(command: EmulatedCommand): Boolean = emulator.loseCommand(command)
    override fun loseAnswer(command: EmulatedCommand): Boolean = emulator.loseAnswer(command)
    override fun raise(alarm: EmulatedAlarm): Boolean = emulator.raise(alarm)
    override fun stopNextBolusAt(units: Double): Boolean = emulator.stopNextBolusAt(units)

    /** A new pod, in range. The pod before it is gone. */
    override fun replaceWithNewPump(): Boolean {
        breakLink()
        emulator.replaceWithNewPod()
        outOfRange = false
        return true
    }

    override fun state(): EmulatedPumpState = emulator.snapshot(linkUp = link?.up == true)
    override fun saveState(): ByteArray = emulator.saveState()

    // ---- BleDeviceManager ----------------------------------------------------------------------------------------

    override fun ensureBondedIfRequired(podAddress: String): Boolean = true
    override fun removeBond(podAddress: String) = Unit
    override fun isBluetoothAvailable(): Boolean = true

    override fun createPodScanner(): PodScanner = object : PodScanner {
        /** The real scan listens for 5 s and then takes what it found. It finds a pod that is not paired yet. */
        override fun scanForPod(serviceUUID: String?, podID: Long): BleDiscoveredDevice {
            Thread.sleep(if (speed == EmulatorSpeed.FAST) FAST_SCAN_MS else SCAN_MS)
            val pod = emulator.state
            if (outOfRange || pod.paired || podID != PodScanner.POD_ID_NOT_ACTIVATED) throw ScanException("Not found")
            return object : BleDiscoveredDevice {
                override val address: String = pod.address
            }
        }
    }

    // ---- BleConnectionFactory ------------------------------------------------------------------------------------

    override fun createConnection(podAddress: String): BleConnection = createConnection(podAddress, null)

    /** As [createConnection], with the controller id for the hello packet of an Omnipod 5 pairing. */
    fun createConnection(podAddress: String, controllerId: Long?): BleConnection = EmulatorBleConnection(podAddress, controllerId)

    /** The scan of the Omnipod 5 driver for a pod that is not paired yet. Returns its address. */
    fun scanForNewPod(): String = createPodScanner().scanForPod(null, PodScanner.POD_ID_NOT_ACTIVATED).address

    private fun reachable(address: String): Boolean {
        val pod = emulator.state
        return !outOfRange && pod.address == address && pod.podStatus != EmulatedPodState.STATUS_DEACTIVATED
    }

    /** A new link for [owner], with the pod listening on its end. The link before it is closed. */
    private fun openLink(owner: EmulatorBleConnection): PodLink {
        link?.up = false
        val newLink = PodLink()
        link = newLink
        connection = owner
        thread(isDaemon = true, name = "omnipod-emulator-pod") { PodSide(emulator, aapsLogger, config, podType, newLink).serve() }
        return newLink
    }

    /** The driver's end: what `SharedBleConnection` does, without the radio. */
    private inner class EmulatorBleConnection(private val address: String, private val controllerId: Long?) : BleConnection {

        @Volatile override var session: Session? = null
            private set

        @Volatile override var msgIO: MessageIO? = null
            private set

        @Volatile private var ownLink: PodLink? = null

        @Synchronized
        override fun connect(connectionWaitCond: ConnectionWaitCondition) {
            onLinkState(PodLinkState.CONNECTING)
            try {
                awaitReachable(connectionWaitCond)
            } catch (e: Exception) {
                onLinkState(PodLinkState.DISCONNECTED)
                throw e
            }
            val newLink = openLink(this)
            ownLink = newLink
            val cmd = PipeCmdIO(newLink, newLink.cmdToPhone, newLink.cmdToPod)
            val data = PipeDataIO(newLink, newLink.dataToPhone, newLink.dataToPod)
            msgIO = MessageIO(aapsLogger, cmd, data, podType)
            if (controllerId != null) cmd.sendAndConfirmPacket(BleCommandHello(controllerId.toInt()).data) else cmd.hello()
            cmd.readyToRead()
            data.readyToRead()
            onLinkState(PodLinkState.CONNECTED)
        }

        /** As on a real phone: the connect waits until the pod answers, the time is up, or the queue gives up. */
        private fun awaitReachable(condition: ConnectionWaitCondition) {
            val start = System.currentTimeMillis()
            while (!reachable(address)) {
                val waited = System.currentTimeMillis() - start
                condition.timeoutMs?.let { if (waited >= it) throw FailedToConnectException(address) }
                condition.stopConnection?.let {
                    if (it.count == 0L) throw ConnectException("stopConnecting called")
                    if (waited > MAX_WAIT_FOR_CONNECTION_MS) throw ConnectException("connection timeout")
                }
                Thread.sleep(RANGE_CHECK_MS)
            }
        }

        override fun disconnect(closeGatt: Boolean) {
            ownLink?.up = false
            onLinkState(PodLinkState.DISCONNECTED)
            if (closeGatt) {
                ownLink = null
                session = null
                msgIO = null
            }
        }

        override fun connectionState(): ConnectionState = if (ownLink?.up == true) Connected else NotConnected

        override fun establishSession(ltk: ByteArray, msgSeq: Byte, ids: Ids, eapSqn: ByteArray): EapSqn? {
            val messageIO = msgIO ?: throw ConnectException("Connection lost")
            return when (val keys = SessionEstablisher(aapsLogger, config, messageIO, ltk, eapSqn, ids, msgSeq).negotiateSessionKeys()) {
                is SessionNegotiationResynchronization -> keys.synchronizedEapSqn
                is SessionKeys                         -> {
                    session = sessionFactory(messageIO, ids, keys, EnDecrypt(aapsLogger, keys.nonce, keys.ck))
                    null
                }
            }
        }

        override fun onConnectionLost(status: Int) = disconnect(true)
    }

    private companion object {

        const val LINK_LOST_STATUS = 8
        const val SCAN_MS = 5000L
        const val FAST_SCAN_MS = 200L
        const val RANGE_CHECK_MS = 100L

        /** As `SharedBleConnection.MAX_WAIT_FOR_CONNECTION_SECONDS`: the queue's own limit plus 10 s. */
        const val MAX_WAIT_FOR_CONNECTION_MS = 130_000L
    }
}
