package app.aaps.pump.equil.ble

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.LinkPriority
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.Subscription
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.pump.equil.EquilConst
import app.aaps.pump.equil.database.ResolvedResult
import app.aaps.pump.equil.di.EquilCentral
import app.aaps.pump.equil.driver.definition.BluetoothConnectionState
import app.aaps.pump.equil.manager.EquilManager
import app.aaps.pump.equil.manager.EquilResponse
import app.aaps.pump.equil.manager.Utils
import app.aaps.pump.equil.manager.command.BaseCmd
import app.aaps.pump.equil.manager.command.CmdDevicesOldGet
import app.aaps.pump.equil.manager.command.CmdHistoryGet
import app.aaps.pump.equil.manager.command.CmdInsulinGet
import app.aaps.pump.equil.manager.command.CmdPair
import app.aaps.pump.equil.manager.command.CmdRunningModeGet
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The Bluetooth link to the Equil. It sends the packets of a command one after the other and gives what the pump sends
 * to the command.
 *
 * It talks through the driver's Bluetooth central (version 2, [BleCentral]): the phone's, or the emulated one of the
 * in-tree emulator. A connection is one [BleLink]: the pump sends and is written on one characteristic, f001
 * ([GattAttributes.UART]).
 */
@SingleIn(AppScope::class)
@Inject
class EquilBLE(
    private val aapsLogger: AAPSLogger,
    @param:EquilCentral private val central: BleCentral,
    private val rxBus: RxBus
) {

    private var equilManager: EquilManager? = null
    var isConnected = false
    var connecting = false
    private var connectInitiated = false
    var macAddress: String? = null
    /**
     * An error in a link or scan job is logged, not thrown at the app: the job's `finally` has reset the connection by
     * then. In version 1 the Bluetooth callbacks ran under Android's own error handling.
     */
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> aapsLogger.error(LTag.PUMPBTCOMM, "Bluetooth job failed", e) }
    )
    private var scanJob: Job? = null

    /** For [linkJob], [lastLinkJob] and [out]. */
    private val linkLock = AapsLock()

    /** The job that connects and runs the link of now (see [runLink]), null while there is none. */
    @Volatile private var linkJob: Job? = null

    /** The last link job started. A new connect waits until it has ended, so two links to the pump never overlap. */
    private var lastLinkJob: Job? = null

    /** The packets to write on the link of now, in order: a writer of the link sends them. Null while no link is up. */
    @Volatile private var out: Channel<ByteArray>? = null

    fun init(equilManager: EquilManager) {
        macAddress = equilManager.equilState?.address
        this.equilManager = equilManager
        aapsLogger.debug(LTag.PUMPBTCOMM, "initGatt======= ")
    }

    /**
     * The link is up, but notifications could not be turned on, so no answer from the pump can arrive. Fail the
     * waiting command at once and close the link, so the next connect starts clean. Before, the command waited for its
     * full timeout.
     */
    private fun linkSetupFailed(reason: String) {
        aapsLogger.debug(LTag.PUMPBTCOMM, "Link setup failed: $reason")
        baseCmd?.resolvedResult = ResolvedResult.CONNECT_ERROR
        bleConnectErrorForResult()
        disconnect()
    }

    // --- The link ---

    /**
     * Connects to [device], turns on the pump's notifications and runs the link until it ends: what the pump sends goes
     * to [decode], what [writeData] gives goes out in order. However the link ends - lost, closed, a connect that did
     * not come up, or this job cancelled by [disconnect] - the link is closed at the end.
     */
    private suspend fun runLink(device: DeviceId) {
        val self = currentCoroutineContext()[Job]
        var current: BleLink? = null
        try {
            // Android connects as soon as the pump is in range, with no scan of its own (version 1 did the same; a
            // scan before each connect took 60-90 s on many phones, #5040). The command's connect time limit, or the
            // queue, ends a connect that does not come up: see TIME_OUT_CONNECT_WHAT.
            val options = ConnectOptions(timeout = CONNECT_LIMIT, services = listOf(GattAttributes.SERVICE), androidAutoConnect = true)
            current = when (val result = central.connect(device, options)) {
                is BleResult.Ok     -> result.value
                is BleResult.Failed -> {
                    aapsLogger.debug(LTag.PUMPBTCOMM, "Connect failed: ${result.failure}")
                    baseCmd?.resolvedResult = ResolvedResult.CONNECT_ERROR
                    return
                }
            }
            val up = current
            val properties = up.services.characteristics[GattAttributes.UART]
            if (properties == null) {
                if (linkJob === self) linkSetupFailed("service discovery failed")
                return
            }
            // As version 1, which wrote with the characteristic's own write type: Android's default for it is
            // "without response" when the characteristic offers that.
            val writeType = if (CharacteristicProperty.WRITE_WITHOUT_RESPONSE in properties) WriteType.WITHOUT_RESPONSE else WriteType.WITH_RESPONSE
            aapsLogger.debug(LTag.PUMPBTCOMM, "Link up: f001 $properties, written $writeType")
            val packets = Channel<ByteArray>(Channel.UNLIMITED)
            if (!linkUp(self, packets)) return
            coroutineScope {
                // What comes on an old link once a newer connection has started is not for that connection
                val reader = launch {
                    up.incoming.collect {
                        if (it.characteristic == GattAttributes.UART && linkJob === self) {
                            // As version 1 asked at each packet. Not awaited: the wish waits behind a running write.
                            launch { up.requestPriority(LinkPriority.HIGH) }
                            // Caught: in a coroutine an error would end the link.
                            try {
                                decode(it.data)
                            } catch (e: Exception) {
                                aapsLogger.error(LTag.PUMPBTCOMM, "Error in what the pump sent", e)
                            }
                        }
                    }
                }
                val writer = launch {
                    for (packet in packets) {
                        val result = up.write(GattAttributes.UART, packet, writeType)
                        if (result is BleResult.Failed) aapsLogger.error(LTag.PUMPBTCOMM, "Write failed: ${result.failure}")
                        // The next packet of the message 20 ms after the result of this one, as in version 1. It is not
                        // known whether the pump needs this time.
                        delay(EquilConst.EQUIL_BLE_WRITE_TIME_OUT.milliseconds)
                        if (linkJob === self) writeData()
                    }
                }
                up.requestPriority(LinkPriority.HIGH)
                // Notifications, as version 1 turned on: the default would take indications where the pump offers them.
                when (val subscribed = up.subscribe(GattAttributes.UART, Subscription.NOTIFY)) {
                    is BleResult.Ok     -> if (linkJob === self) onNotificationsOn()
                    is BleResult.Failed -> {
                        aapsLogger.error(LTag.PUMPBTCOMM, "Notifications not turned on: ${subscribed.failure}")
                        if (linkJob === self) linkSetupFailed("enabling notifications failed")
                    }
                }
                up.state.first { it != LinkState.Up }
                // What the pump sent before the link ended is still read, as version 1 got the last answer before the
                // "disconnected" callback. The data of a link ends with the link, so this wait is short.
                writer.cancel()
                withTimeoutOrNull(READ_REST_LIMIT) { reader.join() }
                coroutineContext.cancelChildren()
            }
        } finally {
            linkEnded(self)
            withContext(NonCancellable) { current?.close() }
        }
    }

    /** The link of [job] is up: what is written from now on goes out on it. False when a newer connection has started. */
    private fun linkUp(job: Job?, packets: Channel<ByteArray>): Boolean {
        linkLock.withLock {
            if (linkJob !== job) return false
            out = packets
        }
        aapsLogger.debug(LTag.PUMPBTCOMM, "onConnectionStateChanged connected=true")
        connecting = false
        isConnected = true
        equilManager?.equilState?.bluetoothConnectionState = BluetoothConnectionState.CONNECTED
        timers.remove(TIME_OUT_CONNECT_WHAT)
        // Link up: stop the parallel advert-harvest scan (the pump stops advertising once connected; if it
        // already caught an advert it stopped itself in the scan collector).
        stopScan()
        notifyLock.withLock {
            // New link: notifications not yet enabled. Block command dispatch until onNotificationsOn.
            notificationEnabled = false
            dispatchedCmd = null
        }
        updateCmdStatus(ResolvedResult.FAILURE)
        return true
    }

    private fun onNotificationsOn() {
        aapsLogger.debug(LTag.PUMPBTCOMM, "Notifications on")
        notifyLock.withLock {
            notificationEnabled = true
            // Notifications are now live: send the pending command (queue-opened or the one that opened
            // this link). Null-safe + send-once via dispatchedCmd, so it can't double-send with writeCmd().
            dispatchCmd()
        }
    }

    /**
     * The link of [job] ended. When it ended by itself - lost, a connect that did not come up - the command waiting on
     * it fails and AAPS takes the pump as disconnected, as version 1 did on its "disconnected" callback. A link that
     * [disconnect] ended, or an older one, has nothing more to reset.
     */
    private fun linkEnded(job: Job?) {
        linkLock.withLock {
            if (linkJob !== job) return
            linkJob = null
            out = null
        }
        aapsLogger.debug(LTag.PUMPBTCOMM, "onConnectionStateChanged connected=false")
        connecting = false
        bleConnectErrorForResult()
        disconnect()
    }

    /**
     * Starts a new link to [address]. One link at a time: a link of before ends first. A stopped driver starts none:
     * a delayed connect can run while [stop] runs.
     */
    private fun startLink(address: String) {
        linkLock.withLock {
            if (stopped) {
                aapsLogger.debug(LTag.PUMPBTCOMM, "Driver stopped: no new link")
                return
            }
            val before = lastLinkJob
            val job = scope.launch(start = CoroutineStart.LAZY) {
                before?.join()
                runLink(DeviceId(address))
            }
            // The new job is the link of now before the old one is cancelled, so the end of the old one does not reset
            // the new connection.
            val running = linkJob
            linkJob = job
            lastLinkJob = job
            out = null
            running?.cancel()
            job.start()
        }
    }

    /** Ends the link of now, or a connect still running. [runLink] closes the link. */
    private fun closeLink() {
        linkLock.withLock {
            val job = linkJob
            linkJob = null
            out = null
            job?.cancel()
        }
    }

    /** Sends [data] on the link of now. With no link, as version 1: the link counts as lost. */
    private fun send(data: ByteArray) {
        val packets = out
        if (packets == null || packets.trySend(data).isFailure) {
            aapsLogger.debug(LTag.PUMPBTCOMM, "writeCharacteristic: not connected")
            aapsLogger.debug(LTag.PUMPBTCOMM, "onConnectionStateChanged connected=false")
            connecting = false
            bleConnectErrorForResult()
            disconnect()
        }
    }

    // --- Driver stop ---

    /** Set while the driver is stopped: no scan and no new link, see [stop]. */
    @Volatile var stopped = false
        private set

    /**
     * The driver stops, so the link closes and no new one opens until [start]. A command that still runs fails at
     * once. Before, it connected again for a driver that was gone, and that driver went on writing its pump state into
     * the settings.
     */
    fun stop() {
        aapsLogger.debug(LTag.PUMPBTCOMM, "Driver stopped: link closed, no new one")
        stopped = true
        bleConnectErrorForResult()
        disconnect()
    }

    fun start() {
        stopped = false
    }

    // --- Command sequencing ---

    private fun bleConnectErrorForResult() {
        baseCmd?.let { baseCmd ->
            baseCmd.cmdSuccess = false
            baseCmd.failed = true
            baseCmd.wake()
        }
    }

    fun ready() {
        cmdLock.withLock {
            aapsLogger.debug(LTag.PUMPBTCOMM, "ready: ===$baseCmd")
            dataList = ArrayList()
            baseCmd?.let { baseCmd ->
                equilResponse = baseCmd.getEquilResponse()
                indexData = 0
                writeData()
            }
        }
    }

    private fun nextCmd2() {
        cmdLock.withLock {
            dataList = ArrayList()
            aapsLogger.debug(LTag.PUMPBTCOMM, "nextCmd===== ${baseCmd?.isEnd}====")
            baseCmd?.let { baseCmd ->
                equilResponse = baseCmd.getNextEquilResponse()
                aapsLogger.debug(LTag.PUMPBTCOMM, "nextCmd===== $baseCmd===${equilResponse?.send?.joinToString { forLog(it) }}")
                if ((equilResponse?.send?.size ?: 0) == 0) {
                    aapsLogger.debug(LTag.PUMPBTCOMM, "equilResponse is null")
                    return
                }
                indexData = 0
                writeData()
            }
        }
    }

    fun disconnect() {
        isConnected = false
        connecting = false
        connectInitiated = false
        // Cancel any pending delayed connect so a stale runnable can't open a link after teardown.
        timers.remove(CONNECT_DELAY_WHAT)
        stopScan() // cancel any in-flight advert-harvest scan (hybrid connect); also clears startTrue
        autoScan = false
        equilManager?.equilState?.bluetoothConnectionState = BluetoothConnectionState.DISCONNECTED
        aapsLogger.debug(LTag.PUMPBTCOMM, "Closing GATT connection")
        closeLink()
        baseCmd = null
        preCmd = null
        notifyLock.withLock {
            notificationEnabled = false
            dispatchedCmd = null
        }
        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED))
    }

    fun closeBleAuto() {
        // Tear down immediately. The AAPS command queue owns the connection lifecycle: after the last
        // command it holds the link for waitForDisconnectionInSeconds() (5 s) for reuse and only then
        // calls Pump.disconnect() -> here. No extra driver-side linger is needed, and an immediate
        // teardown avoids the mid-command race that a deferred, cancellable timer would introduce.
        disconnect()
    }

    var autoScan = true
    private fun findEquil(mac: String) {
        if (mac.isEmpty()) return
        if (isConnected) return
        if (autoScan) startScan()
        else connectEquil(mac)
    }

    private fun connectEquil(address: String) {
        // Guard against the scan finding the same device more than once (and other re-entrant
        // calls): only one connect attempt per session, reset on disconnect().
        if (connectInitiated || stopped) return
        connectInitiated = true
        // UNVERIFIED whether the pump needs the 500 ms: version 1 waited so before each connect.
        timers.post(CONNECT_DELAY_WHAT, 500) {
            aapsLogger.debug(LTag.PUMPCOMM, "connectEquil======")
            startLink(address)
        }
    }

    private var baseCmd: BaseCmd? = null
    private var preCmd: BaseCmd? = null

    /** Guards the packets of the command of now: ready, nextCmd2, writeData, decode and writeConf. Reentrant. */
    private val cmdLock = AapsLock()

    // Notification-readiness gate for the current link. `isConnected` flips true when the link is up, BEFORE the
    // notifications are on. A command whose first packet went out in that window got no answer: the pump's replies
    // never arrived, and the command idle-timed-out -> "Pump connection failure / manually check delivered insulin"
    // (bolus, tempBasal and profile/CmdSettingSet all hit this through different writeCmd branches). Fix: never send
    // the FIRST command on a link until onNotificationsOn confirms notifications; dispatchedCmd makes that send-once
    // so it can't double with writeCmd(). See #4910 (this is its follow-up).
    private val notifyLock = AapsLock()
    @Volatile private var notificationEnabled = false
    private var dispatchedCmd: BaseCmd? = null

    // Send the current command's first packet exactly once per link, only after notifications are enabled.
    // Null-safe (no-op during the pure connect handshake). Caller MUST hold notifyLock.
    private fun dispatchCmd() {
        val cmd = baseCmd
        if (cmd != null && cmd !== dispatchedCmd) {
            dispatchedCmd = cmd
            ready()
        }
    }

    fun writeCmd(baseCmd: BaseCmd) {
        aapsLogger.debug(LTag.PUMPCOMM, "writeCmd $baseCmd")
        this.baseCmd = baseCmd
        if (stopped) {
            aapsLogger.debug(LTag.PUMPCOMM, "Driver stopped: $baseCmd not sent")
            bleConnectErrorForResult()
            return
        }
        val mac: String = when (baseCmd) {
            is CmdPair -> baseCmd.address
            is CmdDevicesOldGet -> baseCmd.address
            else -> equilManager?.equilState?.address ?: error("Unknown MAC address")
        }
        if (!isConnected && mac.isEmpty()) {
            // No address to connect to. findEquil() would return without a scan and without a connect, and the command
            // would only fail when the connect timeout ran out, with nothing in the log to say why.
            aapsLogger.error(LTag.PUMPCOMM, "No pump address stored: $baseCmd not sent")
            bleConnectErrorForResult()
            return
        }
        autoScan = baseCmd is CmdRunningModeGet || baseCmd is CmdInsulinGet
        if (isConnected) {
            notifyLock.withLock {
                if (!notificationEnabled) {
                    // Fresh link, notifications not enabled yet: defer EVERY send path (pair step,
                    // continuation, first command). onNotificationsOn -> dispatchCmd() sends it once
                    // notifications are up.
                    preCmd = baseCmd
                    return
                }
            }
        }
        if (isConnected && baseCmd.isPairStep()) {
            notifyLock.withLock { dispatchCmd() }
        } else if (isConnected) {
            val prevCmd = preCmd
            if (prevCmd != null) {
                baseCmd.runCode = prevCmd.runCode
                baseCmd.runPwd = prevCmd.runPwd
                nextCmd2()
            } else {
                // Link opened by the queue's connect() phase, notifications already up: send this
                // command as the first one on the open link (else the pump idle-disconnects, status 19).
                // See issue #4910.
                notifyLock.withLock { dispatchCmd() }
            }
        } else {
            findEquil(mac)
            timers.post(TIME_OUT_CONNECT_WHAT, baseCmd.connectTimeOut.toLong()) { connectTimedOut() }
        }
        preCmd = baseCmd
    }

    /**
     * Sends a history request on the open link.
     *
     * @return false when there is no open link, so nothing was sent and no answer will come. The
     * caller must not wait for one then. The pump closes the link about 10 s after a command, so
     * this is the normal case after a bolus. It used to notify the command instead, but that
     * happened before the caller started to wait, so the caller waited its full 22 s timeout.
     */
    fun readHistory(baseCmd: CmdHistoryGet): Boolean {
        if (isConnected && preCmd != null) {
            baseCmd.runCode = preCmd!!.runCode
            baseCmd.runPwd = preCmd!!.runPwd
            this.baseCmd = baseCmd
            nextCmd2()
            preCmd = baseCmd
            return true
        }
        aapsLogger.debug(LTag.PUMPCOMM, "readHistory: no open link, history not requested")
        return false
    }

    private var equilResponse: EquilResponse? = null
    private var indexData = 0
    fun writeData() {
        cmdLock.withLock {
            equilResponse?.let { equilResponse ->
                val diff = Clock.System.now().toEpochMilliseconds() - equilResponse.cmdCreateTime
                if (diff < EquilConst.EQUIL_CMD_TIME_OUT) {
                    if (indexData < equilResponse.send.size) {
                        val data = equilResponse.send[indexData]
                        aapsLogger.debug(LTag.PUMPBTCOMM, "write: ${forLog(data)}")
                        send(data)
                        indexData++
                    } else { // no more data to send
                    }
                } else aapsLogger.debug(LTag.PUMPCOMM, "equil cmd time out ")
            }
        }
    }

    /** A packet as hex for the log, or only its size when the command carries the keys of the pump. */
    private fun forLog(packet: ByteArray): String =
        if (baseCmd?.carriesKeys == true) "${packet.size} bytes, not logged: they carry the keys of the pump"
        else Utils.bytesToHex(packet)

    private var dataList: List<String> = ArrayList()
    fun decode(buffer: ByteArray) {
        cmdLock.withLock {
            aapsLogger.debug(LTag.PUMPBTCOMM, "decode=====${forLog(buffer)}")
            val response = baseCmd?.decodeEquilPacket(buffer)
            if (response != null) {
                writeConf(response)
                dataList = ArrayList()
            }
        }
    }

    private fun writeConf(equilResponse: EquilResponse?) {
        cmdLock.withLock {
            try {
                dataList = ArrayList()
                this.equilResponse = equilResponse
                indexData = 0
                writeData()
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMPBTCOMM, "Error", e)
            }
        }
    }

    // --- Scanning ---

    private var startTrue = false
    private fun startScan() {
        macAddress = equilManager?.equilState?.address
        aapsLogger.debug(LTag.PUMPBTCOMM, "startScan====$startTrue====$macAddress===")
        val mac = macAddress
        if (mac.isNullOrEmpty() || stopped) return
        if (startTrue) return
        startTrue = true
        connecting = true
        equilManager?.equilState?.bluetoothConnectionState = BluetoothConnectionState.CONNECTING

        updateCmdStatus(ResolvedResult.NOT_FOUNT)
        // With a known address the connection does not need the scan, it only reads the advertisement
        // (battery, reservoir, history index). Stop it after a while, or with the pump out of range the
        // most power hungry scan mode runs until the queue gives up. A scan that has to find the pump
        // (autoScan) keeps running; the connect timeout of the command ends it.
        if (!autoScan) timers.post(TIME_OUT_WHAT, EquilConst.EQUIL_ADVERT_SCAN_TIME_OUT) { stopScan() }

        val pump = DeviceId(mac)
        scanJob = scope.launch {
            val advertisement = try {
                central.scan(ScanFilter(services = listOf(GattAttributes.SERVICE))).firstOrNull { it.device == pump }
            } catch (e: BleException) {
                aapsLogger.debug(LTag.PUMPBTCOMM, "The scan cannot run: ${e.failure}")
                return@launch
            }
            if (advertisement == null) {
                aapsLogger.debug(LTag.PUMPBTCOMM, "The scan ended without the pump")
                return@launch
            }
            readAdvertisement(advertisement)
            stopScan()
            if (autoScan) {
                updateCmdStatus(ResolvedResult.CONNECT_ERROR)
                connectEquil(advertisement.device.value)
            }
        }
    }

    /** The pump's state from its advertisement: its battery, its insulin, its basal rate and its newest log index. */
    private fun readAdvertisement(advertisement: Advertisement) {
        val blocks = advertisement.manufacturerBlocks.joinToString(" ") { "${it.companyId}:${Utils.bytesToHex(it.data)}" }
        aapsLogger.debug(LTag.PUMPBTCOMM, "advertisement ${advertisement.name} ${advertisement.device.value}: $blocks")
        val status = EquilAdvertisement.statusOf(advertisement)
        if (status == null) {
            aapsLogger.debug(LTag.PUMPBTCOMM, "The advertisement has no state block")
            return
        }
        equilManager?.decodeStatus(status)
    }

    private fun updateCmdStatus(result: ResolvedResult) {
        baseCmd?.resolvedResult = result
    }

    fun connect(from: String) {
        aapsLogger.debug(LTag.PUMPCOMM, "connect====connecting=$connecting====isConnected=$isConnected from $from")
        if (connecting || isConnected || stopped) {
            return
        }
        baseCmd = null
        macAddress = equilManager?.equilState?.address
        val mac = macAddress
        if (!mac.isNullOrEmpty()) {
            // Known pump: connect straight to its address instead of scan-to-connect. Scan discovery was the #5040
            // bottleneck (60-90 s on many phones). In parallel run a best-effort advert harvest that does NOT gate
            // the connection - it refreshes the pump's current history index + battery/reservoir. Scanning stays as
            // the fallback for an unknown address.
            connecting = true
            equilManager?.equilState?.bluetoothConnectionState = BluetoothConnectionState.CONNECTING
            connectEquil(mac)
            autoScan = false
            startScan()
        } else {
            autoScan = true
            startScan()
        }
    }

    fun stopScan() {
        startTrue = false
        timers.remove(TIME_OUT_WHAT)
        scanJob?.cancel()
        scanJob = null
    }

    /** The delayed work of the link: the time limits of the scan and of a connect, and the delayed connect. */
    internal var timers: LinkTimers = CoroutineLinkTimers(aapsLogger)

    private fun connectTimedOut() {
        stopScan()
        aapsLogger.debug(LTag.PUMPCOMM, "TIME_OUT_CONNECT_WHAT====")
        baseCmd?.resolvedResult = ResolvedResult.CONNECT_ERROR
        bleConnectErrorForResult()
        disconnect()
    }

    companion object {

        const val TIME_OUT_WHAT = 0x12
        const val TIME_OUT_CONNECT_WHAT = 0x13
        const val CONNECT_DELAY_WHAT = 0x14

        /**
         * The longest wait for a connect. Version 1 had none: the command's own limit or the queue ended it, and they
         * still do. This one only makes sure that a connect nobody ends does not wait for ever.
         */
        private val CONNECT_LIMIT = 120.seconds

        /** How long the end of a link waits for what the pump sent before it ended, see `runLink`. */
        private val READ_REST_LIMIT = 1.seconds
    }
}
