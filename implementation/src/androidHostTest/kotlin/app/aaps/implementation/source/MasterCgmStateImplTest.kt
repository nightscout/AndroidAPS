package app.aaps.implementation.source

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.CgmSensorLifecycle
import app.aaps.core.interfaces.source.CgmSensorProblem
import app.aaps.core.interfaces.source.CgmSensorProblemProvider
import app.aaps.core.interfaces.source.CgmSensorStatusProvider
import app.aaps.core.interfaces.source.CgmStagingEvidence
import app.aaps.core.interfaces.source.CgmWarmupStatus
import app.aaps.core.interfaces.source.PromotionResult
import app.aaps.core.interfaces.source.SharedCgmState
import app.aaps.core.interfaces.source.StagingState
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * The master writes the state of its CGM sensor for its clients, and a client shows the rows of the master from it.
 * The state goes from the master to the client as text, so each test of the client starts from what the master wrote.
 */
class MasterCgmStateImplTest {

    private val activePlugin: ActivePlugin = mock()
    private val preferences: Preferences = mock()
    private val source = FakeCgmSource()

    private val now = 1_800_000_000_000L
    private val minute = 60_000L
    private val hour = 60 * minute

    /** What is kept in [StringNonKey.SharedCgmState], and each text that was written to it. */
    private var kept = ""
    private val written = mutableListOf<String>()

    private lateinit var sut: MasterCgmStateImpl

    @BeforeEach
    fun setUp() {
        whenever(activePlugin.activeBgSource).thenReturn(source)
        whenever(preferences.get(StringNonKey.SharedCgmState)).thenAnswer { kept }
        doAnswer {
            kept = it.arguments[1] as String
            written += kept
            Unit
        }.whenever(preferences).put(eq(StringNonKey.SharedCgmState), any<String>())
        sut = MasterCgmStateImpl({ activePlugin }, preferences, mock<Config>(), mock<DateUtil>(), mock<AAPSLogger>(), mock<CoroutineScope>())
    }

    private fun warming(endsAt: Long?, remainingMs: Long? = null) = CgmWarmupStatus(
        active = true, phase = CgmWarmupStatus.Phase.WARMING, remainingMs = remainingMs, endsAtEpochMs = endsAt, totalMs = 27 * minute
    )

    // ---- the master ----

    @Test
    fun `a sensor with nothing to show writes nothing`() {
        sut.publish(now)

        assertThat(written).isEmpty()
        assertThat(kept).isEmpty()
    }

    @Test
    fun `the master writes a sensor issue once and takes it away when it is over`() {
        source.sensorProblem.value = CgmSensorProblem(sinceEpochMs = now - 5 * minute)

        sut.publish(now)
        sut.publish(now + 15_000L)
        sut.publish(now + 30_000L)

        // The same state is not written again: each write sends the status doc to every client
        assertThat(written).hasSize(1)
        assertThat(SharedCgmState.parse(kept)).isEqualTo(SharedCgmState(problemSince = now - 5 * minute))

        source.sensorProblem.value = null
        sut.publish(now + 45_000L)

        assertThat(kept).isEmpty()
    }

    @Test
    fun `the master writes the warm-up with its end time`() {
        source.warmupStatus.value = warming(endsAt = now + 20 * minute)

        sut.publish(now)

        assertThat(SharedCgmState.parse(kept)).isEqualTo(SharedCgmState(warming = true, warmupEndsAt = now + 20 * minute, warmupTotalMs = 27 * minute))
    }

    /** As on the master's overview: a reconnect is no warm-up. */
    @Test
    fun `a reconnect without a warm-up end time ahead is not written as a warm-up`() {
        source.warmupStatus.value = warming(endsAt = null).copy(phase = CgmWarmupStatus.Phase.RECONNECTING)

        sut.publish(now)

        assertThat(kept).isEmpty()
    }

    @Test
    fun `the master writes the pre-soak sensor with its last reading`() {
        source.stagingState.value = StagingState.SETTLING
        source.stagingLifecycle.value = CgmSensorLifecycle(startedAtEpochMs = now - 4 * hour, ageMs = 4 * hour, endOfLife = false)
        source.stagingSettleRemainingMs.value = 8 * hour
        source.stagingEvidence.value = CgmStagingEvidence(validCount = 40, lastValueMgdl = 101.0, lastValueAtEpochMs = now - 2 * minute)

        sut.publish(now)

        assertThat(SharedCgmState.parse(kept)!!.secondSensor).isEqualTo(
            SharedCgmState.SecondSensor(
                state = "SETTLING", startedAt = now - 4 * hour, readyAt = now + 8 * hour, readings = 40, lastValueMgdl = 101.0, lastValueAt = now - 2 * minute
            )
        )
    }

    /** The time left goes down as the clock goes up, but never exactly: the end time must not move with each look. */
    @Test
    fun `a time counted from the time left is not written again when it moves a little`() {
        source.stagingState.value = StagingState.SETTLING
        source.stagingSettleRemainingMs.value = 8 * hour
        sut.publish(now)

        source.stagingSettleRemainingMs.value = 8 * hour - 15_000L + 700L
        sut.publish(now + 15_000L)

        assertThat(written).hasSize(1)

        // A real change of the end is written
        source.stagingSettleRemainingMs.value = 6 * hour
        sut.publish(now + 30_000L)

        assertThat(written).hasSize(2)
        assertThat(SharedCgmState.parse(kept)!!.secondSensor!!.readyAt).isEqualTo(now + 30_000L + 6 * hour)
    }

    @Test
    fun `a new reading of the pre-soak sensor is written`() {
        source.stagingState.value = StagingState.READY
        source.stagingEvidence.value = CgmStagingEvidence(validCount = 40, lastValueMgdl = 101.0, lastValueAtEpochMs = now)
        sut.publish(now)

        source.stagingEvidence.value = CgmStagingEvidence(validCount = 41, lastValueMgdl = 104.0, lastValueAtEpochMs = now + 5 * minute)
        sut.publish(now + 5 * minute)

        assertThat(written).hasSize(2)
        assertThat(SharedCgmState.parse(kept)!!.secondSensor!!.lastValueMgdl).isEqualTo(104.0)
    }

    @Test
    fun `a BG source that reports nothing of its sensor writes nothing`() {
        whenever(activePlugin.activeBgSource).thenReturn(object : BgSource {
            override val sensorBatteryLevel = -1
        })

        sut.publish(now)

        assertThat(written).isEmpty()
    }

    // ---- a client ----

    /** What the master wrote for [source] at [now], as a client reads it. */
    private fun fromMaster(): SharedCgmState? {
        sut.publish(now)
        return SharedCgmState.parse(kept)
    }

    @Test
    fun `a client shows the warm-up of the master with the master's end time`() {
        source.warmupStatus.value = warming(endsAt = now + 20 * minute)

        sut.show(fromMaster(), now + minute)

        val shown = sut.warmupStatus.value!!
        assertThat(shown.isWarmUp(now + minute)).isTrue()
        assertThat(shown.endsAtEpochMs).isEqualTo(now + 20 * minute)
        assertThat(shown.totalMs).isEqualTo(27 * minute)
    }

    @Test
    fun `a client shows the sensor issue of the master`() {
        source.sensorProblem.value = CgmSensorProblem(sinceEpochMs = now - 5 * minute)

        sut.show(fromMaster(), now)

        assertThat(sut.sensorProblem.value).isEqualTo(CgmSensorProblem(sinceEpochMs = now - 5 * minute))
        assertThat(sut.warmupStatus.value).isNull()
    }

    @Test
    fun `a client counts the time left of the pre-soak sensor from the master's end time`() {
        source.stagingState.value = StagingState.SETTLING
        source.stagingLifecycle.value = CgmSensorLifecycle(startedAtEpochMs = now - 4 * hour, ageMs = 4 * hour, endOfLife = false)
        source.stagingSettleRemainingMs.value = 8 * hour
        source.stagingEvidence.value = CgmStagingEvidence(validCount = 40, lastValueMgdl = 101.0, lastValueAtEpochMs = now - 2 * minute)
        val state = fromMaster()

        // One hour later, with no new word from the master
        sut.show(state, now + hour)

        assertThat(sut.stagingState.value).isEqualTo(StagingState.SETTLING)
        assertThat(sut.stagingSettleRemainingMs.value).isEqualTo(7 * hour)
        assertThat(sut.stagingLifecycle.value!!.ageMs).isEqualTo(5 * hour)
        assertThat(sut.stagingEvidence.value).isEqualTo(CgmStagingEvidence(validCount = 40, lastValueMgdl = 101.0, lastValueAtEpochMs = now - 2 * minute))
    }

    @Test
    fun `a client shows nothing when the master has nothing to show`() {
        source.sensorProblem.value = CgmSensorProblem(sinceEpochMs = now)
        source.stagingState.value = StagingState.READY
        sut.show(fromMaster(), now)
        assertThat(sut.stagingState.value).isEqualTo(StagingState.READY)

        // The problem is over and the pre-soak sensor is gone: the master's state is empty, or an older master sends none
        sut.show(SharedCgmState.parse(""), now + minute)

        assertThat(sut.sensorProblem.value).isNull()
        assertThat(sut.warmupStatus.value).isNull()
        assertThat(sut.stagingState.value).isEqualTo(StagingState.ABSENT)
        assertThat(sut.stagingEvidence.value).isNull()
        assertThat(sut.stagingSettleRemainingMs.value).isNull()
    }

    /** A newer master may know a state this app does not. */
    @Test
    fun `a pre-soak state that this app does not know is no pre-soak sensor`() {
        sut.show(SharedCgmState(secondSensor = SharedCgmState.SecondSensor(state = "SOMETHING_NEW")), now)

        assertThat(sut.stagingState.value).isEqualTo(StagingState.ABSENT)
    }

    @Test
    fun `text that is no state is read as no state`() {
        assertThat(SharedCgmState.parse("not json")).isNull()
        assertThat(SharedCgmState.parse("")).isNull()
        // A field of a newer master is skipped
        assertThat(SharedCgmState.parse("""{"problemSince":5,"newField":true}""")).isEqualTo(SharedCgmState(problemSince = 5))
    }

    /** A sensor of the master's own: warm-up, problem and a pre-soak slot. */
    private class FakeCgmSource : BgSource, CgmSensorStatusProvider, CgmSensorProblemProvider {

        override val sensorBatteryLevel = -1
        override val warmupStatus = MutableStateFlow<CgmWarmupStatus?>(null)
        override val sensorProblem = MutableStateFlow<CgmSensorProblem?>(null)
        override val lifecycle = MutableStateFlow<CgmSensorLifecycle?>(null)
        override val stagingLifecycle = MutableStateFlow<CgmSensorLifecycle?>(null)
        override val stagingState = MutableStateFlow(StagingState.ABSENT)
        override val stagingEvidence = MutableStateFlow<CgmStagingEvidence?>(null)
        override val stagingSettleRemainingMs = MutableStateFlow<Long?>(null)
        override suspend fun promoteStagingToProduction(allowEarly: Boolean): PromotionResult = PromotionResult.Ok
    }
}
