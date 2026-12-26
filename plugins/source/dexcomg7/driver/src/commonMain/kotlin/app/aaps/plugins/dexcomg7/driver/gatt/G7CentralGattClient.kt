package app.aaps.plugins.dexcomg7.driver.gatt

import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.BleBonding
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleException
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.BondState
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.interfaces.pump.ble.Subscription
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.plugins.dexcomg7.driver.G7Log
import app.aaps.plugins.dexcomg7.driver.G7LogMarkers
import app.aaps.plugins.dexcomg7.driver.g7ElapsedMs
import app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * [G7GattClient] on the shared Bluetooth layer ([BleCentral]), the same code on every platform.
 *
 * The session is a blocking cycle on a thread of its own (`G7BleExecutor`), so these functions block it with
 * [runBlocking]. Only [disconnect] and the questions about the link come from other threads too. A stopped session
 * interrupts its thread on Android, and [runBlocking] throws then. So the connect and the close run on [scope] and only
 * the waiting is on the caller's thread: an interrupt can end the wait, never leave a link open.
 *
 * [BleLink] runs the operations of a link one at a time and ends a link whose stack does not answer. What stays here is
 * what the sensor needs:
 * - the order of the subscriptions: ExtraData, then Authentication (indications where the sensor offers them);
 * - ExtraData in pieces of 20 bytes without a response, Authentication and Control with one. Control without a response
 *   made a ONE+ close the link (status 19) about 3 s after the login;
 * - no larger MTU and no fast link parameters: a ONE+ was seen to close such a link right after the login;
 * - no login notifications while the bond is made, see [bond].
 *
 * @param radioNote what else the phone's radio does now, for the log line of a lost link
 * @param pause waits for some milliseconds. A parameter, so a test does not wait for the pauses of real hardware
 */
class G7CentralGattClient(
    private val central: BleCentral,
    private val profile: OemDeviceProfile,
    private val radioNote: () -> String = { "" },
    private val pause: suspend (Long) -> Unit = { delay(it) },
) : G7GattClient {

    /** One link and what arrived on it. New for each connect, so nothing of an old link is read on a new one. */
    private class Session(val link: BleLink) {

        val login = Channel<G7KeksNotify>(Channel.UNLIMITED)
        val control = Channel<ByteArray>(Channel.UNLIMITED)
        val backfill = Channel<ByteArray>(Channel.UNLIMITED)

        val isUp: Boolean get() = link.state.value == LinkState.Up

        /** Nothing more comes. A thread that waits gets null at once; what came before can still be read. */
        fun endOfData() {
            login.close()
            control.close()
            backfill.close()
        }
    }

    /** The readers of the links. Each ends with its link. */
    private val scope = CoroutineScope(SupervisorJob() + aapsIoDispatcher)

    /** The last link, also when it is down: its end says why. */
    @Volatile private var session: Session? = null

    /** The connect that runs now, so [disconnect] can end it. */
    @Volatile private var connecting: Job? = null

    /** The device of the last connect. Kept after the link ended, so [removeBond] works between two links. */
    @Volatile private var device: DeviceId? = null

    /** Why the last connect gave no link. */
    @Volatile private var connectStatus: Int? = null
    @Volatile private var closedAtMs: Long? = null

    override fun connect(deviceAddress: String, autoConnect: Boolean) {
        val work = scope.async { open(deviceAddress, autoConnect) }
        connecting = work
        val failure = try {
            runBlocking { work.await() }
        } catch (_: CancellationException) {
            "disconnect requested"
        } finally {
            connecting = null
            // Does nothing to a finished connect. One that still runs lost its caller: it closes what it opened.
            work.cancel()
        }
        if (failure != null) error("G7_GATT: $failure")
    }

    /** @return null when the link is ready for the login, else why not. */
    private suspend fun open(address: String, autoConnect: Boolean): String? {
        closeLink()
        connectStatus = null
        if (address.isBlank()) return "device address blank — scan UI required"
        // Both platforms write the address in upper case.
        val target = DeviceId(address.trim().uppercase())
        device = target
        awaitPostCloseSettle()
        // Not known whether a sensor needs this pause between its advertisement and the connect. All field tests had it.
        pause(profile.scanHandoffMs)
        val timeoutMs = if (autoConnect) maxOf(profile.connectTimeoutMs, profile.autoConnectTimeoutMs) else profile.connectTimeoutMs
        G7Log.i("${G7LogMarkers.SESSION}: connect autoConnect=$autoConnect timeoutMs=$timeoutMs")
        val options = ConnectOptions(
            timeout = timeoutMs.milliseconds,
            services = listOf(SERVICE),
            androidAutoConnect = autoConnect,
            androidWaitForRunningBond = true,
            androidBondOverLe = true,
            androidNormalParameters = true,
            androidForgetServices = profile.useGattRefresh,
        )
        // A connect with no time limit waits for Bluetooth too, or it would fail again and again while Bluetooth is off.
        if (options.timeout == Duration.INFINITE) central.adapterState.first { it != AdapterState.OFF && it != AdapterState.UNAUTHORIZED }
        val link = when (val result = central.connect(target, options)) {
            is BleResult.Ok     -> result.value

            is BleResult.Failed -> {
                connectStatus = result.failure.platformStatus
                closedAtMs = g7ElapsedMs()
                G7Log.w("${G7LogMarkers.SESSION}: no link, autoConnect=$autoConnect: ${describe(result.failure)} ${radioNote()}")
                return "connect failed: ${describe(result.failure)}"
            }
        }
        val opened = Session(link)
        session = opened
        scope.launch { read(opened) }
        val problem = try {
            prepareLogin(opened)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { closeLink() }
            throw e
        }
        if (problem != null) closeLink()
        return problem
    }

    private suspend fun prepareLogin(opened: Session): String? {
        val link = opened.link
        if (!link.services.has(AUTHENTICATION)) return "Authentication characteristic missing"
        pause(profile.postDiscoverDelayMs)
        if (link.services.has(EXTRA_DATA)) problemOf("ExtraData notifications", link.subscribe(EXTRA_DATA, Subscription.NOTIFY, OPERATION_TIMEOUT))?.let { return it }
        problemOf("Authentication notifications", link.subscribe(AUTHENTICATION, Subscription.AUTO, OPERATION_TIMEOUT))?.let { return it }
        opened.dropLoginData()
        G7Log.i("${G7LogMarkers.SESSION}: gatt ready control=${link.services.has(CONTROL)} backfill=${link.services.has(BACKFILL)}")
        return null
    }

    /** Sorts what the sensor sends by its characteristic, until the link ends. */
    private suspend fun read(opened: Session) {
        opened.link.incoming.collect { incoming ->
            when (incoming.characteristic) {
                AUTHENTICATION -> opened.login.trySend(G7KeksNotify(G7KeksNotifySource.AUTHENTICATION, incoming.data))
                EXTRA_DATA     -> opened.login.trySend(G7KeksNotify(G7KeksNotifySource.EXTRA_DATA, incoming.data))
                CONTROL        -> opened.control.trySend(incoming.data)
                BACKFILL       -> opened.backfill.trySend(incoming.data)
            }
        }
        opened.endOfData()
        val end = opened.link.state.value
        if (end is LinkState.Lost) G7Log.i("${G7LogMarkers.SESSION}: link down ${describe(end.failure)} ${radioNote()}")
    }

    override fun disconnect() {
        connecting?.cancel()
        val closing = scope.launch { closeLink() }
        runBlocking { closing.join() }
    }

    private suspend fun closeLink() {
        val last = session ?: return
        if (closedAtMs == null || last.isUp) closedAtMs = g7ElapsedMs()
        last.link.close()
        last.endOfData()
    }

    /**
     * After a link ended, some phones refuse a new one for a while (status 133 and 147). [BleCentral] waits until the
     * phone reports the old link down; not known whether that is enough for these phones, so the pause of the phone's
     * profile stays too.
     */
    private suspend fun awaitPostCloseSettle() {
        val closed = closedAtMs ?: return
        val left = profile.postCloseSettleMs - (g7ElapsedMs() - closed)
        if (left <= 0L) return
        G7Log.d("${G7LogMarkers.SESSION}: post-close settle ${left}ms (floor=${profile.postCloseSettleMs}ms)")
        pause(left)
    }

    override fun isConnected(): Boolean = session?.isUp == true

    override fun lastLinkDownStatus(): Int? = connectStatus ?: (session?.link?.state?.value as? LinkState.Lost)?.failure?.platformStatus

    override fun writeAuthentication(payload: ByteArray?) = write(AUTHENTICATION, payload, "Auth", WriteType.WITH_RESPONSE)

    override fun writeExtraData(payload: ByteArray?) {
        if (payload == null || payload.isEmpty()) return
        for (start in payload.indices step EXTRA_DATA_CHUNK) {
            if (start > 0) runBlocking { pause(EXTRA_DATA_CHUNK_GAP_MS) }
            write(EXTRA_DATA, payload.copyOfRange(start, minOf(start + EXTRA_DATA_CHUNK, payload.size)), "ExtraData", WriteType.WITHOUT_RESPONSE)
        }
        runBlocking { pause(EXTRA_DATA_AFTER_MS) }
    }

    override fun writeControl(payload: ByteArray?) = write(CONTROL, payload, "Control", WriteType.WITH_RESPONSE)

    private fun write(characteristic: CharacteristicId, payload: ByteArray?, label: String, type: WriteType) {
        if (payload == null || payload.isEmpty()) return
        val link = liveLink(label)
        val problem = problemOf("write $label", runBlocking { link.write(characteristic, payload, type, OPERATION_TIMEOUT) })
        if (problem != null) error("G7_GATT: $problem")
        G7Log.d("${G7LogMarkers.SESSION}: wrote $label ${payload.size}b")
    }

    override fun enableControlNotifications() {
        val problem = subscribe(CONTROL, "Control notifications", Subscription.NOTIFY) ?: return
        G7Log.w("${G7LogMarkers.SESSION}: $problem — trying indications")
        enableControlIndications()
    }

    override fun enableControlIndications() {
        subscribe(CONTROL, "Control indications", Subscription.INDICATE)?.let { error("G7_GATT: $it") }
    }

    override fun enableBackfillNotifications() {
        subscribe(BACKFILL, "Backfill notifications", Subscription.NOTIFY)?.let { error("G7_GATT: $it") }
    }

    private fun subscribe(characteristic: CharacteristicId, label: String, kind: Subscription): String? {
        val link = liveLink(label)
        val problem = problemOf(label, runBlocking { link.subscribe(characteristic, kind, OPERATION_TIMEOUT) })
        if (problem == null) G7Log.i("${G7LogMarkers.SESSION}: $label enabled")
        return problem
    }

    private fun liveLink(label: String): BleLink = session?.takeIf { it.isUp }?.link ?: error("G7_GATT: not connected ($label)")

    /** False on iOS, which does not tell an app about its bonds. */
    override fun isBonded(): Boolean {
        val target = device ?: return false
        val bonding = central.bonding ?: return false
        return runBlocking { bonding.stateNow(target) } == BondState.BONDED
    }

    /** NONE also for an address that is not valid: such a sensor has no bond. */
    private suspend fun BleBonding.stateNow(target: DeviceId): BondState = try {
        bondState(target).first()
    } catch (e: BleException) {
        G7Log.w("${G7LogMarkers.SESSION}: no bond state: ${describe(e.failure)}")
        BondState.NONE
    }

    /**
     * Bonds with the sensor of this link. The phone may ask the user, so this can wait for [timeoutMs].
     *
     * While the bond is made, the notifications of the login are off, and they are turned on again after it, as Juggluco
     * does it: the sensor goes on with the login on the encrypted link.
     *
     * iOS bonds by itself when the sensor asks for it, so there is nothing to do there.
     */
    override fun bond(timeoutMs: Long): Boolean {
        val target = device ?: error("G7_GATT: no device for bond")
        val opened = session?.takeIf { it.isUp } ?: return false
        val bonding = central.bonding ?: return true
        return runBlocking {
            if (bonding.stateNow(target) == BondState.BONDED) return@runBlocking true
            G7Log.i("${G7LogMarkers.SESSION}: asking the phone for a bond")
            var loginOff = false
            val quiet = launch {
                bonding.bondState(target).first { it == BondState.BONDING }
                loginOff = true
                // The sensor may confirm these only after the bond, so they get all the time the bond has. An operation
                // that runs out of time ends the link.
                for (characteristic in LOGIN) if (opened.link.services.has(characteristic)) opened.link.unsubscribe(characteristic, timeoutMs.milliseconds)
            }
            val asked = async { bonding.createBond(target, timeoutMs.milliseconds) }
            val lost = async { opened.link.state.first { it != LinkState.Up } }
            val result = select<BleResult<Unit>?> {
                asked.onAwait { it }
                lost.onAwait { null }
            }
            asked.cancel()
            lost.cancel()
            if (result == null) {
                quiet.cancel()
                G7Log.e("${G7LogMarkers.ERROR}: the link ended while the bond was made")
                return@runBlocking false
            }
            val bonded = result is BleResult.Ok
            if (!bonded) G7Log.e("${G7LogMarkers.ERROR}: no bond: ${describe((result as BleResult.Failed).failure)}")
            // One operation at a time: what quiet still runs ends before the subscriptions below.
            if (!loginOff) quiet.cancel() else quiet.join()
            val ready = !loginOff || loginOnAgain(opened)
            bonded && ready
        }
    }

    private suspend fun loginOnAgain(opened: Session): Boolean {
        val link = opened.link
        if (link.services.has(EXTRA_DATA)) problemOf("ExtraData after the bond", link.subscribe(EXTRA_DATA, Subscription.NOTIFY, OPERATION_TIMEOUT))?.let { return deaf(it) }
        problemOf("Authentication after the bond", link.subscribe(AUTHENTICATION, Subscription.AUTO, OPERATION_TIMEOUT))?.let { return deaf(it) }
        opened.dropLoginData()
        G7Log.i("${G7LogMarkers.SESSION}: login notifications on again after the bond")
        return true
    }

    private fun deaf(problem: String): Boolean {
        G7Log.e("${G7LogMarkers.ERROR}: $problem")
        return false
    }

    override fun removeBond(): Boolean {
        val target = device ?: return false
        val bonding = central.bonding ?: return false
        return runBlocking {
            if (bonding.stateNow(target) == BondState.NONE) return@runBlocking true
            val result = bonding.removeBond(target)
            G7Log.i("${G7LogMarkers.SESSION}: removeBond result=$result")
            result is BleResult.Ok
        }
    }

    override fun awaitKeksNotify(timeoutMs: Long): G7KeksNotify? = next(session?.login, timeoutMs)

    override fun awaitControlNotify(timeoutMs: Long): ByteArray? = next(session?.control, timeoutMs)

    override fun awaitBackfillNotify(timeoutMs: Long): ByteArray? = next(session?.backfill, timeoutMs)

    /** Null when nothing came in time, or at once when the link is down and everything it brought was read. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T : Any> next(queue: Channel<T>?, timeoutMs: Long): T? {
        if (queue == null) return null
        return runBlocking {
            // Not withTimeoutOrNull: it can lose data that arrives at the moment the time ends.
            select {
                queue.onReceiveCatching { it.getOrNull() }
                onTimeout(timeoutMs) { null }
            }
        }
    }

    private fun Session.dropLoginData() {
        while (login.tryReceive().isSuccess) {
            // Data of the login before
        }
    }

    private fun problemOf(what: String, result: BleResult<Unit>): String? =
        (result as? BleResult.Failed)?.let { "$what failed: ${describe(it.failure)}" }

    private fun describe(failure: BleFailure): String = "${failure.kind} status=${failure.platformStatus} ${failure.message.orEmpty()}".trim()

    companion object {

        val SERVICE: BleUuid = BleUuid.of(G7BluetoothUuids.CgmService)
        val AUTHENTICATION: CharacteristicId = CharacteristicId(SERVICE, BleUuid.of(G7BluetoothUuids.Authentication))
        val EXTRA_DATA: CharacteristicId = CharacteristicId(SERVICE, BleUuid.of(G7BluetoothUuids.ExtraData))
        val CONTROL: CharacteristicId = CharacteristicId(SERVICE, BleUuid.of(G7BluetoothUuids.Control))
        val BACKFILL: CharacteristicId = CharacteristicId(SERVICE, BleUuid.of(G7BluetoothUuids.ProbablyBackfill))
        private val LOGIN = listOf(AUTHENTICATION, EXTRA_DATA)

        private val OPERATION_TIMEOUT = 10.seconds
        private const val EXTRA_DATA_CHUNK = 20

        /** Pauses of xDrip's Ob1. Not known whether the sensor needs them. */
        private const val EXTRA_DATA_CHUNK_GAP_MS = 40L
        private const val EXTRA_DATA_AFTER_MS = 500L
    }
}
