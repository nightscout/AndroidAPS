package app.aaps.pump.medtrum.ble

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.Incoming
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.interfaces.pump.ble.ScanFilter
import app.aaps.core.interfaces.pump.ble.Subscription
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventShowSnackbar
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.AppPlatform
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import app.aaps.pump.medtrum.MedtrumPump
import app.aaps.pump.medtrum.code.ConnectionState
import app.aaps.pump.medtrum.comm.ManufacturerData
import app.aaps.pump.medtrum.comm.ReadDataPacket
import app.aaps.pump.medtrum.comm.WriteCommandPackets
import app.aaps.pump.medtrum.comm.packets.AuthorizePacket
import app.aaps.pump.medtrum.comm.packets.GetDeviceTypePacket
import app.aaps.pump.medtrum.comm.packets.GetTimePacket
import app.aaps.pump.medtrum.comm.packets.MedtrumPacket
import app.aaps.pump.medtrum.comm.packets.NotificationPacket
import app.aaps.pump.medtrum.comm.packets.SetTimePacket
import app.aaps.pump.medtrum.comm.packets.SetTimeZonePacket
import app.aaps.pump.medtrum.comm.packets.SubscribePacket
import app.aaps.pump.medtrum.comm.packets.SynchronizePacket
import app.aaps.pump.medtrum.di.MedtrumCentral
import app.aaps.pump.medtrum.keys.MedtrumBooleanKey
import app.aaps.pump.medtrum.keys.MedtrumStringNonKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What became of a command to the patch. */
enum class CommandResult {

    /** The patch did it. */
    DONE,

    /** The patch answered that it does not do it. */
    REFUSED,

    /** The patch did not get all of it, so it did nothing. */
    NOT_SENT,

    /** The patch got it, or may have got it, and no answer came. Only the patch can say what it did. */
    UNKNOWN
}

/**
 * The Bluetooth link to the pump base: the login, the commands with their answers, and what the patch reports by itself.
 *
 * It talks through the shared Bluetooth central ([BleCentral]). Each connection is one job, see [runLink]: it connects, logs
 * in step by step, and runs until the link ends. Nothing of an old link reaches a new one. Before, the login was a chain of
 * states that several threads moved. An answer that was handled while the link closed left the state at "ready", and the
 * next link then sent its commands with no login: the base refused each one.
 */
@SingleIn(AppScope::class)
@Inject
class MedtrumConnection(
    private val aapsLogger: AAPSLogger,
    private val medtrumPump: MedtrumPump,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val rxBus: RxBus,
    private val rh: TextResolver,
    private val injector: MetroMemberInjector,
    private val config: Config,
    @MedtrumCentral private val central: BleCentral
) {

    private val scope = CoroutineScope(SupervisorJob() + aapsIoDispatcher + CoroutineExceptionHandler { _, e ->
        aapsLogger.error(LTag.PUMPBTCOMM, "The link failed", e)
    })

    /** For [linkJob], the state of the connection, and the base that is known. Never held while something waits. */
    private val lock = AapsLock()

    /** The job that connects and runs the link of now. */
    private var linkJob: Job? = null

    /** The link of now, once its login is done. */
    @Volatile private var session: Session? = null

    private var linksAllowed = false

    /** When the base refused the login of the last link, see [REFUSED_LOGIN_PAUSE]. */
    private var refusedAt: TimeMark? = null

    // The base as the phone found it. After an app start, Android looks for its serial number again. iOS has [storedBase].
    private var knownDevice: DeviceId? = null
    private var knownSerial = 0L

    /** The last connect got no link, so the next one looks for the base and does not take the [storedBase]. */
    private var storedBaseFailed = false

    /**
     * Forgets the base when Bluetooth goes off, so that the next connect looks for it. The address of a base is a random one.
     * Android learns that from a scan and forgets it with Bluetooth off. Each connect after that asks for a public address
     * and gets no answer. Seen on a Pixel 9a with Android 17 (2026-12-30).
     */
    private var bluetoothWatch: Job? = null

    /** Called when the login has set the clock of the patch. */
    var onClockSet: () -> Unit = {}

    /** Counts the links whose login was done. A command that was sent on one of them can compare. */
    @Volatile var linkNumber = 0
        private set

    /** True when the patch wizard opened the link of now. The queue then does not close it (acceptance D2). */
    @Volatile var openedByWizard = false
        private set

    val isConnected: Boolean get() = medtrumPump.connectionState == ConnectionState.CONNECTED
    val isConnecting: Boolean get() = medtrumPump.connectionState == ConnectionState.CONNECTING

    /** The base that the user chose in the wizard's scan. The next connect needs no scan for it. */
    fun useDevice(device: DeviceId, serial: Long): Unit = lock.withLock {
        knownDevice = device
        knownSerial = serial
    }

    /** A command that still runs when the driver stops must not bring the link up again. */
    fun allowLinks(allowed: Boolean): Unit = lock.withLock {
        linksAllowed = allowed
        bluetoothWatch?.cancel()
        bluetoothWatch = if (allowed) scope.launch { central.adapterState.collect { if (it != AdapterState.ON) forgetDevice() } } else null
        if (!allowed) knownDevice = null
    }

    /** Starts a connection to the base of the settings. True when one is being made now, or is up. */
    fun connect(from: String, byWizard: Boolean = false): Boolean = lock.withLock {
        aapsLogger.debug(LTag.PUMPBTCOMM, "connect from: $from, now ${medtrumPump.connectionState}")
        if (!linksAllowed) return false
        val serial = medtrumPump.pumpSN
        if (serial == 0L) {
            aapsLogger.error(LTag.PUMPBTCOMM, "No pump base set")
            return false
        }
        if (byWizard) openedByWizard = true
        if (isConnected || isConnecting) return true
        openedByWizard = byWizard
        // One link at a time: the new one starts when the old one is closed, also when this one is stopped before that
        val before = linkJob
        val pause = refusedAt?.takeIf { !byWizard }?.let { REFUSED_LOGIN_PAUSE - it.elapsedNow() } ?: Duration.ZERO
        val job = scope.launch(start = CoroutineStart.LAZY) {
            withContext(NonCancellable) { before?.join() }
            delay(pause)
            runLink(serial)
        }
        linkJob = job
        medtrumPump.connectionState = ConnectionState.CONNECTING
        // Not in the job itself: a job that is cancelled before it starts runs nothing of its own
        job.invokeOnCompletion { linkEnded(job) }
        job.start()
        true
    }

    /** Closes the link, or ends the try to make one. It does not wait for the end. */
    fun disconnect(from: String): Unit = lock.withLock {
        val job = linkJob?.takeIf { it.isActive } ?: return
        aapsLogger.debug(LTag.PUMPBTCOMM, "disconnect from: $from")
        medtrumPump.connectionState = ConnectionState.DISCONNECTING
        job.cancel()
    }

    /** Closes the link and waits until it is closed. */
    suspend fun close(from: String) {
        disconnect(from)
        val job = lock.withLock { linkJob } ?: return
        withContext(NonCancellable) { withTimeoutOrNull(CLOSE_LIMIT) { job.cancelAndJoin() } }
        // A job is over a moment before its end handler runs, and the join does not wait for that
        if (job.isCompleted) linkEnded(job)
    }

    /** Brings the link up again in the middle of a command. False when that did not work in [limit]. */
    suspend fun reconnect(limit: Duration): Boolean = withTimeoutOrNull(limit) {
        while (!isConnected) {
            if (!connect("command", openedByWizard)) return@withTimeoutOrNull false
            val state = medtrumPump.connectionStateFlow.first { it == ConnectionState.CONNECTED || it == ConnectionState.DISCONNECTED }
            if (state != ConnectionState.CONNECTED) delay(RECONNECT_PAUSE)
        }
        true
    } ?: isConnected

    /**
     * Sends [packet] and waits for its answer, one command at a time. After [timeout] with no answer the link is closed.
     *
     * [onlyIf] is asked when it is the turn of the command: with false it is not sent. [enough] ends the wait early when it
     * returns, for a command whose result shows in another way too.
     */
    suspend fun send(packet: MedtrumPacket, timeout: Duration = COMMAND_LIMIT, onlyIf: () -> Boolean = { true }, enough: (suspend () -> Unit)? = null): CommandResult {
        val now = session ?: run {
            aapsLogger.error(LTag.PUMPCOMM, "No link, not sent: ${packet::class.simpleName}")
            return CommandResult.NOT_SENT
        }
        return now.send(packet, timeout, COMMAND_PAUSE, onlyIf, enough)
    }

    // --- The link ---

    /** Finds the base, connects, logs in and runs the link until it ends, for each reason the same way. */
    private suspend fun runLink(serial: Long) {
        val self = currentCoroutineContext()[Job]
        val device = findBase(serial) ?: return
        val link = when (val result = central.connect(device, ConnectOptions(services = listOf(SERVICE)))) {
            is BleResult.Ok     -> result.value
            is BleResult.Failed -> {
                if (result.failure.kind != BleFailure.Kind.BLUETOOTH_OFF && result.failure.kind != BleFailure.Kind.NOT_AUTHORIZED)
                    lock.withLock { storedBaseFailed = true }
                connectFailed(result.failure)
                return
            }
        }
        try {
            val characteristics = link.services.characteristics.keys.filter { it.service == SERVICE }
            val write = characteristics.firstOrNull { it.characteristic == WRITE }
            if (write == null || characteristics.none { it.characteristic == NOTIFY }) {
                aapsLogger.error(LTag.PUMPBTCOMM, "Not a pump base: its characteristics are missing")
                return
            }
            val own = Session(link, write)
            try {
                coroutineScope {
                    val reader = launch { link.incoming.collect { received(it, own) } }
                    val login = launch {
                        if (subscribe(link, characteristics) && logIn(own)) ready(self, own, device, serial)
                        else link.close()
                    }
                    link.state.first { it != LinkState.Up }
                    login.cancel()
                    // What the base sent before the end is still read. The data of a link ends with it, so this is short.
                    withTimeoutOrNull(READ_REST_LIMIT) { reader.join() }
                    coroutineContext.cancelChildren()
                }
            } finally {
                linkDown(self, own)
            }
        } finally {
            withContext(NonCancellable) { link.close() }
            aapsLogger.debug(LTag.PUMPBTCOMM, "Link ended: ${link.state.value}")
        }
    }

    /** The link of [own] is over. This is known before a command that waits on it goes on, so it does not take the link for good. */
    private fun linkDown(self: Job?, own: Session) {
        lock.withLock {
            if (session === own) session = null
            refusedAt = if (own.refused) TimeSource.Monotonic.markNow() else null
            if (linkJob === self) medtrumPump.connectionState = ConnectionState.DISCONNECTING
        }
        own.ended.complete(Unit)
    }

    /** The end of [job]. A newer connection keeps its own state. */
    private fun linkEnded(job: Job): Unit = lock.withLock {
        if (linkJob !== job) return
        medtrumPump.connectionState = ConnectionState.DISCONNECTED
    }

    /** The base of the last link, the stored one, or the one that advertises [serial]. */
    private suspend fun findBase(serial: Long): DeviceId? {
        lock.withLock { knownDevice.takeIf { knownSerial == serial } ?: storedBase(serial) }?.let { return it }
        // Only one scan: when it finds nothing, or is stopped, the next connect takes the stored base again
        lock.withLock { storedBaseFailed = false }
        aapsLogger.debug(LTag.PUMPBTCOMM, "Scanning for the pump base")
        return try {
            withTimeoutOrNull(SCAN_LIMIT) {
                central.scan(SCAN_FILTER).first { it.manufacturerData[MANUFACTURER_ID]?.let(::serialOf) == serial }.device
            } ?: null.also { aapsLogger.warn(LTag.PUMPBTCOMM, "The pump base was not found") }
        } catch (e: BleException) {
            connectFailed(e.failure)
            null
        }
    }

    /**
     * The base of the last good login, stored on iOS only. iOS can end AAPS and start it again in the background. A scan there
     * gives results only for a service that the device advertises, and it is not known that a base advertises one. A connect to
     * an id that iOS gave before needs no scan.
     *
     * Not on Android: the phone forgets that the address of a base is a random one, see [bluetoothWatch]. A scan in the
     * background works there.
     */
    private fun storedBase(serial: Long): DeviceId? {
        if (!storesBase || storedBaseFailed) return null
        val stored = preferences.get(MedtrumStringNonKey.KnownBase)
        return stored.substringAfter(' ', "").takeIf { it.isNotEmpty() && stored.substringBefore(' ') == serial.toString() }?.let { DeviceId(it) }
    }

    private fun storeBase(serial: Long, device: DeviceId) {
        val now = "$serial ${device.value}"
        if (storesBase && preferences.get(MedtrumStringNonKey.KnownBase) != now) preferences.put(MedtrumStringNonKey.KnownBase, now)
    }

    private val storesBase: Boolean get() = config.platform == AppPlatform.Ios

    private fun connectFailed(failure: BleFailure) {
        aapsLogger.error(LTag.PUMPBTCOMM, "Connect failed: $failure")
        when (failure.kind) {
            BleFailure.Kind.NOT_AUTHORIZED -> rxBus.send(EventShowSnackbar(rh.gs(CoreUiStrings.need_connect_permission), EventShowSnackbar.Type.Error))
            BleFailure.Kind.UNKNOWN_DEVICE -> forgetDevice()
            // The address of a base can change when its power was off. The list of the wizard can then hold one that no longer
            // answers: seen on 2026-12-31, just after the base was put on the patch again. So the next try looks for the base.
            else                           ->
                if (openedByWizard || preferences.get(MedtrumBooleanKey.MedtrumScanOnConnectionErrors)) forgetDevice()
        }
    }

    private fun forgetDevice(): Unit = lock.withLock { knownDevice = null }

    /**
     * Turns on what the base sends, in the order in which it lists its characteristics. The pause between the two is as in
     * version 1. It is not known whether the base needs it.
     */
    private suspend fun subscribe(link: BleLink, characteristics: List<CharacteristicId>): Boolean {
        characteristics.filter { it.characteristic == NOTIFY || it.characteristic == WRITE }.forEachIndexed { index, characteristic ->
            if (index > 0) delay(SUBSCRIBE_PAUSE)
            val kind = if (characteristic.characteristic == NOTIFY) Subscription.NOTIFY else Subscription.INDICATE
            val result = link.subscribe(characteristic, kind)
            if (result is BleResult.Failed) {
                aapsLogger.error(LTag.PUMPBTCOMM, "Subscription failed: ${result.failure}")
                return false
            }
        }
        return true
    }

    /** The base takes a command only after these steps. The status of the patch comes with them. */
    private suspend fun logIn(own: Session): Boolean {
        suspend fun step(packet: MedtrumPacket) = own.send(packet, LOGIN_LIMIT) == CommandResult.DONE

        if (own.send(AuthorizePacket(injector), LOGIN_LIMIT).also { own.refused = it == CommandResult.REFUSED } != CommandResult.DONE) return false
        if (!step(GetDeviceTypePacket(injector))) return false
        if (!step(GetTimePacket(injector))) return false
        val difference = medtrumPump.lastTimeReceivedFromPump - dateUtil.now()
        if (abs(difference) > MAX_CLOCK_DIFFERENCE_MS) {
            aapsLogger.warn(LTag.PUMPCOMM, "The clock of the patch is $difference ms off, setting it")
            if (!step(SetTimePacket(injector))) return false
            if (!step(SetTimeZonePacket(injector))) return false
            medtrumPump.needCheckTimeUpdate = false
            onClockSet()
        }
        return step(SynchronizePacket(injector)) && step(SubscribePacket(injector))
    }

    private fun ready(self: Job?, own: Session, device: DeviceId, serial: Long) {
        lock.withLock {
            // A disconnect that came during the last step wins
            if (linkJob !== self || medtrumPump.connectionState != ConnectionState.CONNECTING) return
            knownDevice = device
            knownSerial = serial
            storedBaseFailed = false
            linkNumber++
            session = own
            medtrumPump.connectionState = ConnectionState.CONNECTED
        }
        storeBase(serial, device)
        aapsLogger.debug(LTag.PUMPBTCOMM, "Link $linkNumber is ready")
    }

    /**
     * What the base sent. An error in its handling is logged and the link goes on. In version 1 the Bluetooth callback
     * caught it.
     */
    private suspend fun received(incoming: Incoming, own: Session) {
        try {
            when (incoming.characteristic.characteristic) {
                NOTIFY -> {
                    aapsLogger.debug(LTag.PUMPCOMM, "<<<<< notification ${incoming.data.contentToString()}")
                    NotificationPacket(injector).handleNotification(incoming.data)
                }

                WRITE  -> own.receivedPart(incoming.data)
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMPCOMM, "Handling of ${incoming.data.size} bytes from the base failed", e)
            own.dropParts()
        }
    }

    /** One link as the commands see it. */
    private inner class Session(private val link: BleLink, private val write: CharacteristicId) {

        /** Completed when the link has ended and all that came on it was read. */
        val ended = CompletableDeferred<Unit>()

        /** The base refused the login. */
        @Volatile var refused = false

        private val turn = Mutex()

        // Under [turn]
        private var sequenceNumber = 0

        @Volatile private var waiting: Waiting? = null

        // Only the reader
        private var parts: ReadDataPacket? = null

        suspend fun send(packet: MedtrumPacket, timeout: Duration, pause: Duration = Duration.ZERO, onlyIf: () -> Boolean = { true }, enough: (suspend () -> Unit)? = null): CommandResult {
            turn.withLock {
                val name = packet::class.simpleName
                if (ended.isCompleted || !onlyIf()) {
                    aapsLogger.warn(LTag.PUMPCOMM, "Not sent: $name")
                    return CommandResult.NOT_SENT
                }
                val own = Waiting(packet)
                waiting = own
                try {
                    val result = writeAll(packet, name) ?: awaitAnswer(own, timeout, enough)
                    aapsLogger.debug(LTag.PUMPCOMM, "$name: $result")
                    if ((result == CommandResult.UNKNOWN && !own.enough) || result == CommandResult.NOT_SENT) {
                        link.close()
                        ended.await()
                    } else delay(pause) // As in version 1. It is not known whether the patch needs it.
                    return result
                } finally {
                    waiting = null
                }
            }
        }

        /** What came of an answer is no use after an error in it. */
        fun dropParts() {
            parts = null
        }

        /** Null when the whole of [packet] went out. */
        private suspend fun writeAll(packet: MedtrumPacket, name: String?): CommandResult? {
            val request = packet.getRequest()
            // The login carries the session token and the key of the base
            aapsLogger.debug(LTag.PUMPCOMM, ">>>>> $name ${if (packet is AuthorizePacket) "(hidden)" else request.contentToString()}")
            val packets = WriteCommandPackets(request, sequenceNumber)
            sequenceNumber = (sequenceNumber + 1) % 256
            while (true) {
                val part = packets.getNextPacket() ?: return null
                // As in version 1. It is not known whether the base needs it.
                delay(WRITE_PAUSE)
                val result = link.write(write, part, WriteType.WITH_RESPONSE)
                if (result is BleResult.Failed) {
                    aapsLogger.error(LTag.PUMPBTCOMM, "Write failed: ${result.failure}")
                    // Not sent again on this link: the base may have the part, and would take a bolus twice
                    return if (packets.allPacketsConsumed()) CommandResult.UNKNOWN else CommandResult.NOT_SENT
                }
            }
        }

        private suspend fun awaitAnswer(own: Waiting, timeout: Duration, enough: (suspend () -> Unit)?): CommandResult = coroutineScope {
            val early = enough?.let { async { it() } }
            val answer = withTimeoutOrNull(timeout) {
                select {
                    own.answer.onAwait { it }
                    ended.onAwait { null }
                    early?.onAwait { null }
                }
            }
            own.enough = answer == null && early?.isCompleted == true
            early?.cancel()
            when (answer) {
                true  -> CommandResult.DONE
                false -> CommandResult.REFUSED
                null  -> CommandResult.UNKNOWN
            }
        }

        /** An answer comes in one or more parts. */
        suspend fun receivedPart(data: ByteArray) {
            val packet = parts?.also { it.addData(data) } ?: ReadDataPacket(data).also { parts = it }
            if (!packet.allDataReceived()) return
            parts = null
            if (packet.failed()) {
                // The command may be done. Its wait ends with the link, with the result "unknown".
                aapsLogger.error(LTag.PUMPCOMM, "An answer with a wrong checksum, closing the link")
                link.close()
                return
            }
            answered(packet.getData())
        }

        private fun answered(data: ByteArray) {
            aapsLogger.debug(LTag.PUMPCOMM, "<<<<< answer ${data.contentToString()}")
            val own = waiting
            // An answer to a command that nobody waits for any more must not count as the answer to the next one
            if (own == null || data.size <= MedtrumPacket.RESP_OPCODE_START || data[MedtrumPacket.RESP_OPCODE_START] != own.packet.opCode) {
                aapsLogger.warn(LTag.PUMPCOMM, "No command waits for this answer")
                return
            }
            val done = try {
                own.packet.handleResponse(data)
            } catch (e: Exception) {
                // The command may be done. Its wait ends now, with the result "unknown".
                own.answer.complete(null)
                throw e
            }
            if (done) own.answer.complete(true)
            else if (own.packet.failed) own.answer.complete(false)
        }
    }

    private class Waiting(val packet: MedtrumPacket) {

        /** Null when the driver could not read the answer. */
        val answer = CompletableDeferred<Boolean?>()

        /** The sender stopped its wait early. The link is fine then. */
        var enough = false
    }

    companion object {

        /** The company id in the advertisement of the base. Its data holds the serial number. */
        const val MANUFACTURER_ID = 18305

        /** What the bases advertise. */
        val SCAN_FILTER = ScanFilter(manufacturerId = MANUFACTURER_ID)

        /** The serial number of the base in its advertisement [data]. */
        fun serialOf(data: ByteArray): Long = ManufacturerData(data).getDeviceSN()

        private val SERVICE = BleUuid.of("669a9001-0008-968f-e311-6050405558b3")

        /** What the patch reports by itself. */
        private val NOTIFY = BleUuid.of("669a9120-0008-968f-e311-6050405558b3")

        /** The commands go out on it, and the answers come on it. */
        private val WRITE = BleUuid.of("669a9101-0008-968f-e311-6050405558b3")

        private val WRITE_PAUSE = 10.milliseconds
        private val SUBSCRIBE_PAUSE = 600.milliseconds
        private val COMMAND_PAUSE = 100.milliseconds

        private val COMMAND_LIMIT = 60.seconds
        private val LOGIN_LIMIT = 30.seconds
        private val SCAN_LIMIT = 60.seconds
        private val CLOSE_LIMIT = 10.seconds
        private val READ_REST_LIMIT = 1.seconds
        private val RECONNECT_PAUSE = 1.seconds

        /** A base with a faulted patch refused 29 logins in 5 minutes (2026-12-30). There is no use to ask all the time. */
        private val REFUSED_LOGIN_PAUSE = 10.seconds
        private const val MAX_CLOCK_DIFFERENCE_MS = 10_000L
    }
}
