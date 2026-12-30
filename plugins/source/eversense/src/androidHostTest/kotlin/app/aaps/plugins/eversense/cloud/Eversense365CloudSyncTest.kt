package app.aaps.plugins.eversense.cloud

import app.aaps.plugins.eversense.EversenseDriver
import app.aaps.plugins.eversense.MemoryStore
import app.aaps.plugins.eversense.enums.CalibrationFlag
import app.aaps.plugins.eversense.enums.EversenseTrendArrow
import app.aaps.plugins.eversense.exceptions.EversenseLinkUnavailableException
import app.aaps.plugins.eversense.models.EversenseCGMResult
import app.aaps.plugins.eversense.models.EversenseState
import app.aaps.plugins.eversense.packets.e365.CalibrationHistoryItem
import app.aaps.plugins.eversense.packets.e365.LogType
import app.aaps.plugins.eversense.storage.edit
import app.aaps.plugins.eversense.util.StorageKeys
import app.aaps.shared.tests.AAPSLoggerTest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class Eversense365CloudSyncTest {

    private val prefs = MemoryStore()
    private val state = EversenseState().apply { transmitterSerialNumber = "365001" }
    private val status = MutableStateFlow(EversenseCloudUploadStatus())
    private val driver: EversenseDriver = mock()
    private var now = 1_800_000_000_000L

    private val initialSince = now - 24 * EversenseCloudUploader.HOUR_MS

    private fun driverReady() {
        whenever(driver.getCurrentState()).thenReturn(state)
        whenever(driver.cloudStore()).thenReturn(prefs)
        whenever(driver.cloudUploadStatus).thenReturn(status)
        whenever(driver.hasInternet()).thenReturn(true)
        whenever(driver.isConnected()).thenReturn(true)
    }

    private fun cursor() = Json.decodeFromString<Map<String, Eversense365UploadCursor>>(
        prefs.getString(StorageKeys.CLOUD_365_CURSORS, "{}") ?: "{}"
    )[state.transmitterSerialNumber]

    private fun page(record: Int) = Eversense365UploadPage(
        lastAvailable = 42,
        lastRecord = record,
        glucose = listOf(EversenseCGMResult(100, now, EversenseTrendArrow.FLAT, "00112233445566778899", "0102", record))
    )

    @Test fun pagesResumeFromTheLastAcceptedRecord() = runTest {
        driverReady()
        whenever(driver.read365UploadPage("365001", LogType.GLUCOSE, null, null, initialSince)).thenReturn(page(40))
        whenever(driver.read365UploadPage("365001", LogType.GLUCOSE, 40, 42, initialSince)).thenReturn(page(42))
        whenever(driver.read365UploadPage("365001", LogType.GLUCOSE, 42, null, null)).thenReturn(Eversense365UploadPage(42))
        val calibration = CalibrationHistoryItem(now, 110, CalibrationFlag.ACTUALLY_USED_FOR_CALIBRATION, 12)
        whenever(driver.read365UploadPage("365001", LogType.CALIBRATIONS, null, null, initialSince))
            .thenReturn(Eversense365UploadPage(12, 12, calibrations = listOf(calibration)))
        var acceptSecond = false
        val attempts = mutableListOf<Int?>()
        val essentialLogs = mutableListOf<Int?>()
        val sync = Eversense365CloudSync(
            driver, AAPSLoggerTest(), { true }, { now }, "test",
            postEssentialLogs = { _, _, page -> essentialLogs.add(page.lastRecord) },
            putDeviceEvents = { _, _, page ->
                attempts += page.lastRecord
                page.lastRecord == 40 || acceptSecond
            },
            publishMetadata = { _, _ -> }
        )

        sync.syncHour()
        assertEquals(listOf(40, 42), attempts)
        assertEquals(40, cursor()?.glucose)
        assertEquals(42, cursor()?.pendingDeviceEvents?.lastRecord)
        assertNull(cursor()?.calibration)
        assertEquals(EversenseCloudUploadStatus.Issue.REJECTED, status.value.issue)
        assertFalse(prefs.contains(StorageKeys.CLOUD_QUEUE))

        sync.syncHour()
        assertEquals(listOf(40, 42), attempts)
        now += EversenseCloudUploader.HOUR_MS
        acceptSecond = true
        sync.syncHour()
        assertEquals(listOf(40, 42, 42, 12), attempts)
        assertEquals(listOf(40, 42), essentialLogs)
        assertNull(cursor()?.pendingDeviceEvents)
        assertEquals(42, cursor()?.glucose)
        assertEquals(12, cursor()?.calibration)
        assertNull(status.value.issue)
    }

    /** The plugin loop comes back one hour after the last start, but the wall clock can read a few ms less. */
    @Test fun aRunJustUnderOneHourLaterIsNotSkipped() = runTest {
        driverReady()
        whenever(driver.read365UploadPage("365001", LogType.GLUCOSE, null, null, initialSince)).thenReturn(page(42))
        whenever(driver.read365UploadPage("365001", LogType.GLUCOSE, 42, null, null)).thenReturn(Eversense365UploadPage(42))
        whenever(driver.read365UploadPage("365001", LogType.CALIBRATIONS, null, null, initialSince)).thenReturn(Eversense365UploadPage(12))
        var accept = false
        val attempts = mutableListOf<Int?>()
        val sync = Eversense365CloudSync(
            driver, AAPSLoggerTest(), { true }, { now }, "test",
            postEssentialLogs = { _, _, _ -> true },
            putDeviceEvents = { _, _, page ->
                attempts += page.lastRecord
                accept
            },
            publishMetadata = { _, _ -> }
        )

        sync.syncHour()
        assertEquals(listOf(42), attempts)
        assertEquals(EversenseCloudUploadStatus.Issue.REJECTED, status.value.issue)

        now += EversenseCloudUploader.HOUR_MS - 5
        accept = true
        sync.syncHour()
        assertEquals(listOf(42, 42), attempts)
        assertEquals(42, cursor()?.glucose)
        assertNull(status.value.issue)
    }

    @Test fun theFirstUploadFiltersOldRecordsAndKeepsItsCutoffForRetries() = runTest {
        driverReady()
        val glucose = page(42).glucose.single()
        val calibration = CalibrationHistoryItem(initialSince, 110, CalibrationFlag.ACTUALLY_USED_FOR_CALIBRATION, 12)
        whenever(driver.read365UploadPage("365001", LogType.GLUCOSE, null, null, initialSince))
            .thenReturn(page(42).copy(glucose = listOf(glucose.copy(datetime = initialSince - 1, recordNumber = 41), glucose)))
        whenever(driver.read365UploadPage("365001", LogType.GLUCOSE, 42, null, null)).thenReturn(Eversense365UploadPage(42))
        whenever(driver.read365UploadPage("365001", LogType.CALIBRATIONS, null, null, initialSince))
            .thenReturn(Eversense365UploadPage(12, 12, calibrations = listOf(calibration.copy(datetime = initialSince - 1, recordNumber = 11), calibration)))

        var accept = false
        val uploads = mutableListOf<Eversense365UploadPage>()
        val sync = Eversense365CloudSync(
            driver, AAPSLoggerTest(), { true }, { now }, "test",
            postEssentialLogs = { _, _, _ -> true },
            putDeviceEvents = { _, _, upload ->
                uploads.add(upload)
                accept
            },
            publishMetadata = { _, _ -> }
        )
        sync.syncHour()
        assertNull(cursor()?.glucose)
        assertEquals(initialSince, cursor()?.initialSince)
        now += EversenseCloudUploader.HOUR_MS
        accept = true
        sync.syncHour()
        assertEquals(listOf(glucose, glucose), uploads.flatMap { it.glucose })
        assertEquals(listOf(calibration), uploads.flatMap { it.calibrations })
        assertEquals(42, cursor()?.glucose)
        assertEquals(12, cursor()?.calibration)
    }

    @Test fun manualSyncResumesThe365CursorWithinTheHour() = runTest {
        driverReady()
        whenever(driver.read365UploadPage("365001", LogType.GLUCOSE, null, null, initialSince)).thenReturn(page(42))
        whenever(driver.read365UploadPage("365001", LogType.GLUCOSE, 42, null, null))
            .thenReturn(page(43).copy(lastAvailable = 43))
        whenever(driver.read365UploadPage("365001", LogType.CALIBRATIONS, null, null, initialSince))
            .thenReturn(Eversense365UploadPage(0))
        val uploads = mutableListOf<Int?>()
        val sync = Eversense365CloudSync(
            driver, AAPSLoggerTest(), { true }, { now }, "test",
            postEssentialLogs = { _, _, _ -> true },
            putDeviceEvents = { _, _, page ->
                uploads.add(page.lastRecord)
                true
            },
            publishMetadata = { _, _ -> }
        )
        sync.syncHour()
        sync.syncHour()
        assertEquals(listOf(42), uploads)

        sync.syncHour(force = true)

        assertEquals(listOf(42, 43), uploads)
        assertEquals(43, cursor()?.glucose)
    }

    @Test fun aBluetoothTimeoutBeforeSendingDoesNotConsumeTheUploadAttempt() = runTest {
        driverReady()
        prefs.edit(commit = true) {
            putString(StorageKeys.CLOUD_365_CURSORS, Json.encodeToString(mapOf("365001" to Eversense365UploadCursor(lastAttempt = now))))
        }
        whenever(driver.read365UploadPage("365001", LogType.GLUCOSE, null, null, initialSince))
            .thenAnswer { throw EversenseLinkUnavailableException("Packet response timed out") }
            .thenReturn(page(42))
        whenever(driver.read365UploadPage("365001", LogType.CALIBRATIONS, null, null, initialSince))
            .thenReturn(Eversense365UploadPage(0))
        val uploads = mutableListOf<Int?>()
        val sync = Eversense365CloudSync(
            driver, AAPSLoggerTest(), { true }, { now }, "test",
            postEssentialLogs = { _, _, _ -> true },
            putDeviceEvents = { _, _, upload -> uploads.add(upload.lastRecord) },
            publishMetadata = { _, _ -> }
        )

        sync.syncHour()
        assertEquals(EversenseCloudUploadStatus(0, EversenseCloudUploadStatus.Issue.DISCONNECTED), status.value)
        assertEquals(0L, cursor()?.lastAttempt)
        assertEquals(emptyList<Int?>(), uploads)

        now += 60_000
        sync.syncHour()
        assertEquals(listOf(42), uploads)
        assertEquals(EversenseCloudUploadStatus(now), status.value)
    }

    @Test fun offlineOrDisconnectedDoesNotReadTheTransmitterLog() = runTest {
        driverReady()
        val sync = Eversense365CloudSync(
            driver, AAPSLoggerTest(), { true }, { now }, "test",
            postEssentialLogs = { _, _, _ -> true },
            putDeviceEvents = { _, _, _ -> error("No upload expected") },
            publishMetadata = { _, _ -> error("No metadata upload expected") }
        )

        whenever(driver.hasInternet()).thenReturn(false)
        sync.syncHour()
        assertEquals(EversenseCloudUploadStatus.Issue.OFFLINE, status.value.issue)
        whenever(driver.hasInternet()).thenReturn(true)
        whenever(driver.isConnected()).thenReturn(false)
        sync.syncHour()
        assertEquals(EversenseCloudUploadStatus.Issue.DISCONNECTED, status.value.issue)
        verify(driver, never()).read365UploadPage(eq("365001"), eq(LogType.GLUCOSE), anyOrNull(), anyOrNull(), anyOrNull())
        assertNull(cursor())
    }
}
