package app.aaps.plugins.source.libre2

import android.nfc.Tag
import app.aaps.plugins.source.libre2.Libre2LogMarkers.BG
import app.aaps.plugins.source.libre2.Libre2LogMarkers.ERROR
import app.aaps.plugins.source.libre2.Libre2LogMarkers.NFC
import app.aaps.plugins.source.libre2.Libre2LogMarkers.RECONNECT
import app.aaps.plugins.source.libre2.Libre2LogMarkers.SESSION
import app.aaps.plugins.source.libre2.Libre2LogMarkers.WARMUP
import app.aaps.plugins.source.libre2.Libre2LogMarkers.maskAddress
import app.aaps.plugins.source.libre2.Libre2LogMarkers.maskSerial
import app.aaps.plugins.source.libre2.alerts.Libre2AlertKind
import app.aaps.plugins.source.libre2.alerts.Libre2AlertRules
import app.aaps.plugins.source.libre2.ble.Libre2BleListener
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.plugins.source.libre2.keys.Libre2IntKey
import app.aaps.plugins.source.libre2.nativelib.Libre2Result
import app.aaps.plugins.source.libre2.nfc.NfcFailure
import app.aaps.plugins.source.libre2.ports.Libre2Algorithm
import app.aaps.plugins.source.libre2.ports.Libre2BluetoothState
import app.aaps.plugins.source.libre2.ports.Libre2Link
import app.aaps.plugins.source.libre2.ports.Libre2LinkFactory
import app.aaps.plugins.source.libre2.ports.Libre2SensorReader
import app.aaps.plugins.source.libre2.ports.Libre2Tag
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.source.CgmAttention
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Result of one NFC scan, for the UI. */
sealed class Libre2ScanOutcome {
    /**
     * The sensor was read. [streaming] is true when this scan paired it, and [pairingFailed] when the scan tried to and
     * the sensor did not take it: then no values come over Bluetooth.
     */
    data class Success(
        val serial: String,
        val activated: Boolean,
        val streaming: Boolean,
        val readings: Int,
        val pairingFailed: Boolean = false
    ) : Libre2ScanOutcome()

    /**
     * Nothing was written to the sensor and nothing was stored. To [activate] a new sensor, or to [pair] it with this
     * phone, the user must agree first: pairing ends the Bluetooth link of any other phone or app to this sensor.
     * When the user agrees, the next scan gets [consent].
     */
    data class NeedsConsent(val serial: String, val activate: Boolean, val pair: Boolean, private val tagId: String) : Libre2ScanOutcome() {

        val consent: Libre2Consent get() = Libre2Consent(tagId, activate, pair)
    }

    data class Failure(val reason: Libre2ScanFailure) : Libre2ScanOutcome()
}

/**
 * The user's yes to a [Libre2ScanOutcome.NeedsConsent]. It is good only for the sensor with this tag id, and only
 * for what the user was asked: a yes to pair a sensor does not allow to activate it.
 */
data class Libre2Consent(val tagId: String, val activate: Boolean, val pair: Boolean) {

    companion object {

        /** The consent for the sensor whose tag id is [id]. */
        fun forTag(id: ByteArray, activate: Boolean, pair: Boolean) = Libre2Consent(id.toHex(), activate, pair)
    }
}

enum class Libre2ScanFailure {

    /** Libre 2 is not the BG source. */
    NOT_ACTIVE,
    NOT_LIBRE,
    UNSUPPORTED,

    /** The phone moved away from the sensor, or the sensor did not answer. */
    READ_FAILED,

    /** The sensor was read, but the algorithm could not use its data. */
    UNDECODED,
    OTHER
}

/** The sensor whose values are stored, and the phone time of the last good value of each sensor. */
data class Libre2StoringState(val serial: String? = null, val lastGood: Map<String, Long> = emptyMap())

data class Libre2SensorStatus(
    val reading: Libre2Reading? = null,
    val connection: Libre2ConnectionState = Libre2ConnectionState.IDLE,
    val lastFrameTime: Long = 0,
    /** True while the sensor sends data but marks its values as bad. See [Libre2SignalCheck]. */
    val readingError: Boolean = false
)

/**
 * Reads linked Libre sensors over NFC, keeps their Bluetooth links and stores their values.
 *
 * Values are only written to the database while [setActive] is true, that is while the plugin is
 * the selected BG source. The native algorithm state is saved after every result, because the
 * algorithm smooths over time and needs its history.
 *
 * Each sensor sends a value every minute. By default every one-minute value is stored, with the
 * trend arrow of the sensor. [Libre2IntKey.ReadingInterval] can store only one value every 2 to 5
 * minutes instead (see [Libre2IntervalFilter]). The database, Nightscout and the
 * screen all get the stored values.
 *
 * While active, it raises the Libre 2 alerts through [Alerts]: a sensor error, a lost Bluetooth pairing, and the end of
 * a sensor. See [Libre2AlertRules] for the rules. The sensor is reached only through the ports [Libre2SensorReader],
 * [Libre2LinkFactory] and [Libre2Algorithm], so the emulator can take its place.
 */
@SingleIn(AppScope::class)
@Inject
class Libre2Manager(
    private val dateUtil: DateUtil,
    private val preferences: Preferences,
    private val persistenceLayer: PersistenceLayer,
    private val store: Libre2SensorStore,
    private val alerts: Alerts,
    private val reader: Libre2SensorReader,
    private val linkFactory: Libre2LinkFactory,
    private val algorithm: Libre2Algorithm,
    private val bluetooth: Libre2BluetoothState
) : Libre2BleListener {

    /**
     * The last guard: an error that a job did not catch is logged, and the app keeps running. Without this handler such
     * an error would end the app, and with it the loop.
     */
    private val scope = CoroutineScope(
        Dispatchers.Default + SupervisorJob() + CoroutineExceptionHandler { _, e -> Libre2Log.e("$ERROR: uncaught error in the Libre 2 driver: ${e.message}", e) }
    )
    private val mutex = Mutex()

    /** [since] is the phone time when the link was made. */
    private data class Link(val ble: Libre2Link, val observer: Job, val endWatch: Job, val since: Long)

    private val links = mutableMapOf<String, Link>()
    private val sensorLock = Any()

    /** Bad value tracking per sensor serial. Only used under [mutex]. */
    private val signalChecks = mutableMapOf<String, Libre2SignalCheck>()

    /**
     * Interval filter per sensor serial, for the reading interval setting. Only used under [mutex].
     */
    private val filters = mutableMapOf<String, Libre2IntervalFilter>()

    // Lazy, so building the DI graph does not read the disk.
    private val _sensors by lazy { MutableStateFlow(store.loadAll().map { it.withErrorStart(dateUtil.now()) }) }
    val sensors: StateFlow<List<Libre2Sensor>> by lazy { _sensors.asStateFlow() }

    /** What only the user can fix, for `Libre2SourcePlugin.attention`: see [libre2Attention]. */
    val attention: StateFlow<CgmAttention?> by lazy { overviewPart { it.attention } }

    // Lazy, so building the DI graph does not read the disk.
    private val kept by lazy { store.loadLinks() }

    /** The one sensor whose values are stored. Only used under [mutex]. */
    private val storing by lazy { Libre2StoringSensor(kept.storing, kept.lastGood, kept.storingFrom, dateUtil.now()) }

    private val _storingState by lazy { MutableStateFlow(Libre2StoringState(kept.storing, kept.lastGood)) }

    /** Which sensor stores its values, for the screen. Set by [saveLinks]. */
    val storingState: StateFlow<Libre2StoringState> by lazy { _storingState.asStateFlow() }

    /** See [libre2LifetimeHours]. */
    val sensorLifetimeHours: StateFlow<Int> by lazy {
        combine(sensors, storingState) { sensors, storing -> libre2LifetimeHours(sensors, storing.serial) }
            .stateIn(scope, SharingStarted.Eagerly, libre2LifetimeHours(sensors.value, storingState.value.serial))
    }

    /** For the status lights and [attention]: follows the sensors, and the clock when a warm-up or a sensor ends. */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal val overview: StateFlow<Libre2Overview> by lazy {
        combine(sensors, statuses, storingState) { _, _, _ -> }
            .transformLatest {
                while (true) {
                    val now = overviewNow()
                    emit(now)
                    val next = now.nextChangeMs ?: break
                    delay((next - dateUtil.now()).coerceIn(1_000L, END_RECHECK_MS))
                }
            }
            .stateIn(scope, SharingStarted.Eagerly, overviewNow())
    }

    private fun overviewNow() = libre2Overview(sensors.value, statuses.value, storingState.value, dateUtil.now())

    /** One part of [overview], for the interface of core that shows it. */
    internal fun <T> overviewPart(part: (Libre2Overview) -> T): StateFlow<T> =
        overview.map { part(it) }.stateIn(scope, SharingStarted.Eagerly, part(overview.value))

    /** The clock of each sensor, see [Libre2SensorTime]. Under [mutex]. */
    private val times by lazy { kept.times.toMutableMap() }

    /** The sensors whose "sensor ends soon" alert was raised, see [Libre2Links.endingNotified]. Under [mutex]. */
    private val endingNotified by lazy { kept.endingNotified.toMutableSet() }

    /** The start of each removed sensor, see [Libre2Links.removedStarts]. Under [mutex]. */
    private val removedStarts by lazy { LinkedHashMap(kept.removedStarts) }

    private val _statuses = MutableStateFlow<Map<String, Libre2SensorStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, Libre2SensorStatus>> = _statuses.asStateFlow()

    @Volatile private var active = false

    /** Raises and resolves the alerts. Only changed under [mutex]. */
    private var alertWatch: Job? = null

    /** The alerts raised now, by key. Only used by [alertWatch], and by [stopAlertWatch] after it stopped. */
    private var raised: Map<String, Libre2AlertRules.Wanted> = emptyMap()

    private val _pendingTag = MutableStateFlow<Tag?>(null)

    /** A tag the system gave to the app while it was opened by NFC. The Libre 2 screen reads it once. */
    val pendingTag: StateFlow<Tag?> = _pendingTag.asStateFlow()

    /**
     * Keeps [tag] for the Libre 2 screen, which reads it once without consent (see [scan]). False when Libre 2 is not the
     * BG source: then the tag is not used, because NFC-V matches many tags that are not a Libre sensor.
     */
    fun offerTag(tag: Tag): Boolean {
        if (!active) return false
        _pendingTag.value = tag
        return true
    }

    fun clearPendingTag() {
        _pendingTag.value = null
    }

    /** False when the decoding cannot run on this phone. Then the plugin cannot be enabled. */
    val driverAvailable: Boolean get() = algorithm.available

    /**
     * Tells the user that Libre 2 was the BG source but cannot run, see [Libre2AlertKind.DECODING_MISSING]. A message:
     * the plugin is off, so nothing could resolve a condition.
     */
    fun raiseDecodingMissing() {
        Libre2Log.e("$ERROR: Libre 2 is the chosen BG source, but the native decoding did not load")
        val kind = Libre2AlertKind.DECODING_MISSING
        alerts.raise(
            Alert(
                kind = kind,
                key = kind.id,
                severity = kind.severity,
                title = kind.title,
                text = TextRef.AndroidRes(R.string.libre2_alert_decoding_missing_text),
                // The time of this start, on purpose: each start while Libre 2 is still the chosen source is a new
                // case of the problem. When the user selects another source, the core does not call this any more.
                raisedAt = dateUtil.now(),
                lifetime = AlertLifetime.EVENT
            )
        )
    }

    /** Called by the plugin. When active, values go to the database and Bluetooth runs. */
    fun setActive(value: Boolean) {
        Libre2Log.i("$SESSION: active=$value")
        active = value
        scope.launch {
            mutex.withLock {
                if (active) {
                    startBle()
                    if (alertWatch?.isActive != true) alertWatch = watchAlerts()
                } else {
                    links.keys.toList().forEach(::closeLink)
                    stopAlertWatch()
                }
            }
        }
    }

    fun reconnect(serial: String) {
        Libre2Log.i("$RECONNECT: [${maskSerial(serial)}] reconnect asked by the user")
        scope.launch {
            mutex.withLock {
                if (!active) return@withLock
                startBle()
                _sensors.value.find { it.serial == serial }?.let { links[serial]?.ble?.connect(it) }
            }
        }
    }

    private fun startBle() {
        _sensors.value.forEach { sensor ->
            val ended = sensor.linkEndMillis()?.let { dateUtil.now() >= it } == true
            if (sensor.streamingEnabled && sensor.sensorState in 1..3 && !ended) {
                if (sensor.serial !in links) {
                    Libre2Log.i("$SESSION: [${maskSerial(sensor.serial)}] start link gen=${sensor.generation} state=${sensor.sensorState}")
                    val ble = linkFactory.create(this)
                    val observer = scope.launch {
                        combine(ble.state, ble.lastFrameTime) { state, time -> state to time }.collect { (state, time) ->
                            _statuses.update { statuses ->
                                statuses + (sensor.serial to (statuses[sensor.serial] ?: Libre2SensorStatus()).copy(connection = state, lastFrameTime = time))
                            }
                        }
                    }
                    links[sensor.serial] = Link(ble, observer, watchEnd(sensor.serial, ble), since = dateUtil.now())
                    ble.connect(sensor)
                }
            } else {
                if (sensor.serial in links || active)
                    Libre2Log.i("$SESSION: [${maskSerial(sensor.serial)}] no link streaming=${sensor.streamingEnabled} state=${sensor.sensorState} ended=$ended")
                closeLink(sensor.serial)
            }
        }
    }

    /**
     * Stops the link of [serial] when the sensor has ended (see [Libre2Sensor.linkEndMillis]). Reads
     * the sensor again each time, so a start that becomes known later is used. Each wait is at most
     * [END_RECHECK_MS], so a change of the phone clock is seen.
     */
    private fun watchEnd(serial: String, ble: Libre2Link): Job = scope.launch {
        while (true) {
            val end = _sensors.value.find { it.serial == serial }?.linkEndMillis()
            val wait = end?.let { it - dateUtil.now() } ?: END_RECHECK_MS
            if (end != null && wait <= 0) break
            delay(wait.coerceAtMost(END_RECHECK_MS))
        }
        mutex.withLock {
            if (links[serial]?.ble !== ble) return@withLock
            Libre2Log.i("$SESSION: [${maskSerial(serial)}] past its wear time, Bluetooth stopped")
            closeLink(serial)
        }
    }

    /**
     * Raises and resolves the alerts. Checks again when a sensor changes or gives a value, and when
     * [Libre2Expiry.nextCheckIn] says that the time alone can change the result. The first pass raises again what the
     * sensors still have, with the start that was kept (acceptance A4).
     */
    private fun watchAlerts(): Job = scope.launch {
        val wake = Channel<Unit>(Channel.CONFLATED)
        launch { combine(sensors, storingState) { _, _ -> }.collect { wake.trySend(Unit) } }
        while (true) {
            // An error in one pass must not stop the alerts for good: it is logged, and the watch tries again.
            val wait = try {
                val now = dateUtil.now()
                val all = _sensors.value
                // Good values only: a sensor that sends nothing usable does not make the alert of another one quiet. The
                // times are kept, so an old sensor does not raise "ended" again after a restart.
                val lastGood = storingState.value.lastGood
                applyAlerts(onceOnly(Libre2AlertRules.wanted(all, lastGood, now)))
                Libre2Expiry.nextCheckIn(all, lastGood, now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Libre2Log.e("$ERROR: the Libre 2 alert check failed, it runs again: ${e.message}", e)
                ALERT_RETRY_MS
            }
            withTimeoutOrNull(wait) { wake.receive() }
        }
    }

    /**
     * Raises "sensor ends soon" one time for each sensor, also over an app restart and a stop of the plugin: the core
     * does not keep a silenced event alert. While it is raised in this run, it stays in the list.
     */
    private suspend fun onceOnly(wanted: List<Libre2AlertRules.Wanted>): List<Libre2AlertRules.Wanted> {
        val ending = wanted.filter { it.kind == Libre2AlertKind.SENSOR_ENDING }
        if (ending.isEmpty()) return wanted
        return mutex.withLock {
            val drop = ending.filter { it.serial in endingNotified && it.key !in raised }
            val new = ending.filter { it.serial !in endingNotified }
            if (new.isNotEmpty()) {
                endingNotified += new.map { it.serial }
                saveLinks()
            }
            wanted - drop.toSet()
        }
    }

    /** Raises what is new or changed, and resolves what is gone (acceptance A6). */
    private fun applyAlerts(wanted: List<Libre2AlertRules.Wanted>) {
        val next = wanted.associateBy { it.key }
        (raised.keys - next.keys).forEach { key ->
            // The key holds the full serial: log the kind and the masked serial, as the other lines do.
            val gone = raised.getValue(key)
            Libre2Log.i("$SESSION: [${maskSerial(gone.serial)}] alert ${gone.kind.id} resolved")
            alerts.resolve(Libre2AlertKind.SOURCE, key)
        }
        next.values.filter { raised[it.key] != it }.forEach { alert ->
            Libre2Log.i("$SESSION: [${maskSerial(alert.serial)}] alert ${alert.kind.id} raised since=${alert.raisedAt}")
            alerts.raise(
                Alert(
                    kind = alert.kind,
                    key = alert.key,
                    severity = alert.kind.severity,
                    title = alert.kind.title,
                    text = textOf(alert),
                    raisedAt = alert.raisedAt,
                    // "Ends soon" is a message to read: the sensor never says that it has ended (acceptance A9).
                    lifetime = if (alert.kind == Libre2AlertKind.SENSOR_ENDING) AlertLifetime.EVENT else AlertLifetime.CONDITION
                )
            )
        }
        raised = next
    }

    private fun textOf(alert: Libre2AlertRules.Wanted): TextRef = when (alert.kind) {
        Libre2AlertKind.SENSOR_ENDING -> TextRef.AndroidRes(R.string.libre2_sensor_expiring, listOf(alert.serial, dateUtil.timeString(alert.endMillis ?: alert.raisedAt)))
        Libre2AlertKind.SENSOR_ENDED  -> TextRef.AndroidRes(R.string.libre2_sensor_expired, listOf(alert.serial))
        Libre2AlertKind.PAIRING_LOST  -> TextRef.AndroidRes(R.string.libre2_alert_pairing_lost_text, listOf(alert.serial))
        else                          -> TextRef.AndroidRes(R.string.libre2_alert_sensor_error_text, listOf(alert.serial))
    }

    /** Call under [mutex]. A stopped driver resolves all its alerts: nobody else could end them (acceptance A6). */
    private suspend fun stopAlertWatch() {
        alertWatch?.cancelAndJoin()
        alertWatch = null
        raised = emptyMap()
        alerts.resolveAll(Libre2AlertKind.SOURCE)
    }

    private fun closeLink(serial: String) {
        links.remove(serial)?.let {
            Libre2Log.i("$SESSION: [${maskSerial(serial)}] link closed")
            it.observer.cancel()
            it.endWatch.cancel()
            it.ble.close()
        }
        _statuses.update { statuses ->
            statuses[serial]?.let { statuses + (serial to it.copy(connection = Libre2ConnectionState.IDLE)) } ?: statuses
        }
    }

    private fun saveSensor(given: Libre2Sensor) = synchronized(sensorLock) {
        val sensor = given.withErrorStart(dateUtil.now())
        val current = _sensors.value.find { it.sameSensor(sensor.uid) }
        val updated = if (current != null && current.enableCode == sensor.enableCode && current.address == sensor.address)
            sensor.copy(unlockCount = maxOf(current.unlockCount, sensor.unlockCount))
        else sensor
        if (current == null || current.sensorState != updated.sensorState || current.start != updated.start || current.address != updated.address)
            Libre2Log.i(
                "$SESSION: [${maskSerial(updated.serial)}] sensor saved new=${current == null} state=${current?.sensorState}->${updated.sensorState} " +
                    "start=${updated.start} addr=${maskAddress(updated.address)} streaming=${updated.streamingEnabled}"
            )
        store.save(updated)
        _sensors.value = if (current == null) _sensors.value + updated
        else _sensors.value.map { if (it.sameSensor(updated.uid)) updated else it }
    }

    /** Forgets only this sensor and its algorithm state. Other links keep running. */
    fun removeSensor(serial: String) {
        scope.launch {
            mutex.withLock {
                val removedSensor = synchronized(sensorLock) {
                    val sensor = _sensors.value.find { it.serial == serial } ?: return@synchronized null
                    Libre2Log.i("$SESSION: [${maskSerial(serial)}] sensor removed by the user")
                    store.remove(sensor)
                    _sensors.value = _sensors.value.filterNot { it.sameSensor(sensor.uid) }
                    sensor
                }
                closeLink(serial)
                signalChecks -= serial
                filters -= serial
                storing.forget(serial)
                times -= serial
                endingNotified -= serial
                removedSensor?.start?.takeIf { it > 0 }?.let { start ->
                    removedStarts -= serial
                    removedStarts[serial] = start
                    while (removedStarts.size > MAX_REMOVED_STARTS) removedStarts.remove(removedStarts.keys.first())
                }
                saveLinks()
                _statuses.update { it - serial }
            }
        }
    }

    // ---- NFC ----

    /**
     * Reads the sensor in [tag]. Blocks; call from a background thread while the tag is near.
     *
     * Without [consent] nothing is written to the sensor: a new sensor is not activated and no sensor is paired. Then
     * the result is [Libre2ScanOutcome.NeedsConsent] when one of these is needed. A scan of a sensor that this phone
     * streams from already needs no consent. When its link does not work, the user is asked to pair it again. A [consent]
     * for another sensor counts as no consent.
     */
    suspend fun scan(tag: Libre2Tag, consent: Libre2Consent?): Libre2ScanOutcome = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!active) {
                Libre2Log.i("$NFC: scan refused, Libre 2 is not the BG source")
                return@withLock Libre2ScanOutcome.Failure(Libre2ScanFailure.NOT_ACTIVE)
            }
            try {
                scanSensor(tag, consent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Libre2Log.e("$ERROR: NFC scan failed: ${e.message}", e)
                Libre2ScanOutcome.Failure(
                    when (e) {
                        is NfcFailure.NotLibre    -> Libre2ScanFailure.NOT_LIBRE
                        is NfcFailure.Unsupported -> Libre2ScanFailure.UNSUPPORTED
                        is NfcFailure.ReadFailed,
                        is IOException            -> Libre2ScanFailure.READ_FAILED
                        else                      -> Libre2ScanFailure.OTHER
                    }
                )
            }
        }
    }

    private suspend fun scanSensor(tag: Libre2Tag, givenConsent: Libre2Consent?): Libre2ScanOutcome {
        val now = dateUtil.now()
        val tagId = tag.id.toHex()
        val consent = givenConsent?.takeIf { it.tagId == tagId }
        if (givenConsent != null && consent == null) Libre2Log.i("$NFC: the consent was for another sensor, nothing is written")
        val known = _sensors.value.find { it.sameSensor(tag.id) }
        // A sensor that is not streaming may have lost its pairing (for example another phone scanned it), so pair again.
        val notStreaming = known != null && _statuses.value[known.serial]?.connection != Libre2ConnectionState.STREAMING
        val wantsPairing = known == null || !known.streamingEnabled || notStreaming
        Libre2Log.i(
            "$NFC: scan start known=${known != null} [${maskSerial(known?.serial)}] wantsPairing=$wantsPairing " +
                "consentActivate=${consent?.activate == true} consentPair=${consent?.pair == true}"
        )
        val enableStreaming = wantsPairing && consent?.pair == true
        val scan = reader.scan(tag, enableStreaming = enableStreaming, allowActivation = consent?.activate == true, nowMillis = now)
        // Without consent a sensor that this phone is paired with is only read, also when its link is down just now.
        // A lost pairing clears the address (see onPairingLost), so then the user is asked. So is the user of a link that
        // got nothing for a long time: the sensor may have lost the pairing without telling it.
        val ownPairing = known?.streamingEnabled == true && !linkDoesNotWork(known.serial, now)
        val pair = wantsPairing && !ownPairing && (scan.needsActivation || scan.sensorState in 1..3)
        if ((scan.needsActivation && consent?.activate != true) || (pair && consent?.pair != true)) {
            Libre2Log.i("$NFC: [${maskSerial(scan.serial)}] nothing written, consent needed activate=${scan.needsActivation} pair=$pair")
            return Libre2ScanOutcome.NeedsConsent(scan.serial, activate = scan.needsActivation, pair = pair, tagId = tagId)
        }
        Libre2Log.i(
            "$SESSION: [${maskSerial(scan.serial)}] sensor info gen=${scan.generation} state=${scan.sensorState} " +
                "warmup=${scan.warmupMinutes}min wear=${scan.wearMinutes}min activated=${scan.activated} " +
                "streaming=${scan.streaming != null} addr=${maskAddress(scan.streaming?.address)}"
        )

        val old = _sensors.value.find { it.sameSensor(scan.uid) }
        val streaming = scan.streaming
        var updated = Libre2Sensor(
            uid = scan.uid,
            info = scan.info,
            generation = scan.generation,
            serial = scan.serial,
            // A sensor scanned again after the user removed it keeps its start: see Libre2Links.removedStarts.
            start = old?.start ?: removedStarts[scan.serial] ?: 0,
            warmupMinutes = scan.warmupMinutes,
            wearMinutes = scan.wearMinutes,
            address = streaming?.address ?: old?.address,
            enableCode = streaming?.enableCode ?: old?.enableCode ?: 0,
            unlockCount = if (streaming == null) old?.unlockCount ?: 0 else 0,
            provisioning = streaming?.provisioning ?: old?.provisioning,
            sensorState = scan.sensorState,
            errorSince = old?.errorSince?.takeIf { it > 0 } ?: if (scan.sensorState == Libre2AlertRules.SENSOR_FAILURE) now else 0,
            // A new pairing ends the lost one.
            pairingLostAt = if (streaming != null) 0 else old?.pairingLostAt ?: 0
        )

        var result = algorithm.processScan(scan.info, scan.fram, store.loadState(updated), now, updated.start.toInt())
        if (result == null) Libre2Log.e("$ERROR: [${maskSerial(scan.serial)}] the algorithm gave no result for the scan")
        if (result != null && result.status == 1) {
            Libre2Log.i("$SESSION: [${maskSerial(scan.serial)}] first scan, algorithm start state made, run again")
            // First scan of this sensor: the algorithm only made its start state. Run again with it.
            store.saveState(updated, result.state)
            updated = updated.copy(start = result.start)
            result = algorithm.processScan(scan.info, scan.fram, result.state, now, result.start.toInt())
        }
        if (result != null) {
            store.saveState(updated, result.state)
            if (result.start > 0) updated = updated.copy(start = result.start)
        }
        saveSensor(updated)
        result?.let { scanned -> updateReadingError(updated, now) { it.onResult(scanned, updated.warmupMinutes, fromScan = true) } }
        if (result?.let(::storable) == true) storing.onGoodValue(updated.serial, now)

        val readings = result?.let { readingsOf(updated, it, fromScan = true, now) } ?: Libre2ReadingSet(emptyList(), null)
        if (streaming != null) closeLink(updated.serial)
        if (active) startBle()

        val insertionTime = Libre2Readings.insertionMillis(updated.start, now)
        val saved = storeReadings(updated, readings.history, readings.current, insertionTime)
        saveLinks()
        result?.let { logResult(updated, it, "scan") }
        Libre2Log.i("$BG: [${maskSerial(updated.serial)}] scan readings=${readings.all.size} history=${readings.history.size} stored=$saved")

        // A sensor that was just started has no data yet, and one that has ended or failed needs no second scan.
        if (result == null && !scan.activated && scan.sensorState in 2..3) return Libre2ScanOutcome.Failure(Libre2ScanFailure.UNDECODED)
        // The same rule as in the reader: only a sensor that is not over is paired.
        val pairingFailed = streaming == null && (enableStreaming || scan.activated) && scan.sensorState in 1..3
        return Libre2ScanOutcome.Success(updated.serial, scan.activated, streaming != null, saved, pairingFailed)
    }

    /**
     * Call under [mutex]. True when the link of [serial] has existed for [LINK_BROKEN_MS] and no frame came in that time.
     * Not while Bluetooth is off on the phone: then a new pairing does not help.
     */
    private fun linkDoesNotWork(serial: String, now: Long): Boolean {
        val link = links[serial] ?: return false
        return bluetooth.isOn() && now - maxOf(link.since, link.ble.lastFrameTime.value) > LINK_BROKEN_MS
    }

    // ---- Bluetooth ----

    override fun gen1UnlockPayload(sensor: Libre2Sensor): ByteArray? = synchronized(sensorLock) {
        // Runs on the Bluetooth thread. The count must be saved before it is used.
        if (!active) return null
        val current = _sensors.value.find { it.sameSensor(sensor.uid) } ?: return null
        val count = current.unlockCount + 1
        val next = current.copy(unlockCount = count)
        Libre2Log.d("$SESSION: [${maskSerial(current.serial)}] gen 1 unlockCount=$count")
        try {
            saveSensor(next)
        } catch (e: Exception) {
            // A disk error must not stop the app on the Bluetooth thread. Without the saved count there is no unlock:
            // the link fails and tries again later.
            Libre2Log.e("$ERROR: [${maskSerial(current.serial)}] the unlock count could not be saved, no unlock: ${e.message}", e)
            return null
        }
        return algorithm.streamingUnlockPayload(current.uid, current.info, current.enableCode, count)
    }

    override fun onPairingLost(link: Libre2Link, sensor: Libre2Sensor) {
        scope.launch {
            mutex.withLock {
                // The report waits for the lock, and an NFC scan holds it. The scan can pair the sensor
                // again and start a new link. Then this report is about the old pairing: keep the new one.
                if (links[sensor.serial]?.ble !== link) {
                    Libre2Log.i("$SESSION: [${maskSerial(sensor.serial)}] pairing lost on an old link, ignored")
                    return@withLock
                }
                val cleared = synchronized(sensorLock) {
                    val current = _sensors.value.find { it.sameSensor(sensor.uid) } ?: return@synchronized false
                    if (!current.samePairing(sensor)) return@synchronized false
                    // No address means streaming is off. The next NFC scan pairs the sensor again.
                    saveSensor(current.copy(address = null, pairingLostAt = dateUtil.now()))
                    true
                }
                if (!cleared) {
                    Libre2Log.i("$SESSION: [${maskSerial(sensor.serial)}] pairing lost for an old pairing, ignored")
                    return@withLock
                }
                Libre2Log.e("$ERROR: [${maskSerial(sensor.serial)}] pairing lost, streaming off until the next NFC scan")
                closeLink(sensor.serial)
            }
        }
    }

    override fun onFrame(sensor: Libre2Sensor, frame: ByteArray, plaintext: Boolean) {
        scope.launch {
            mutex.withLock {
                if (!active) {
                    Libre2Log.d("$SESSION: [${maskSerial(sensor.serial)}] frame while not active, dropped")
                    return@withLock
                }
                val current = _sensors.value.find { it.sameSensor(sensor.uid) } ?: run {
                    Libre2Log.w("$SESSION: [${maskSerial(sensor.serial)}] frame for a sensor that is not known any more, dropped")
                    return@withLock
                }
                val now = dateUtil.now()
                val result = algorithm.processStream(current.uid, current.info, frame, store.loadState(current), now, plaintext) ?: run {
                    Libre2Log.e("$ERROR: [${maskSerial(current.serial)}] the algorithm gave no result for the frame")
                    updateReadingError(current, now) { it.onUndecoded() }
                    return@withLock
                }
                logResult(current, result, "ble")
                store.saveState(current, result.state)
                if (storable(result)) storing.onGoodValue(current.serial, now)
                val next = current.copy(
                    start = result.start.takeIf { it > 0 } ?: current.start,
                    sensorState = if (result.hasGlucose && current.sensorState in 1..2) 3 else current.sensorState
                )
                if (next != current) {
                    saveSensor(next)
                }
                updateReadingError(next, now) { it.onResult(result, next.warmupMinutes, fromScan = false) }
                // Every frame goes through the native algorithm, because it needs each minute. The
                // filter decides what is stored. The history of the frame fills a gap after the link was
                // lost (acceptance D5). Values that are stored already are skipped.
                val readings = readingsOf(next, result, fromScan = false, now)
                storeReadings(next, readings.history, readings.current, null)
                saveLinks()
            }
        }
    }

    /** A good value that can be stored. LO and HI are good values too, but they are not stored. */
    private fun storable(result: Libre2Result): Boolean = result.hasGlucose && Libre2Readings.inRange(result.glucose)

    /** Call under [mutex]. The readings of [result], with the times of the sensor's clock (see [Libre2SensorTime]). */
    private fun readingsOf(sensor: Libre2Sensor, result: Libre2Result, fromScan: Boolean, now: Long): Libre2ReadingSet {
        if (result.status != 0) return Libre2ReadingSet(emptyList(), null)
        val before = times[sensor.serial] ?: Libre2SensorTime.first(result.start, result.minute, now)
        val time = before.seen(result.minute, now, fromScan)
        if (time.zero != before.zero)
            Libre2Log.d("$SESSION: [${maskSerial(sensor.serial)}] sensor clock corrected by ${time.zero - before.zero}ms at minute ${result.minute}")
        times[sensor.serial] = time
        return Libre2Readings.from(result, time)
    }

    /** Call under [mutex]. Keeps [storing] and [times] for the next app start. A failed write is only logged. */
    private fun saveLinks() {
        _storingState.value = Libre2StoringState(storing.serial, storing.lastGoodValues)
        try {
            store.saveLinks(
                Libre2Links(storing.serial, storing.storingFrom, storing.lastGoodValues, times.toMap(), removedStarts.toMap(), endingNotified.toSet())
            )
        } catch (e: Exception) {
            Libre2Log.e("$ERROR: saving the link state failed: ${e.message}", e)
        }
    }

    /**
     * Writes one algorithm result to the log: a glucose value as [BG], a value during warm-up as
     * [WARMUP], and a result without a usable value as a warning.
     */
    private fun logResult(sensor: Libre2Sensor, result: Libre2Result, from: String) {
        val tag = "[${maskSerial(sensor.serial)}]"
        val details = "from=$from status=${result.status} minute=${result.minute} quality=${result.quality} " +
            "trend=${result.trend} rate=${result.rate ?: "-"} rateQuality=${result.rateQuality} history=${result.history.size} start=${result.start}"
        when {
            result.minute < sensor.warmupMinutes -> Libre2Log.i("$WARMUP: $tag mgdl=${result.glucose} usable=${result.hasGlucose} warmup=${sensor.warmupMinutes}min $details")
            result.hasGlucose                    -> Libre2Log.i("$BG: $tag mgdl=${result.glucose} $details")
            else                                 -> Libre2Log.w("$BG: $tag no usable value mgdl=${result.glucose} $details")
        }
    }

    /**
     * Call under [mutex]. Keeps the start of a reading error in the sensor, so the alert keeps its start after a
     * restart, and a sensor that had the error keeps it until a good value comes. [update] tells the check what came in.
     */
    private fun updateReadingError(sensor: Libre2Sensor, now: Long, update: (Libre2SignalCheck) -> Boolean) {
        val check = signalChecks.getOrPut(sensor.serial) { Libre2SignalCheck(startWithError = sensor.errorSince > 0) }
        val before = check.hasError
        val error = update(check)
        if (error != before) {
            if (error) Libre2Log.e("$ERROR: [${maskSerial(sensor.serial)}] reading error: ${Libre2SignalCheck.BAD_IN_ROW} bad values in a row")
            else Libre2Log.i("$SESSION: [${maskSerial(sensor.serial)}] reading error cleared, good value again")
        }
        synchronized(sensorLock) {
            val current = _sensors.value.find { it.sameSensor(sensor.uid) }
            val failed = current?.sensorState == Libre2AlertRules.SENSOR_FAILURE
            if (current != null && !failed && (error != (current.errorSince > 0)))
                saveSensor(current.copy(errorSince = if (error) now else 0))
        }
        _statuses.update { statuses ->
            statuses + (sensor.serial to (statuses[sensor.serial] ?: Libre2SensorStatus()).copy(readingError = error))
        }
    }

    // ---- database ----

    /** Call under [mutex]. Returns the interval filter of [sensor], made on first use. */
    private suspend fun filterOf(sensor: Libre2Sensor): Libre2IntervalFilter =
        filters[sensor.serial] ?: Libre2IntervalFilter().also { filter ->
            // After a restart, start the interval from the last Libre value in the database.
            try {
                persistenceLayer.getLastGlucoseValue()?.takeIf { it.sourceSensor == SourceSensor.LIBRE_2 }?.let { filter.knownStored(it.timestamp) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Libre2Log.e("$ERROR: [${maskSerial(sensor.serial)}] reading the last value failed: ${e.message}", e)
            }
            filters[sensor.serial] = filter
        }

    /**
     * Stores [history] (older values) and [current] (the newest value) and returns how many values were stored. Call
     * under [mutex].
     *
     * [current] is stored when the reading interval has passed. [history] fills only real gaps: a point close to a value
     * that is already stored is skipped, and so is one from a time in which another BG source gave the values.
     *
     * In all cases a value closer than 20 seconds to another value is skipped.
     */
    private suspend fun storeReadings(sensor: Libre2Sensor, history: List<Libre2Reading>, current: Libre2Reading?, sensorInsertionTime: Long?): Int {
        val filter = filterOf(sensor)
        val interval = preferences.get(Libre2IntKey.ReadingInterval)
        val newest = current?.let { filter.offer(it, interval) }
        if (current != null && newest == null)
            Libre2Log.d("$BG: [${maskSerial(sensor.serial)}] ts=${current.timestamp} not stored, interval=${interval}min")
        newest?.let { last ->
            _statuses.update { statuses ->
                val status = statuses[sensor.serial] ?: Libre2SensorStatus()
                if ((status.reading?.timestamp ?: 0) <= last.timestamp) statuses + (sensor.serial to status.copy(reading = last)) else statuses
            }
        }
        if (!active || (history.isEmpty() && newest == null && sensorInsertionTime == null)) return 0
        try {
            val now = dateUtil.now()
            val decision = storing.decide(sensor, _sensors.value, now, hasGoodValue = current != null)
            if (decision is Libre2StoringSensor.Decision.NotStoring) {
                Libre2Log.d("$BG: [${maskSerial(sensor.serial)}] values not stored, sensor [${maskSerial(decision.storing)}] stores")
                return 0
            }
            val takesOver = decision is Libre2StoringSensor.Decision.Switch
            // The values that are there stay. Older values of this sensor would come between them, now and in each later
            // frame or scan, so the cut is kept.
            val cut =
                if (takesOver) persistenceLayer.getLastGlucoseValue()?.let { minOf(it.timestamp, now) + Libre2Readings.MIN_SPACING_MS } ?: 0L
                else storing.storingFrom
            // The sensor change is recorded when the new sensor takes over (acceptance B5).
            val insertion = sensorInsertionTime ?: if (takesOver) Libre2Readings.insertionMillis(sensor.start, now) else null
            val newestToStore = newest?.takeIf { it.timestamp > cut }
            val given = history.filter { it.timestamp > cut } + listOfNotNull(newestToStore)
            val near = if (given.isEmpty()) emptyList() else persistenceLayer.getBgReadingsDataFromTimeToTime(
                given.minOf { it.timestamp } - Libre2IntervalFilter.MAX_BACKFILL_GAP_MS,
                maxOf(now, given.maxOf { it.timestamp }) + Libre2IntervalFilter.MAX_BACKFILL_GAP_MS,
                true
            )
            val existing = near.map { it.timestamp }
            val otherSource = near.filter { it.sourceSensor != SourceSensor.LIBRE_2 }.maxOfOrNull { it.timestamp } ?: 0L
            val toStore = history.filter { it.timestamp > maxOf(cut, otherSource) }
            val readings = filter.backfill(toStore, existing + listOfNotNull(newestToStore?.timestamp), interval) + listOfNotNull(newestToStore)
            val spaced = Libre2Readings.spaced(readings, existing)
            if (spaced.size != readings.size)
                Libre2Log.i("$BG: [${maskSerial(sensor.serial)}] skipped ${readings.size - spaced.size} duplicate or closely spaced values")
            val values = spaced.map {
                GV(
                    timestamp = it.timestamp, raw = null, value = it.mgdl.toDouble(), trendArrow = it.trend,
                    noise = null, sourceSensor = SourceSensor.LIBRE_2
                )
            }
            persistenceLayer.insertCgmSourceData(Sources.BG, values, emptyList(), insertion)
            // Only now: after a failed write the next value takes over, with the sensor change.
            if (decision is Libre2StoringSensor.Decision.Switch) {
                Libre2Log.i("$SESSION: [${maskSerial(sensor.serial)}] now stores the values, before [${maskSerial(decision.previous)}]")
                storing.switchTo(sensor.serial, cut, now)
            }
            times[sensor.serial]?.let { time ->
                times[sensor.serial] = time.handled(history.map { time.minuteOf(it.timestamp) }, newestToStore?.let { time.minuteOf(it.timestamp) })
            }
            // Only now: the value is in the database (stored now, or already there), so the interval starts from it.
            newestToStore?.let { filter.knownStored(it.timestamp) }
            spaced.forEach { Libre2Log.i("$BG: [${maskSerial(sensor.serial)}] stored mgdl=${it.mgdl} ts=${it.timestamp} trend=${it.trend.name}") }
            if (insertion != null) Libre2Log.d("$SESSION: [${maskSerial(sensor.serial)}] sensor insertion time=$insertion")
            return spaced.size
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Not thrown: nothing would catch it in [scope], and the app would stop. The next frame comes in a minute,
            // and its history fills what is missing now (acceptance D5).
            Libre2Log.e("$ERROR: [${maskSerial(sensor.serial)}] saving values failed: ${e.message}", e)
            return 0
        }
    }

    companion object {

        /** How many starts of removed sensors are kept. */
        private const val MAX_REMOVED_STARTS = 10

        /** Longest single wait of the wear-end watch. */
        private const val END_RECHECK_MS = 60 * 60 * 1000L

        /** A link without a frame for this long does not work. Longer than two tries of `Libre2BleManager`. */
        const val LINK_BROKEN_MS = 15 * 60_000L

        /** The wait before the alert check runs again after an error. */
        private const val ALERT_RETRY_MS = 60_000L
    }
}

/**
 * [CgmAttention.NOT_PAIRED] while no sensor can stream: none was scanned, its pairing was lost (an NFC scan pairs it
 * again), its wear time is over, or the scan said it has ended or failed. Then only a scan by the user brings readings
 * back.
 */
internal fun libre2Attention(sensors: List<Libre2Sensor>, now: Long): CgmAttention? =
    if (sensors.any { sensor -> sensor.streamingEnabled && sensor.sensorState in 1..3 && Libre2Expiry.endMillis(sensor)?.let { now >= it } != true }) null
    else CgmAttention.NOT_PAIRED

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
