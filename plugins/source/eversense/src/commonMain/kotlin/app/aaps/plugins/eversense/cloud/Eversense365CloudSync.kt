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
    private val uploadPage: suspend (EversenseStore, EversenseState, Eversense365UploadPage) -> Boolean = { store, state, page ->
        if (page.glucose.isNotEmpty() && !EversenseHttp365Util.uploadGlucoseReadings(
                logger, store, page.glucose, state.transmitterSerialNumber, state.firmwareVersion
            ).success
        ) false
        else if (!enabled() || !driver.hasInternet()) false
        else EversenseHttp365Util.putDeviceEvents(logger, store, page.glucose, state.transmitterSerialNumber, page.calibrations).success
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

        if (!enabled()) return report(EversenseCloudUploadStatus.Issue.DISABLED)
        if (!driver.hasInternet()) return report(EversenseCloudUploadStatus.Issue.OFFLINE)
        if (store == null || serial.isBlank() || !driver.isConnected()) return report(EversenseCloudUploadStatus.Issue.DISCONNECTED)
        val wall = now()
        // Older versions reserved an attempt before reading the transmitter. An empty legacy cursor can retry immediately.
        val legacyUnsentAttempt = cursor.initialSince == null && cursor.glucose == null && cursor.calibration == null
        if (!force && !legacyUnsentAttempt && cursor.lastAttempt != 0L && wall - cursor.lastAttempt in 0 until EversenseCloudUploader.HOUR_MS)
            return report(driver.cloudUploadStatus.value.issue)
        val initialSince = cursor.initialSince ?: (wall - 24.hours.inWholeMilliseconds)
        if (cursor.initialSince == null && !persist(cursor.copy(initialSince = initialSince, lastAttempt = if (legacyUnsentAttempt) 0L else cursor.lastAttempt)))
            return report(EversenseCloudUploadStatus.Issue.DISCONNECTED)

        try {
            var attempted = false
            var sent = false
            val completed = withTimeout(45.minutes) {
                for (type in listOf(LogType.GLUCOSE, LogType.CALIBRATIONS)) {
                    var limit: Int? = null
                    var record = if (type == LogType.GLUCOSE) cursor.glucose else cursor.calibration
                    val since = initialSince.takeIf { record == null }
                    do {
                        currentCoroutineContext().ensureActive()
                        if (!enabled()) return@withTimeout EversenseCloudUploadStatus.Issue.DISABLED
                        if (!driver.hasInternet()) return@withTimeout EversenseCloudUploadStatus.Issue.OFFLINE
                        if (!driver.isConnected() || driver.getCurrentState().transmitterSerialNumber != serial)
                            return@withTimeout EversenseCloudUploadStatus.Issue.DISCONNECTED
                        val rawPage = driver.read365UploadPage(serial, type, record, limit, since)
                        limit = rawPage.lastAvailable
                        val end = rawPage.lastRecord ?: break
                        val page = if (since == null) rawPage else rawPage.copy(
                            glucose = rawPage.glucose.filter { it.datetime >= since },
                            calibrations = rawPage.calibrations.filter { it.datetime >= since }
                        )
                        val hasData = page.glucose.isNotEmpty() || page.calibrations.isNotEmpty()
                        if (hasData) {
                            if (!attempted) {
                                if (!persist(cursor.copy(lastAttempt = now()))) return@withTimeout EversenseCloudUploadStatus.Issue.DISCONNECTED
                                attempted = true
                            }
                            if (!uploadPage(store, state, page)) return@withTimeout EversenseCloudUploadStatus.Issue.REJECTED
                            val saved = if (type == LogType.GLUCOSE) cursor.copy(glucose = end, lastSuccess = now())
                            else cursor.copy(calibration = end, lastSuccess = now())
                            if (!persist(saved)) return@withTimeout EversenseCloudUploadStatus.Issue.DISCONNECTED
                            sent = true
                        }
                        // Skip transmitter placeholders for this run. Only an acknowledged upload changes the stored cursor.
                        record = end
                    } while (end < page.lastAvailable)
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
            report(if (!driver.isConnected()) EversenseCloudUploadStatus.Issue.DISCONNECTED else EversenseCloudUploadStatus.Issue.REJECTED)
        }
    }

    private fun loadCursors(store: EversenseStore?): Map<String, Eversense365UploadCursor> =
        json.decodeFromString(store?.getString(StorageKeys.CLOUD_365_CURSORS, null) ?: "{}")
}
