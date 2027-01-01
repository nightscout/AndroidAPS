package app.aaps.implementation.sharedPreferences

import app.aaps.core.data.model.BS
import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.data.Block
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.DoubleKey
import app.aaps.implementation.maintenance.migration.FileKeyValueStore
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.stub
import org.mockito.kotlin.whenever

/**
 * The limits that the simple mode works out instead of the user: the highest temp basal and the highest IOB. They limit
 * the insulin of the loop, so the numbers are pinned here, read through the real [PreferencesImpl].
 */
class SimpleModeLimitsTest : TestBaseWithProfile() {

    @Mock lateinit var persistenceLayer: PersistenceLayer

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val store = FileKeyValueStore()

    /** The records of the "database". */
    private val switches = mutableListOf<EPS>()
    private val boluses = mutableListOf<BS>()
    private val switchChanges = MutableSharedFlow<List<EPS>>()
    private val bolusChanges = MutableSharedFlow<List<BS>>()

    private lateinit var sut: PreferencesImpl

    @BeforeEach
    fun prepare() {
        whenever(config.APS).thenReturn(true)
        whenever(config.appInitialized).thenReturn(true)
        whenever(persistenceLayer.observeChanges(EPS::class)).thenReturn(switchChanges)
        whenever(persistenceLayer.observeChanges(BS::class)).thenReturn(bolusChanges)
        whenever(persistenceLayer.databaseClearedFlow).thenReturn(emptyFlow())
        persistenceLayer.stub {
            onBlocking { getEffectiveProfileSwitchActiveAt(any()) } doAnswer { call ->
                switches.filter { it.isValid && it.timestamp <= call.getArgument<Long>(0) }.maxByOrNull { it.timestamp }
            }
            onBlocking { getEffectiveProfileSwitchesFromTime(any(), any()) } doAnswer { call ->
                switches.filter { it.isValid && it.timestamp >= call.getArgument<Long>(0) }.sortedBy { it.timestamp }
            }
            onBlocking { getBolusesFromTime(any(), any()) } doAnswer { call ->
                boluses.filter { it.isValid && it.timestamp >= call.getArgument<Long>(0) }.sortedBy { it.timestamp }
            }
        }
    }

    @AfterEach
    fun tearDown() = scope.cancel()

    /** The app after its start. */
    private suspend fun start() {
        val limits = SimpleModeLimits(persistenceLayer, config, dateUtil, aapsLogger, scope)
        limits.load()
        sut = PreferencesImpl(store, { profileUtil }, { hardLimits }, { limits }, config, dateUtil)
    }

    private suspend fun runProfile(id: Long, highestBasal: Double, at: Long = now) {
        val switch = effectiveProfileSwitch.copy(id = id, timestamp = at, basalBlocks = listOf(Block(T.hours(6).msecs(), 0.1), Block(T.hours(18).msecs(), highestBasal)))
        switches += switch
        switchChanges.emit(listOf(switch))
    }

    private suspend fun giveBolus(amount: Double, at: Long = now): BS {
        val bolus = BS(timestamp = at, amount = amount, type = BS.Type.NORMAL, iCfg = effectiveProfileSwitch.iCfg)
        boluses += bolus
        bolusChanges.emit(listOf(bolus))
        return bolus
    }

    private fun clockGoesOnBy(msecs: Long) {
        now += msecs
        whenever(dateUtil.now()).thenReturn(now)
    }

    private fun assertLimits(maxBasal: Double, smbMaxIob: Double, amaMaxIob: Double) {
        assertThat(sut.get(DoubleKey.ApsMaxBasal)).isWithin(1e-9).of(maxBasal)
        assertThat(sut.get(DoubleKey.ApsSmbMaxIob)).isWithin(1e-9).of(smbMaxIob)
        assertThat(sut.get(DoubleKey.ApsAmaMaxIob)).isWithin(1e-9).of(amaMaxIob)
    }

    /** No profile: the defaults of the keys. No bolus in 7 days: the hard limit of a bolus, which is 17 U for an adult. */
    @Test
    fun `with no profile and no bolus the defaults and the hard limit count`() = runTest {
        start()

        assertLimits(maxBasal = 1.0, smbMaxIob = HARD_LIMIT_BOLUS + 3.0, amaMaxIob = 1.5)
    }

    @Test
    fun `the limits follow the highest basal of the running profile and the largest bolus`() = runTest {
        runProfile(id = 1, highestBasal = 0.8)
        giveBolus(2.0, at = now - T.days(3).msecs())
        giveBolus(4.5, at = now - T.days(2).msecs())
        giveBolus(0.3)
        start()

        assertLimits(maxBasal = 2.4, smbMaxIob = 4.5 + 2.4, amaMaxIob = 2.4)
    }

    @Test
    fun `another profile changes the limits at once`() = runTest {
        runProfile(id = 1, highestBasal = 2.0, at = now - T.hours(1).msecs())
        giveBolus(1.0)
        start()
        assertLimits(maxBasal = 6.0, smbMaxIob = 7.0, amaMaxIob = 6.0)

        runProfile(id = 2, highestBasal = 0.5)

        assertLimits(maxBasal = 1.5, smbMaxIob = 2.5, amaMaxIob = 1.5)
    }

    /** A switch can have a time a moment ahead of the clock of this phone. It counts from its time on. */
    @Test
    fun `a profile whose time is still to come counts when its time comes`() = runTest {
        runProfile(id = 1, highestBasal = 2.0, at = now - T.hours(1).msecs())
        giveBolus(1.0)
        start()

        runProfile(id = 2, highestBasal = 0.5, at = now + T.mins(1).msecs())
        assertLimits(maxBasal = 6.0, smbMaxIob = 7.0, amaMaxIob = 6.0)

        clockGoesOnBy(T.mins(2).msecs())
        assertLimits(maxBasal = 1.5, smbMaxIob = 2.5, amaMaxIob = 1.5)
    }

    @Test
    fun `a new bolus and a deleted bolus change the limit`() = runTest {
        runProfile(id = 1, highestBasal = 1.0)
        giveBolus(1.0)
        start()
        assertLimits(maxBasal = 3.0, smbMaxIob = 4.0, amaMaxIob = 3.0)

        val large = giveBolus(6.0)
        assertLimits(maxBasal = 3.0, smbMaxIob = 9.0, amaMaxIob = 3.0)

        large.isValid = false
        bolusChanges.emit(listOf(large))
        assertLimits(maxBasal = 3.0, smbMaxIob = 4.0, amaMaxIob = 3.0)
    }

    /** Nothing is written when a bolus gets too old, so no change tells about it. */
    @Test
    fun `a bolus counts for exactly 7 days`() = runTest {
        runProfile(id = 1, highestBasal = 1.0)
        giveBolus(6.0)
        giveBolus(2.0, at = now + T.days(1).msecs())
        start()

        clockGoesOnBy(T.days(7).msecs())
        assertLimits(maxBasal = 3.0, smbMaxIob = 9.0, amaMaxIob = 3.0)

        clockGoesOnBy(1)
        assertLimits(maxBasal = 3.0, smbMaxIob = 5.0, amaMaxIob = 3.0)

        clockGoesOnBy(T.days(1).msecs())
        assertLimits(maxBasal = 3.0, smbMaxIob = HARD_LIMIT_BOLUS + 3.0, amaMaxIob = 3.0)
    }

    @Test
    fun `the limits stay inside the range of their keys`() = runTest {
        runProfile(id = 1, highestBasal = 30.0)
        giveBolus(25.0)
        start()
        assertLimits(maxBasal = DoubleKey.ApsMaxBasal.max, smbMaxIob = DoubleKey.ApsSmbMaxIob.max, amaMaxIob = DoubleKey.ApsAmaMaxIob.max)

        runProfile(id = 2, highestBasal = 0.1, at = now + 1)
        clockGoesOnBy(1000)
        assertLimits(maxBasal = 0.3, smbMaxIob = 25.3, amaMaxIob = 0.3)
    }

    /** Before the start ends, and while an import rebuilds the plugins, there is no profile. The boluses count all the time. */
    @Test
    fun `while the app is not ready the profile does not count`() = runTest {
        runProfile(id = 1, highestBasal = 2.0)
        giveBolus(1.0)
        start()

        whenever(config.appInitialized).thenReturn(false)
        assertLimits(maxBasal = 1.0, smbMaxIob = 4.0, amaMaxIob = 1.5)

        whenever(config.appInitialized).thenReturn(true)
        assertLimits(maxBasal = 6.0, smbMaxIob = 7.0, amaMaxIob = 6.0)
    }

    @Test
    fun `without the simple mode the settings of the user count`() = runTest {
        runProfile(id = 1, highestBasal = 2.0)
        start()
        sut.put(BooleanKey.GeneralSimpleMode, false)
        sut.put(DoubleKey.ApsMaxBasal, 1.7)
        sut.put(DoubleKey.ApsSmbMaxIob, 5.5)
        sut.put(DoubleKey.ApsAmaMaxIob, 2.2)

        assertLimits(maxBasal = 1.7, smbMaxIob = 5.5, amaMaxIob = 2.2)
    }

    private companion object {

        /** The largest bolus of an adult, the age without a setting. */
        const val HARD_LIMIT_BOLUS = 17.0
    }
}
