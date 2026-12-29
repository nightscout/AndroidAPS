package app.aaps.database.transactions

import app.aaps.database.DelegatedAppDatabase
import app.aaps.database.daos.ProfileSwitchDao
import app.aaps.database.daos.RunningModeDao
import app.aaps.database.daos.TemporaryTargetDao
import app.aaps.database.daos.TherapyEventDao
import app.aaps.database.entities.ProfileSwitch
import app.aaps.database.entities.RunningMode
import app.aaps.database.entities.TemporaryTarget
import app.aaps.database.entities.data.GlucoseUnit
import app.aaps.database.entities.embedments.InsulinConfiguration
import app.aaps.database.entities.embedments.InterfaceIDs
import app.aaps.database.entities.interfaces.end
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * A running scene made shorter or longer: the end of its records moves, in one transaction, and only the end. A
 * record that has no end, is over or is not valid stays as it is.
 */
class ChangeRecordsEndTransactionTest {

    private lateinit var database: DelegatedAppDatabase
    private lateinit var temporaryTargetDao: TemporaryTargetDao
    private lateinit var profileSwitchDao: ProfileSwitchDao
    private lateinit var runningModeDao: RunningModeDao
    private lateinit var therapyEventDao: TherapyEventDao

    private val start = 1_000L
    private val now = 31_000L

    @BeforeEach
    fun setup() {
        temporaryTargetDao = mock()
        profileSwitchDao = mock()
        runningModeDao = mock()
        therapyEventDao = mock()
        database = mock()
        whenever(database.temporaryTargetDao).thenReturn(temporaryTargetDao)
        whenever(database.profileSwitchDao).thenReturn(profileSwitchDao)
        whenever(database.runningModeDao).thenReturn(runningModeDao)
        whenever(database.therapyEventDao).thenReturn(therapyEventDao)
    }

    private suspend fun run(end: Long, tt: Long? = null, ps: Long? = null, rm: Long? = null): ChangeRecordsEndTransaction.TransactionResult =
        ChangeRecordsEndTransaction(tt, ps, rm, null, end, now).also { it.database = database }.run()

    @Test
    fun `a longer scene moves every record's end later`() = runTest {
        val tt = temporaryTarget(id = 1, duration = 60_000L)
        val ps = profileSwitch(id = 2, duration = 60_000L)
        val rm = runningMode(id = 3, duration = 60_000L)
        whenever(temporaryTargetDao.findById(1)).thenReturn(tt)
        whenever(profileSwitchDao.findById(2)).thenReturn(ps)
        whenever(runningModeDao.findById(3)).thenReturn(rm)

        val result = run(end = 121_000L, tt = 1, ps = 2, rm = 3)

        assertThat(listOf(tt.end, ps.end, rm.end)).containsExactly(121_000L, 121_000L, 121_000L)
        assertThat(result.temporaryTargets).containsExactly(tt)
        assertThat(result.profileSwitches).containsExactly(ps)
        assertThat(result.runningModes).containsExactly(rm)
        verify(profileSwitchDao).updateExistingEntry(ps)
    }

    @Test
    fun `a shorter scene moves it earlier`() = runTest {
        val ps = profileSwitch(id = 2, duration = 60_000L)
        whenever(profileSwitchDao.findById(2)).thenReturn(ps)

        run(end = 41_000L, ps = 2)

        assertThat(ps.end).isEqualTo(41_000L)
    }

    /** A scene without an end keeps none: 0 for a profile switch, the largest number for a temp target */
    @Test
    fun `a record without an end stays without one`() = runTest {
        val tt = temporaryTarget(id = 1, duration = Long.MAX_VALUE)
        val ps = profileSwitch(id = 2, duration = 0L)
        whenever(temporaryTargetDao.findById(1)).thenReturn(tt)
        whenever(profileSwitchDao.findById(2)).thenReturn(ps)

        val result = run(end = 121_000L, tt = 1, ps = 2)

        assertThat(result.temporaryTargets).isEmpty()
        assertThat(result.profileSwitches).isEmpty()
        verify(profileSwitchDao, never()).updateExistingEntry(any())
    }

    @Test
    fun `a record that is over or not valid is left alone`() = runTest {
        val over = profileSwitch(id = 2, duration = 10_000L)
        val invalid = runningMode(id = 3, duration = 60_000L, isValid = false)
        whenever(profileSwitchDao.findById(2)).thenReturn(over)
        whenever(runningModeDao.findById(3)).thenReturn(invalid)

        val result = run(end = 121_000L, ps = 2, rm = 3)

        assertThat(result.profileSwitches).isEmpty()
        assertThat(result.runningModes).isEmpty()
        assertThat(over.end).isEqualTo(start + 10_000L)
    }

    @Test
    fun `an end before the start changes nothing`() = runTest {
        val tt = temporaryTarget(id = 1, duration = 60_000L)
        whenever(temporaryTargetDao.findById(1)).thenReturn(tt)

        val result = run(end = start, tt = 1)

        assertThat(result.temporaryTargets).isEmpty()
    }

    private fun temporaryTarget(id: Long, duration: Long) = TemporaryTarget(
        timestamp = start, duration = duration, reason = TemporaryTarget.Reason.ACTIVITY, lowTarget = 140.0, highTarget = 140.0,
        interfaceIDs_backing = InterfaceIDs()
    ).also { it.id = id }

    private fun profileSwitch(id: Long, duration: Long) = ProfileSwitch(
        timestamp = start, basalBlocks = emptyList(), isfBlocks = emptyList(), icBlocks = emptyList(), targetBlocks = emptyList(),
        glucoseUnit = GlucoseUnit.MGDL, profileName = "Test", timeshift = 0, percentage = 80, duration = duration,
        interfaceIDs_backing = InterfaceIDs(), insulinConfiguration = InsulinConfiguration("some", 600_000L, 60_000L, 1.0)
    ).also { it.id = id }

    private fun runningMode(id: Long, duration: Long, isValid: Boolean = true) = RunningMode(
        timestamp = start, mode = RunningMode.Mode.OPEN_LOOP, duration = duration, interfaceIDs_backing = InterfaceIDs(), isValid = isValid
    ).also { it.id = id }
}
