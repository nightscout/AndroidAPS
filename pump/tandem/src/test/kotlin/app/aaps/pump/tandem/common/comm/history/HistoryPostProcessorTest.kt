package app.aaps.pump.tandem.common.comm.history

import android.content.Context
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.TE
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.PumpSync.TemporaryBasalType.PUMP_SUSPEND
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.tandem.common.database.data.DbDataHandler
import app.aaps.pump.tandem.common.database.data.entity.TandemHistoryRecordEntity
import app.aaps.pump.tandem.common.database.data.entity.TandemSiteChangeEntity
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.keys.TandemStringNonPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.response.historyLog.AlarmActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.CannulaFilledHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.CartridgeFilledHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.PumpingResumedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.PumpingSuspendedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.TempRateActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.TempRateCompletedHistoryLog
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.isNull
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness

/**
 * Tests for [HistoryPostProcessor]: what it sends to [PumpSync] for the history records of the pump.
 *
 * [TandemPumpUtil] is real, so the pump ids go through `PumpIdRounds` the same way as in the driver.
 * The stored state of `PumpIdRounds` is kept in [idRoundsStore].
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class HistoryPostProcessorTest {

    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var dbDataHandler: DbDataHandler
    @Mock lateinit var context: Context
    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var notificationManager: NotificationManager

    private val aapsLogger = AAPSLoggerTest()
    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var tandemPumpUtil: TandemPumpUtil
    private lateinit var sut: HistoryPostProcessor

    private var idRoundsStore = ""

    @BeforeEach
    fun setUp() {
        idRoundsStore = ""
        whenever(preferences.get(TandemStringNonPreferenceKey.PumpIdRounds)).thenAnswer { idRoundsStore }
        doAnswer { idRoundsStore = it.getArgument(1); null }
            .whenever(preferences).put(eq(TandemStringNonPreferenceKey.PumpIdRounds), any<String>())

        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        pumpStatus.serialNumber = SERIAL

        tandemPumpUtil = TandemPumpUtil(aapsLogger, rxBus, context, rh, notificationManager, pumpSync, preferences, pumpStatus)

        sut = HistoryPostProcessor(pumpStatus, aapsLogger, pumpSync, persistenceLayer, dbDataHandler, tandemPumpUtil)
        sut.setupHistoryPostProcessor(debugHistory = true)
    }

    private suspend fun process(vararg logs: HistoryLog) = sut.postProcessHistory(logs.toMutableList())

    private fun timeOf(pumpTimeSec: Long): Long = Dates.fromJan12008EpochSecondsToDate(pumpTimeSec).toEpochMilli()

    private fun tbrDbId(fullId: Long) = TandemPumpUtil.TBR_PREFIX + fullId
    private fun bolusDbId(fullId: Long) = TandemPumpUtil.BOLUS_PREFIX + fullId

    private fun tbrStart(seq: Long, tempRateId: Int, percent: Float = 150f, durationMs: Float = 30 * 60_000f, time: Long = START_TIME) =
        TempRateActivatedHistoryLog(time, seq, percent, durationMs, 2, tempRateId)

    private fun tbrEnd(seq: Long, tempRateId: Int, timeLeftMs: Long, time: Long = START_TIME + 600) =
        TempRateCompletedHistoryLog(time, seq, 8, tempRateId, timeLeftMs)

    private fun suspendDbId(seq: Long) = TandemPumpUtil.SUSPEND_PREFIX + seq

    private fun suspendLog(seq: Long, time: Long = START_TIME) = PumpingSuspendedHistoryLog(time, seq, 0, 0, 1, 0)

    private fun resumeLog(seq: Long, time: Long = START_TIME + 600) = PumpingResumedHistoryLog(time, seq, 0, 0)

    /** A record as the driver stored it in its own database in an earlier history read. */
    private fun storedEntity(log: HistoryLog, typeId: Int) = TandemHistoryRecordEntity(
        sequenceId = log.sequenceNum, pumpSerial = SERIAL.toInt(), typeId = typeId,
        pumpTime = log.pumpTimeSecInstant.toEpochMilli(), payload = log.cargo, createdAt = 0, updatedAt = 0
    )

    private fun bolus(seq: Long, bolusId: Int, insulin: Float, time: Long = START_TIME) =
        BolusCompletedHistoryLog(time, seq, 3, bolusId, 0f, insulin, insulin)

    // Bolus

    @Test
    fun `a completed bolus is sent to PumpSync with its time, amount and bolus id`(): Unit = runBlocking {
        process(bolus(seq = 100, bolusId = 12, insulin = 2.5f))

        verify(pumpSync).syncBolusWithPumpId(
            eq(timeOf(START_TIME)), argThat { cU == 2.5 }, isNull(), eq(bolusDbId(12)),
            eq(PumpType.TANDEM_MOBI_BT), eq(SERIAL.toString())
        )
        Unit
    }

    @Test
    fun `a bolus id that starts again after 65535 goes into the next round`(): Unit = runBlocking {
        process(bolus(seq = 100, bolusId = 65534, insulin = 1f))
        process(bolus(seq = 101, bolusId = 3, insulin = 1f))

        verify(pumpSync).syncBolusWithPumpId(any(), any(), isNull(), eq(bolusDbId(65534)), any(), any())
        verify(pumpSync).syncBolusWithPumpId(any(), any(), isNull(), eq(bolusDbId(65536 + 3)), any(), any())
        Unit
    }

    @Test
    fun `an old bolus read again from history keeps the id it had before the wrap`(): Unit = runBlocking {
        process(bolus(seq = 100, bolusId = 65534, insulin = 1f))
        process(bolus(seq = 101, bolusId = 3, insulin = 1f))
        // The same old record comes again, for example from a second history read
        process(bolus(seq = 100, bolusId = 65534, insulin = 1f))

        verify(pumpSync, times(2)).syncBolusWithPumpId(any(), any(), isNull(), eq(bolusDbId(65534)), any(), any())
        Unit
    }

    @Test
    fun `a bolus without a pump serial is stored with the raw id`(): Unit = runBlocking {
        pumpStatus.serialNumber = 0L

        process(bolus(seq = 100, bolusId = 44, insulin = 1f))

        verify(pumpSync).syncBolusWithPumpId(any(), any(), isNull(), eq(bolusDbId(44)), any(), eq("0"))
        assertThat(idRoundsStore).isEmpty()
    }

    // TBR

    @Test
    fun `a TBR with a start and no stop is sent with its full duration`(): Unit = runBlocking {
        process(tbrStart(seq = 10, tempRateId = 7, percent = 150f, durationMs = 30 * 60_000f))

        verify(pumpSync).syncTemporaryBasalWithPumpId(
            eq(timeOf(START_TIME)), argThat { cU == 150.0 }, eq(30 * 60_000L), eq(false), isNull(), eq(tbrDbId(7)),
            eq(PumpType.TANDEM_MOBI_BT), eq(SERIAL.toString())
        )
        Unit
    }

    @Test
    fun `a TBR stopped early is sent with the time it really ran`(): Unit = runBlocking {
        process(
            tbrStart(seq = 10, tempRateId = 7, durationMs = 30 * 60_000f),
            tbrEnd(seq = 11, tempRateId = 7, timeLeftMs = 20 * 60_000L)
        )

        verify(pumpSync).syncTemporaryBasalWithPumpId(
            eq(timeOf(START_TIME)), any(), eq(10 * 60_000L), eq(false), isNull(), eq(tbrDbId(7)), any(), any()
        )
        Unit
    }

    @Test
    fun `a TBR stopped early takes its length from the time left first`(): Unit = runBlocking {
        // The time left says 10 min ran; the pump times say 7 min 30 s
        process(
            tbrStart(seq = 10, tempRateId = 7, durationMs = 30 * 60_000f),
            tbrEnd(seq = 11, tempRateId = 7, timeLeftMs = 20 * 60_000L, time = START_TIME + 450)
        )

        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), eq(10 * 60_000L), eq(false), isNull(), eq(tbrDbId(7)), any(), any())
        Unit
    }

    @Test
    fun `a TBR stopped before its time left changed takes its length from the pump times`(): Unit = runBlocking {
        // The pump updates the time left about once a minute: a TBR stopped after 45 s still has all its time left
        process(
            tbrStart(seq = 10, tempRateId = 7, durationMs = 30 * 60_000f),
            tbrEnd(seq = 11, tempRateId = 7, timeLeftMs = 30 * 60_000L, time = START_TIME + 45)
        )

        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), eq(45_000L), eq(false), isNull(), eq(tbrDbId(7)), any(), any())
        Unit
    }

    @Test
    fun `a TBR stopped in the same pump second keeps its full duration and does not give 0`(): Unit = runBlocking {
        // AAPS refuses a temp basal of 0 ms (TB requires duration > 0), so 0 must never reach PumpSync
        process(
            tbrStart(seq = 10, tempRateId = 7, durationMs = 30 * 60_000f),
            tbrEnd(seq = 11, tempRateId = 7, timeLeftMs = 30 * 60_000L, time = START_TIME)
        )

        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), eq(30 * 60_000L), eq(false), isNull(), eq(tbrDbId(7)), any(), any())
        Unit
    }

    @Test
    fun `a TBR whose pump times go back keeps its full duration`(): Unit = runBlocking {
        // The pump clock was set back (time zone or summer time) between the start and the stop
        process(
            tbrStart(seq = 10, tempRateId = 7, durationMs = 30 * 60_000f),
            tbrEnd(seq = 11, tempRateId = 7, timeLeftMs = 30 * 60_000L, time = START_TIME - 3600)
        )

        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), eq(30 * 60_000L), eq(false), isNull(), eq(tbrDbId(7)), any(), any())
        Unit
    }

    @Test
    fun `a TBR that ran out is sent with its full duration`(): Unit = runBlocking {
        process(
            tbrStart(seq = 10, tempRateId = 7, durationMs = 30 * 60_000f),
            tbrEnd(seq = 11, tempRateId = 7, timeLeftMs = 0L)
        )

        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), eq(30 * 60_000L), eq(false), isNull(), eq(tbrDbId(7)), any(), any())
        Unit
    }

    @Test
    fun `records are put in sequence order before the start and stop of a TBR are matched`(): Unit = runBlocking {
        // The stop comes first in the collection, but has the higher sequence number
        process(
            tbrEnd(seq = 11, tempRateId = 7, timeLeftMs = 20 * 60_000L),
            tbrStart(seq = 10, tempRateId = 7, durationMs = 30 * 60_000f)
        )

        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), eq(10 * 60_000L), any(), isNull(), eq(tbrDbId(7)), any(), any())
        verify(dbDataHandler, never()).getTbrStartRecord(any())
        Unit
    }

    @Test
    fun `each TBR in one history read is sent once`(): Unit = runBlocking {
        process(
            tbrStart(seq = 10, tempRateId = 7),
            tbrEnd(seq = 11, tempRateId = 7, timeLeftMs = 0L),
            tbrStart(seq = 12, tempRateId = 8, percent = 50f),
            // missing records between 12 and 20 are only logged
            tbrEnd(seq = 20, tempRateId = 8, timeLeftMs = 5 * 60_000L, time = START_TIME + 25 * 60)
        )

        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), argThat { cU == 150.0 }, any(), any(), isNull(), eq(tbrDbId(7)), any(), any())
        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), argThat { cU == 50.0 }, eq(25 * 60_000L), any(), isNull(), eq(tbrDbId(8)), any(), any())
        verify(pumpSync, times(2)).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())
        Unit
    }

    @Test
    fun `a TBR stop whose start is only in the database uses the stored start`(): Unit = runBlocking {
        val start = tbrStart(seq = 10, tempRateId = 9, percent = 120f, durationMs = 60 * 60_000f)
        val stored = TandemHistoryRecordEntity(
            sequenceId = 10, pumpSerial = SERIAL.toInt(), typeId = 2, pumpTime = timeOf(START_TIME),
            payload = start.cargo, entitySubId = 9, createdAt = 0, updatedAt = 0
        )
        whenever(dbDataHandler.getTbrStartRecord(9)).thenReturn(stored)

        process(tbrEnd(seq = 11, tempRateId = 9, timeLeftMs = 15 * 60_000L, time = START_TIME + 45 * 60))

        verify(pumpSync).syncTemporaryBasalWithPumpId(
            eq(timeOf(START_TIME)), argThat { cU == 120.0 }, eq(45 * 60_000L), eq(false), isNull(), eq(tbrDbId(9)), any(), any()
        )
        Unit
    }

    @Test
    fun `a TBR stop with no start in the history or the database is skipped`(): Unit = runBlocking {
        whenever(dbDataHandler.getTbrStartRecord(9)).thenReturn(null)

        process(tbrEnd(seq = 11, tempRateId = 9, timeLeftMs = 15 * 60_000L))

        verify(dbDataHandler).getTbrStartRecord(9)
        verify(pumpSync, never()).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())
        Unit
    }

    @Test
    fun `a TBR already stored by the driver gets the same database id from the history`(): Unit = runBlocking {
        // The driver stores the TBR when it starts it (the answer may be lost, or the TBR may be read again)
        val driverId = tandemPumpUtil.getPrefixedIdForDb(pumpEventId = 7, isBolus = false)

        process(tbrStart(seq = 10, tempRateId = 7), tbrEnd(seq = 11, tempRateId = 7, timeLeftMs = 0))

        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), isNull(), eq(driverId), any(), any())
        Unit
    }

    @Test
    fun `a TBR id after the wrap of the driver id stays in the same round`(): Unit = runBlocking {
        // The driver has seen TBR 3 after 65535 (round 1); the history then brings the stop of TBR 65530 (round 0)
        tandemPumpUtil.getPrefixedIdForDb(pumpEventId = 65530, isBolus = false)
        val driverId = tandemPumpUtil.getPrefixedIdForDb(pumpEventId = 3, isBolus = false)
        assertThat(driverId).isEqualTo(tbrDbId(65536 + 3))

        process(tbrStart(seq = 10, tempRateId = 65530), tbrStart(seq = 12, tempRateId = 3))

        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), isNull(), eq(tbrDbId(65530)), any(), any())
        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), isNull(), eq(driverId), any(), any())
        Unit
    }

    // Therapy events

    @Test
    fun `a cartridge fill is stored as an insulin change`(): Unit = runBlocking {
        process(CartridgeFilledHistoryLog(START_TIME, 55, 200, 201.5f))

        verify(pumpSync).insertTherapyEventIfNewWithTimestamp(
            eq(timeOf(START_TIME)), eq(TE.Type.INSULIN_CHANGE), isNull(), eq(55L), eq(PumpType.TANDEM_MOBI_BT), eq(SERIAL.toString())
        )
        Unit
    }

    @Test
    fun `a cannula fill with no site change is stored as a cannula change`(): Unit = runBlocking {
        whenever(dbDataHandler.getUnassignedSiteChanges()).thenReturn(emptyList())

        process(CannulaFilledHistoryLog(START_TIME, 56, 0.3f, 0))

        verify(pumpSync).insertTherapyEventIfNewWithTimestamp(
            eq(timeOf(START_TIME)), eq(TE.Type.CANNULA_CHANGE), isNull(), eq(56L), eq(PumpType.TANDEM_MOBI_BT), eq(SERIAL.toString())
        )
        verify(persistenceLayer, never()).insertOrUpdateTherapyEvent(any())
        verify(dbDataHandler, never()).updateSiteChangeWithStoredTrue(any())
        Unit
    }

    @Test
    fun `a cannula fill with a site change near in time adds the site to the therapy event`(): Unit = runBlocking {
        val time = timeOf(START_TIME)
        val siteChange = TandemSiteChangeEntity(
            id = 4, pumpSerial = SERIAL, dateTime = time - 20_000L,
            siteLocation = TE.Location.SIDE_LEFT_UPPER_ARM.name, siteArrow = TE.Arrow.UP.name
        )
        whenever(dbDataHandler.getUnassignedSiteChanges()).thenReturn(listOf(siteChange))
        val te = TE(timestamp = time, type = TE.Type.CANNULA_CHANGE, glucoseUnit = GlucoseUnit.MGDL)
        whenever(persistenceLayer.getTherapyEventDataFromTime(time, TE.Type.CANNULA_CHANGE, true)).thenReturn(listOf(te))

        process(CannulaFilledHistoryLog(START_TIME, 56, 0.3f, 0))

        val captor = argumentCaptor<TE>()
        verify(persistenceLayer).insertOrUpdateTherapyEvent(captor.capture())
        assertThat(captor.firstValue.location).isEqualTo(TE.Location.SIDE_LEFT_UPPER_ARM)
        assertThat(captor.firstValue.arrow).isEqualTo(TE.Arrow.UP)
        assertThat(captor.firstValue.timestamp).isEqualTo(time)
        verify(dbDataHandler).updateSiteChangeWithStoredTrue(siteChange)
    }

    @Test
    fun `a site change with names that are not known is used without location and arrow`(): Unit = runBlocking {
        val time = timeOf(START_TIME)
        val siteChange = TandemSiteChangeEntity(id = 5, pumpSerial = SERIAL, dateTime = time, siteLocation = "NOT_A_PLACE", siteArrow = null)
        whenever(dbDataHandler.getUnassignedSiteChanges()).thenReturn(listOf(siteChange))
        val te = TE(timestamp = time, type = TE.Type.CANNULA_CHANGE, glucoseUnit = GlucoseUnit.MGDL)
        whenever(persistenceLayer.getTherapyEventDataFromTime(time, TE.Type.CANNULA_CHANGE, true)).thenReturn(listOf(te))

        process(CannulaFilledHistoryLog(START_TIME, 56, 0.3f, 0))

        val captor = argumentCaptor<TE>()
        verify(persistenceLayer).insertOrUpdateTherapyEvent(captor.capture())
        assertThat(captor.firstValue.location).isNull()
        assertThat(captor.firstValue.arrow).isNull()
        verify(dbDataHandler).updateSiteChangeWithStoredTrue(siteChange)
    }

    @Test
    fun `a cannula fill with a site change but no therapy event found does not stop the other records`(): Unit = runBlocking {
        val time = timeOf(START_TIME)
        val siteChange = TandemSiteChangeEntity(id = 4, pumpSerial = SERIAL, dateTime = time, siteLocation = TE.Location.SIDE_LEFT_UPPER_ARM.name)
        whenever(dbDataHandler.getUnassignedSiteChanges()).thenReturn(listOf(siteChange))
        whenever(persistenceLayer.getTherapyEventDataFromTime(time, TE.Type.CANNULA_CHANGE, true)).thenReturn(emptyList())

        process(CannulaFilledHistoryLog(START_TIME, 56, 0.3f, 0), bolus(seq = 57, bolusId = 1, insulin = 1f))

        verify(pumpSync).syncBolusWithPumpId(any(), any(), isNull(), eq(bolusDbId(1)), any(), any())
        Unit
    }

    @Test
    fun `the nearest site change within 30 seconds is chosen`() {
        val near = TandemSiteChangeEntity(id = 1, pumpSerial = SERIAL, dateTime = 1_000_000L + 25_000L)
        val nearer = TandemSiteChangeEntity(id = 2, pumpSerial = SERIAL, dateTime = 1_000_000L - 5_000L)
        val far = TandemSiteChangeEntity(id = 3, pumpSerial = SERIAL, dateTime = 1_000_000L + 31_000L)

        assertThat(sut.findSiteChangeNearestToHistory(1_000_000L, listOf(near, far, nearer))).isEqualTo(nearer)
        assertThat(sut.findSiteChangeNearestToHistory(1_000_000L, listOf(far))).isNull()
        assertThat(sut.findSiteChangeNearestToHistory(1_000_000L, emptyList())).isNull()
        assertThat(sut.findSiteChangeNearestToHistory(1_000_000L, null)).isNull()
    }

    // Suspend and resume

    @Test
    fun `a suspend and its resume in one read are one PUMP_SUSPEND record with the time between them`(): Unit = runBlocking {
        process(suspendLog(seq = 30), resumeLog(seq = 31, time = START_TIME + 600))

        verify(pumpSync).syncTemporaryBasalWithPumpId(
            eq(timeOf(START_TIME)), argThat { cU == 0.0 }, eq(600_000L), eq(true), eq(PUMP_SUSPEND), eq(suspendDbId(30)),
            eq(PumpType.TANDEM_MOBI_BT), eq(SERIAL.toString())
        )
        verify(dbDataHandler, never()).getPreviousSuspendResumeRecord(any())
        Unit
    }

    @Test
    fun `a suspend whose resume has an earlier pump time is stored for 1 minute`(): Unit = runBlocking {
        // The pump clock was set back between the suspend and the resume
        process(suspendLog(seq = 30), resumeLog(seq = 31, time = START_TIME - 3600))

        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), eq(60_000L), eq(true), eq(PUMP_SUSPEND), eq(suspendDbId(30)), any(), any())
        Unit
    }

    @Test
    fun `a suspend and resume in the same pump second are stored for 1 minute, not 0`(): Unit = runBlocking {
        process(suspendLog(seq = 30), resumeLog(seq = 31, time = START_TIME))

        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), eq(60_000L), eq(true), eq(PUMP_SUSPEND), eq(suspendDbId(30)), any(), any())
        Unit
    }

    @Test
    fun `a suspend with no resume yet is stored for 80 hours`(): Unit = runBlocking {
        process(suspendLog(seq = 30))

        verify(pumpSync).syncTemporaryBasalWithPumpId(
            eq(timeOf(START_TIME)), argThat { cU == 0.0 }, eq(T.hours(80).msecs()), eq(true), eq(PUMP_SUSPEND), eq(suspendDbId(30)), any(), any()
        )
        Unit
    }

    @Test
    fun `a resume whose suspend is only in the database ends that suspend record`(): Unit = runBlocking {
        // The suspend came in an earlier read and was stored for 80 hours; the same id now gets the real length
        whenever(dbDataHandler.getPreviousSuspendResumeRecord(31)).thenReturn(storedEntity(suspendLog(seq = 30), DbDataHandler.PUMPING_SUSPENDED_TYPE_ID))

        process(resumeLog(seq = 31, time = START_TIME + 900))

        verify(pumpSync).syncTemporaryBasalWithPumpId(
            eq(timeOf(START_TIME)), argThat { cU == 0.0 }, eq(900_000L), eq(true), eq(PUMP_SUSPEND), eq(suspendDbId(30)), any(), any()
        )
        Unit
    }

    @Test
    fun `a resume whose previous record in the database is a resume is skipped`(): Unit = runBlocking {
        whenever(dbDataHandler.getPreviousSuspendResumeRecord(41))
            .thenReturn(storedEntity(resumeLog(seq = 31), DbDataHandler.PUMPING_RESUMED_TYPE_ID))

        process(resumeLog(seq = 41, time = START_TIME + 900))

        verify(pumpSync, never()).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())
        Unit
    }

    @Test
    fun `a resume with no suspend in the history or the database is skipped`(): Unit = runBlocking {
        whenever(dbDataHandler.getPreviousSuspendResumeRecord(31)).thenReturn(null)

        process(resumeLog(seq = 31))

        verify(dbDataHandler).getPreviousSuspendResumeRecord(31)
        verify(pumpSync, never()).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())
        Unit
    }

    @Test
    fun `a resume with no suspend found is not paired with a later suspend`(): Unit = runBlocking {
        // First read after pairing: the suspend of resume 31 is older than the read, and a new suspend 40 still runs
        whenever(dbDataHandler.getPreviousSuspendResumeRecord(31)).thenReturn(null)

        process(resumeLog(seq = 31, time = START_TIME + 600), suspendLog(seq = 40, time = START_TIME + 3600))

        verify(pumpSync).syncTemporaryBasalWithPumpId(
            eq(timeOf(START_TIME + 3600)), any(), eq(T.hours(80).msecs()), eq(true), eq(PUMP_SUSPEND), eq(suspendDbId(40)), any(), any()
        )
        verify(pumpSync, times(1)).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())
        Unit
    }

    @Test
    fun `two suspends in one read are two records, and the last one with no resume is open`(): Unit = runBlocking {
        process(
            resumeLog(seq = 31, time = START_TIME + 600),
            suspendLog(seq = 30),
            suspendLog(seq = 40, time = START_TIME + 3600),
            resumeLog(seq = 41, time = START_TIME + 4200),
            suspendLog(seq = 50, time = START_TIME + 7200)
        )

        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), eq(600_000L), any(), eq(PUMP_SUSPEND), eq(suspendDbId(30)), any(), any())
        verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), eq(600_000L), any(), eq(PUMP_SUSPEND), eq(suspendDbId(40)), any(), any())
        verify(pumpSync).syncTemporaryBasalWithPumpId(
            eq(timeOf(START_TIME + 7200)), any(), eq(T.hours(80).msecs()), any(), eq(PUMP_SUSPEND), eq(suspendDbId(50)), any(), any()
        )
        verify(pumpSync, times(3)).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())
        Unit
    }

    @Test
    fun `the TBRs of a read are sent before its suspends`(): Unit = runBlocking {
        process(suspendLog(seq = 30, time = START_TIME + 60), tbrStart(seq = 10, tempRateId = 7))

        val order = inOrder(pumpSync)
        order.verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), isNull(), eq(tbrDbId(7)), any(), any())
        order.verify(pumpSync).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), eq(PUMP_SUSPEND), eq(suspendDbId(30)), any(), any())
        Unit
    }

    // Other records

    @Test
    fun `records of other types are ignored`(): Unit = runBlocking {
        process(AlarmActivatedHistoryLog(START_TIME, 40, 1))

        verifyNoInteractions(pumpSync)
        verifyNoInteractions(persistenceLayer)
    }

    @Test
    fun `the debug json shows the pump time as a date and leaves out the raw bytes`() {
        val json = sut.toDebugJson(tbrStart(seq = 10, tempRateId = 7))

        assertThat(json.get("_class").asString).isEqualTo("TempRateActivatedHistoryLog")
        assertThat(json.has("cargo")).isFalse()
        assertThat(json.get("pumpTimeSec").asString).matches("\\d{2}\\.\\d{2}\\.\\d{4} \\d{2}:\\d{2}:\\d{2}")
        assertThat(json.get("tempRateId").asInt).isEqualTo(7)
    }

    @Test
    fun `the debug json keeps a pump time that is not set`() {
        // A history log made with no values has pumpTimeSec -1
        val json = sut.toDebugJson(TempRateActivatedHistoryLog())

        assertThat(json.get("pumpTimeSec").asLong).isEqualTo(-1L)
    }

    companion object {

        private const val SERIAL = 1234567L

        /** Pump time in seconds since 1 January 2008 (some day in 2026). */
        private const val START_TIME = 590_000_000L
    }
}
