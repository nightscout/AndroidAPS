package app.aaps.pump.tandem.common.comm.history

import android.content.Context
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.TE
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.pump.PumpSync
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

    private fun process(vararg logs: HistoryLog) = sut.postProcessHistory(logs.toMutableList())

    private fun timeOf(pumpTimeSec: Long): Long = Dates.fromJan12008EpochSecondsToDate(pumpTimeSec).toEpochMilli()

    private fun tbrDbId(fullId: Long) = TandemPumpUtil.TBR_PREFIX + fullId
    private fun bolusDbId(fullId: Long) = TandemPumpUtil.BOLUS_PREFIX + fullId

    private fun tbrStart(seq: Long, tempRateId: Int, percent: Float = 150f, durationMs: Float = 30 * 60_000f, time: Long = START_TIME) =
        TempRateActivatedHistoryLog(time, seq, percent, durationMs, 2, tempRateId)

    private fun tbrEnd(seq: Long, tempRateId: Int, timeLeftMs: Long, time: Long = START_TIME + 600) =
        TempRateCompletedHistoryLog(time, seq, 8, tempRateId, timeLeftMs)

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
            tbrEnd(seq = 20, tempRateId = 8, timeLeftMs = 5 * 60_000L)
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

        process(tbrEnd(seq = 11, tempRateId = 9, timeLeftMs = 15 * 60_000L))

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

    // Other records

    @Test
    fun `suspend and resume records are not sent to PumpSync yet`() {
        process(
            PumpingSuspendedHistoryLog(START_TIME, 30, 0, 0, 1, 0),
            PumpingResumedHistoryLog(START_TIME + 600, 31, 0, 0)
        )

        verifyNoInteractions(pumpSync)
    }

    @Test
    fun `records of other types are ignored`() {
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
