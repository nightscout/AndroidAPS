package app.aaps.pump.equil.manager.command

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.equil.database.EquilHistoryRecord
import app.aaps.pump.equil.database.ResolvedResult
import app.aaps.pump.equil.keys.EquilStringKey
import app.aaps.pump.equil.manager.EquilCmdModel
import app.aaps.pump.equil.manager.EquilManager
import app.aaps.pump.equil.manager.EquilPacketCodec
import app.aaps.pump.equil.manager.EquilResponse
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

abstract class BaseCmd(
    val createTime: Long,
    val aapsLogger: AAPSLogger,
    val preferences: Preferences,
    val equilManager: EquilManager
) : CustomCommand {

    var resolvedResult: ResolvedResult = ResolvedResult.NONE
    var timeOut = 22000
    var connectTimeOut = 15000

    var port: String = "0404"
    var config: Boolean = false
    var isEnd: Boolean = false
    @Volatile var cmdSuccess: Boolean = false

    /** The link failed before the answer came: nothing more will come for this command. */
    @Volatile var failed: Boolean = false

    /**
     * The command itself went to the pump, after the pump opened the exchange. Without an answer after that the pump
     * may have done it. Before it, the pump cannot have.
     */
    @Volatile var commandSent: Boolean = false

    /** When [commandSent] became true. The pump cannot act on the command before it. */
    @Volatile var commandSentAt: Long = 0
    var enacted = true

    /** Counts the calls of [wake]. */
    private val wakes = MutableStateFlow(0)

    /**
     * Ends a wait in [awaitAnswer]. Call it where the answer is complete, after every field of it is set. Set
     * [cmdSuccess] or [failed] last, just before it: a wait that starts late ends as soon as it sees one of them.
     */
    fun wake() {
        wakes.update { it + 1 }
    }

    /**
     * Waits until the answer is there ([cmdSuccess] or [failed]), at most [timeoutMs]. It blocks the calling thread, as
     * the monitor wait before it did. The answer can come before the wait begins, so the wait is for the answer itself,
     * and a [wake] without one does not end it.
     */
    fun awaitAnswer(timeoutMs: Long) {
        val end = now() + timeoutMs
        while (!cmdSuccess && !failed) {
            val seen = wakes.value
            if (cmdSuccess || failed) break
            val left = end - now()
            if (left <= 0) break
            runBlocking { withTimeoutOrNull(left) { wakes.first { it != seen } } }
        }
    }

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()

    var response: EquilResponse? = null
    var runPwd: String? = null
    var runCode: String? = null

    abstract fun getEquilResponse(): EquilResponse?
    abstract fun getNextEquilResponse(): EquilResponse?
    abstract fun decodeEquilPacket(data: ByteArray): EquilResponse?

    abstract fun decode(): EquilResponse?
    abstract fun decodeConfirm(): EquilResponse?

    abstract fun getEventType(): EquilHistoryRecord.EventType?

    override val statusDescription: String = this::class.simpleName ?: ""

    fun checkData(data: ByteArray): Boolean {
        val resp = response ?: return false
        val valid = EquilPacketCodec.validatePacket(data, resp)
        if (!valid) aapsLogger.debug(LTag.PUMPCOMM, "checkData error")
        return valid
    }

    fun getEquilDevices(): String = preferences.get(EquilStringKey.Device)
    fun getEquilPassWord(): String = preferences.get(EquilStringKey.Password)
    open fun isPairStep(): Boolean = false

    /**
     * True when the messages of this command carry the keys of the pump, as those of a pairing and an unpair do. They
     * are encrypted with a key made from the serial number, which the pump shows in its Bluetooth name, so the link does
     * not log their packets.
     */
    open val carriesKeys: Boolean get() = false

    fun responseCmd(equilCmdModel: EquilCmdModel, port: String?): EquilResponse {
        val result = EquilPacketCodec.buildPackets(equilCmdModel, port, reqIndex, createTime)
        reqIndex++
        return result
    }

    open fun decodeModel(): EquilCmdModel = EquilPacketCodec.parseModel(requireNotNull(response))

    fun isEnd(b: Byte): Boolean = EquilPacketCodec.isEnd(b)

    fun getIndex(b: Byte): Int = EquilPacketCodec.getIndex(b)

    fun convertString(input: String): String {
        val sb = StringBuilder()
        for (ch in input.toCharArray()) {
            sb.append("0").append(ch)
        }
        return sb.toString()
    }

    companion object {

        const val DEFAULT_PORT: String = "0F0F"
        var reqIndex: Int = 0
        var pumpReqIndex: Int = 10
        var rspIndex: Int = -1
    }
}
