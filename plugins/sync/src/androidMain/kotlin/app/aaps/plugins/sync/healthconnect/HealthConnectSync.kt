package app.aaps.plugins.sync.healthconnect

import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.sync.healthconnect.keys.HealthConnectLongKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** @param lastValueAt the time of the newest value that was written since the app started, or null */
data class HealthConnectState(val status: Status = Status.READY, val lastValueAt: Long? = null) {

    enum class Status { NOT_AVAILABLE, NO_PERMISSION, READY, FAILED }
}

/**
 * Writes the glucose values of the database to Health Connect, from whatever BG source they came, and removes there what
 * is removed in AAPS.
 *
 * It follows the ids of the database, as the other sync plugins do: each new or changed value has a higher id, and
 * [HealthConnectLongKey.GlucoseValueLastSyncedId] is the last one that is done. After an error it stays, so the next value
 * tries again and nothing is lost.
 */
@SingleIn(AppScope::class)
@Inject
class HealthConnectSync(
    private val aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    private val persistenceLayer: PersistenceLayer,
    private val store: HealthGlucoseStore,
    private val dateUtil: DateUtil
) {

    private val mutex = Mutex()

    private val _state = MutableStateFlow(HealthConnectState())
    val state: StateFlow<HealthConnectState> = _state.asStateFlow()

    /** After the user turned the plugin on, only values from now on are written. An app start goes on where it was. */
    suspend fun start() = mutex.withLock {
        if (preferences.get(HealthConnectLongKey.StartedAt) != 0L) return@withLock
        preferences.put(HealthConnectLongKey.GlucoseValueLastSyncedId, persistenceLayer.getLastGlucoseValueId() ?: 0L)
        preferences.put(HealthConnectLongKey.StartedAt, dateUtil.now())
    }

    /** The user turned the plugin off: the values until it is on again are never written. */
    fun stop() = preferences.put(HealthConnectLongKey.StartedAt, 0L)

    /** Reads whether AAPS may write, for the screen. */
    suspend fun checkAccess() = guarded {
        val status = when {
            !store.isAvailable()   -> HealthConnectState.Status.NOT_AVAILABLE
            !store.hasPermission() -> HealthConnectState.Status.NO_PERMISSION
            else                   -> HealthConnectState.Status.READY
        }
        _state.update { it.copy(status = status) }
    }

    /** Writes everything that is new or changed since the last time. */
    suspend fun sync() = mutex.withLock {
        guarded {
            if (!store.isAvailable()) {
                _state.update { it.copy(status = HealthConnectState.Status.NOT_AVAILABLE) }
                return@guarded
            }
            // The database was cleared, so its ids begin again
            if (preferences.get(HealthConnectLongKey.GlucoseValueLastSyncedId) > (persistenceLayer.getLastGlucoseValueId() ?: 0L))
                preferences.put(HealthConnectLongKey.GlucoseValueLastSyncedId, 0L)
            while (true) {
                val changes = nextChanges()
                if (changes.isEmpty()) break
                apply(changes.map { it.first })
                preferences.put(HealthConnectLongKey.GlucoseValueLastSyncedId, changes.last().second.id)
            }
        }
    }

    /** The next changes, oldest first: the value as it is now, and the record that has the id of the change. */
    private suspend fun nextChanges(): List<Pair<GV, GV>> {
        val changes = mutableListOf<Pair<GV, GV>>()
        var id = preferences.get(HealthConnectLongKey.GlucoseValueLastSyncedId)
        while (changes.size < BATCH) {
            val change = persistenceLayer.getNextSyncElementGlucoseValue(id) ?: break
            changes += change
            id = change.second.id
        }
        return changes
    }

    private suspend fun apply(changed: List<GV>) {
        // One value can be there more than once, for example when it got its Nightscout id
        val (valid, removed) = changed.associateBy { it.id }.values.partition { it.isValid }
        val startedAt = preferences.get(HealthConnectLongKey.StartedAt)
        val toWrite = valid.filter { it.timestamp >= startedAt && it.value in VALUES && it.sourceSensor != SourceSensor.RANDOM }
        if (toWrite.isNotEmpty()) write(toWrite)
        removed.forEach { store.remove(it) }
        if (toWrite.isEmpty() && removed.isEmpty()) return
        aapsLogger.debug(LTag.CORE, "Health Connect: ${toWrite.size} values written, ${removed.size} removed")
        val newest = toWrite.maxOfOrNull { it.timestamp }
        _state.update { HealthConnectState(HealthConnectState.Status.READY, listOfNotNull(it.lastValueAt, newest).maxOrNull()) }
    }

    /** One value that Health Connect does not take must not stop all the values after it. */
    private suspend fun write(values: List<GV>) {
        try {
            store.write(values)
        } catch (e: IllegalArgumentException) {
            if (values.size > 1) values.forEach { write(listOf(it)) }
            else aapsLogger.error(LTag.CORE, "Health Connect: a value was not taken, and is skipped", e)
        }
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            aapsLogger.warn(LTag.CORE, "Health Connect: no permission to write: ${e.message}")
            _state.update { it.copy(status = HealthConnectState.Status.NO_PERMISSION) }
        } catch (e: Exception) {
            aapsLogger.error(LTag.CORE, "Health Connect: writing failed, the next value tries again", e)
            _state.update { it.copy(status = HealthConnectState.Status.FAILED) }
        }
    }

    companion object {

        private const val BATCH = 100

        /** Below 39 are error codes and not glucose, in mg/dL. Health Connect takes nothing above 900. */
        private val VALUES = 39.0..900.0
    }
}
