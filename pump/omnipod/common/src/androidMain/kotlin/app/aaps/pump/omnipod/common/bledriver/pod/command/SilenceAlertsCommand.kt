package app.aaps.pump.omnipod.common.bledriver.pod.command

import app.aaps.pump.omnipod.common.bledriver.pod.command.base.CommandType
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.NonceEnabledCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.builder.NonceEnabledCommandBuilder
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.util.AlertUtil
import app.aaps.pump.omnipod.common.bledriver.util.BigEndianByteBuffer
import java.util.EnumSet

class SilenceAlertsCommand private constructor(
    uniqueId: Int,
    sequenceNumber: Short,
    multiCommandFlag: Boolean,
    private val alertTypes: EnumSet<AlertType>,
    nonce: Int
) : NonceEnabledCommand(CommandType.SILENCE_ALERTS, uniqueId, sequenceNumber, multiCommandFlag, nonce) {

    override val encoded: ByteArray
        get() =
            appendCrc(
                BigEndianByteBuffer.allocate(LENGTH + HEADER_LENGTH)
                    .put(encodeHeader(uniqueId, sequenceNumber, LENGTH, multiCommandFlag))
                    .put(commandType.value)
                    .put(BODY_LENGTH)
                    .putInt(nonce)
                    .put(AlertUtil.encodeAlertSet(alertTypes))
                    .array()
            )

    override fun toString(): String {
        return "SilenceAlertsCommand{" +
            "alertTypes=" + alertTypes +
            ", nonce=" + nonce +
            ", commandType=" + commandType +
            ", uniqueId=" + uniqueId +
            ", sequenceNumber=" + sequenceNumber +
            ", multiCommandFlag=" + multiCommandFlag +
            '}'
    }

    class Builder : NonceEnabledCommandBuilder<Builder, SilenceAlertsCommand>() {

        private var alertTypes: EnumSet<AlertType>? = null

        fun setAlertTypes(alertTypes: EnumSet<AlertType>): Builder {
            this.alertTypes = alertTypes
            return this
        }

        override fun buildCommand(): SilenceAlertsCommand {
            requireNotNull(alertTypes) { "alertTypes can not be null" }
            return SilenceAlertsCommand(uniqueId!!, sequenceNumber!!, multiCommandFlag, alertTypes!!, nonce!!)
        }
    }

    companion object {

        private const val LENGTH = 7.toShort()
        private const val BODY_LENGTH = 5.toByte()
    }
}
