package app.aaps.implementation.sharedPreferences

import app.aaps.core.data.model.BS
import app.aaps.core.data.model.EPS
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.observeChanges
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.utils.DateUtil
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlin.concurrent.Volatile

/**
 * What the simple mode works its limits out from: the highest basal of the running profile, and the largest bolus of
 * the last 7 days.
 *
 * Both are in the database, and `Preferences.get()` is a plain function that cannot wait for it. So they are kept here,
 * and read again after each change. What only the time changes is decided at each read: a bolus gets older than 7 days,
 * and a profile switch can have a time that is still to come.
 *
 * The first read starts when this is created. The app start waits for [load] before the plugins start, so no plugin works
 * with a limit that does not know the profile yet.
 */
@SingleIn(AppScope::class)
@Inject
class SimpleModeLimits(
    private val persistenceLayer: PersistenceLayer,
    private val config: Config,
    private val dateUtil: DateUtil,
    aapsLogger: AAPSLogger,
    appScope: CoroutineScope
) {

    private class Timed(val timestamp: Long, val amount: Double)

    /** The highest basal of the running profile, and of the profiles whose time is still to come. */
    @Volatile private var highestBasals: List<Timed> = emptyList()

    @Volatile private var boluses: List<Timed> = emptyList()

    init {
        persistenceLayer.observeChanges<EPS>().map { }.onStart { emit(Unit) }.collectResilient(appScope, aapsLogger, LTag.PROFILE) { loadProfiles() }
        persistenceLayer.observeChanges<BS>().map { }.onStart { emit(Unit) }.collectResilient(appScope, aapsLogger, LTag.CORE) { loadBoluses() }
        persistenceLayer.databaseClearedFlow.collectResilient(appScope, aapsLogger, LTag.CORE) { load() }
    }

    suspend fun load() {
        loadProfiles()
        loadBoluses()
    }

    private suspend fun loadProfiles() {
        val now = dateUtil.now()
        val running = listOfNotNull(persistenceLayer.getEffectiveProfileSwitchActiveAt(now))
        highestBasals = (running + persistenceLayer.getEffectiveProfileSwitchesFromTime(now, ascending = true))
            .map { switch -> Timed(switch.timestamp, switch.basalBlocks.maxOfOrNull { it.amount } ?: 0.0) }
    }

    private suspend fun loadBoluses() {
        boluses = persistenceLayer.getBolusesFromTime(dateUtil.now() - BOLUS_TIME, ascending = true).map { Timed(it.timestamp, it.amount) }
    }

    /** The highest basal of the running profile [U/h]. Null with no profile, and while the app is not ready: then no profile counts. */
    fun highestBasal(): Double? {
        if (!config.appInitialized) return null
        val now = dateUtil.now()
        return highestBasals.filter { it.timestamp <= now }.maxByOrNull { it.timestamp }?.amount
    }

    /** The largest bolus of the last 7 days [U], or null when there was none. */
    fun largestRecentBolus(): Double? {
        val from = dateUtil.now() - BOLUS_TIME
        return boluses.filter { it.timestamp >= from }.maxOfOrNull { it.amount }
    }

    private companion object {

        val BOLUS_TIME = T.days(7).msecs()
    }
}
