package app.aaps.plugins.eversense.cloud

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.plugins.eversense.EversenseDriver
import app.aaps.plugins.eversense.exceptions.EversenseLinkUnavailableException
import app.aaps.plugins.eversense.models.EversenseState
import app.aaps.plugins.eversense.packets.e365.LogType
import app.aaps.plugins.eversense.storage.EversenseStore
import app.aaps.plugins.eversense.util.DmsHttpClient
import app.aaps.plugins.eversense.util.EversenseHttp365Util
import app.aaps.plugins.eversense.util.StorageKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Reads at most one page at a time. DMS requests never run on the Bluetooth session's executor. */
internal class Eversense365CloudSync(
    private val driver: EversenseDriver,
    private val logger: AAPSLogger,
    private val enabled: () -> Boolean,
    private val now: () -> Long,
    appVersion: String,
    private val postEssentialLogs: suspend (EversenseStore, EversenseState, Eversense365UploadPage) -> Boolean = { store, state, page ->
        EversenseHttp365Util.uploadGlucoseReadings(logger, store, page.glucose, state.transmitterSerialNumber, state.firmwareVersion).success
    },
    private val putDeviceEvents: suspend (EversenseStore, EversenseState, Eversense365UploadPage) -> Boolean = { store, state, page ->
        EversenseHttp365Util.putDeviceEvents(
            logger, store, page.glucose, state.transmitterSerialNumber, page.calibrations,
            alerts = page.alerts, currentSensorId = state.sensorId
        ).success
    },
    private val publishMetadata: suspend (EversenseStore, EversenseState) -> Unit = { store, state ->
        if (state.recentGlucoseValue > 0 && state.recentGlucoseDatetime > 0) {
            EversenseHttp365Util.putCurrentValues(
                logger, store, state.recentGlucoseValue, state.recentGlucoseDatetime, state.recentGlucoseTrend,
                state.sensorSignalStrength, state.batteryPercentage
            )
        }
        DmsHttpClient.putAppValues(
            logger,
            appVersion,
            careBaseUrl = { EversenseHttp365Util.appValuesCareBaseUrl(store) },
            getToken = { EversenseHttp365Util.getOrRefreshToken(logger, store) }
        )
    }
) {

    private val json = Json { ignoreUnknownKeys = true }

    private val syncMutex = Mutex()

    suspend fun syncHour(force: Boolean = false) {
        if (!syncMutex.tryLock()) return
        try {
            sync(force)
        } finally {
            syncMutex.unlock()
        }
    }

    private suspend fun sync(force: Boolean) {
        val state = driver.getCurrentState()
        val serial = state.transmitterSerialNumber
        val store = driver.cloudStore()
        val cursors = loadCursors(store).toMutableMap()
        var cursor = cursors[serial] ?: Eversense365UploadCursor()
        fun report(issue: EversenseCloudUploadStatus.Issue? = null) {
            if (driver.getCurrentState().transmitterSerialNumber == serial)
                driver.cloudUploadStatus.value = EversenseCloudUploadStatus(cursor.lastSuccess, issue)
        }
        fun persist(value: Eversense365UploadCursor): Boolean {
            if (store == null) return false
            cursors[serial] = value
            if (!store.edit().putString(StorageKeys.CLOUD_365_CURSORS, json.encodeToString(cursors)).commit()) return false
            cursor = value
            return true
        }

        fun uploadIssue(): EversenseCloudUploadStatus.Issue? = when {
            !enabled() -> EversenseCloudUploadStatus.Issue.DISABLED
            !driver.hasInternet() -> EversenseCloudUploadStatus.Issue.OFFLINE
            serial.isBlank() || !driver.isConnected() || driver.getCurrentState().transmitterSerialNumber != serial -> EversenseCloudUploadStatus.Issue.DISCONNECTED
            else -> null
        }
        uploadIssue()?.let { return report(it) }
        if (store == null) return report(EversenseCloudUploadStatus.Issue.DISCONNECTED)
        val wall = now()
        // Older versions reserved an attempt before reading the transmitter. An empty legacy cursor can retry immediately.
        val legacyUnsentAttempt = cursor.initialSince == null && cursor.glucose == null && cursor.calibration == null
        val previousIssue = driver.cloudUploadStatus.value.issue
        val retryingConnection = previousIssue == EversenseCloudUploadStatus.Issue.OFFLINE || previousIssue == EversenseCloudUploadStatus.Issue.DISCONNECTED
        if (!force && !legacyUnsentAttempt && !retryingConnection && cursor.lastAttempt != 0L &&
            wall - cursor.lastAttempt in 0 until EversenseCloudUploader.HOUR_MS - HOURLY_GATE_SLACK_MS
        ) return report(previousIssue)
        val initialSince = cursor.initialSince ?: (wall - 24.hours.inWholeMilliseconds)
        if (cursor.initialSince == null && !persist(cursor.copy(initialSince = initialSince, lastAttempt = if (legacyUnsentAttempt) 0L else cursor.lastAttempt)))
            return report(EversenseCloudUploadStatus.Issue.DISCONNECTED)

        try {
            var attempted = false
            var sent = false
            val completed = withTimeout(45.minutes) {
                cursor.pendingDeviceEvents?.let { pending ->
                    uploadIssue()?.let { return@withTimeout it }
                    if (!persist(cursor.copy(lastAttempt = wall))) return@withTimeout EversenseCloudUploadStatus.Issue.DISCONNECTED
                    attempted = true
                    val page = Eversense365UploadPage(pending.lastRecord, pending.lastRecord, glucose = pending.glucose, alerts = pending.alerts)
                    if (!putDeviceEvents(store, state, page)) return@withTimeout uploadIssue() ?: EversenseCloudUploadStatus.Issue.REJECTED
                    val saved = cursor.copy(glucose = pending.lastRecord, pendingDeviceEvents = null, lastSuccess = now())
                    if (!persist(saved)) return@withTimeout EversenseCloudUploadStatus.Issue.DISCONNECTED
                    sent = true
                }
                for (type in listOf(LogType.GLUCOSE, LogType.CALIBRATIONS)) {
                    var limit: Int? = null
                    var record = if (type == LogType.GLUCOSE) cursor.glucose else cursor.calibration
                    var cutoff = (if (type == LogType.GLUCOSE) cursor.glucoseSince else cursor.calibrationSince) ?: initialSince
                    var since = cutoff.takeIf { record == null }
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        uploadIssue()?.let { return@withTimeout it }
                        val rawPage = driver.read365UploadPage(serial, type, record, limit, since)
                        if (rawPage.logReset) {
                            cutoff = maxOf(cutoff, wall - 24.hours.inWholeMilliseconds)
                            val reset = if (type == LogType.GLUCOSE) cursor.copy(glucose = null, glucoseSince = cutoff)
                            else cursor.copy(calibration = null, calibrationSince = cutoff)
                            if (!persist(reset)) return@withTimeout EversenseCloudUploadStatus.Issue.DISCONNECTED
                            logger.info(LTag.BGSOURCE, "Resetting 365 DMS ${type.name} cursor: $record is past the transmitter log end ${rawPage.lastAvailable}")
                            record = null
                            limit = null
                            since = cutoff
                            continue
                        }
                        limit = rawPage.lastAvailable
                        val end = rawPage.lastRecord ?: break
                        // A saved cursor can resume after a skipped record during the initial scan.
                        val glucose = rawPage.glucose.filter { it.datetime >= cutoff }
                        val alerts = if (type == LogType.GLUCOSE && end == rawPage.lastAvailable && glucose.isNotEmpty()) {
                            driver.getCurrentState().takeIf { it.transmitterSerialNumber == serial }?.activeAlarms.orEmpty()
                        } else emptyList()
                        val page = rawPage.copy(
                            glucose = glucose,
                            calibrations = rawPage.calibrations.filter { it.datetime >= cutoff },
                            alerts = alerts
                        )
                        val hasData = page.glucose.isNotEmpty() || page.calibrations.isNotEmpty()
                        if (hasData) {
                            uploadIssue()?.let { return@withTimeout it }
                            if (!attempted) {
                                if (!persist(cursor.copy(lastAttempt = wall))) return@withTimeout EversenseCloudUploadStatus.Issue.DISCONNECTED
                                attempted = true
                            }
                            if (page.glucose.isNotEmpty()) {
                                if (!postEssentialLogs(store, state, page)) return@withTimeout uploadIssue() ?: EversenseCloudUploadStatus.Issue.REJECTED
                                val pending = Eversense365PendingDeviceEvents(end, page.glucose, page.alerts)
                                if (!persist(cursor.copy(pendingDeviceEvents = pending))) return@withTimeout EversenseCloudUploadStatus.Issue.DISCONNECTED
                            }
                            uploadIssue()?.let { return@withTimeout it }
                            if (!putDeviceEvents(store, state, page)) return@withTimeout uploadIssue() ?: EversenseCloudUploadStatus.Issue.REJECTED
                            val saved = if (type == LogType.GLUCOSE) cursor.copy(glucose = end, pendingDeviceEvents = null, lastSuccess = now())
                            else cursor.copy(calibration = end, lastSuccess = now())
                            if (!persist(saved)) return@withTimeout EversenseCloudUploadStatus.Issue.DISCONNECTED
                            sent = true
                        } else if (page.skippedInvalidGlucose || page.skippedMissingRecord) {
                            val saved = if (type == LogType.GLUCOSE) cursor.copy(glucose = end)
                            else cursor.copy(calibration = end)
                            if (!persist(saved)) return@withTimeout EversenseCloudUploadStatus.Issue.DISCONNECTED
                        }
                        // Skip other transmitter placeholders for this run.
                        if (end >= page.lastAvailable) break
                        record = end
                    }
                }
                if (sent && enabled() && driver.hasInternet() && driver.getCurrentState().transmitterSerialNumber == serial)
                    publishMetadata(store, driver.getCurrentState())
                null
            }
            report(completed)
        } catch (e: EversenseLinkUnavailableException) {
            logger.warn(LTag.BGSOURCE, "Eversense 365 DMS sync interrupted during transmitter log read: ${e.message}")
            report(EversenseCloudUploadStatus.Issue.DISCONNECTED)
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            report(EversenseCloudUploadStatus.Issue.REJECTED)
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            report(EversenseCloudUploadStatus.Issue.DISCONNECTED)
        } catch (e: Exception) {
            logger.warn(LTag.BGSOURCE, "Eversense 365 DMS sync could not finish: ${e::class.simpleName}")
            report(uploadIssue() ?: EversenseCloudUploadStatus.Issue.REJECTED)
        }
    }

    private fun loadCursors(store: EversenseStore?): Map<String, Eversense365UploadCursor> =
        json.decodeFromString(store?.getString(StorageKeys.CLOUD_365_CURSORS, null) ?: "{}")

    private companion object {

        /**
         * The plugin loop starts the next run one hour after the last one started, by the monotonic clock. The wall
         * clock read during that run can be a few ms less than one hour later, so a run that is on time must not count
         * as too early.
         */
        const val HOURLY_GATE_SLACK_MS = 60_000L
    }
}
