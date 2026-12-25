package app.aaps.implementation.source

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.awaitInitialized
import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.CgmSecondSensorProvider
import app.aaps.core.interfaces.source.CgmSensorLifecycle
import app.aaps.core.interfaces.source.CgmSensorProblem
import app.aaps.core.interfaces.source.CgmSensorProblemProvider
import app.aaps.core.interfaces.source.CgmStagingEvidence
import app.aaps.core.interfaces.source.CgmWarmupProvider
import app.aaps.core.interfaces.source.CgmWarmupStatus
import app.aaps.core.interfaces.source.MasterCgmState
import app.aaps.core.interfaces.source.SharedCgmState
import app.aaps.core.interfaces.source.StagingState
import app.aaps.core.interfaces.source.activeBgSourceOrNull
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * [MasterCgmState]: the master writes the state of its CGM sensor for its clients, and a client shows the master's copy.
 *
 * **The master** looks at the active BG source every [PUBLISH_CHECK_MS] and writes [SharedCgmState] to
 * [StringNonKey.SharedCgmState] when it has changed. The running-configuration publisher sends every change of that
 * key to the clients (the hot status doc). It looks, and does not collect the flows of the source: the active source
 * can be another one at any time, and a client needs the state within seconds, not at once.
 *
 * **A client** reads its copy of that key and fills the flows of the three providers. A time left (the settling of the
 * pre-soak sensor) is counted here from the wall-clock time the master sent, every [CLIENT_TICK_MS].
 */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class MasterCgmStateImpl(
    // A provider: the client's BG source is a plugin and uses this class, and this class reads the active plugin
    private val activePlugin: () -> ActivePlugin,
    private val preferences: Preferences,
    private val config: Config,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger,
    @ApplicationScope private val scope: CoroutineScope
) : MasterCgmState {

    private val _warmupStatus = MutableStateFlow<CgmWarmupStatus?>(null)
    override val warmupStatus: StateFlow<CgmWarmupStatus?> = _warmupStatus.asStateFlow()

    private val _sensorProblem = MutableStateFlow<CgmSensorProblem?>(null)
    override val sensorProblem: StateFlow<CgmSensorProblem?> = _sensorProblem.asStateFlow()

    private val _stagingLifecycle = MutableStateFlow<CgmSensorLifecycle?>(null)
    override val stagingLifecycle: StateFlow<CgmSensorLifecycle?> = _stagingLifecycle.asStateFlow()

    private val _stagingState = MutableStateFlow(StagingState.ABSENT)
    override val stagingState: StateFlow<StagingState> = _stagingState.asStateFlow()

    private val _stagingEvidence = MutableStateFlow<CgmStagingEvidence?>(null)
    override val stagingEvidence: StateFlow<CgmStagingEvidence?> = _stagingEvidence.asStateFlow()

    private val _stagingSettleRemainingMs = MutableStateFlow<Long?>(null)
    override val stagingSettleRemainingMs: StateFlow<Long?> = _stagingSettleRemainingMs.asStateFlow()

    private var started = false

    override fun start() {
        if (started) return
        started = true
        when {
            config.APS        -> scope.launch {
                while (!config.awaitInitialized()) aapsLogger.debug(LTag.BGSOURCE, "The CGM state for the clients waits for the app start")
                while (true) {
                    publish(dateUtil.now())
                    delay(PUBLISH_CHECK_MS)
                }
            }

            config.AAPSCLIENT -> {
                scope.launch { preferences.observe(StringNonKey.SharedCgmState).collect { show(SharedCgmState.parse(it), dateUtil.now()) } }
                scope.launch {
                    while (true) {
                        delay(CLIENT_TICK_MS)
                        show(SharedCgmState.parse(preferences.get(StringNonKey.SharedCgmState)), dateUtil.now())
                    }
                }
            }
        }
    }

    /** The master: keeps the stored state in step with the active BG source. Internal for the test. */
    internal fun publish(now: Long) {
        val kept = preferences.get(StringNonKey.SharedCgmState)
        val state = stateOf(activePlugin().activeBgSourceOrNull(), SharedCgmState.parse(kept), now)
        val text = if (state.isEmpty()) "" else state.toJson()
        if (text == kept) return
        aapsLogger.debug(LTag.BGSOURCE, "CGM state for the clients: $text")
        preferences.put(StringNonKey.SharedCgmState, text)
    }

    /** A client: shows [state], the master's, at [now]. Null: the master has nothing to show. Internal for the test. */
    internal fun show(state: SharedCgmState?, now: Long) {
        _warmupStatus.value = state?.takeIf { it.warming }?.let {
            CgmWarmupStatus(active = true, phase = CgmWarmupStatus.Phase.WARMING, remainingMs = null, endsAtEpochMs = it.warmupEndsAt, totalMs = it.warmupTotalMs)
        }
        _sensorProblem.value = state?.problemSince?.let { CgmSensorProblem(it) }
        val second = state?.secondSensor
        val secondState = second?.let { sensor -> StagingState.entries.firstOrNull { it.name == sensor.state } } ?: StagingState.ABSENT
        if (second == null || secondState == StagingState.ABSENT) {
            _stagingState.value = StagingState.ABSENT
            _stagingLifecycle.value = null
            _stagingEvidence.value = null
            _stagingSettleRemainingMs.value = null
            return
        }
        _stagingLifecycle.value = CgmSensorLifecycle(startedAtEpochMs = second.startedAt, ageMs = second.startedAt?.let { (now - it).coerceAtLeast(0L) }, endOfLife = false)
        _stagingEvidence.value = CgmStagingEvidence(validCount = second.readings, lastValueMgdl = second.lastValueMgdl, lastValueAtEpochMs = second.lastValueAt)
        _stagingSettleRemainingMs.value = second.readyAt?.let { it - now }?.takeIf { it > 0L }
        _stagingState.value = secondState
    }

    companion object {

        /** How often the master looks at its BG source. A change reaches the clients this late at most. */
        const val PUBLISH_CHECK_MS = 15_000L

        /** How often a client counts a time left again. The pre-soak row shows whole hours. */
        const val CLIENT_TICK_MS = 60_000L

        /**
         * A time that the master counts from "now plus the time left" moves a little with each look. A new time this
         * close to the one already sent is the same time, so it is not sent again.
         */
        const val SAME_TIME_MS = 2 * 60_000L

        /**
         * The state of [source] at [now], as the master's overview shows it. [previous] is the state sent last: its
         * times are kept while the new ones are within [SAME_TIME_MS] of them.
         */
        internal fun stateOf(source: BgSource?, previous: SharedCgmState?, now: Long): SharedCgmState {
            val warmup = (source as? CgmWarmupProvider)?.warmupStatus?.value?.takeIf { it.isWarmUp(now) }
            val warmupEndsAt = warmup?.let { it.endsAtEpochMs ?: it.remainingMs?.takeIf { left -> left > 0L }?.let { left -> now + left } }
            val second = source as? CgmSecondSensorProvider
            val secondState = second?.stagingState?.value?.takeIf { it != StagingState.ABSENT }
            val evidence = second?.stagingEvidence?.value
            return SharedCgmState(
                warming = warmup != null,
                warmupEndsAt = steady(warmupEndsAt, previous?.warmupEndsAt),
                warmupTotalMs = warmup?.totalMs,
                problemSince = (source as? CgmSensorProblemProvider)?.sensorProblem?.value?.sinceEpochMs,
                secondSensor = if (second == null || secondState == null) null else SharedCgmState.SecondSensor(
                    state = secondState.name,
                    startedAt = second.stagingLifecycle.value?.startedAtEpochMs,
                    readyAt = steady(second.stagingSettleRemainingMs.value?.takeIf { it > 0L }?.let { now + it }, previous?.secondSensor?.readyAt),
                    readings = evidence?.validCount ?: 0,
                    lastValueMgdl = evidence?.lastValueMgdl,
                    lastValueAt = evidence?.lastValueAtEpochMs
                )
            )
        }

        private fun steady(time: Long?, sent: Long?): Long? =
            if (time != null && sent != null && abs(time - sent) < SAME_TIME_MS) sent else time
    }
}
