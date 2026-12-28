package app.aaps.pump.omnipod.dash.history

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandConfirmationDenied
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandConfirmationFromState
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandConfirmationSuccess
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandSendingFailure
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandSendingNotConfirmed
import app.aaps.pump.omnipod.common.bledriver.pod.state.NoActiveCommand
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.BasalValuesRecord
import app.aaps.pump.omnipod.common.history.data.BolusRecord
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult
import app.aaps.pump.omnipod.common.history.data.TempBasalRecord
import app.aaps.pump.omnipod.dash.history.database.DashBolusRecord
import app.aaps.pump.omnipod.dash.history.database.HistoryRecordDao
import app.aaps.pump.omnipod.dash.history.database.HistoryRecordEntity
import app.aaps.pump.omnipod.dash.history.mapper.HistoryMapper
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.stub
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import kotlin.test.assertFailsWith

/**
 * What the history of the Dash driver writes to its database: the id of a new record, the checks before it is saved,
 * and what the state of the pod writes after a command. The database is a mock that writes down its calls in order.
 */
class DashHistoryTest {

    private val dao: HistoryRecordDao = mock()
    private val podState: OmnipodDashPodStateManager = mock()
    private val calls = mutableListOf<String>()
    private val saved = mutableListOf<HistoryRecordEntity>()
    private lateinit var sut: DashHistory

    @BeforeEach
    fun setUp() {
        dao.stub {
            on { save(any()) } doAnswer { invocation ->
                saved += invocation.getArgument<HistoryRecordEntity>(0)
                SAVED_ID
            }
            on { setTotalAmountDelivered(any(), anyOrNull()) } doAnswer { invocation ->
                calls += "total ${invocation.arguments[0]} ${invocation.arguments[1]}"
            }
            on { setInitialResult(any(), any()) } doAnswer { invocation ->
                calls += "initial ${invocation.arguments[0]} ${invocation.arguments[1]}"
            }
            on { markResolved(any(), any(), any()) } doAnswer { invocation ->
                calls += "resolved ${invocation.arguments[0]} ${invocation.arguments[1]}"
            }
        }
        sut = DashHistory(dao, HistoryMapper(), mock<AAPSLogger>())
    }

    private fun create(
        commandType: OmnipodCommandType,
        tempBasalRecord: TempBasalRecord? = null,
        bolusRecord: BolusRecord? = null
    ): Long = runBlocking { sut.createRecord(commandType, date = DATE, tempBasalRecord = tempBasalRecord, bolusRecord = bolusRecord) }

    private fun givenFirst(entity: HistoryRecordEntity?) {
        dao.stub { on { first() } doReturn entity }
    }

    private fun updateFromState() = runBlocking { sut.updateFromState(podState) }

    @Test
    fun `the first record of an empty history takes the time as its id`() {
        givenFirst(null)
        val before = System.currentTimeMillis()

        assertThat(create(OmnipodCommandType.GET_POD_STATUS)).isEqualTo(SAVED_ID)

        val after = System.currentTimeMillis()
        assertThat(saved.single().id).isIn(Range.closed(before, after))
    }

    @Test
    fun `a later record gets its id from the database`() {
        givenFirst(entity(1))

        create(OmnipodCommandType.GET_POD_STATUS)

        assertThat(saved.single().id).isEqualTo(0)
    }

    @Test
    fun `a record keeps what it was given`() {
        givenFirst(entity(1))
        val basal = BasalValuesRecord(listOf(Profile.ProfileValue(0, 1.0)))

        runBlocking {
            sut.createRecord(
                OmnipodCommandType.SET_BOLUS,
                date = DATE,
                initialResult = InitialResult.SENT,
                bolusRecord = BolusRecord(1.5, BolusType.SMB),
                basalProfileRecord = basal,
                totalAmountDeliveredRecord = 1.25,
                resolveResult = ResolvedResult.SUCCESS,
                resolvedAt = DATE + 1
            )
        }

        val record = saved.single()
        assertThat(record.date).isEqualTo(DATE)
        assertThat(record.commandType).isEqualTo(OmnipodCommandType.SET_BOLUS)
        assertThat(record.initialResult).isEqualTo(InitialResult.SENT)
        assertThat(record.bolusRecord).isEqualTo(DashBolusRecord(1.5, BolusType.SMB))
        assertThat(record.tempBasalRecord).isNull()
        assertThat(record.basalProfileRecord).isEqualTo(basal)
        assertThat(record.totalAmountDelivered).isEqualTo(1.25)
        assertThat(record.resolvedResult).isEqualTo(ResolvedResult.SUCCESS)
        assertThat(record.resolvedAt).isEqualTo(DATE + 1)
    }

    @Test
    fun `a bolus without its amount is not saved`() {
        givenFirst(entity(1))

        assertFailsWith<IllegalArgumentException> { create(OmnipodCommandType.SET_BOLUS) }

        verifyBlocking(dao, never()) { save(any()) }
    }

    @Test
    fun `a temp basal without its rate is not saved`() {
        givenFirst(entity(1))

        assertFailsWith<IllegalArgumentException> { create(OmnipodCommandType.SET_TEMPORARY_BASAL) }

        verifyBlocking(dao, never()) { save(any()) }
    }

    @Test
    fun `a temp basal with its rate is saved`() {
        givenFirst(entity(1))

        create(OmnipodCommandType.SET_TEMPORARY_BASAL, tempBasalRecord = TempBasalRecord(30, 1.2))

        assertThat(saved.single().tempBasalRecord).isEqualTo(TempBasalRecord(30, 1.2))
    }

    @Test
    fun `the records since a time come from the database in its order`() {
        dao.stub { on { allSince(DATE) } doReturn listOf(entity(2), entity(1)) }

        val records = runBlocking { sut.getRecordsAfter(DATE) }

        assertThat(records.map { it.id }).containsExactly(2L, 1L).inOrder()
    }

    @Test
    fun `without an active command the state writes nothing`() {
        whenever(podState.activeCommand).thenReturn(null)

        updateFromState()

        assertThat(calls).isEmpty()
    }

    @Test
    fun `a command that could not be sent is written as such`() {
        givenState(CommandSendingFailure, pulsesDelivered = 20)

        updateFromState()

        assertThat(calls).containsExactly("total 7 1.0", "initial 7 FAILURE_SENDING").inOrder()
    }

    @Test
    fun `a command that may have been sent is written as sent`() {
        givenState(CommandSendingNotConfirmed, pulsesDelivered = null)

        updateFromState()

        assertThat(calls).containsExactly("total 7 null", "initial 7 SENT").inOrder()
    }

    @Test
    fun `a command that the pod did not take is resolved as failed`() {
        givenState(CommandConfirmationDenied, pulsesDelivered = 0)

        updateFromState()

        assertThat(calls).containsExactly("total 7 0.0", "resolved 7 FAILURE").inOrder()
    }

    @Test
    fun `a command that the pod took is written as sent and then resolved as done`() {
        givenState(CommandConfirmationSuccess, pulsesDelivered = 3)

        updateFromState()

        assertThat(calls).containsExactly("total 7 0.15000000000000002", "initial 7 SENT", "resolved 7 SUCCESS").inOrder()
    }

    @Test
    fun `with no command to confirm only the amount is written`() {
        givenState(NoActiveCommand, pulsesDelivered = 1)

        updateFromState()

        assertThat(calls).containsExactly("total 7 0.05")
    }

    private fun givenState(confirmation: CommandConfirmationFromState, pulsesDelivered: Short?) {
        whenever(podState.activeCommand).thenReturn(
            OmnipodDashPodStateManager.ActiveCommand(
                sequence = 1, createdRealtime = 0, historyId = HISTORY_ID, basalProgram = null, tempBasal = null, requestedBolus = null
            )
        )
        whenever(podState.pulsesDelivered).thenReturn(pulsesDelivered)
        whenever(podState.getCommandConfirmationFromState()).thenReturn(confirmation)
    }

    private fun entity(id: Long) = HistoryRecordEntity(
        id = id, createdAt = DATE, date = DATE, commandType = OmnipodCommandType.GET_POD_STATUS, initialResult = InitialResult.SENT,
        tempBasalRecord = null, bolusRecord = null, basalProfileRecord = null, totalAmountDelivered = null, resolvedResult = null,
        resolvedAt = null
    )

    private companion object {

        const val DATE = 1_800_000_000_000L
        const val SAVED_ID = 42L
        const val HISTORY_ID = 7L
    }
}
