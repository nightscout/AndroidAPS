package app.aaps.pump.tandem.common.database.data

import android.content.Context
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.common.defs.PumpHistoryEntryGroup
import app.aaps.pump.common.driver.history.PumpHistoryPeriod
import app.aaps.pump.tandem.common.comm.qe.QualifyingEventHandler
import app.aaps.pump.tandem.common.data.defs.QualifyingEventsRange
import app.aaps.pump.tandem.common.database.TandemPumpDatabase
import app.aaps.pump.tandem.common.database.cleanup.PumpDbCleanupTest
import app.aaps.pump.tandem.common.database.dao.TandemCleanupDao
import app.aaps.pump.tandem.common.database.dao.TandemHistoryRecordDao
import app.aaps.pump.tandem.common.database.dao.TandemQualifyingEventsDao
import app.aaps.pump.tandem.common.database.dao.TandemSiteChangeDao
import app.aaps.pump.tandem.common.database.data.defs.DatabaseQueryParameters
import app.aaps.pump.tandem.common.database.data.entity.TandemHistoryRecordEntity
import app.aaps.pump.tandem.common.database.data.entity.TandemQualifyingEventEntity
import app.aaps.pump.tandem.common.database.data.entity.TandemSiteChangeEntity
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.CarbEnteredHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.PumpingResumedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.PumpingSuspendedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.TempRateActivatedHistoryLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness
import java.util.GregorianCalendar

/**
 * Tests for [DbDataHandler]: what it writes to and reads from the DAOs of the Tandem database.
 *
 * The database and the DAOs are mocks. The converter is real, so the history entities are the
 * same as the driver makes them. The scope is unconfined, so a write runs at once.
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DbDataHandlerTest {

    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var context: Context
    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var database: TandemPumpDatabase
    @Mock lateinit var historyDao: TandemHistoryRecordDao
    @Mock lateinit var qeDao: TandemQualifyingEventsDao
    @Mock lateinit var siteChangeDao: TandemSiteChangeDao
    @Mock lateinit var cleanupDao: TandemCleanupDao
    @Mock lateinit var qualifyingEventHandler: QualifyingEventHandler

    private val aapsLogger = AAPSLoggerTest()
    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var converter: TandemHistoryConverter
    private lateinit var sut: DbDataHandler

    @BeforeEach
    fun setUp() {
        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        pumpStatus.serialNumber = SERIAL
        val tandemPumpUtil = TandemPumpUtil(aapsLogger, rxBus, context, rh, pumpSync, preferences, pumpStatus)
        converter = TandemHistoryConverter(pumpStatus, aapsLogger, preferences, tandemPumpUtil)

        whenever(database.historyRecordDao()).thenReturn(historyDao)
        whenever(database.qualifyingEventsDao()).thenReturn(qeDao)
        whenever(database.siteChangeDao()).thenReturn(siteChangeDao)
        whenever(database.cleanupDao()).thenReturn(cleanupDao)

        sut = DbDataHandler(converter, database, rxBus, aapsLogger, pumpStatus, CoroutineScope(Dispatchers.Unconfined), preferences, qualifyingEventHandler)
    }

    private fun entityOf(log: HistoryLog): TandemHistoryRecordEntity = converter.getTandemHistoryRecordEntity(log)

    private fun qeEntity(name: String) = TandemQualifyingEventEntity(pumpSerial = SERIAL.toInt(), dateTime = 1000L, name = name)

    private fun siteChange(id: Long) = TandemSiteChangeEntity(id = id, pumpSerial = SERIAL, dateTime = 5000L)

    // Writes

    @Test
    fun `history logs are converted to entities and saved in one call`(): Unit = runBlocking {
        val logs: MutableCollection<HistoryLog> = mutableListOf(
            TempRateActivatedHistoryLog(TIME, 100, 150f, 1_800_000f, 2, 9),
            BolusCompletedHistoryLog(TIME, 101, 3, 12, 0f, 1f, 1f)
        )

        sut.addHistoryLogs(logs, debugHistoryDownload = true)

        val captor = argumentCaptor<List<TandemHistoryRecordEntity>>()
        verify(historyDao).saveAll(captor.capture())
        val saved = captor.firstValue
        assertThat(saved.map { it.sequenceId }).containsExactly(100L, 101L).inOrder()
        assertThat(saved.map { it.pumpSerial }.toSet()).containsExactly(SERIAL.toInt())
        assertThat(saved.map { it.entitySubId }).containsExactly(9, 12).inOrder()
    }

    @Test
    fun `a failed history save does not throw`(): Unit = runBlocking {
        whenever(historyDao.saveAll(any())).thenThrow(IllegalStateException("disk full"))

        sut.addHistoryLogs(mutableListOf(CarbEnteredHistoryLog(TIME, 1, 30f)))

        verify(historyDao).saveAll(any())
    }

    @Test
    fun `qualifying events are saved as they are`(): Unit = runBlocking {
        val events = listOf(qeEntity("BOLUS_CHANGE"), qeEntity("BATTERY"))

        sut.addQualifyingEventRecords(events)

        verify(qeDao).saveAll(events)
    }

    @Test
    fun `a failed qualifying event save does not throw`(): Unit = runBlocking {
        whenever(qeDao.saveAll(any())).thenThrow(IllegalStateException("disk full"))

        sut.addQualifyingEventRecords(listOf(qeEntity("BG")))

        verify(qeDao).saveAll(any())
    }

    @Test
    fun `a site change is saved`(): Unit = runBlocking {
        val record = siteChange(0)

        sut.addSiteChange(record)

        verify(siteChangeDao).save(record)
    }

    @Test
    fun `a failed site change save does not throw`(): Unit = runBlocking {
        whenever(siteChangeDao.save(any())).thenThrow(IllegalStateException("disk full"))

        sut.addSiteChange(siteChange(0))

        verify(siteChangeDao).save(any())
    }

    @Test
    fun `a site change is marked as stored by its id`(): Unit = runBlocking {

        sut.updateSiteChangeWithStoredTrue(siteChange(31))

        verify(siteChangeDao).updateSiteChangeWithStoredInEventTrue(31L)
    }

    @Test
    fun `a failed site change update does not throw`(): Unit = runBlocking {
        whenever(siteChangeDao.updateSiteChangeWithStoredInEventTrue(any())).thenThrow(IllegalStateException("locked"))

        sut.updateSiteChangeWithStoredTrue(siteChange(32))

        verify(siteChangeDao).updateSiteChangeWithStoredInEventTrue(32L)
    }

    // Reads

    @Test
    fun `unassigned site changes are read for the serial of the pump`(): Unit = runBlocking {
        val records = listOf(siteChange(1), siteChange(2))
        whenever(siteChangeDao.allNotStoredWithSerialBlocking(SERIAL)).thenReturn(records)

        assertThat(sut.getUnassignedSiteChanges()).isEqualTo(records)
    }

    @Test
    fun `the latest sequence ids are read with the limit and returned as a set`(): Unit = runBlocking {
        whenever(historyDao.getLatestSequenceIdsBlocking(SERIAL.toInt(), 50)).thenReturn(listOf(10L, 9L, 9L, 8L))

        assertThat(sut.getLatestHistorySequenceIds(50)).containsExactly(10L, 9L, 8L)
    }

    @Test
    fun `the max sequence id is read for the serial of the pump`(): Unit = runBlocking {
        whenever(historyDao.getMaxSequenceIdBlocking(SERIAL.toInt())).thenReturn(4321L)

        assertThat(sut.getMaxHistorySequenceId()).isEqualTo(4321L)
    }

    @Test
    fun `the max sequence id is null when there is no history`(): Unit = runBlocking {
        whenever(historyDao.getMaxSequenceIdBlocking(SERIAL.toInt())).thenReturn(null)

        assertThat(sut.getMaxHistorySequenceId()).isNull()
    }

    @Test
    fun `the TBR start record is the newest temp rate start with this id`(): Unit = runBlocking {
        val older = entityOf(TempRateActivatedHistoryLog(TIME, 100, 150f, 1_800_000f, 2, 9))
        val newer = entityOf(TempRateActivatedHistoryLog(TIME + 100, 900, 120f, 1_800_000f, 2, 9))
        whenever(historyDao.findHistoryRecordsBySubIdBlocking(SERIAL.toInt(), 9, listOf(DbDataHandler.TEMP_RATE_ACTIVATED_TYPE_ID)))
            .thenReturn(listOf(older, newer))

        assertThat(sut.getTbrStartRecord(9)).isEqualTo(newer)
    }

    @Test
    fun `the TBR start record is null when there is no temp rate start with this id`(): Unit = runBlocking {
        whenever(historyDao.findHistoryRecordsBySubIdBlocking(any(), any(), any())).thenReturn(emptyList())

        assertThat(sut.getTbrStartRecord(9)).isNull()
    }

    @Test
    fun `the temp rate type id is the pumpX2 type id of TempRateActivated`() {
        assertThat(DbDataHandler.TEMP_RATE_ACTIVATED_TYPE_ID).isEqualTo(TempRateActivatedHistoryLog().typeId())
    }

    @Test
    fun `the previous suspend or resume record is read before this sequence id for the serial of the pump`(): Unit = runBlocking {
        val suspend = entityOf(PumpingSuspendedHistoryLog(TIME, 50, 0, 0, 1, 0))
        whenever(
            historyDao.findPreviousHistoryRecordBlocking(
                SERIAL.toInt(), 60L, listOf(DbDataHandler.PUMPING_SUSPENDED_TYPE_ID, DbDataHandler.PUMPING_RESUMED_TYPE_ID)
            )
        ).thenReturn(suspend)

        assertThat(sut.getPreviousSuspendResumeRecord(60L)).isEqualTo(suspend)
    }

    @Test
    fun `the previous suspend or resume record is null when there is none`(): Unit = runBlocking {
        whenever(historyDao.findPreviousHistoryRecordBlocking(any(), any(), any())).thenReturn(null)

        assertThat(sut.getPreviousSuspendResumeRecord(60L)).isNull()
    }

    @Test
    fun `the suspend and resume type ids are the pumpX2 type ids`() {
        assertThat(DbDataHandler.PUMPING_SUSPENDED_TYPE_ID).isEqualTo(PumpingSuspendedHistoryLog().typeId())
        assertThat(DbDataHandler.PUMPING_RESUMED_TYPE_ID).isEqualTo(PumpingResumedHistoryLog().typeId())
    }

    // Qualifying events

    @Test
    fun `the last 15 items range reads the last 30 items and limits them to 15`(): Unit = runBlocking {
        whenever(preferences.get(TandemStringPreferenceKey.QualifyingEventsRangePref)).thenReturn(QualifyingEventsRange.LAST_15_ITEMS.name)
        val read = listOf(qeEntity("BG"), qeEntity("BOLUS_CHANGE"))
        val filtered = listOf(qeEntity("BOLUS_CHANGE"))
        whenever(qeDao.getLast30ItemsWithSerialBlocking(SERIAL.toInt())).thenReturn(read)
        whenever(qualifyingEventHandler.filterQualifyingEventsAndLimit(read, 15)).thenReturn(filtered)

        assertThat(sut.getCurrentQEItemsBlocking()).isEqualTo(filtered)
        verify(qeDao, never()).allSinceWithSerialBlocking(any(), any())
    }

    @Test
    fun `a time range reads the events since that time and does not limit them`(): Unit = runBlocking {
        val hoursOfRange = mapOf(
            QualifyingEventsRange.LAST_3_HOURS to 3,
            QualifyingEventsRange.LAST_6_HOURS to 6,
            QualifyingEventsRange.LAST_12_HOURS to 12,
            QualifyingEventsRange.LAST_24_HOURS to 24
        )
        val read = listOf(qeEntity("BG"))
        whenever(qeDao.allSinceWithSerialBlocking(any(), any())).thenReturn(read)
        whenever(qualifyingEventHandler.filterQualifyingEventsAndLimit(read, 0)).thenReturn(read)

        for ((range, hours) in hoursOfRange) {
            whenever(preferences.get(TandemStringPreferenceKey.QualifyingEventsRangePref)).thenReturn(range.name)

            val before = System.currentTimeMillis() - hours * HOUR
            val result = sut.getCurrentQEItemsBlocking()
            val after = System.currentTimeMillis() - hours * HOUR

            val since = argumentCaptor<Long>()
            verify(qeDao, atLeastOnce()).allSinceWithSerialBlocking(eq(SERIAL.toInt()), since.capture())
            assertWithMessage(range.name).that(since.lastValue).isAtLeast(before)
            assertWithMessage(range.name).that(since.lastValue).isAtMost(after)
            assertWithMessage(range.name).that(result).isEqualTo(read)
        }
        verify(qeDao, never()).getLast30ItemsWithSerialBlocking(any())
    }

    // History records

    private fun storeHistory(vararg logs: HistoryLog): Unit = runBlocking {
        val entities = logs.map { entityOf(it) }
        whenever(historyDao.allSinceWithSerialBlocking(any(), any())).thenReturn(entities)
    }

    private fun sinceOf(period: PumpHistoryPeriod?): Long = runBlocking {
        sut.getHistoryRecords(DatabaseQueryParameters(historyTime = period, groupType = PumpHistoryEntryGroup.All))
        val since = argumentCaptor<Long>()
        verify(historyDao, atLeastOnce()).allSinceWithSerialBlocking(eq(SERIAL.toInt()), since.capture())
        since.lastValue
    }

    private fun calendarMillis(field: Int, amount: Int): Long = GregorianCalendar().also { it.add(field, amount) }.timeInMillis

    @Test
    fun `each history period reads the history since the right time`() {
        storeHistory()
        val periods = listOf(
            Triple(PumpHistoryPeriod.LAST_HOUR, GregorianCalendar.HOUR_OF_DAY, -1),
            Triple(null, GregorianCalendar.HOUR_OF_DAY, -3),
            Triple(PumpHistoryPeriod.LAST_3_HOURS, GregorianCalendar.HOUR_OF_DAY, -3),
            Triple(PumpHistoryPeriod.LAST_6_HOURS, GregorianCalendar.HOUR_OF_DAY, -6),
            Triple(PumpHistoryPeriod.LAST_12_HOURS, GregorianCalendar.HOUR_OF_DAY, -12),
            Triple(PumpHistoryPeriod.LAST_24_HOURS, GregorianCalendar.DAY_OF_YEAR, -1),
            Triple(PumpHistoryPeriod.LAST_2_DAYS, GregorianCalendar.DAY_OF_YEAR, -2),
            Triple(PumpHistoryPeriod.LAST_4_DAYS, GregorianCalendar.DAY_OF_YEAR, -4),
            Triple(PumpHistoryPeriod.LAST_WEEK, GregorianCalendar.WEEK_OF_YEAR, -1),
            Triple(PumpHistoryPeriod.LAST_MONTH, GregorianCalendar.MONTH, -1),
            Triple(PumpHistoryPeriod.ALL, GregorianCalendar.DAY_OF_YEAR, -144)
        )

        for ((period, field, amount) in periods) {
            val before = calendarMillis(field, amount)
            val since = sinceOf(period)
            val after = calendarMillis(field, amount)

            assertWithMessage("$period").that(since).isAtLeast(before)
            assertWithMessage("$period").that(since).isAtMost(after)
        }
    }

    @Test
    fun `the TODAY period reads the history since midnight of today`() {
        storeHistory()
        val midnight = GregorianCalendar().apply {
            set(GregorianCalendar.HOUR_OF_DAY, 0)
            set(GregorianCalendar.MINUTE, 0)
            set(GregorianCalendar.SECOND, 0)
            set(GregorianCalendar.MILLISECOND, 0)
        }.timeInMillis

        assertThat(sinceOf(PumpHistoryPeriod.TODAY)).isEqualTo(midnight)
    }

    @Test
    fun `the group All returns every record converted for the screen`() {
        storeHistory(
            TempRateActivatedHistoryLog(TIME, 100, 150f, 1_800_000f, 2, 9),
            CarbEnteredHistoryLog(TIME, 101, 30f)
        )

        val result = sut.getHistoryRecords(DatabaseQueryParameters(PumpHistoryPeriod.LAST_HOUR, PumpHistoryEntryGroup.All))

        assertThat(result.map { it.sequenceId }).containsExactly(100L, 101L).inOrder()
        assertThat(result.map { it.name }).containsExactly("TempRateActivated", "CarbEntered").inOrder()
    }

    @Test
    fun `a single group returns only the records of that group`() {
        storeHistory(
            TempRateActivatedHistoryLog(TIME, 100, 150f, 1_800_000f, 2, 9),
            CarbEnteredHistoryLog(TIME, 101, 30f),
            BolusCompletedHistoryLog(TIME, 102, 3, 12, 0f, 1f, 1f)
        )

        val result = sut.getHistoryRecords(DatabaseQueryParameters(PumpHistoryPeriod.LAST_HOUR, PumpHistoryEntryGroup.Bolus))

        assertThat(result.map { it.sequenceId }).containsExactly(101L, 102L).inOrder()
    }

    @Test
    fun `the group AllNoUnknowns leaves out the logs that pumpX2 does not know`(): Unit = runBlocking {
        val unknown = TandemHistoryRecordEntity(
            sequenceId = 200, pumpSerial = SERIAL.toInt(), typeId = 4000, pumpTime = 1L,
            payload = ByteArray(26).also { it[0] = 0xA0.toByte(); it[1] = 0x0F }, createdAt = 1L, updatedAt = 1L
        )
        val known = entityOf(CarbEnteredHistoryLog(TIME, 201, 30f))
        whenever(historyDao.allSinceWithSerialBlocking(any(), any())).thenReturn(listOf(unknown, known))

        val all = sut.getHistoryRecords(DatabaseQueryParameters(PumpHistoryPeriod.LAST_HOUR, PumpHistoryEntryGroup.All))
        val noUnknowns = sut.getHistoryRecords(DatabaseQueryParameters(PumpHistoryPeriod.LAST_HOUR, PumpHistoryEntryGroup.AllNoUnknowns))

        assertThat(all.map { it.sequenceId }).containsExactly(200L, 201L)
        assertThat(noUnknowns.map { it.sequenceId }).containsExactly(201L)
    }

    // Cleanup

    @Test
    fun `the cleanup deletes the old records`(): Unit = runBlocking {
        PumpDbCleanupTest.resetRanFlag()

        sut.deleteOldRecords()

        verify(cleanupDao).deleteOldHistory(any())
        verify(cleanupDao).deleteOldQualifying(any())
        verify(database).truncateWal()
    }

    @Test
    fun `a failed cleanup does not throw`(): Unit = runBlocking {
        PumpDbCleanupTest.resetRanFlag()
        whenever(cleanupDao.deleteOldHistory(any())).thenThrow(IllegalStateException("locked"))

        sut.deleteOldRecords()

        verify(cleanupDao, never()).deleteOldQualifying(any())
    }

    // Statistics

    @Test
    fun `database statistics read the count of events and of history records`(): Unit = runBlocking {
        whenever(qeDao.getEventsCount()).thenReturn(5L)
        whenever(historyDao.getHistoryCount()).thenReturn(17L)

        sut.databaseStatistics()

        verify(qeDao).getEventsCount()
        verify(historyDao).getHistoryCount()
    }

    companion object {

        const val SERIAL = 1234567L
        const val TIME = 600_000_000L
        const val HOUR = 3_600_000L
    }
}
