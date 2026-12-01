package app.aaps.pump.danar.comm

import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.dana.alerts.DanaAlertKind

/** An alarm the DanaR sends while it is connected (0x0601). It becomes an alert (`DanaAlerts.alarm`). */
class MsgError(
    injector: MetroMemberInjector
) : MessageBase(injector) {

    init {
        setCommand(0x0601)
        aapsLogger.debug(LTag.PUMPCOMM, "New message")
    }

    override fun handleMessage(bytes: ByteArray) {
        val errorCode = intFromBuff(bytes, 0, 1)
        val kind = kindOf(errorCode)
        if (errorCode < 8) { // bolus delivering stopped
            danaPump.bolusStopped = true
            danaPump.bolusStoppedByPump = true
            val currentPercent = bolusProgressData.state.value?.percent ?: 0
            bolusProgressData.updateProgress(currentPercent, (kind ?: DanaAlertKind.PUMP_ERROR).title)
            // at least on Occlusion pump stops communication. Try to force reconnecting
            activePlugin.activePump.disconnect("Error from pump received")
            failed = true
        } else {
            failed = false
        }
        aapsLogger.debug(LTag.PUMPCOMM, "Error detected: $errorCode ${kind?.name}")
        // A pump error names its number, as the pump shows it
        if (kind != null) danaAlerts.alarm(kind, errorCode.takeIf { kind == DanaAlertKind.PUMP_ERROR })
    }

    companion object {

        /**
         * The alarm of an error code. Every code below 8 stops a bolus, so one AAPS does not know is a pump error with
         * its number. Null: not an alarm.
         */
        fun kindOf(errorCode: Int): DanaAlertKind? = when (errorCode) {
            4    -> DanaAlertKind.SHUTDOWN
            5    -> DanaAlertKind.OCCLUSION
            7    -> DanaAlertKind.LOW_BATTERY
            8    -> DanaAlertKind.BATTERY_EMPTY
            in 0..7 -> DanaAlertKind.PUMP_ERROR
            else -> null
        }
    }
}
