package app.aaps.pump.danars.comm

import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.comm.RecordTypes
import app.aaps.pump.dana.database.DanaHistoryRecord
import app.aaps.pump.dana.database.DanaHistoryRecordDao
import app.aaps.pump.dana.events.EventDanaRSyncStatus
import app.aaps.pump.danars.comm.DanaRSPacketHistory.Companion.RECORD_SIZE
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.number
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.concurrent.Volatile
import kotlin.time.Instant

abstract class DanaRSPacketHistory internal constructor(
    private val aapsLogger: AAPSLogger,
    private val dateUtil: DateUtil,
    private val rxBus: RxBus,
    private val danaHistoryRecordDao: DanaHistoryRecordDao,
    private val pumpSync: PumpSync,
    private val danaPump: DanaPump
) : DanaRSPacket() {

    protected var from: Long = 0

    protected var year = 0
    protected var month = 0
    protected var day = 0
    protected var hour = 0
    protected var min = 0
    protected var sec = 0

    @Volatile var done = false
    var totalCount = 0
    val danaRHistoryRecord = DanaHistoryRecord(0)

    companion object {

        // Code(1) + date and time(6) + history code(1) + value(2)
        private const val RECORD_SIZE = 10
    }

    fun with(from: Long) = this.also {
        it.from = from
        // Local time, as the pump keeps it; 0 asks for everything, from the start of 2000
        val zone = SystemTimeZone.current()
        val local = if (it.from != 0L) Instant.fromEpochMilliseconds(it.from).toLocalDateTime(zone) else LocalDateTime(2000, 1, 1, 0, 0, 0)
        year = local.year - 2000
        month = local.month.number
        day = local.day
        hour = local.hour
        min = local.minute
        sec = local.second
        aapsLogger.debug(LTag.PUMPCOMM, "Loading event history from: " + dateUtil.dateAndTimeString(local.toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE).toEpochMilliseconds()))
    }

    override fun getRequestParams(): ByteArray {
        val request = ByteArray(6)
        request[0] = (year and 0xff).toByte()
        request[1] = (month and 0xff).toByte()
        request[2] = (day and 0xff).toByte()
        request[3] = (hour and 0xff).toByte()
        request[4] = (min and 0xff).toByte()
        request[5] = (sec and 0xff).toByte()
        return request
    }

    override fun handleMessage(data: ByteArray) {
        val error: Int
        totalCount = 0
        if (data.size == 3) {
            val dataIndex = DATA_START
            val dataSize = 1
            error = byteArrayToInt(getBytes(data, dataIndex, dataSize))
            done = true
            aapsLogger.debug(LTag.PUMPCOMM, "History end. Code: " + error + " Success: " + (error == 0x00))
        } else if (data.size == 5) {
            var dataIndex = DATA_START
            var dataSize = 1
            error = byteArrayToInt(getBytes(data, dataIndex, dataSize))
            done = true
            dataIndex += dataSize
            dataSize = 2
            totalCount = byteArrayToInt(getBytes(data, dataIndex, dataSize))
            aapsLogger.debug(LTag.PUMPCOMM, "History end. Code: " + error + " Success: " + (error == 0x00) + " Total count: " + totalCount)
        } else {
            // Older pumps send one record per packet. Dana-i2 sends up to 20 records in one packet (bulk transfer).
            val recordCount = (data.size - DATA_START) / RECORD_SIZE
            for (i in 0 until recordCount) processRecord(data, DATA_START + i * RECORD_SIZE)
        }
    }

    /**
     * Time of a history record. Pumps with UTC inside (Dana-i, Dana-i2) store it in UTC, older pumps in local time.
     * The daily total does not use this: it has only a date, and UTC midnight would be the previous day west of UTC.
     */
    private fun historyTime(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long =
        if (danaPump.usingUTC) LocalDateTime(2000 + year, month, day, hour, minute, second).toInstant(TimeZone.UTC).toEpochMilliseconds()
        else localTimeToMillis(LocalDateTime(2000 + year, month, day, hour, minute, second))

    /** One history record of [RECORD_SIZE] bytes, starting at [start] */
    private fun processRecord(data: ByteArray, start: Int) {
        val recordCode = byteArrayToInt(getBytes(data, start, 1))
        val historyYear = byteArrayToInt(getBytes(data, start + 1, 1))
        val historyMonth = byteArrayToInt(getBytes(data, start + 2, 1))
        val historyDay = byteArrayToInt(getBytes(data, start + 3, 1))
        val historyHour = byteArrayToInt(getBytes(data, start + 4, 1))
        val dailyBasal: Double = ((data[start + 4].toInt() and 0xFF shl 8) + (data[start + 5].toInt() and 0xFF)) * 0.01
        val historyMinute = byteArrayToInt(getBytes(data, start + 5, 1))
        val historySecond = byteArrayToInt(getBytes(data, start + 6, 1))
        val paramByte7 = historySecond.toByte()
        val dailyBolus: Double = ((data[start + 6].toInt() and 0xFF shl 8) + (data[start + 7].toInt() and 0xFF)) * 0.01
        val historyCode = byteArrayToInt(getBytes(data, start + 7, 1))
        val paramByte8 = historyCode.toByte()
        val value: Int = (data[start + 8].toInt() and 0xFF shl 8) + (data[start + 9].toInt() and 0xFF)
        // danaRHistoryRecord.code is different from DanaR codes
        // set in switch for every type
        var messageType = ""
        when (recordCode) {
            0x02 -> {
                danaRHistoryRecord.code = RecordTypes.RECORD_TYPE_BOLUS
                val datetime = historyTime(historyYear, historyMonth, historyDay, historyHour, historyMinute)
                danaRHistoryRecord.timestamp = datetime
                when (0xF0 and paramByte8.toInt()) {
                    0xA0 -> {
                        danaRHistoryRecord.bolusType = "DS"
                        messageType += "DS bolus"
                    }

                    0xC0 -> {
                        danaRHistoryRecord.bolusType = "E"
                        messageType += "E bolus"
                    }

                    0x80 -> {
                        danaRHistoryRecord.bolusType = "S"
                        messageType += "S bolus"
                    }

                    0x90 -> {
                        danaRHistoryRecord.bolusType = "DE"
                        messageType += "DE bolus"
                    }

                    else -> danaRHistoryRecord.bolusType = "None"
                }
                danaRHistoryRecord.duration = T.mins((paramByte8.toInt() and 0x0F) * 60 + paramByte7.toLong()).msecs()
                danaRHistoryRecord.value = value * 0.01
                aapsLogger.debug(LTag.PUMPCOMM, "History packet: " + recordCode + " Date: " + dateUtil.dateAndTimeString(datetime) + " Code: " + historyCode + " Value: " + value)
            }

            0x03 -> {
                danaRHistoryRecord.code = RecordTypes.RECORD_TYPE_DAILY
                messageType += "dailyinsulin"
                val date = LocalDate(2000 + historyYear, historyMonth, historyDay).atStartOfDayIn(SystemTimeZone.current()).toEpochMilliseconds()
                danaRHistoryRecord.timestamp = date
                danaRHistoryRecord.dailyBasal = dailyBasal
                danaRHistoryRecord.dailyBolus = dailyBolus
                aapsLogger.debug(LTag.PUMPCOMM, "History packet: " + recordCode + " Date: " + dateUtil.dateAndTimeString(date) + " Code: " + historyCode + " Value: " + value)
            }

            0x04 -> {
                danaRHistoryRecord.code = RecordTypes.RECORD_TYPE_PRIME
                messageType += "prime"
                val datetimewihtsec = historyTime(historyYear, historyMonth, historyDay, historyHour, historyMinute, historySecond)
                danaRHistoryRecord.timestamp = datetimewihtsec
                danaRHistoryRecord.value = value * 0.01
                aapsLogger.debug(LTag.PUMPCOMM, "History packet: " + recordCode + " Date: " + dateUtil.dateAndTimeString(datetimewihtsec) + " Code: " + historyCode + " Value: " + value)
            }

            0x05 -> {
                danaRHistoryRecord.code = RecordTypes.RECORD_TYPE_REFILL
                messageType += "refill"
                val datetimewihtsec = historyTime(historyYear, historyMonth, historyDay, historyHour, historyMinute, historySecond)
                danaRHistoryRecord.timestamp = datetimewihtsec
                danaRHistoryRecord.value = value * 0.01
                aapsLogger.debug(LTag.PUMPCOMM, "History packet: " + recordCode + " Date: " + dateUtil.dateAndTimeString(datetimewihtsec) + " Code: " + historyCode + " Value: " + value)
            }

            0x0b -> {
                danaRHistoryRecord.code = RecordTypes.RECORD_TYPE_BASALHOUR
                messageType += "basal hour"
                val datetimewihtsec = historyTime(historyYear, historyMonth, historyDay, historyHour, historyMinute, historySecond)
                danaRHistoryRecord.timestamp = datetimewihtsec
                danaRHistoryRecord.value = value * 0.01
                aapsLogger.debug(LTag.PUMPCOMM, "History packet: " + recordCode + " Date: " + dateUtil.dateAndTimeString(datetimewihtsec) + " Code: " + historyCode + " Value: " + value)
            }

            0x99 -> {
                danaRHistoryRecord.code = RecordTypes.RECORD_TYPE_TEMP_BASAL
                messageType += "tb"
                val datetimewihtsec = historyTime(historyYear, historyMonth, historyDay, historyHour, historyMinute, historySecond)
                danaRHistoryRecord.timestamp = datetimewihtsec
                danaRHistoryRecord.value = value * 0.01
                aapsLogger.debug(LTag.PUMPCOMM, "History packet: " + recordCode + " Date: " + dateUtil.dateAndTimeString(datetimewihtsec) + " Code: " + historyCode + " Value: " + value)
            }

            0x06 -> {
                danaRHistoryRecord.code = RecordTypes.RECORD_TYPE_GLUCOSE
                messageType += "glucose"
                val datetimewihtsec = historyTime(historyYear, historyMonth, historyDay, historyHour, historyMinute, historySecond)
                danaRHistoryRecord.timestamp = datetimewihtsec
                danaRHistoryRecord.value = value.toDouble()
                aapsLogger.debug(LTag.PUMPCOMM, "History packet: " + recordCode + " Date: " + dateUtil.dateAndTimeString(datetimewihtsec) + " Code: " + historyCode + " Value: " + value)
            }

            0x07 -> {
                danaRHistoryRecord.code = RecordTypes.RECORD_TYPE_CARBO
                messageType += "carbo"
                val datetimewihtsec = historyTime(historyYear, historyMonth, historyDay, historyHour, historyMinute, historySecond)
                danaRHistoryRecord.timestamp = datetimewihtsec
                danaRHistoryRecord.value = value.toDouble()
                aapsLogger.debug(LTag.PUMPCOMM, "History packet: " + recordCode + " Date: " + dateUtil.dateAndTimeString(datetimewihtsec) + " Code: " + historyCode + " Value: " + value)
            }

            0x0a -> {
                danaRHistoryRecord.code = RecordTypes.RECORD_TYPE_ALARM
                messageType += "alarm"
                val datetimewihtsec = historyTime(historyYear, historyMonth, historyDay, historyHour, historyMinute, historySecond)
                danaRHistoryRecord.timestamp = datetimewihtsec
                var strAlarm = "None"
                when (paramByte8) {
                    'P'.code.toByte() -> strAlarm = "Basal Compare"
                    'R'.code.toByte() -> strAlarm = "Empty Reservoir"
                    'C'.code.toByte() -> strAlarm = "Check"
                    'O'.code.toByte() -> strAlarm = "Occlusion"
                    'M'.code.toByte() -> strAlarm = "Basal max"
                    'D'.code.toByte() -> strAlarm = "Daily max"
                    'B'.code.toByte() -> strAlarm = "Low Battery"
                    'S'.code.toByte() -> strAlarm = "Shutdown"
                }
                danaRHistoryRecord.alarm = strAlarm
                danaRHistoryRecord.value = value * 0.01
                aapsLogger.debug(LTag.PUMPCOMM, "History packet: " + recordCode + " Date: " + dateUtil.dateAndTimeString(datetimewihtsec) + " Code: " + historyCode + " Value: " + value)
            }

            0x09 -> {
                danaRHistoryRecord.code = RecordTypes.RECORD_TYPE_SUSPEND
                messageType += "suspend"
                val datetimewihtsec = historyTime(historyYear, historyMonth, historyDay, historyHour, historyMinute, historySecond)
                danaRHistoryRecord.timestamp = datetimewihtsec
                var strRecordValue = "Off"
                if (paramByte8.toInt() == 79) strRecordValue = "On"
                danaRHistoryRecord.stringValue = strRecordValue
                aapsLogger.debug(LTag.PUMPCOMM, "History packet: " + recordCode + " Date: " + dateUtil.dateAndTimeString(datetimewihtsec) + " Code: " + historyCode + " Value: " + value)
            }
        }
        runBlocking {
            danaHistoryRecordDao.createOrUpdate(danaRHistoryRecord)
            //If it is a TDD, store it for stats also.
            if (danaRHistoryRecord.code == RecordTypes.RECORD_TYPE_DAILY) {
                pumpSync.createOrUpdateTotalDailyDose(
                    timestamp = danaRHistoryRecord.timestamp,
                    bolusAmount = danaRHistoryRecord.dailyBolus,
                    basalAmount = danaRHistoryRecord.dailyBasal,
                    totalAmount = 0.0,
                    pumpId = null,
                    pumpType = danaPump.pumpType(),
                    danaPump.serialNumber
                )
            }
        }
        rxBus.send(EventDanaRSyncStatus(dateUtil.dateAndTimeString(danaRHistoryRecord.timestamp) + " " + messageType))
    }

}