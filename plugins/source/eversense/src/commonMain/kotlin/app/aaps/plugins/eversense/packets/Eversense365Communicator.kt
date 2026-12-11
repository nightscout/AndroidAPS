package app.aaps.plugins.eversense.packets

import app.aaps.core.interfaces.logging.LTag
import app.aaps.plugins.eversense.cloud.Eversense365UploadPage
import app.aaps.plugins.eversense.exceptions.EversenseWriteException
import app.aaps.plugins.eversense.connection.EversenseLink
import app.aaps.plugins.eversense.protocol.GlucoseDecoders
import app.aaps.plugins.eversense.protocol.PacketTime
import app.aaps.plugins.eversense.storage.EversenseStore
import kotlinx.coroutines.CancellationException
import app.aaps.plugins.eversense.storage.edit
import app.aaps.plugins.eversense.callbacks.EversenseWatcher
import app.aaps.plugins.eversense.enums.EversenseAlarm
import app.aaps.plugins.eversense.enums.EversenseType
import app.aaps.plugins.eversense.models.E365GlucoseSync
import app.aaps.plugins.eversense.models.E365LiveReading
import app.aaps.plugins.eversense.models.EversenseCGMResult
import app.aaps.plugins.eversense.models.EversenseState
import app.aaps.plugins.eversense.packets.e365.GetActiveAlarmsPacket
import app.aaps.plugins.eversense.packets.e365.Ping365Packet
import app.aaps.plugins.eversense.packets.e365.SetBleDisconnect365Packet
import app.aaps.plugins.eversense.packets.e365.GetCalibrationLogValuesPacket
import app.aaps.plugins.eversense.packets.e365.GetGlucoseLogValuesPacket
import app.aaps.plugins.eversense.packets.e365.GetLogRangePacket365
import app.aaps.plugins.eversense.packets.e365.LogType
import app.aaps.plugins.eversense.packets.e365.GetCalibrationInfoPacket
import app.aaps.plugins.eversense.packets.e365.GetGlucoseDataPacket
import app.aaps.plugins.eversense.packets.e365.GetSensorInformationPacket
import app.aaps.plugins.eversense.packets.e365.SetCurrentDateTimePacket
import app.aaps.plugins.eversense.util.StorageKeys
import kotlinx.serialization.json.Json
import kotlin.math.abs

class Eversense365Communicator {
    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        private var sensorIdLength = 10

        private const val INITIAL_HISTORY_RECORDS = 20
        // A transmitter can take about 300 ms per BLE fragment. A 20-record glucose reply can exceed the packet timeout.
        private const val LOG_PAGE_SIZE = 5
        private const val MAX_LOCAL_HISTORY_PAGES_PER_SYNC = 4
        private const val DMS_MISSING_RECORD_READ_LIMIT = 3
        private const val MAX_PENDING_LIVE_READINGS = 288
        private const val liveMaxAgeMs = 6 * 60_000L
        private const val futureToleranceMs = PacketTime.MAX_AHEAD_MS
        private const val logMatchToleranceMs = 90_000L
        internal const val SAMPLING_INTERVAL_MS = 5 * 60_000L

        /** Returns the timestamp of the latest valid live reading, including one already stored. */
        suspend fun readGlucose(
            gatt: EversenseLink,
            preferences: EversenseStore,
            watchers: List<EversenseWatcher>,
            syncHistory: Boolean = true
        ): Long? {
            val state = JSON.decodeFromString<EversenseState>(preferences.getString(StorageKeys.STATE, null) ?: "{}")
            val now = PacketTime.nowMillis()
            val savedSync = state.e365GlucoseSync
            val sameTransmitter = savedSync.transmitter == state.transmitterSerialNumber
            var sync = if (sameTransmitter) savedSync else E365GlucoseSync(transmitter = state.transmitterSerialNumber)
            val previousTime = state.recentGlucoseDatetime.takeIf {
                (sameTransmitter || savedSync.transmitter.isEmpty()) && it in 1..(now + futureToleranceMs)
            } ?: 0L
            if (savedSync.transmitter.isEmpty() && sync.lastRecord == null && sync.initialGlucoseDatetime == null &&
                previousTime > 0 && state.sensorId.isNotEmpty()
            ) {
                sync = sync.copy(liveReadings = listOf(E365LiveReading(previousTime, state.recentGlucoseValue, state.sensorId)))
            }
            if (sync.lastRecord == null && sync.initialGlucoseDatetime == null) {
                sync = sync.copy(initialGlucoseDatetime = previousTime)
                state.e365GlucoseSync = sync
                saveState(preferences, state)
            }

            val live = (try {
                gatt.writePacket<GetGlucoseDataPacket.Response>(GetGlucoseDataPacket(sensorIdLength))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                gatt.aapsLogger.warn(LTag.BGSOURCE, "Could not read current glucose: $e")
                null
            })?.takeIf {
                it.glucoseInMgDl in GlucoseDecoders.MIN_GLUCOSE..449 &&
                    it.datetime in (now - liveMaxAgeMs)..(now + futureToleranceMs)
            }
            var publishedTimestamp: Long? = null
            if (live != null &&
                (live.datetime > previousTime || (previousTime > now && live.datetime <= now) ||
                    (state.sensorId.isNotEmpty() && live.sensorId != state.sensorId))
            ) {
                state.recentGlucoseDatetime = live.datetime
                state.recentGlucoseValue = live.glucoseInMgDl
                state.recentGlucoseTrend = live.trend
                state.lastGlucoseRaw = live.glucoseInMgDl
                state.sensorSignalStrength = live.signalStrength
                state.sensorId = live.sensorId
                val marker = E365LiveReading(live.datetime, live.glucoseInMgDl, live.sensorId)
                sync = sync.copy(liveReadings = (sync.liveReadings + marker).takeLast(MAX_PENDING_LIVE_READINGS))
                // Hand off the usable value before any optional log command can end this link.
                state.e365GlucoseSync = sync
                saveState(preferences, state)
                watchers.forEach {
                    it.onCGMRead(EversenseType.EVERSENSE_365, listOf(EversenseCGMResult(live.glucoseInMgDl, live.datetime, live.trend, live.sensorId)))
                }
                publishedTimestamp = live.datetime
            }

            if (syncHistory) try {
                syncGlucoseLog(gatt, preferences, watchers, state, sync, previousTime, now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                gatt.aapsLogger.warn(LTag.BGSOURCE, "Could not sync transmitter logs: $e")
            }

            if (syncHistory || publishedTimestamp != null) watchers.forEach { it.onStateChanged(state) }
            return publishedTimestamp ?: live?.datetime?.takeIf { it == previousTime }
        }

        private suspend fun syncGlucoseLog(
            gatt: EversenseLink,
            preferences: EversenseStore,
            watchers: List<EversenseWatcher>,
            state: EversenseState,
            sync: E365GlucoseSync,
            previousTime: Long,
            now: Long
        ) {
            val range = gatt.writePacket<GetLogRangePacket365.Response>(GetLogRangePacket365(LogType.GLUCOSE))
            if (range.rangeFrom < 0 || range.rangeTo < range.rangeFrom) return

            val cursor = sync.lastRecord?.takeIf { it <= range.rangeTo }
            if (cursor == range.rangeTo) return
            val initialTime = sync.initialGlucoseDatetime ?: previousTime
            val initialLookback = if (initialTime > 0) {
                ((now - initialTime).coerceAtLeast(0) / SAMPLING_INTERVAL_MS + 2).coerceAtMost(range.rangeTo.toLong())
            } else (INITIAL_HISTORY_RECORDS - 1).toLong()
            var from = maxOf(range.rangeFrom, cursor?.plus(1) ?: (range.rangeTo - initialLookback).toInt())
            if (cursor == null) {
                // Keep the initial position even if the first page times out.
                state.e365GlucoseSync = sync.copy(lastRecord = from - 1, initialGlucoseDatetime = null)
                saveState(preferences, state)
            }
            val remainingMarkers = sync.liveReadings.toMutableList()
            val nextSample = state.recentGlucoseDatetime + SAMPLING_INTERVAL_MS
            repeat(MAX_LOCAL_HISTORY_PAGES_PER_SYNC) {
                // Leave the link available for the next scheduled live read.
                if (nextSample > now && nextSample - PacketTime.nowMillis() <= EversenseLink.WRITE_TIMEOUT_MS) return
                val to = minOf(range.rangeTo.toLong(), from.toLong() + LOG_PAGE_SIZE - 1).toInt()
                val page = gatt.writePacket<GetGlucoseLogValuesPacket.Response>(
                    GetGlucoseLogValuesPacket(from, to, sensorIdLength)
                )
                // Only acknowledge consecutive records. A missing or truncated response leaves the
                // next record eligible for the next sync, even after a newer live reading arrives.
                val received = page.recordNumbers.toSet()
                val lastRecord = (from..to).takeWhile { it in received }.lastOrNull() ?: return
                val readings = page.glucoseHistory
                    .filter { (it.recordNumber ?: -1) in from..lastRecord && it.valueInMgDl in GlucoseDecoders.MIN_GLUCOSE..449 && it.datetime in 1..(now + futureToleranceMs) }
                    .distinctBy { it.recordNumber }
                    .sortedBy { it.recordNumber }
                    .mapNotNull { item ->
                        val matchingLive = remainingMarkers.singleOrNull {
                            it.sensorId.equals(item.sensorId, ignoreCase = true) && it.glucoseInMgDl == item.valueInMgDl &&
                                abs(it.datetime - item.datetime) <= logMatchToleranceMs
                        }
                        if (matchingLive != null) {
                            remainingMarkers.remove(matchingLive)
                            return@mapNotNull null
                        }
                        EversenseCGMResult(
                            glucoseInMgDl = item.valueInMgDl,
                            datetime = item.datetime,
                            trend = item.trend,
                            sensorId = item.sensorId
                        )
                    }
                if (readings.isNotEmpty()) watchers.forEach { it.onCGMRead(EversenseType.EVERSENSE_365, readings) }
                state.e365GlucoseSync = sync.copy(lastRecord = lastRecord, initialGlucoseDatetime = null, liveReadings = remainingMarkers)
                saveState(preferences, state)
                if (lastRecord < to || lastRecord == range.rangeTo) return
                from = lastRecord + 1
            }
        }

        private fun saveState(preferences: EversenseStore, state: EversenseState) {
            preferences.edit(commit = true) { putString(StorageKeys.STATE, JSON.encodeToString(state)) }
        }

        internal suspend fun readUploadPage(
            link: EversenseLink,
            type: LogType,
            cursor: Int?,
            limit: Int?,
            initialSince: Long?
        ): Eversense365UploadPage {
            val range = link.writePacket<GetLogRangePacket365.Response>(GetLogRangePacket365(type))
            if (range.rangeFrom < 0 || range.rangeTo < range.rangeFrom) throw EversenseWriteException("Invalid transmitter log range")
            if (limit == null) link.aapsLogger.debug(LTag.BGSOURCE) {
                "365 DMS ${type.name} log retained record range: ${range.rangeFrom}–${range.rangeTo}"
            }
            if (cursor != null && cursor > range.rangeTo) return Eversense365UploadPage(range.rangeTo, logReset = true)
            val lastAvailable = minOf(range.rangeTo, limit ?: range.rangeTo)
            if (lastAvailable == 0 || lastAvailable < range.rangeFrom) return Eversense365UploadPage(lastAvailable)
            val first = when {
                cursor != null                   -> maxOf(range.rangeFrom.toLong(), cursor.toLong() + 1)
                initialSince == null             -> error("Missing initial DMS upload cutoff")
                type == LogType.GLUCOSE          -> {
                    // At most one glucose record per sampling interval. The uploader also checks each timestamp.
                    val intervals = (PacketTime.nowMillis() - initialSince).coerceAtLeast(0) / SAMPLING_INTERVAL_MS
                    maxOf(range.rangeFrom.toLong(), lastAvailable - intervals)
                }
                else                             -> firstCalibrationAtOrAfter(link, range.rangeFrom, lastAvailable, initialSince)
            }
            if (first > lastAvailable) return Eversense365UploadPage(lastAvailable)
            val end = minOf(lastAvailable.toLong(), first + LOG_PAGE_SIZE - 1).toInt()
            val start = first.toInt()
            link.aapsLogger.debug(LTag.BGSOURCE) { "365 DMS ${type.name} reading transmitter log records $start–$end" }
            repeat(DMS_MISSING_RECORD_READ_LIMIT) {
                val page = readUploadRecords(link, type, start, end, lastAvailable)
                if (page != null) return page
            }
            link.aapsLogger.warn(LTag.BGSOURCE, "Skipping 365 DMS ${type.name} log record $start after $DMS_MISSING_RECORD_READ_LIMIT reads")
            return Eversense365UploadPage(lastAvailable, start, skippedMissingRecord = true)
        }

        private suspend fun readUploadRecords(
            link: EversenseLink,
            type: LogType,
            start: Int,
            end: Int,
            lastAvailable: Int
        ): Eversense365UploadPage? {
            if (type == LogType.CALIBRATIONS) {
                val page = link.writePacket<GetCalibrationLogValuesPacket.Response>(GetCalibrationLogValuesPacket(start, end))
                val records = page.calibrationHistory.associateBy { it.recordNumber }
                val last = (start..end).takeWhile { records.containsKey(it) }.lastOrNull() ?: return null
                return Eversense365UploadPage(lastAvailable, last, calibrations = (start..last).map { records.getValue(it) })
            }
            val page = link.writePacket<GetGlucoseLogValuesPacket.Response>(GetGlucoseLogValuesPacket(start, end, sensorIdLength))
            val received = page.recordNumbers.toSet()
            val last = (start..end).takeWhile { it in received }.lastOrNull() ?: return null
            val records = page.glucoseHistory.filter { (it.recordNumber ?: -1) in start..last }
            val latestAllowed = PacketTime.nowMillis() + futureToleranceMs
            val (valid, invalid) = records.partition { it.sensorId.isNotBlank() && it.datetime in 1..latestAllowed }
            // With the values that failed: an empty sensor ID, or a time of 0 or after the limit. The time is in ms since 1970.
            for (record in invalid) {
                link.aapsLogger.warn(
                    LTag.BGSOURCE,
                    "Skipping 365 DMS glucose log record ${record.recordNumber}: missing sensor ID or invalid timestamp " +
                        "(sensor ID '${record.sensorId}', time ${record.datetime}, latest allowed $latestAllowed, raw ${record.rawResponseHex})"
                )
            }
            val readings = valid.distinctBy { it.recordNumber }.sortedBy { it.recordNumber }.map {
                EversenseCGMResult(it.valueInMgDl, it.datetime, it.trend, it.sensorId, it.rawResponseHex, it.recordNumber)
            }
            return Eversense365UploadPage(lastAvailable, last, glucose = readings, skippedInvalidGlucose = invalid.isNotEmpty())
        }

        // Calibration log entries follow record order but have no fixed cadence.
        private suspend fun firstCalibrationAtOrAfter(link: EversenseLink, start: Int, end: Int, cutoff: Long): Long {
            var low = start.toLong()
            var high = end.toLong() + 1
            while (low < high) {
                val index = ((low + high) / 2).toInt()
                val page = link.writePacket<GetCalibrationLogValuesPacket.Response>(GetCalibrationLogValuesPacket(index, index))
                // A missing probe cannot tell us which side of the cutoff it was on.
                // Fall back to an ordered scan, with the uploader filtering by timestamp.
                val record = page.calibrationHistory.firstOrNull { it.recordNumber == index } ?: return start.toLong()
                if (record.datetime < cutoff) low = index.toLong() + 1
                else high = index.toLong()
            }
            return low
        }

        suspend fun fullSync(gatt: EversenseLink, preferences: EversenseStore, watchers: List<EversenseWatcher>, force: Boolean = false) {
            val stateJsonCheck = preferences.getString(StorageKeys.STATE, null) ?: "{}"
            val stateCheck = JSON.decodeFromString<EversenseState>(stateJsonCheck)
            val fourMinAgo = PacketTime.nowMillis() - 240_000L
            if (!force && stateCheck.lastSync > fourMinAgo) {
                gatt.aapsLogger.debug(LTag.BGSOURCE) { "365 fullSync skipped — last sync was recent (${(PacketTime.nowMillis() - stateCheck.lastSync) / 1000}s ago)" }
                return
            }
            try {
                val stateJson = preferences.getString(StorageKeys.STATE, null) ?: "{}"
                val state = JSON.decodeFromString<EversenseState>(stateJson)

                var sensorInformation = gatt.writePacket<GetSensorInformationPacket.Response>(GetSensorInformationPacket())

                // Ping transmitter first — matches iOS fullSync order
                try { gatt.writePacket<Ping365Packet.Response>(Ping365Packet()) } catch (e: CancellationException) { throw e } catch (e: Exception) { gatt.aapsLogger.warn(LTag.BGSOURCE, "Ping failed: $e") }

                if (abs(PacketTime.nowMillis() - sensorInformation.transmitterDatetime) > 10_000) {
                    gatt.aapsLogger.debug(LTag.BGSOURCE) { "Updating transmitter datetime" }
                    gatt.writePacket<SetCurrentDateTimePacket.Response>(SetCurrentDateTimePacket())
                    sensorInformation = gatt.writePacket(GetSensorInformationPacket())
                }

                sensorIdLength = sensorInformation.sensorIdLength
                state.insertionDate = sensorInformation.insertionDate
                state.batteryPercentage = sensorInformation.batteryLevel
                state.firmwareVersion = sensorInformation.version
                state.extFirmwareVersion = sensorInformation.extVersion
                state.transmitterSerialNumber = sensorInformation.serialNumber
                state.transmitterSerialDeviceId = gatt.deviceId
                state.transmitterName = sensorInformation.transmitterName
                state.sensorSerialNumber = sensorInformation.sensorSerialNumber
                state.sensorSerialDeviceId = gatt.deviceId
                gatt.aapsLogger.debug(LTag.BGSOURCE) { "Transmitter serialNumber='${sensorInformation.serialNumber}' transmitterName='${sensorInformation.transmitterName}'" }
                gatt.aapsLogger.debug(LTag.BGSOURCE) { "Firmware version: ${sensorInformation.version} / ${sensorInformation.extVersion}" }

                val calibrationInfo = gatt.writePacket<GetCalibrationInfoPacket.Response>(GetCalibrationInfoPacket())
                state.calibrationPhase = calibrationInfo.currentPhase
                state.calibrationReadiness = calibrationInfo.calibrationReadiness
                state.calibrationMode = calibrationInfo.calibrationMode
                state.nextCalibrationDate = calibrationInfo.nextCalibration
                state.lastCalibrationDate = calibrationInfo.lastCalibration

                // Test the packet's standard five-minute interval; this firmware rejects zero.
                try {
                    gatt.writePacket<SetBleDisconnect365Packet.Response>(SetBleDisconnect365Packet(300))
                    gatt.aapsLogger.info(LTag.BGSOURCE, "SetBleDisconnect accepted: 300 seconds")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    gatt.aapsLogger.warn(LTag.BGSOURCE, "SetBleDisconnect (300 seconds) failed: $e")
                }

                // Read active alarms
                try {
                    val activeAlarms = gatt.writePacket<GetActiveAlarmsPacket.Response>(GetActiveAlarmsPacket())
                    // Drop unrecognized codes (e.g. the removed TxDocked/TxUndocked 68/69) so they
                    // can't masquerade as a real ongoing alarm - matches the upstream iOS EversenseKit fix.
                    val filteredAlarms = activeAlarms.alarms.filter { it.code != EversenseAlarm.UNKNOWN }
                    state.activeAlarms = filteredAlarms
                    gatt.aapsLogger.debug(LTag.BGSOURCE) { "Active alarms: ${filteredAlarms.map { it.code.name }}" }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    gatt.aapsLogger.warn(LTag.BGSOURCE, "Could not read active alarms: $e")
                }

                state.transmitterAlarms = gatt.readAlarmStatus(is365 = true)
                state.lastSync = PacketTime.nowMillis()
                gatt.aapsLogger.debug(LTag.BGSOURCE) { "Completed full sync - datetime: ${state.lastSync}" }
                preferences.edit(commit = true) {
                    putString(StorageKeys.STATE, JSON.encodeToString(state))
                }

                run {
                    watchers.forEach { it.onStateChanged(state) }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                gatt.aapsLogger.error(LTag.BGSOURCE, "Failed to do full sync: $exception")
                gatt.aapsLogger.debug(LTag.BGSOURCE) { exception.stackTraceToString() }
                // Disconnect on fullSync failure so BLE session resets cleanly rather than looping
                // with broken GATT state. Must use disconnectAndScheduleReconnect() here, not plain
                // disconnect() - see that method's doc comment for why a self-initiated disconnect
                // doesn't reliably re-trigger onConnectionStateChange() (and therefore its reconnect
                // scheduling) on its own.
                gatt.aapsLogger.warn(LTag.BGSOURCE, "Disconnecting after fullSync failure to reset BLE session")
                gatt.disconnectAndScheduleReconnect()
            }
        }

    }
}

