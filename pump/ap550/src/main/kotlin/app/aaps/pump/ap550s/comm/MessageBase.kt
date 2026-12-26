package app.aaps.pump.ap550s.comm

import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.ap550s.comm.MessageOriginalNames.getClassName
import app.aaps.pump.ap550s.comm.MessageOriginalNames.getName
import app.aaps.pump.ap550s.utils.BumpLogParase
import app.aaps.pump.ap550s.utils.ConnectUtil
import app.aaps.pump.ap550s.utils.CRC.getCrc16
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.joda.time.DateTime
import org.joda.time.IllegalInstantException
import java.nio.charset.StandardCharsets
import java.util.Calendar
import java.util.GregorianCalendar

/*
 *  00  01   02  03   04   05  06
 *
 *  7E  7E  len  F1  CMD  SUB data CRC CRC 2E  2E
 */
open class MessageBase(val deps: Ap550MessageDeps) {

    // The same dependency set the original driver injected field by field; exposed under the
    // same names so the message code keeps the original shape.
    val context get() = deps.context
    val aapsLogger get() = deps.aapsLogger
    val dateUtil get() = deps.dateUtil
    val ap550Pump get() = deps.ap550Pump
    val ap550PumpPlugin get() = deps.ap550PumpPlugin
    val rxBus get() = deps.rxBus
    val rh get() = deps.rh
    val activePlugin get() = deps.activePlugin
    val configBuilder get() = deps.configBuilder
    val commandQueue get() = deps.commandQueue
    val detailedBolusInfoStorage get() = deps.detailedBolusInfoStorage
    val temporaryBasalStorage get() = deps.temporaryBasalStorage
    val notificationManager get() = deps.notificationManager
    val constraintChecker get() = deps.constraintChecker
    val pumpSync get() = deps.pumpSync
    val ap550HistoryRecord get() = deps.ap550HistoryRecord
    val uiInteraction get() = deps.uiInteraction
    val profileFunction get() = deps.profileFunction
    val repository get() = deps.repository
    val preferences get() = deps.preferences
    val persistenceLayer get() = deps.persistenceLayer
    val bolusProgressData get() = deps.bolusProgressData
    // Application-level scope: message handlers run on the BLE callback thread and must launch
    // commandQueue work instead of blocking on it.
    val scope get() = deps.scope

    // Fire-and-forget suspend work from a message handler. handleMessage runs on the BLE callback
    // thread, so persistence/sync calls must be handed off instead of blocking the callback.
    protected fun launchSync(block: suspend () -> Unit) {
        deps.messageSyncScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMPBTCOMM, "Message sync failed", e)
            }
        }
    }

    val connectUtil = ConnectUtil()
    val bumpLogParase = BumpLogParase()

    var buffer = ByteArray(512)
    private var position = 6
    var isReceived = false
    var failed = false

    fun setCommand(cmd: Int) {
        buffer[4] = (cmd shr 8 and 0xFF).toByte()
        buffer[5] = (cmd and 0xFF).toByte()
    }

    fun addParamByte(data: Byte) {
        buffer[position++] = data
    }

    fun addParamInt(data: Int) {
        buffer[position++] = (data shr 8 and 0xFF).toByte()
        buffer[position++] = (data and 0xFF).toByte()
    }

    // 新增方法：将Int转为4字节，低位在前
    fun addParamInt32(data: Int) {
        buffer[position++] = (data and 0xFF).toByte()          // 最低字节
        buffer[position++] = (data shr 8 and 0xFF).toByte()    // 次低字节
        buffer[position++] = (data shr 16 and 0xFF).toByte()   // 次高字节
        buffer[position++] = (data shr 24 and 0xFF).toByte()   // 最高字节
    }

    fun addParamDate(date: GregorianCalendar) {
        addParamByte((date[Calendar.YEAR] - 1900 - 100).toByte())
        addParamByte((date[Calendar.MONTH] + 1).toByte())
        addParamByte(date[Calendar.DAY_OF_MONTH].toByte())
        addParamByte(date[Calendar.HOUR_OF_DAY].toByte())
        addParamByte(date[Calendar.MINUTE].toByte())
    }

    fun addParamDateTime(date: GregorianCalendar) {
        addParamByte((date[Calendar.YEAR] - 1900 - 100).toByte())
        addParamByte((date[Calendar.MONTH] + 1).toByte())
        addParamByte(date[Calendar.DAY_OF_MONTH].toByte())
        addParamByte(date[Calendar.HOUR_OF_DAY].toByte())
        addParamByte(date[Calendar.MINUTE].toByte())
    }

    fun addParamDateTimeReversed(timestamp: Long) {
        val date = GregorianCalendar()
        date.timeInMillis = timestamp
        addParamByte(date[Calendar.SECOND].toByte())
        addParamByte(date[Calendar.MINUTE].toByte())
        addParamByte(date[Calendar.HOUR_OF_DAY].toByte())
        addParamByte(date[Calendar.DAY_OF_MONTH].toByte())
        addParamByte((date[Calendar.MONTH] + 1).toByte())
        addParamByte((date[Calendar.YEAR] - 1900 - 100).toByte())
    }

    open fun addParamDateTimeReversedBG(timestamp: Long) {
        val date = GregorianCalendar()
        date.timeInMillis = timestamp
        addParamByte((date[Calendar.YEAR] - 2000).toByte())
        addParamByte((date[Calendar.MONTH] + 1).toByte())
        addParamByte(date[Calendar.DAY_OF_MONTH].toByte())
        addParamByte(date[Calendar.HOUR_OF_DAY].toByte())
        addParamByte(date[Calendar.MINUTE].toByte())
        addParamByte(date[Calendar.SECOND].toByte())
    }

    val rawMessageBytes: ByteArray
        get() {
            buffer[0] = 0x7E.toByte()
            buffer[1] = 0x7E.toByte()
            val length = position - 3
            buffer[2] = length.toByte()
            buffer[3] = 0xF1.toByte()
            addParamInt(getCrc16(buffer, 3, length).toInt())
            buffer[length + 5] = 0x2E.toByte()
            buffer[length + 6] = 0x2E.toByte()
            return buffer.copyOf(length + 7)
        }
    val messageName: String?
        get() = getName(command)

    val messageClassName: String?
        get() = getClassName(command)

    open fun handleMessage(bytes: ByteArray) {
        if (bytes.size > 6) {
            val command: Int = bytes[5].toInt() and 0xFF or (bytes[4].toInt() shl 8 and 0xFF00)
            aapsLogger.debug(LTag.PUMPCOMM, "UNPROCESSED MSG: $messageName Command: ${String.format("%04X", command)} Data: ${toHexString(bytes)}")
        } else {
            aapsLogger.debug(LTag.PUMPCOMM, "MISFORMATTED MSG: ${toHexString(bytes)}")
        }
    }

    open fun handleMessageNotReceived() {} // do nothing by default
    val command: Int
        get() = byteFromRawBuff(buffer, 5) or (byteFromRawBuff(buffer, 4) shl 8)

    private fun byteFromRawBuff(buff: ByteArray, offset: Int): Int {
        return buff[offset].toInt() and 0xFF
    }

    fun intFromBuff(buff: ByteArray, buffOffset: Int, length: Int): Int {
        val offset = buffOffset + 6
        when (length) {
            1 -> return byteFromRawBuff(buff, offset)
            2 -> return (byteFromRawBuff(buff, offset) shl 8) + byteFromRawBuff(buff, offset + 1)
            3 -> return (byteFromRawBuff(buff, offset + 2) shl 16) + (byteFromRawBuff(buff, offset + 1) shl 8) + byteFromRawBuff(buff, offset)
            4 -> return (byteFromRawBuff(buff, offset + 3) shl 24) + (byteFromRawBuff(buff, offset + 2) shl 16) + (byteFromRawBuff(buff, offset + 1) shl 8) + byteFromRawBuff(buff, offset)
        }
        return 0
    }

    fun intFromBuffReverse(buff: ByteArray, buffOffset: Int, length: Int): Int {
        val offset = buffOffset + 6
        when (length) {
            1 -> return byteFromRawBuff(buff, offset)
            2 -> return (byteFromRawBuff(buff, offset + 1) shl 8) + byteFromRawBuff(buff, offset)
            3 -> return (byteFromRawBuff(buff, offset) shl 16) + (byteFromRawBuff(buff, offset + 1) shl 8) + byteFromRawBuff(buff, offset + 2)
            4 -> return (byteFromRawBuff(buff, offset) shl 24) + (byteFromRawBuff(buff, offset + 1) shl 16) + (byteFromRawBuff(buff, offset + 2) shl 8) + byteFromRawBuff(buff, offset + 3)
        }
        return 0
    }

    fun intFromBuff32(buff: ByteArray, buffOffset: Int): Int {
        val offset = buffOffset + 6
        return (byteFromRawBuff(buff, offset) shl 24) + (byteFromRawBuff(buff, offset + 1) shl 16) + (byteFromRawBuff(buff, offset + 2) shl 8) + byteFromRawBuff(buff, offset + 3)
    }

    // Pump timestamps are local wall-clock fields. A record written during a DST
    // spring-forward gap has no valid local instant and would throw
    // IllegalInstantException inside the BLE callback; shift one hour forward to
    // land on an existing instant (same behavior as the original SDK). Any other
    // invalid field (corrupted frame) still throws and is contained by the
    // try/catch around the dispatch in AP550ExecutionService.
    fun pumpTimestamp(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long {
        return try {
            DateTime(year, month, day, hour, minute, second).millis
        } catch (e: IllegalInstantException) {
            aapsLogger.warn(LTag.PUMPBTCOMM, "Timestamp falls in DST gap: y=$year m=$month d=$day h=$hour min=$minute s=$second, shifting 1h")
            DateTime(year, month, day, hour + 1, minute, second).millis
        }
    }

    fun dateTimeFromBuff(buff: ByteArray, offset: Int): Long {
        return pumpTimestamp(
            2000 + intFromBuff(buff, offset, 1),
            intFromBuff(buff, offset + 1, 1),
            intFromBuff(buff, offset + 2, 1),
            intFromBuff(buff, offset + 3, 1),
            intFromBuff(buff, offset + 4, 1),
            0
        )
    }

    fun dateTimeFromBuffBolus(buff: ByteArray, offset: Int): Long {
        return pumpTimestamp(
            2000 + intFromBuff(buff, offset, 1),
            intFromBuff(buff, offset + 1, 1),
            intFromBuff(buff, offset + 2, 1),
            intFromBuff(buff, offset + 3, 1),
            intFromBuff(buff, offset + 4, 1),
            intFromBuff(buff, offset + 9, 1) // 由于泵上上传bolus历史记录时增加了秒，为了减小对AAPS代码的修改，修改了泵上历史记录上传的格式，将秒记录于偏移量为9的位置
        )
    }

    @Synchronized fun dateTimeSecFromBuff(buff: ByteArray, offset: Int): Long {
        return pumpTimestamp(
            2000 + intFromBuff(buff, offset, 1),
            intFromBuff(buff, offset + 1, 1),
            intFromBuff(buff, offset + 2, 1),
            intFromBuff(buff, offset + 3, 1),
            intFromBuff(buff, offset + 4, 1),
            intFromBuff(buff, offset + 5, 1)
        )
    }

    open fun addParamPairingCode(pairingCode: Int) {
        addParamByte((pairingCode shr 24).toByte())
        addParamByte((pairingCode shr 16).toByte())
        addParamByte((pairingCode shr 8).toByte())
        addParamByte((pairingCode shr 0).toByte())
    }

    open fun addParamAndroidId(androidId: String) {
        // 将16字符的十六进制字符串转换为8字节的ByteArray
        if (androidId.isEmpty() || androidId.length != 16) {
            aapsLogger.error(LTag.PUMPCOMM, "Invalid Android ID: $androidId")
            return
        }
        try {
            val bytes = androidId.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            bytes.forEach { addParamByte(it) }

            addParamByte(0) //填充剩余的2个字节
            addParamByte(0)
        } catch (e: NumberFormatException) {
            aapsLogger.error(LTag.PUMPCOMM, "Failed to parse Android ID: $androidId", e)
        }
    }

    fun dateFromBuff(buff: ByteArray, offset: Int): Long {
        return pumpTimestamp(
            2000 + intFromBuff(buff, offset, 1),
            intFromBuff(buff, offset + 1, 1),
            intFromBuff(buff, offset + 2, 1),
            0,
            0,
            0
        )
    }

    companion object {

        fun stringFromBuff(buff: ByteArray, offset: Int, length: Int): String {
            val strBuff = ByteArray(length)
            System.arraycopy(buff, offset + 6, strBuff, 0, length)
            return String(strBuff, StandardCharsets.UTF_8)
        }

        fun asciiStringFromBuff(buff: ByteArray, offset: Int, length: Int): String {
            val strBuff = ByteArray(length)
            System.arraycopy(buff, offset + 6, strBuff, 0, length)
            for (pos in 0 until length) strBuff[pos] = (strBuff[pos] + 65).toByte() // "A"
            return String(strBuff, StandardCharsets.UTF_8)
        }

        fun toHexString(buff: ByteArray): String {
            val sb = StringBuilder()
            for ((count, element) in buff.withIndex()) {
                sb.append(String.format("%02x ", element))
                if ((count + 1) % 4 == 0) sb.append(" ")
            }
            return sb.toString()
        }
    }
}
