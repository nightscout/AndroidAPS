package app.aaps.plugins.source.libre2.ble

import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleLink
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.ConnectOptions
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.Incoming
import app.aaps.core.interfaces.pump.ble.LinkPriority
import app.aaps.core.interfaces.pump.ble.LinkState
import app.aaps.core.interfaces.pump.ble.Subscription
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.utils.crypto.CryptoRandom
import app.aaps.plugins.source.libre2.Libre2Log
import app.aaps.plugins.source.libre2.Libre2LogMarkers.ERROR
import app.aaps.plugins.source.libre2.Libre2LogMarkers.RECONNECT
import app.aaps.plugins.source.libre2.Libre2LogMarkers.SESSION
import app.aaps.plugins.source.libre2.Libre2LogMarkers.maskAddress
import app.aaps.plugins.source.libre2.Libre2LogMarkers.maskSerial
import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.decoding.Libre2Gen2Session
import app.aaps.plugins.source.libre2.ports.Libre2Link
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Bluetooth link to a Libre 2 / Libre 2 Plus sensor, over the [BleCentral] that all drivers share. The login and its
 * rules are from Juggluco Libre2GattCallback.java.
 *
 * The sensor sends one frame every minute in three notifications (see [Libre2FrameParts]).
 * Gen 1 unlocks with a single write. Gen 2 does a challenge / response first and then encrypts every frame.
 *
 * There is no scan: the NFC pairing gives the address. A known sensor only advertises for a moment each minute, and a
 * background connect of the phone catches it.
 *
 * Everything runs on one coroutine at a time. [connect] and [close] are called one at a time, by `Libre2Manager`.
 *
 * Every step is written to [Libre2Log] with the sensor in brackets, for example
 * `LIBRE2_SESSION: [***BCD] connected`. The sensor log screen shows these lines.
 *
 * @param now the phone time in ms, for [lastFrameTime]
 * @param random the random bytes of a gen 2 login
 */
class Libre2SensorLink(
    private val central: BleCentral,
    private val listener: Libre2BleListener,
    private val timer: Libre2LinkTimer,
    private val now: () -> Long,
    private val random: (size: Int) -> ByteArray = CryptoRandom::nextBytes,
    dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
) : Libre2Link {

    private val _state = MutableStateFlow(Libre2ConnectionState.IDLE)
    override val state: StateFlow<Libre2ConnectionState> = _state.asStateFlow()

    private val _lastFrameTime = MutableStateFlow(0L)
    override val lastFrameTime: StateFlow<Long> = _lastFrameTime.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var pairing: Job? = null

    /** Set by [close] at once. A closed link does not call the listener any more. */
    @Volatile private var closed = false

    override fun connect(sensor: Libre2Sensor) {
        if (closed) return
        val before = pairing
        before?.cancel()
        pairing = scope.launch {
            before?.join()
            Pairing(sensor).keepLink()
        }
    }

    override suspend fun close() {
        closed = true
        scope.cancel()
        // Also when the caller is cancelled meanwhile: a new link to the sensor must find this one closed.
        withContext(NonCancellable) { pairing?.join() }
    }

    /** What a login gave. */
    private sealed interface Login {

        /** [read] gives the plain bytes of a frame, or null when it cannot be decrypted. */
        class Accepted(val read: (frame: ByteArray) -> ByteArray?) : Login

        /** The sensor does not accept the pairing of this phone. */
        data object Refused : Login

        /** The login did not come to an end, for example because the link was lost. */
        data object Failed : Login
    }

    /** The links with one pairing of [sensor], one after the other, from [connect] to [close] or to the next [connect]. */
    private inner class Pairing(private val sensor: Libre2Sensor) {

        /** The sensor in log lines, masked. */
        private val tag = "[${maskSerial(sensor.serial)}]"
        private val logins = Libre2LoginFailures(sensor.generation)

        /** Wait before the next connect, longer for each link that brings no data. */
        private val backoff = Libre2Backoff()

        /** Juggluco's `justenablednotification`: set when data is switched on, cleared by the first data notification. Kept over reconnects. */
        private var justEnabledData = false

        /** Connects again and again, until the coroutine is cancelled or the sensor has lost the pairing. */
        suspend fun keepLink() {
            val address = sensor.address ?: return Libre2Log.e("$ERROR: $tag no address, no link")
            Libre2Log.i(
                "$SESSION: $tag connect addr=${maskAddress(address)} gen=${sensor.generation} " +
                    "provisioning=${sensor.provisioning?.size ?: 0}b unlockCount=${sensor.unlockCount} state=${sensor.sensorState}"
            )
            try {
                while (true) {
                    val status = try {
                        oneLink(DeviceId(address))
                    } catch (e: Exception) {
                        // Closed, or connected to another pairing: this ends the loop. Any other error costs only this link.
                        currentCoroutineContext().ensureActive()
                        Libre2Log.e("$ERROR: $tag the link failed: ${e.message}", e)
                        null
                    }
                    Libre2Log.i(
                        "$SESSION: $tag down status=$status justEnabledData=$justEnabledData " +
                            "loginFailures=${logins.count} lastFrameAgoMs=${lastFrameAgo()}"
                    )
                    if (logins.pairingLost || status == STATUS_REMOTE_TERMINATED && justEnabledData) {
                        // Same as Juggluco resetbluetooth: stop and wait for an NFC scan to pair again.
                        Libre2Log.e("$ERROR: $tag pairing lost (loginFailures=${logins.count}, status=$status), wait for an NFC scan")
                        if (!closed) listener.onPairingLost(this@Libre2SensorLink, sensor)
                        return
                    }
                    waitForNextTry()
                }
            } finally {
                _state.value = Libre2ConnectionState.IDLE
            }
        }

        /**
         * Connects, logs in and reads frames until the link ends. Gives the code of the phone for the end, null when there
         * is none, for example when this side ended the link.
         */
        private suspend fun oneLink(device: DeviceId): Int? {
            var link: BleLink? = null
            var failure: BleFailure? = null
            try {
                _state.value = Libre2ConnectionState.CONNECTING
                val inTime = within(CONNECT_LIMIT_MS) {
                    when (val result = central.connect(device, OPTIONS)) {
                        is BleResult.Ok     -> link = result.value
                        is BleResult.Failed -> failure = result.failure
                    }
                }
                val up = link
                if (up == null) {
                    if (inTime) Libre2Log.w("$SESSION: $tag connect failed: $failure")
                    else Libre2Log.w("$RECONNECT: $tag no link in ${CONNECT_LIMIT_MS / 1000}s, connect again")
                    return failure?.platformStatus
                }
                Libre2Log.i("$SESSION: $tag connected, login=${up.services.characteristics[LOGIN]} data=${up.services.characteristics[DATA]}")
                _state.value = Libre2ConnectionState.AUTHENTICATING
                // Stay at BALANCED. LOW_POWER was tried to save battery, but a bug report then showed the sensor link
                // dropping every minute, mostly by link timeout (HCI reason 8) a few seconds after data was switched on.
                // Each drop costs a new connection and login, which uses more power than LOW_POWER saved.
                up.requestPriority(LinkPriority.BALANCED)
                talk(up)
                return statusOfEnd(up)
            } finally {
                withContext(NonCancellable) { link?.close() }
            }
        }

        /** The code of the phone when the sensor or the radio ended [link]. */
        private fun statusOfEnd(link: BleLink): Int? = (link.state.value as? LinkState.Lost)?.failure?.platformStatus

        /** All that is said on [link]. Returns when it has ended, or when it is of no use any more. */
        private suspend fun talk(link: BleLink) = coroutineScope {
            val incoming = link.incoming.produceIn(this)
            var login: Login.Accepted? = null
            if (!within(LOGIN_LIMIT_MS) { login = openStream(link, incoming) }) Libre2Log.w("$SESSION: $tag no data ${LOGIN_LIMIT_MS / 1000}s after the connect")
            login?.let { readFrames(incoming, it) }
            incoming.cancel()
        }

        /** Logs in and switches the data on. Null when that did not work. */
        private suspend fun openStream(link: BleLink, incoming: ReceiveChannel<Incoming>): Login.Accepted? {
            val login = if (sensor.generation == 2) gen2Login(link, incoming) else gen1Login(link)
            val hungUpInGen2Login = login == Login.Failed && sensor.generation == 2 && statusOfEnd(link) == STATUS_REMOTE_TERMINATED
            if (login == Login.Refused || hungUpInGen2Login) {
                logins.onRefused()
                Libre2Log.e("$ERROR: $tag login refused, the sensor ended the link=$hungUpInGen2Login failures=${logins.count}")
            }
            if (login !is Login.Accepted) return null
            logins.onAccepted()
            Libre2Log.i("$SESSION: $tag login accepted, enable data")
            justEnabledData = true
            if (!subscribe(link, DATA)) return null
            _state.value = Libre2ConnectionState.STREAMING
            Libre2Log.i("$SESSION: $tag data notifications enabled, streaming")
            return login
        }

        /** One write. Same rule as Juggluco: two refused ones in a row mean that the sensor no longer accepts our pairing. */
        private suspend fun gen1Login(link: BleLink): Login {
            val payload = if (closed) null else listener.gen1UnlockPayload(sensor)
            if (payload == null) {
                Libre2Log.w("$SESSION: $tag no unlock payload")
                return Login.Failed
            }
            return when (val written = write(link, payload, "unlock")) {
                is BleResult.Ok     -> Login.Accepted { it }
                is BleResult.Failed -> if (written.failure.isAnswer) Login.Refused else Login.Failed
            }
        }

        private suspend fun gen2Login(link: BleLink, incoming: ReceiveChannel<Incoming>): Login {
            if (!subscribe(link, LOGIN)) return Login.Failed
            if (write(link, byteArrayOf(CHALLENGE_COMMAND), "challenge request") is BleResult.Failed) return Login.Failed
            val challenge = next(incoming, LOGIN) ?: return Login.Failed
            val provisioning = sensor.provisioning
            Libre2Log.i("$SESSION: $tag challenge ${challenge.size}b provisioning=${provisioning?.size ?: 0}b")
            if (challenge.size != 14 || provisioning == null || provisioning.size != 12) return Login.Failed
            val rootSlot = (provisioning[10].toInt() and 0xff) or ((provisioning[11].toInt() and 0xff) shl 8)
            val session = Libre2Gen2Session.open(rootSlot, sensor.uid, random)
            val request = session?.bleRequest(BLE_AUTH_COMMAND, provisioning, challenge)
            if (request == null) {
                Libre2Log.e("$ERROR: $tag no login request for rootSlot=$rootSlot")
                return Login.Failed
            }
            if (write(link, request, "auth request") is BleResult.Failed) return Login.Failed
            // The answer comes in two parts.
            val answer = ByteArray(25)
            while (true) {
                val part = next(incoming, LOGIN) ?: return Login.Failed
                when (part.size) {
                    7    -> part.copyInto(answer)

                    18   -> {
                        part.copyInto(answer, 7)
                        return if (session.acceptBle(answer)) Login.Accepted(session::decryptBle) else Login.Refused
                    }

                    else -> {
                        Libre2Log.w("$SESSION: $tag auth response length ${part.size}")
                        return Login.Failed
                    }
                }
            }
        }

        /** The sensor sends a frame every minute. A link that stays silent is dead, even if the phone did not report it. */
        private suspend fun readFrames(incoming: ReceiveChannel<Incoming>, login: Login.Accepted) {
            val parts = Libre2FrameParts { reason -> Libre2Log.w("$SESSION: $tag dropped: $reason") }
            while (true) {
                var frame: ByteArray? = null
                val inTime = within(FRAME_LIMIT_MS) { frame = nextFrame(incoming, parts, login) }
                val received = frame
                if (received == null) {
                    if (!inTime) Libre2Log.w("$RECONNECT: $tag no frame for ${FRAME_LIMIT_MS / 1000}s, the link is dead, connect again")
                    return
                }
                give(received)
            }
        }

        /** The next frame that can be read. Null when the link has ended. */
        private suspend fun nextFrame(incoming: ReceiveChannel<Incoming>, parts: Libre2FrameParts, login: Login.Accepted): ByteArray? {
            while (true) {
                val part = next(incoming, DATA) ?: return null
                justEnabledData = false
                val frame = parts.add(part) ?: continue
                login.read(frame)?.let { return it }
                Libre2Log.e("$ERROR: $tag frame decrypt failed")
            }
        }

        private fun give(frame: ByteArray) {
            if (closed) return
            Libre2Log.d("$SESSION: $tag frame ${frame.size}b gen=${sensor.generation} lastFrameAgoMs=${lastFrameAgo()}")
            _lastFrameTime.value = now()
            backoff.onData()
            try {
                listener.onFrame(sensor, frame, plaintext = sensor.generation == 2)
            } catch (e: Exception) {
                Libre2Log.e("$ERROR: $tag frame handling failed: ${e.message}", e)
            }
        }

        /** What came next on [characteristic]. Null when the link has ended. */
        private suspend fun next(incoming: ReceiveChannel<Incoming>, characteristic: CharacteristicId): ByteArray? {
            while (true) {
                val received = incoming.receiveCatching().getOrNull() ?: return null
                if (received.characteristic == characteristic) return received.data
                Libre2Log.d("$SESSION: $tag ${received.data.size}b ignored, not on the characteristic that is waited for")
            }
        }

        /**
         * The sensor advertises only for a short time, so after a link with data the next connect starts at once. After
         * links without data the back-off waits.
         */
        private suspend fun waitForNextTry() {
            _state.value = Libre2ConnectionState.WAITING
            val bluetooth = central.adapterState.value
            if (bluetooth != AdapterState.ON) {
                Libre2Log.w("$RECONNECT: $tag Bluetooth is $bluetooth, wait until it is on")
                // No alarm: the user switches it on, so the phone is awake then. A permission that is given again is not
                // reported, so look again after some time.
                withTimeoutOrNull(BLUETOOTH_CHECK) { central.adapterState.first { it == AdapterState.ON } }
                return
            }
            val wait = backoff.nextDelay()
            Libre2Log.i("$RECONNECT: $tag next try in ${wait}ms triesWithoutData=${backoff.failures}")
            timer.await(wait)
        }

        // ---- operations ----

        private suspend fun subscribe(link: BleLink, characteristic: CharacteristicId): Boolean =
            unlessBusy("enable notifications") { link.subscribe(characteristic, Subscription.NOTIFY, OPERATION_LIMIT) } is BleResult.Ok

        private suspend fun write(link: BleLink, data: ByteArray, what: String): BleResult<Unit> =
            unlessBusy("$what ${data.size}b") { link.write(LOGIN, data, WriteType.WITH_RESPONSE, OPERATION_LIMIT) }

        /** Runs [operation]. The Bluetooth of the phone can be busy and not start it: then again, as Juggluco does. */
        private suspend fun unlessBusy(what: String, operation: suspend () -> BleResult<Unit>): BleResult<Unit> {
            var attempt = 1
            while (true) {
                val result = operation()
                val failure = (result as? BleResult.Failed)?.failure
                Libre2Log.d("$SESSION: $tag $what attempt=$attempt ${failure ?: "done"}")
                val notStarted = failure?.kind == BleFailure.Kind.REFUSED && !failure.isAnswer
                if (!notStarted || attempt > BUSY_RETRIES) return result
                attempt++
                delay(BUSY_RETRY)
            }
        }

        /** Milliseconds since the last frame, -1 when there was none. */
        private fun lastFrameAgo(): Long = _lastFrameTime.value.let { if (it == 0L) -1 else now() - it }
    }

    /** Runs [block], for [ms] at most, also while the phone sleeps. False when the time was over first: the block is cancelled then. */
    private suspend fun within(ms: Long, block: suspend () -> Unit): Boolean = coroutineScope {
        val work = async { block() }
        val limit = async { timer.await(ms) }
        val inTime = select {
            work.onAwait { true }
            limit.onAwait { false }
        }
        coroutineContext.cancelChildren()
        inTime
    }

    companion object {

        val SERVICE = BleUuid.of("fde3")
        val LOGIN = CharacteristicId(SERVICE, BleUuid.of("f001"))
        val DATA = CharacteristicId(SERVICE, BleUuid.of("f002"))

        /** The sensor, or the phone in its name, ended the operation with a code. A failure with no code never reached the sensor. */
        private val BleFailure.isAnswer: Boolean get() = kind == BleFailure.Kind.REFUSED && platformStatus != null

        /** [CONNECT_LIMIT_MS] is the time limit. The one of the central stands still while the phone sleeps. */
        private val OPTIONS = ConnectOptions(timeout = Duration.INFINITE, services = listOf(SERVICE), androidAutoConnect = true)

        private const val CHALLENGE_COMMAND: Byte = 0x20
        private const val BLE_AUTH_COMMAND = 0x1f

        /** GATT_CONN_TERMINATE_PEER_USER: the sensor ended the link. */
        private const val STATUS_REMOTE_TERMINATED = 19

        /**
         * The time a connect can take before a new one starts.
         *
         * A background connect has no time limit of its own. Android can drop the request and not tell the app, for
         * example when the phone is in deep sleep. In one night this stopped the glucose values for more than 8 hours. A
         * new connect needs no NFC scan: it uses the same address and unlock data.
         *
         * The sensor advertises only once a minute, and a real log showed a background connect that took almost 5 minutes
         * and then worked. 6 minutes does not stop such a connect.
         */
        internal const val CONNECT_LIMIT_MS = 360_000L

        /** From the connect until the data is switched on. Two tries stay under `Libre2Manager.LINK_BROKEN_MS`. */
        internal const val LOGIN_LIMIT_MS = 60_000L
        internal const val FRAME_LIMIT_MS = 180_000L

        /** One write or subscription. Bluetooth itself gives a device 30 seconds to answer. */
        private val OPERATION_LIMIT = 30.seconds
        private val BLUETOOTH_CHECK = 60.seconds

        private const val BUSY_RETRIES = 5
        private val BUSY_RETRY = 100.milliseconds
    }
}
