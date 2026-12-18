package app.aaps.pump.tandem.common.database.data

import android.content.Context
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.common.defs.PumpHistoryEntryGroup
import app.aaps.pump.tandem.common.database.data.entity.TandemHistoryRecordEntity
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.keys.TandemBooleanPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.gson.Gson
import com.google.gson.JsonPrimitive
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.response.historyLog.AlarmActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.AlertActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BGHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BasalDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolexCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusDeliveryHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg1HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg2HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusRequestedMsg3HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.CannulaFilledHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.CarbEnteredHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.ControlIQUserModeChangeHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.CorrectionDeclinedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.DailyBasalHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLogParser
import com.jwoglom.pumpx2.pump.messages.response.historyLog.LogErasedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.NewDayHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.PumpButtonHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.TempRateActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.TempRateCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.UnknownHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.UsbConnectedHistoryLog
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness

/**
 * Tests for [TandemHistoryConverter]: how a pumpX2 history log is turned into a database entity,
 * and how a database entity is turned back into a record for the history screen.
 *
 * The history logs are real pumpX2 objects, built from their constructors, so the stored
 * payload is the real cargo of the pump.
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TandemHistoryConverterTest {

    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var context: Context
    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var notificationManager: NotificationManager
    @Mock lateinit var pumpSync: PumpSync

    private val aapsLogger = AAPSLoggerTest()
    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var tandemPumpUtil: TandemPumpUtil
    private lateinit var sut: TandemHistoryConverter

    @BeforeEach
    fun setUp() {
        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        pumpStatus.serialNumber = SERIAL
        tandemPumpUtil = TandemPumpUtil(aapsLogger, rxBus, context, rh, notificationManager, pumpSync, preferences, pumpStatus)
        sut = TandemHistoryConverter(pumpStatus, aapsLogger, preferences, tandemPumpUtil)
    }

    private fun timeOf(pumpTimeSec: Long): Long = Dates.fromJan12008EpochSecondsToDate(pumpTimeSec).toEpochMilli()

    /** Goes through the database form and back, the same way as the history screen does it. */
    private fun roundTrip(log: HistoryLog) = sut.getHistoryRecordDto(sut.getTandemHistoryRecordEntity(log))

    /** A raw 26 byte history log with a type id that pumpX2 does not know. */
    private fun unknownCargo(typeId: Int, pumpTimeSec: Long, sequence: Long): ByteArray {
        val raw = ByteArray(26)
        raw[0] = (typeId and 0xFF).toByte()
        raw[1] = ((typeId shr 8) and 0x0F).toByte()
        for (i in 0..3) raw[2 + i] = ((pumpTimeSec shr (8 * i)) and 0xFF).toByte()
        for (i in 0..3) raw[6 + i] = ((sequence shr (8 * i)) and 0xFF).toByte()
        raw[10] = 0x5A
        return raw
    }

    private fun unknownEntity(): TandemHistoryRecordEntity = TandemHistoryRecordEntity(
        sequenceId = 77, pumpSerial = SERIAL.toInt(), typeId = UNKNOWN_TYPE_ID, pumpTime = timeOf(TIME),
        payload = unknownCargo(UNKNOWN_TYPE_ID, TIME, 77), createdAt = 1L, updatedAt = 1L
    )

    // History log -> entity

    @Test
    fun `an entity gets the sequence, serial, type, time and cargo of the history log`() {
        val log = TempRateActivatedHistoryLog(TIME, 1234, 150f, 1_800_000f, 2, 42)

        val before = System.currentTimeMillis()
        val entity = sut.getTandemHistoryRecordEntity(log)
        val after = System.currentTimeMillis()

        assertThat(entity.sequenceId).isEqualTo(1234L)
        assertThat(entity.pumpSerial).isEqualTo(SERIAL.toInt())
        assertThat(entity.typeId).isEqualTo(log.typeId())
        assertThat(entity.pumpTime).isEqualTo(timeOf(TIME))
        assertThat(entity.payload).isEqualTo(log.cargo)
        assertThat(entity.entitySubId).isEqualTo(42)
        assertThat(entity.entitySubIdName).isEqualTo("tempRateId")
        assertThat(entity.createdAt).isAtLeast(before)
        assertThat(entity.createdAt).isAtMost(after)
        assertThat(entity.updatedAt).isEqualTo(entity.createdAt)
    }

    @Test
    fun `bolus logs store the bolus id as sub id`() {
        val logs = listOf(
            BolusActivatedHistoryLog(TIME, 1, 11, 0, 0f, 1f),
            BolusCompletedHistoryLog(TIME, 2, 3, 12, 0f, 1f, 1f),
            CorrectionDeclinedHistoryLog(TIME, 3, 150, 13, 0f, 110, 50),
            BolexActivatedHistoryLog(TIME, 4, 14, 0, 0f, 1f),
            BolexCompletedHistoryLog(TIME, 5, 3, 15, 0f, 1f, 1f),
            BolusDeliveryHistoryLog(TIME, 6, 16, 0, setOf(BolusDeliveryHistoryLog.BolusType.NOW), BolusDeliveryHistoryLog.BolusSource.GUI, 0, 1000, 0, 0, 0, 1000),
            BolusRequestedMsg1HistoryLog(TIME, 7, 17, 1, false, 20, 120, 0f, 10_000),
            BolusRequestedMsg2HistoryLog(TIME, 8, 18, 0, 100, 0, 0, 50, 110, false, false, 0, 0),
            BolusRequestedMsg3HistoryLog(TIME, 9, 19, 0, 1f, 0f, 1f)
        )

        for ((index, log) in logs.withIndex()) {
            val entity = sut.getTandemHistoryRecordEntity(log)
            assertWithMessage(log.javaClass.simpleName).that(entity.entitySubId).isEqualTo(11 + index)
            assertWithMessage(log.javaClass.simpleName).that(entity.entitySubIdName).isEqualTo("bolusId")
        }
    }

    @Test
    fun `a completed temp rate stores the temp rate id as sub id`() {
        val entity = sut.getTandemHistoryRecordEntity(TempRateCompletedHistoryLog(TIME, 10, 8, 55, 0L))

        assertThat(entity.entitySubId).isEqualTo(55)
        assertThat(entity.entitySubIdName).isEqualTo("tempRateId")
    }

    @Test
    fun `logs without a bolus or temp rate id have no sub id`() {
        val logs = listOf(
            CarbEnteredHistoryLog(TIME, 1, 30f),
            DailyBasalHistoryLog(TIME, 2, 12.5f, 0.8f, 1f, false, 80, 4000),
            AlarmActivatedHistoryLog(TIME, 3, 0L),
            PumpButtonHistoryLog(TIME, 4, 1000L, 1)
        )

        for (log in logs) {
            val entity = sut.getTandemHistoryRecordEntity(log)
            assertWithMessage(log.javaClass.simpleName).that(entity.entitySubId).isNull()
            assertWithMessage(log.javaClass.simpleName).that(entity.entitySubIdName).isNull()
        }
    }

    // Entity -> record for the screen

    @Test
    fun `a stored bolus comes back with name, group, time, sequence and amount`() {
        val dto = roundTrip(BolusActivatedHistoryLog(TIME, 500, 21, 0, 0f, 2.5f))

        assertThat(dto.historyLog).isInstanceOf(BolusActivatedHistoryLog::class.java)
        assertThat(dto.name).isEqualTo("BolusActivated")
        assertThat(dto.group).isEqualTo(PumpHistoryEntryGroup.Bolus)
        assertThat(dto.pumpTime).isEqualTo(timeOf(TIME))
        assertThat(dto.sequenceId).isEqualTo(500L)
        assertThat(dto.entitySubId).isEqualTo(21)
        assertThat(dto.description).isEqualTo("Amount: 2.5 U, BolusId=21")
        assertThat(dto.descriptionLines).isEqualTo("Amount: 2.5 U\nBolusId=21")
    }

    @Test
    fun `a completed bolus shows requested and delivered insulin and the status`() {
        val dto = roundTrip(BolusCompletedHistoryLog(TIME, 501, 3, 22, 0f, 2.5f, 3f))

        assertThat(dto.description).isEqualTo("Requested: 3.0 U, Delivered: 2.5 U, Status: COMPLETE, BolusId=22")
    }

    @Test
    fun `daily basal, declined correction, alarm and alert have their own descriptions`() {
        assertThat(roundTrip(DailyBasalHistoryLog(TIME, 1, 12.5f, 0.8f, 1f, false, 80, 4000)).description)
            .isEqualTo("Daily Total: 12.5")
        assertThat(roundTrip(CorrectionDeclinedHistoryLog(TIME, 2, 150, 7, 0f, 110, 50)).description)
            .isEqualTo("BolusId=7")
        assertThat(roundTrip(AlarmActivatedHistoryLog(TIME, 3, 0L)).description)
            .isEqualTo("Alarm: CARTRIDGE_ALARM_DELIVERY_NOT_STOPPED")
        assertThat(roundTrip(AlertActivatedHistoryLog(TIME, 4, 0L)).description)
            .isEqualTo("Alert: LOW_INSULIN_ALERT")
    }

    @Test
    fun `other logs show their own fields without cargo, time and sequence`() {
        val dto = roundTrip(CarbEnteredHistoryLog(TIME, 600, 30f))

        assertThat(dto.description).isEqualTo("carbs: 30.0")
    }

    @Test
    fun `a log that the converter does not list still shows its raw fields`() {
        val dto = roundTrip(PumpButtonHistoryLog(TIME, 601, 1000L, 1))

        assertThat(dto.group).isEqualTo(PumpHistoryEntryGroup.Unknown)
        assertThat(dto.name).isEqualTo("PumpButton")
        assertThat(dto.description).contains("timeOfDayMs: 1000")
        assertThat(dto.description).doesNotContain("sequenceNum")
    }

    @Test
    fun `basal rates in the raw fields are shown in units per hour and 65535 is shown as a dash`() {
        val dto = roundTrip(BasalDeliveryHistoryLog(TIME, 602, 1, 0, 150, 80, 1234, 65535))

        assertThat(dto.description).contains("commandedRate: 1.500")
        assertThat(dto.description).contains("profileBasalRate: 0.800")
        assertThat(dto.description).contains("algorithmRate: 12.340")
        assertThat(dto.description).contains("tempRate: -")
        assertThat(dto.descriptionLines).contains("\ntempRate: -")
    }

    @Test
    fun `an unknown log is named by its type id and shows no cargo by default`() {
        assertThat(HistoryLogParser.LOG_MESSAGE_IDS.containsKey(UNKNOWN_TYPE_ID)).isFalse()

        sut.prepareForConversion()
        val dto = sut.getHistoryRecordDto(unknownEntity())

        assertThat(dto.historyLog).isInstanceOf(UnknownHistoryLog::class.java)
        assertThat(dto.name).isEqualTo("Unknown $UNKNOWN_TYPE_ID")
        assertThat(dto.group).isEqualTo(PumpHistoryEntryGroup.Unknown)
        assertThat(dto.description).isEqualTo("typeId:$UNKNOWN_TYPE_ID")
        assertThat(dto.sequenceId).isEqualTo(77L)
        assertThat(dto.pumpTime).isEqualTo(timeOf(TIME))
    }

    @Test
    fun `an unknown log shows its cargo in hex when the preference is on`() {
        whenever(preferences.getIfExists(TandemBooleanPreferenceKey.ShowCargoOfUnknownEntries)).thenReturn(true)

        sut.prepareForConversion()
        val dto = sut.getHistoryRecordDto(unknownEntity())

        assertThat(sut.showUndefinedLogsCargo).isTrue()
        assertThat(dto.description).startsWith("typeId:$UNKNOWN_TYPE_ID, cargo: [")
        assertThat(dto.description).endsWith("]")
        assertThat(dto.description).doesNotContain("0x")
        assertThat(dto.description!!.lowercase()).contains("a0 0f")
        assertThat(dto.descriptionLines).startsWith("typeId:$UNKNOWN_TYPE_ID\ncargo: [")
    }

    // Groups

    @Test
    fun `each kind of log goes into the right history group`() {
        val expected = listOf(
            TempRateActivatedHistoryLog(TIME, 1, 150f, 1_800_000f, 2, 1) to PumpHistoryEntryGroup.Basal,
            BasalDeliveryHistoryLog(TIME, 2, 1, 0, 100, 100, 100, 100) to PumpHistoryEntryGroup.Basal,
            BGHistoryLog(TIME, 3, 120, 0, 0, 0f, 110, 50, 0, 0, 0) to PumpHistoryEntryGroup.Glucose,
            CarbEnteredHistoryLog(TIME, 4, 30f) to PumpHistoryEntryGroup.Bolus,
            BolusCompletedHistoryLog(TIME, 5, 3, 1, 0f, 1f, 1f) to PumpHistoryEntryGroup.Bolus,
            NewDayHistoryLog(TIME, 6, 0.8f, 0L, 0L) to PumpHistoryEntryGroup.Base,
            LogErasedHistoryLog(TIME, 7, 10L) to PumpHistoryEntryGroup.Configuration,
            CannulaFilledHistoryLog(TIME, 8, 0.3f, 0L) to PumpHistoryEntryGroup.Prime,
            AlarmActivatedHistoryLog(TIME, 9, 0L) to PumpHistoryEntryGroup.Alarm,
            AlertActivatedHistoryLog(TIME, 10, 0L) to PumpHistoryEntryGroup.Alarm,
            UsbConnectedHistoryLog(TIME, 11, 500f) to PumpHistoryEntryGroup.Other,
            ControlIQUserModeChangeHistoryLog(TIME, 12, 1, 0, 0, 0, 0, 0, 0, 0, 0) to PumpHistoryEntryGroup.IntegratedLoop,
            CorrectionDeclinedHistoryLog(TIME, 13, 150, 7, 0f, 110, 50) to PumpHistoryEntryGroup.IntegratedLoop,
            DailyBasalHistoryLog(TIME, 14, 12.5f, 0.8f, 1f, false, 80, 4000) to PumpHistoryEntryGroup.Statistic,
            PumpButtonHistoryLog(TIME, 15, 1000L, 1) to PumpHistoryEntryGroup.Unknown
        )

        for ((log, group) in expected) {
            assertWithMessage(log.javaClass.simpleName).that(sut.determineGroup(log)).isEqualTo(group)
        }
    }

    @Test
    fun `logs that show raw data are converted without errors`() {
        val dto = roundTrip(UsbConnectedHistoryLog(TIME, 11, 500f))

        assertThat(dto.name).isEqualTo("UsbConnected")
        assertThat(dto.description).isEqualTo("negotiatedCurrentmA: 500.0")
    }

    // Raw data helpers

    @Test
    fun `raw data is a dash when the log has no fields to show`() {
        val gson: Gson = mock()
        whenever(gson.toJson(any<Any>())).thenReturn("{}")
        tandemPumpUtil.gsonRegular = gson

        assertThat(sut.getRawData(CarbEnteredHistoryLog(TIME, 1, 30f))).isEqualTo("-")
    }

    @Test
    fun `raw data is Failed parse when the json can not be read`() {
        val gson: Gson = mock()
        whenever(gson.toJson(any<Any>())).thenReturn("[1, 2]")
        tandemPumpUtil.gsonRegular = gson

        assertThat(sut.getRawData(CarbEnteredHistoryLog(TIME, 1, 30f))).isEqualTo("Failed parse")
    }

    @Test
    fun `json arrays and objects are shown as json text`() {
        val map = sut.getJsonTopLevelValues("""{"list":[1,2],"inner":{"a":1},"cargo":"x","sequenceNum":5,"value":"7"}""", CarbEnteredHistoryLog(TIME, 1, 30f))

        assertThat(map).containsExactly("list", "[1,2]", "inner", """{"a":1}""", "value", "7")
    }

    @Test
    fun `the smart resolver gives an empty text for a field it does not know`() {
        assertThat(sut.smartFieldValueResolver("otherField", JsonPrimitive(150), CarbEnteredHistoryLog(TIME, 1, 30f))).isEmpty()
        assertThat(sut.smartFieldValueResolver("tempRate", JsonPrimitive(5), CarbEnteredHistoryLog(TIME, 1, 30f))).isEqualTo("0.050")
    }

    companion object {

        const val SERIAL = 1234567L
        const val TIME = 600_000_000L
        const val UNKNOWN_TYPE_ID = 4000
    }
}
