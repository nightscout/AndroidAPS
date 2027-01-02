package app.aaps.pump.omnipod.emulator

import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedPeripheral
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.PeripheralLink
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatedPumpState
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import app.aaps.pump.omnipod.common.bledriver.comm.central.PacketQueue
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import app.aaps.pump.omnipod.common.bledriver.pod.util.BluetoothServiceUuids
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds

/**
 * The emulated pod as a device of Bluetooth version 2: an [EmulatedPeripheral] that `EmulatedBleCentral` finds and
 * connects to. The pod itself is [emulator]. Its end of a link is [PodSide].
 *
 * Only the radio is replaced. Above it the driver runs as with a real pod: its `MessageIO` splits each message into
 * packets with the RTS/CTS flow control, the pairing makes a long term key, each connection makes session keys with
 * EAP-AKA, and every command is encrypted. The pod side of all that runs on its own thread, with the driver's own
 * wire classes.
 *
 * What a lost command and a lost answer mean here: in both cases the message reached the pod over the radio and the
 * driver sees it as sent, and no answer comes. After a lost command the pod did nothing; after a lost answer it ran
 * the command. The driver can tell them apart only by the pod's "last programming command" number in a later status.
 *
 * What the phone sees of it is copied from real pods:
 * - Dash, firmware 4.10.0, 2026-12-08: the CMD and the DATA characteristic both offer read, write, write without
 *   response and indications. A new pod advertises nine short service ids: 4024, 2470, 000a, the pod id ffff fffe
 *   ("not activated"), its lot number and its sequence number.
 * - Omnipod 5, firmware 9.0.3, 2026-12-11: CMD is as on Dash. DATA offers read, write without response and
 *   notifications. A new pod advertises one long id, with fffffffe in the place of the controller's id.
 *
 * A real pod also advertises manufacturer data, and an Omnipod 5 pod a name. The driver reads neither, so the emulated
 * pod has none.
 */
class PodEmulatorPeripheral(
    override val emulator: PodEmulator,
    private val aapsLogger: AAPSLogger,
    private val config: Config,
    private val podType: PodType = PodType.DASH,
    /** The public key of the controller with this id, for the signatures of an Omnipod 5 pod: see [PodSide]. */
    private val controllerPublicKey: (controllerId: Long) -> ByteArray? = { null },
    /** Told the address of the pod before, when a new pod took its place: the central must add this device again, which now has a new address. */
    private val onNewPod: (old: DeviceId) -> Unit = {}
) : EmulatedPeripheral, PumpEmulatorControl, EmulatedPodRadio {

    private val cmd = CharacteristicId(SERVICE, BleUuid.of(BluetoothServiceUuids.COMMAND_CHARACTERISTIC_UUID))
    private val data = CharacteristicId(SERVICE, BleUuid.of(BluetoothServiceUuids.dataCharacteristicUuid(podType)))

    /** A new pod has a new address, so the address is read from the pod each time. */
    override val device: DeviceId get() = DeviceId(emulator.state.address)

    override val services: GattServices = GattServices(mapOf(cmd to CMD_PROPERTIES, data to if (podType.isO5) OMNIPOD_5_DATA_PROPERTIES else CMD_PROPERTIES))

    /** While true, the pod cannot be reached: it does not advertise and a connect never comes up. */
    @Volatile private var outOfRange = false

    /**
     * Runs the pod's end of each link: the pod side and the two senders. Never cancelled: each part ends by itself once
     * its link is down. An exception in one part is logged and ends only that part.
     */
    private val scope = CoroutineScope(
        SupervisorJob() + aapsIoDispatcher + CoroutineExceptionHandler { _, e -> aapsLogger.error(LTag.PUMPEMULATOR, "Pod: a part of the link failed", e) }
    )

    /** The link that is up now, and the pod's end of it. A late end of an older link must not end them. */
    @Volatile private var current: PeripheralLink? = null
    @Volatile private var podLink: PodLink? = null

    // ---- EmulatedPeripheral --------------------------------------------------------------------------------------

    /**
     * UNVERIFIED: from which step of its activation a real pod advertises its ids. Here it is from the pairing. Real
     * pods that ran advertised them: Dash pods their pod id, and an Omnipod 5 pod (firmware 12.0.2) the id of its
     * controller, as `BluetoothServiceUuids.o5AdvertisementUuidForPdmId` builds it (public reports in pull request 2545
     * of LoopKit Loop, November 2026).
     *
     * After a deactivation the first scan finds a new pod, see [replaceDeactivatedPod].
     */
    override fun advertisement(): Advertisement? {
        if (!outOfRange) replaceDeactivatedPod()
        val pod = emulator.state
        if (!reachable(pod)) return null
        val serviceUuids =
            if (podType.isO5) listOf(BleUuid.of(BluetoothServiceUuids.o5AdvertisementUuidForPdmId((pod.pairedControllerId ?: NOT_ACTIVATED).toLong(), o5Status())))
            else (DASH_FIXED_IDS + halves(pod.uniqueId ?: pod.pairedPodId ?: NOT_ACTIVATED) + halves(pod.lotNumber) + halves(pod.podSequenceNumber)).map { BleUuid.of(it) }
        return Advertisement(DeviceId(pod.address), name = null, rssi = RSSI, serviceUuids = serviceUuids, manufacturerData = emptyMap(), serviceData = emptyMap())
    }

    private fun o5Status(): Int =
        if (emulator.hasFault()) BluetoothServiceUuids.O5_ADVERTISEMENT_STATUS_ATTENTION else BluetoothServiceUuids.O5_ADVERTISEMENT_STATUS_NORMAL

    override suspend fun onConnect(link: PeripheralLink): Boolean {
        if (!reachable(emulator.state)) return false
        podLink?.up = false
        val newLink = PodLink()
        podLink = newLink
        current = link
        scope.launch { PodSide(emulator, aapsLogger, config, podType, controllerPublicKey, newLink) { close(newLink, link) }.serve() }
        scope.launch { sendToPhone(newLink, link, newLink.cmdToPhone, cmd) }
        scope.launch { sendToPhone(newLink, link, newLink.dataToPhone, data) }
        return true
    }

    override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit> {
        val pod = podLink
        if (link !== current || pod == null || !pod.up) return BleResult.Failed(BleFailure(BleFailure.Kind.NO_LINK, message = "the link to the pod is down"))
        when (characteristic) {
            cmd       -> pod.cmdToPod.add(data.copyOf())
            this.data -> pod.dataToPod.add(data.copyOf())
            else      -> return BleResult.Failed(BleFailure(BleFailure.Kind.NOT_SUPPORTED, message = "the pod has no $characteristic"))
        }
        return BleResult.Ok(Unit)
    }

    override fun onDisconnect(link: PeripheralLink) {
        if (link !== current) return
        current = null
        podLink?.up = false
    }

    /**
     * Sends what the pod wrote on one characteristic to the phone, until the link is down.
     *
     * A packet does not arrive before the phone has subscribed (`PeripheralLink.send`), and the central counts a
     * subscription a moment after the pod took it. So a packet that did not arrive is sent again for a short while.
     */
    private suspend fun sendToPhone(pod: PodLink, link: PeripheralLink, packets: PacketQueue, characteristic: CharacteristicId) {
        while (pod.up && link.isUp) {
            val packet = packets.poll(POLL) ?: continue
            var tries = 0
            while (pod.up && link.isUp && !link.send(characteristic, packet) && ++tries < SEND_TRIES) delay(SEND_AGAIN_MS)
        }
    }

    /**
     * A pod is silent after its deactivation. A real Omnipod 5 pod (firmware 9.0.2, 2026-12-31) then advertised nothing in
     * 45 seconds, and its link timed out.
     */
    private fun reachable(pod: EmulatedPodState): Boolean = !outOfRange && pod.podStatus != EmulatedPodState.STATUS_DEACTIVATED

    /**
     * Puts a new pod in the place of a deactivated one, so the user can activate a pod again without an app start.
     *
     * This happens at the next scan and not at the deactivation: the driver first gets its answer, and a test can still read
     * how the old pod ended. The driver can still have its link to the old pod then, so that link ends here.
     * A failure that a test prepared for the old pod is gone with it.
     *
     * NOT AS A REAL POD: a real new pod comes only when the user fills one.
     */
    private fun replaceDeactivatedPod() {
        val old = device
        if (!emulator.replaceDeactivatedPod()) return
        aapsLogger.debug(LTag.PUMPEMULATOR, "Pod: a new pod, because the pod before it is deactivated")
        breakLink()
        onNewPod(old)
    }

    /** A 32-bit number as two short service ids, as a Dash pod advertises its pod id, its lot and its sequence number. */
    private fun halves(value: Int): List<String> = value.toUInt().toString(16).padStart(8, '0').let { listOf(it.substring(0, 4), it.substring(4)) }

    // ---- PumpEmulatorControl -------------------------------------------------------------------------------------

    /**
     * Nothing of the radio is shorter at FAST: how long a scan listens is the driver's own time. The pod gives each
     * pulse in its real time at both speeds, because the driver waits for the end of a bolus and of the priming by its
     * own clock.
     */
    @Volatile override var speed: EmulatorSpeed = EmulatorSpeed.REAL

    private fun close(pod: PodLink, link: PeripheralLink) {
        pod.up = false
        link.drop()
    }

    override fun breakLink(): Boolean {
        podLink?.up = false
        current?.drop()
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
        val old = device
        breakLink()
        emulator.replaceWithNewPod()
        outOfRange = false
        onNewPod(old)
        return true
    }

    override fun state(): EmulatedPumpState = emulator.snapshot(linkUp = podLink?.up == true)
    override fun saveState(): ByteArray = emulator.saveState()

    companion object {

        /** The service of a pod, the same for Dash and Omnipod 5. */
        val SERVICE: BleUuid = BleUuid.of(BluetoothServiceUuids.SERVICE_UUID)

        /** The value 46 that a real Dash pod and a real Omnipod 5 pod report for CMD, and a Dash pod for DATA too. */
        private val CMD_PROPERTIES = setOf(
            CharacteristicProperty.READ, CharacteristicProperty.WRITE, CharacteristicProperty.WRITE_WITHOUT_RESPONSE, CharacteristicProperty.INDICATE
        )

        /** The value 22 that a real Omnipod 5 pod reports for DATA. */
        private val OMNIPOD_5_DATA_PROPERTIES = setOf(CharacteristicProperty.READ, CharacteristicProperty.WRITE_WITHOUT_RESPONSE, CharacteristicProperty.NOTIFY)

        /**
         * The first three of the nine ids a Dash pod advertises.
         *
         * NOT AS A REAL POD: the second id is always `2470` here. Real new and paired pods advertised it, but on a real pod
         * this id can also be a status: `c001` normal, `c005` an alert and `c00a` a fault, as loopandlearn OmnipodKit
         * describes it. The driver does not read this id, so its scan finds a Dash pod with each status.
         */
        private val DASH_FIXED_IDS = listOf("4024", "2470", "000a")

        /** The id in the place of a pod id or a controller id before the pairing, `fffffffe`. */
        private const val NOT_ACTIVATED = -2

        private const val RSSI = -50
        private val POLL = 50.milliseconds
        private const val SEND_AGAIN_MS = 5L
        private const val SEND_TRIES = 200
    }
}
