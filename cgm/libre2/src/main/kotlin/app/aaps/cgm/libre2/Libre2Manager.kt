package app.aaps.cgm.libre2

import android.content.Context
import android.nfc.Tag
import app.aaps.cgm.libre2.ble.Libre2BleListener
import app.aaps.cgm.libre2.ble.Libre2BleManager
import app.aaps.cgm.libre2.ble.Libre2ConnectionState
import app.aaps.cgm.libre2.keys.Libre2IntKey
import app.aaps.cgm.libre2.nativelib.Libre2Native
import app.aaps.cgm.libre2.nativelib.Libre2Result
import app.aaps.cgm.libre2.nfc.Libre2Nfc
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Result of one NFC scan, for the UI. */
sealed class Libre2ScanOutcome {
    data class Success(val serial: String, val activated: Boolean, val streaming: Boolean, val readings: Int) : Libre2ScanOutcome()
    data class Failure(val reason: String) : Libre2ScanOutcome()
}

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
 * minutes instead (see [Libre2IntervalFilter]). The database, Nightscout, Health Connect and the
 * screen all get the stored values.
 *
 * While active, it also shows a notice 1 hour before a sensor ends and one when it has ended. See
 * [Libre2Expiry] for the rules.
 */
@SingleIn(AppScope::class)
@Inject
class Libre2Manager(
    private val context: Context,
    private val aapsLogger: AAPSLogger,
    private val dateUtil: DateUtil,
    private val preferences: Preferences,
    private val persistenceLayer: PersistenceLayer,
    private val store: Libre2SensorStore,
    private val healthConnect: Libre2HealthConnect,
    private val notificationManager: NotificationManager,
    private val rh: ResourceHelper
) : Libre2BleListener {

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val mutex = Mutex()
    private val nfc = Libre2Nfc(aapsLogger)
    private data class Link(val ble: Libre2BleManager, val observer: Job, val endWatch: Job)
    private val links = mutableMapOf<String, Link>()
    private val sensorLock = Any()

    /** Bad value tracking per sensor serial. Only used under [mutex]. */
    private val signalChecks = mutableMapOf<String, Libre2SignalCheck>()

    /**
     * Interval filter per sensor serial, for the reading interval setting. Only used under [mutex].
     */
    private val filters = mutableMapOf<String, Libre2IntervalFilter>()

    // Lazy, so building the DI graph does not read the disk.
    private val _sensors by lazy { MutableStateFlow(store.loadAll()) }
    val sensors: StateFlow<List<Libre2Sensor>> by lazy { _sensors.asStateFlow() }

    private val _statuses = MutableStateFlow<Map<String, Libre2SensorStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, Libre2SensorStatus>> = _statuses.asStateFlow()

    @Volatile private var active = false

    /** Shows the sensor end notices. Only changed under [mutex]. */
    private var expiryWatch: Job? = null

    /** The notices on screen now. Only used by [expiryWatch], and by [stopExpiryWatch] after it stopped. */
    private var shownExpiring: Libre2Expiry.Expiring? = null
    private var shownExpired: String? = null

    private val _pendingTag = MutableStateFlow<Tag?>(null)

    /** A tag the system gave to the app while it was opened by NFC. The Libre 2 screen reads it once. */
    val pendingTag: StateFlow<Tag?> = _pendingTag.asStateFlow()

    fun offerTag(tag: Tag) {
        _pendingTag.value = tag
    }

    fun clearPendingTag() {
        _pendingTag.value = null
    }

    /** Called by the plugin. When active, values go to the database and Bluetooth runs. */
    fun setActive(value: Boolean) {
        active = value
        scope.launch {
            mutex.withLock {
                if (active) {
                    startBle()
                    if (expiryWatch?.isActive != true) expiryWatch = watchExpiry()
                } else {
                    links.keys.toList().forEach(::closeLink)
                    stopExpiryWatch()
                }
            }
        }
    }

    fun reconnect(serial: String) {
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
                    val ble = Libre2BleManager(context.applicationContext, aapsLogger, this)
                    val observer = scope.launch {
                        combine(ble.state, ble.lastFrameTime) { state, time -> state to time }.collect { (state, time) ->
                            _statuses.update { statuses ->
                                statuses + (sensor.serial to (statuses[sensor.serial] ?: Libre2SensorStatus()).copy(connection = state, lastFrameTime = time))
                            }
                        }
                    }
                    links[sensor.serial] = Link(ble, observer, watchEnd(sensor.serial, ble))
                    ble.connect(sensor)
                }
            } else {
                closeLink(sensor.serial)
            }
        }
    }

    /**
     * Stops the link of [serial] when the sensor has ended (see [Libre2Sensor.linkEndMillis]). Reads
     * the sensor again each time, so a start that becomes known later is used. Each wait is at most
     * [END_RECHECK_MS], so a change of the phone clock is seen.
     */
    private fun watchEnd(serial: String, ble: Libre2BleManager): Job = scope.launch {
        while (true) {
            val end = _sensors.value.find { it.serial == serial }?.linkEndMillis()
            val wait = end?.let { it - dateUtil.now() } ?: END_RECHECK_MS
            if (end != null && wait <= 0) break
            delay(wait.coerceAtMost(END_RECHECK_MS))
        }
        mutex.withLock {
            if (links[serial]?.ble !== ble) return@withLock
            aapsLogger.debug(LTag.BGSOURCE, "Libre2: $serial is past its wear time, Bluetooth stopped")
            closeLink(serial)
        }
    }

    /**
     * Shows or removes the sensor end notices. Checks again when a sensor or a status changes, and when
     * [Libre2Expiry.nextCheckIn] says that the time alone can change the result.
     */
    private fun watchExpiry(): Job = scope.launch {
        val wake = Channel<Unit>(Channel.CONFLATED)
        launch { combine(sensors, statuses) { _, _ -> }.collect { wake.trySend(Unit) } }
        while (true) {
            val now = dateUtil.now()
            val all = _sensors.value
            val lastFrames = _statuses.value.mapValues { it.value.lastFrameTime }
            showExpiry(Libre2Expiry.notices(all, lastFrames, now))
            withTimeoutOrNull(Libre2Expiry.nextCheckIn(all, lastFrames, now)) { wake.receive() }
        }
    }

    /** Posts a notice only when it changes, so a notice that the user dismissed does not come back. */
    private fun showExpiry(notices: Libre2Expiry.Notices) {
        if (notices.expiring != shownExpiring) {
            shownExpiring = notices.expiring
            val expiring = notices.expiring
            if (expiring == null) notificationManager.dismiss(NotificationId.LIBRE2_SENSOR_EXPIRING)
            else {
                aapsLogger.debug(LTag.BGSOURCE, "Libre2: ${expiring.serial} ends at ${dateUtil.dateAndTimeString(expiring.endMillis)}")
                notificationManager.post(
                    id = NotificationId.LIBRE2_SENSOR_EXPIRING,
                    text = rh.gs(R.string.libre2_sensor_expiring, expiring.serial, dateUtil.timeString(expiring.endMillis))
                )
            }
        }
        if (notices.expired != shownExpired) {
            shownExpired = notices.expired
            val expired = notices.expired
            if (expired == null) notificationManager.dismiss(NotificationId.LIBRE2_SENSOR_EXPIRED)
            else {
                aapsLogger.debug(LTag.BGSOURCE, "Libre2: $expired has ended")
                notificationManager.post(id = NotificationId.LIBRE2_SENSOR_EXPIRED, text = rh.gs(R.string.libre2_sensor_expired, expired))
            }
        }
    }

    /** Call under [mutex]. */
    private suspend fun stopExpiryWatch() {
        expiryWatch?.cancelAndJoin()
        expiryWatch = null
        shownExpiring = null
        shownExpired = null
        notificationManager.dismiss(NotificationId.LIBRE2_SENSOR_EXPIRING)
        notificationManager.dismiss(NotificationId.LIBRE2_SENSOR_EXPIRED)
    }

    private fun closeLink(serial: String) {
        links.remove(serial)?.let {
            it.observer.cancel()
            it.endWatch.cancel()
            it.ble.close()
        }
        _statuses.update { statuses ->
            statuses[serial]?.let { statuses + (serial to it.copy(connection = Libre2ConnectionState.IDLE)) } ?: statuses
        }
    }

    private fun saveSensor(sensor: Libre2Sensor) = synchronized(sensorLock) {
        val current = _sensors.value.find { it.sameSensor(sensor.uid) }
        val updated = if (current != null && current.enableCode == sensor.enableCode && current.address == sensor.address)
            sensor.copy(unlockCount = maxOf(current.unlockCount, sensor.unlockCount))
        else sensor
        store.save(updated)
        _sensors.value = if (current == null) _sensors.value + updated
        else _sensors.value.map { if (it.sameSensor(updated.uid)) updated else it }
    }

    /** Forgets only this sensor and its algorithm state. Other links keep running. */
    fun removeSensor(serial: String) {
        scope.launch {
            mutex.withLock {
                synchronized(sensorLock) {
                    val sensor = _sensors.value.find { it.serial == serial } ?: return@synchronized
                    store.remove(sensor)
                    _sensors.value = _sensors.value.filterNot { it.sameSensor(sensor.uid) }
                }
                closeLink(serial)
                signalChecks -= serial
                filters -= serial
                _statuses.update { it - serial }
            }
        }
    }

    // ---- NFC ----

    /** Reads the sensor in [tag]. Blocks; call from a background thread while the tag is near. */
    suspend fun scan(tag: Tag): Libre2ScanOutcome = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                scanSensor(tag)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(LTag.BGSOURCE, "Libre2: scan failed", e)
                Libre2ScanOutcome.Failure(e.message ?: "NFC")
            }
        }
    }

    private suspend fun scanSensor(tag: Tag): Libre2ScanOutcome {
        val now = dateUtil.now()
        val known = _sensors.value.find { it.sameSensor(tag.id) }
        // A sensor that is not streaming may have lost its pairing (for example another phone scanned it), so pair again.
        val notStreaming = known != null && _statuses.value[known.serial]?.connection != Libre2ConnectionState.STREAMING
        val scan = nfc.scan(tag, enableStreaming = known == null || !known.streamingEnabled || notStreaming, nowMillis = now)

        val old = _sensors.value.find { it.sameSensor(scan.uid) }
        val streaming = scan.streaming
        var updated = Libre2Sensor(
            uid = scan.uid,
            info = scan.info,
            generation = scan.generation,
            serial = scan.serial,
            start = old?.start ?: 0,
            warmupMinutes = scan.warmupMinutes,
            wearMinutes = scan.wearMinutes,
            address = streaming?.address ?: old?.address,
            enableCode = streaming?.enableCode ?: old?.enableCode ?: 0,
            unlockCount = if (streaming == null) old?.unlockCount ?: 0 else 0,
            provisioning = streaming?.provisioning ?: old?.provisioning,
            sensorState = scan.sensorState
        )

        var result = Libre2Result.parse(Libre2Native.processScan(scan.info, scan.fram, store.loadState(updated), Libre2Native.algorithmNow(now), updated.start.toInt()))
        if (result != null && result.status == 1) {
            // First scan of this sensor: the algorithm only made its start state. Run again with it.
            store.saveState(updated, result.state)
            updated = updated.copy(start = result.start)
            result = Libre2Result.parse(Libre2Native.processScan(scan.info, scan.fram, result.state, Libre2Native.algorithmNow(now), result.start.toInt()))
        }
        if (result != null) {
            store.saveState(updated, result.state)
            if (result.start > 0) updated = updated.copy(start = result.start)
        }
        saveSensor(updated)
        result?.let { updateReadingError(updated, it, fromScan = true) }

        val readings = result?.let { Libre2Readings.from(it, now, withHistory = true) } ?: emptyList()
        if (streaming != null) closeLink(updated.serial)
        if (active) startBle()

        val insertionTime = updated.start.takeIf { it > 0 }?.let { Libre2Readings.startMillis(it) }
        val current = readings.lastOrNull()?.takeIf { result?.hasGlucose == true }
        val history = if (current != null) readings.dropLast(1) else readings
        val saved = storeReadings(updated, history, current, insertionTime)
        aapsLogger.debug(LTag.BGSOURCE, "Libre2: scan ${updated.serial} state=${updated.sensorState} readings=${readings.size}")

        return Libre2ScanOutcome.Success(updated.serial, scan.activated, streaming != null, saved)
    }

    // ---- Bluetooth ----

    override fun gen1UnlockPayload(sensor: Libre2Sensor): ByteArray? = synchronized(sensorLock) {
        // Runs on the Bluetooth thread. The count must be saved before it is used.
        if (!active) return null
        val current = _sensors.value.find { it.sameSensor(sensor.uid) } ?: return null
        val count = current.unlockCount + 1
        val next = current.copy(unlockCount = count)
        saveSensor(next)
        return Libre2Native.streamingUnlockPayload(current.uid, current.info, current.enableCode, count)
    }

    override fun onPairingLost(link: Libre2BleManager, sensor: Libre2Sensor) {
        scope.launch {
            mutex.withLock {
                // The report waits for the lock, and an NFC scan holds it. The scan can pair the sensor
                // again and start a new link. Then this report is about the old pairing: keep the new one.
                if (links[sensor.serial]?.ble !== link) {
                    aapsLogger.debug(LTag.BGSOURCE, "Libre2: ${sensor.serial} pairing lost on an old link, ignored")
                    return@withLock
                }
                val cleared = synchronized(sensorLock) {
                    val current = _sensors.value.find { it.sameSensor(sensor.uid) } ?: return@synchronized false
                    if (!current.samePairing(sensor)) return@synchronized false
                    // No address means streaming is off. The next NFC scan pairs the sensor again.
                    saveSensor(current.copy(address = null))
                    true
                }
                if (!cleared) {
                    aapsLogger.debug(LTag.BGSOURCE, "Libre2: ${sensor.serial} pairing lost for an old pairing, ignored")
                    return@withLock
                }
                closeLink(sensor.serial)
            }
        }
    }

    override fun onFrame(sensor: Libre2Sensor, frame: ByteArray, plaintext: Boolean) {
        scope.launch {
            mutex.withLock {
                if (!active) return@withLock
                val current = _sensors.value.find { it.sameSensor(sensor.uid) } ?: return@withLock
                val now = dateUtil.now()
                val result = Libre2Result.parse(
                    Libre2Native.processStream(current.uid, current.info, frame, store.loadState(current), Libre2Native.algorithmNow(now), plaintext)
                ) ?: return@withLock
                store.saveState(current, result.state)
                val next = current.copy(
                    start = result.start.takeIf { it > 0 } ?: current.start,
                    sensorState = if (result.hasGlucose && current.sensorState in 1..2) 3 else current.sensorState
                )
                if (next != current) {
                    saveSensor(next)
                }
                updateReadingError(next, result, fromScan = false)
                // Every frame goes through the native algorithm, because it needs each minute. The
                // filter decides what is stored.
                storeReadings(next, emptyList(), Libre2Readings.from(result, now, withHistory = false).lastOrNull(), null)
            }
        }
    }

    /** Call under [mutex]. */
    private fun updateReadingError(sensor: Libre2Sensor, result: Libre2Result, fromScan: Boolean) {
        val error = signalChecks.getOrPut(sensor.serial) { Libre2SignalCheck() }.onResult(result, sensor.warmupMinutes, fromScan)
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
                aapsLogger.error(LTag.BGSOURCE, "Libre2: reading last value failed", e)
            }
            filters[sensor.serial] = filter
        }

    /**
     * Stores [history] (older values from an NFC scan) and [current] (the newest value) and returns
     * how many values were stored. Call under [mutex].
     *
     * Reading interval 1 minute (default): [current] and all of [history] are stored as they are.
     * 2 to 5 minutes: [current] is stored only when the interval has passed, and history is only kept
     * when it is not close to a value that is already stored.
     *
     * In all cases a value closer than 20 seconds to another value is skipped.
     */
    private suspend fun storeReadings(sensor: Libre2Sensor, history: List<Libre2Reading>, current: Libre2Reading?, sensorInsertionTime: Long?): Int {
        val filter = filterOf(sensor)
        val interval = preferences.get(Libre2IntKey.ReadingInterval)
        val newest = current?.let { filter.offer(it, interval) }
        newest?.let { last ->
            _statuses.update { statuses ->
                val status = statuses[sensor.serial] ?: Libre2SensorStatus()
                if ((status.reading?.timestamp ?: 0) <= last.timestamp) statuses + (sensor.serial to status.copy(reading = last)) else statuses
            }
        }
        if (!active || (history.isEmpty() && newest == null && sensorInsertionTime == null)) return 0
        try {
            val all = history + listOfNotNull(newest)
            val existing = if (all.isEmpty()) emptyList() else persistenceLayer.getBgReadingsDataFromTimeToTime(
                all.minOf { it.timestamp } - Libre2IntervalFilter.MAX_BACKFILL_GAP_MS,
                all.maxOf { it.timestamp } + Libre2IntervalFilter.MAX_BACKFILL_GAP_MS,
                true
            ).map { it.timestamp }
            val readings = filter.backfill(history, existing + listOfNotNull(newest?.timestamp), interval) + listOfNotNull(newest)
            val spaced = Libre2Readings.spaced(readings, existing)
            if (spaced.size != readings.size)
                aapsLogger.debug(LTag.BGSOURCE, "Libre2: ${sensor.serial} skipped ${readings.size - spaced.size} duplicate or closely spaced values")
            val values = spaced.map {
                GV(
                    timestamp = it.timestamp, raw = null, value = it.mgdl.toDouble(), trendArrow = it.trend,
                    noise = null, sourceSensor = SourceSensor.LIBRE_2
                )
            }
            persistenceLayer.insertCgmSourceData(Sources.BG, values, emptyList(), sensorInsertionTime)
            healthConnect.write(spaced)
            return spaced.size
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            aapsLogger.error(LTag.BGSOURCE, "Libre2: saving values failed", e)
            throw e
        }
    }

    companion object {

        /** Longest single wait of the wear-end watch. */
        private const val END_RECHECK_MS = 60 * 60 * 1000L
    }
}
