package app.aaps.plugins.eversense.cloud

import app.aaps.plugins.eversense.enums.EversenseType
import app.aaps.plugins.eversense.models.EversenseCGMResult
import app.aaps.plugins.eversense.models.EversenseState
import app.aaps.plugins.eversense.storage.EversenseStore
import app.aaps.plugins.eversense.storage.edit
import app.aaps.plugins.eversense.util.StorageKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** E3 has no history read. This queue retains only E3 readings for its existing upload path. */
internal class EversenseCloudUploader(
    private val scope: () -> CoroutineScope,
    private val store: () -> EversenseStore?,
    private val enabled: () -> Boolean,
    private val online: () -> Boolean,
    private val now: () -> Long,
    private val elapsed: () -> Long,
    private val upload: suspend (EversenseStore, PendingUpload) -> Boolean,
    private val onError: (Exception) -> Unit,
    private val onStatus: (EversenseCloudUploadStatus.Issue?) -> Unit = {}
) {
    @Serializable
    data class PendingUpload(
        val type: EversenseType,
        val state: EversenseState,
        val readings: List<EversenseCGMResult>
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val uploadMutex = Mutex()
    private var lastAttemptElapsed: Long? = null

    suspend fun enqueue(type: EversenseType, readings: List<EversenseCGMResult>, state: EversenseState) {
        if (type != EversenseType.EVERSENSE_E3 || !enabled()) return
        mutex.withLock {
            val prefs = store() ?: return
            val batches = read(prefs).toMutableList()
            val index = batches.indexOfFirst { it.type == type && it.state.transmitterSerialNumber == state.transmitterSerialNumber }
            val old = batches.getOrNull(index)?.readings.orEmpty()
            val merged = (old + readings).groupBy { it.datetime to it.sensorId }
                .values.map { duplicates ->
                    val reading = duplicates.maxBy { it.rawResponseHex.length }
                    val recordNumber = reading.recordNumber ?: duplicates.firstNotNullOfOrNull {
                        if (it.glucoseInMgDl == reading.glucoseInMgDl) it.recordNumber else null
                    }
                    if (recordNumber == reading.recordNumber) reading else reading.copy(recordNumber = recordNumber)
                }
            if (index >= 0) batches.removeAt(index)
            if (merged.isNotEmpty()) batches.add(PendingUpload(type, state, merged))
            save(prefs, bounded(batches))
        }
        if (enabled()) flush()
    }

    fun flush(force: Boolean = false) {
        scope().launch {
            if (force) {
                if (!uploadMutex.tryLock()) return@launch
                try {
                    uploadPending(force = true)
                } finally {
                    uploadMutex.unlock()
                }
            } else uploadMutex.withLock { uploadPending(force = false) }
        }
    }

    private suspend fun uploadPending(force: Boolean) {
        try {
            val reservation = mutex.withLock {
                if (!enabled()) return
                if (!online()) {
                    onStatus(EversenseCloudUploadStatus.Issue.OFFLINE)
                    return
                }
                val prefs = store() ?: return
                val wall = now()
                val last = prefs.getLong(StorageKeys.CLOUD_LAST_ATTEMPT, 0)
                val previousElapsed = lastAttemptElapsed
                val interval = HOUR_MS
                if (!force) {
                    if (previousElapsed != null && elapsed() - previousElapsed < interval) return
                    if (last > wall) {
                        prefs.edit(commit = true) { putLong(StorageKeys.CLOUD_LAST_ATTEMPT, wall) }
                        return
                    }
                    if (prefs.contains(StorageKeys.CLOUD_LAST_ATTEMPT) && wall - last < interval) return
                }
                val batches = bounded(read(prefs))
                if (batches.isEmpty()) return
                // Reserve before IO, including failed attempts, and retain across process restarts.
                prefs.edit(commit = true) { putLong(StorageKeys.CLOUD_LAST_ATTEMPT, wall) }
                lastAttemptElapsed = elapsed()
                prefs to batches
            }
            val (prefs, batches) = reservation
            for (batch in batches) {
                if (!enabled() || !online()) break
                if (!upload(prefs, batch)) {
                    onStatus(EversenseCloudUploadStatus.Issue.REJECTED)
                    break
                }
                onStatus(null)
                mutex.withLock {
                    val remaining = read(prefs).map { current ->
                        if (current.type == batch.type && current.state.transmitterSerialNumber == batch.state.transmitterSerialNumber)
                            current.copy(readings = current.readings.filterNot { it in batch.readings })
                        else current
                    }.filter { it.readings.isNotEmpty() }
                    save(prefs, remaining)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onStatus(EversenseCloudUploadStatus.Issue.REJECTED)
            onError(e)
        }
    }

    suspend fun removeLegacy365Data(prefs: EversenseStore) = mutex.withLock {
        val serialized = prefs.getString(StorageKeys.CLOUD_QUEUE, null)
        val old = serialized?.let { json.decodeFromString<List<PendingUpload>>(it) }
        val remaining = old?.filter { it.type == EversenseType.EVERSENSE_E3 }
        prefs.edit(commit = true) {
            if (old != remaining) putString(StorageKeys.CLOUD_QUEUE, json.encodeToString(remaining))
            remove(StorageKeys.CLOUD_REPLAY_HISTORY)
        }
    }

    private fun read(prefs: EversenseStore): List<PendingUpload> =
        json.decodeFromString<List<PendingUpload>>(prefs.getString(StorageKeys.CLOUD_QUEUE, null) ?: "[]")
            .filter { it.type == EversenseType.EVERSENSE_E3 }

    private fun save(prefs: EversenseStore, batches: List<PendingUpload>) {
        prefs.edit(commit = true) { putString(StorageKeys.CLOUD_QUEUE, json.encodeToString(batches)) }
    }

    private fun bounded(batches: List<PendingUpload>): List<PendingUpload> {
        val cutoff = now() - RETENTION_MS
        var budget = MAX_READINGS
        return batches.asReversed().mapNotNull { batch ->
            val kept = batch.readings.filter { it.datetime >= cutoff }.sortedByDescending { it.datetime }.take(budget)
            budget -= kept.size
            if (kept.isEmpty()) null else batch.copy(readings = kept.sortedBy { it.datetime })
        }.asReversed()
    }

    companion object {
        const val HOUR_MS = 60 * 60_000L
        private const val RETENTION_MS = 7 * 24 * HOUR_MS
        private const val MAX_READINGS = 2016
    }
}
