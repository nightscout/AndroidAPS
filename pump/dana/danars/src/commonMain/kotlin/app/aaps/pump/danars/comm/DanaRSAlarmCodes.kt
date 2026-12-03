package app.aaps.pump.danars.comm

import app.aaps.pump.dana.alerts.DanaAlertKind

/** What the Dana RS and Dana-i protocol calls an alarm, as a Dana kind of alert. */
object DanaRSAlarmCodes {

    /** The alarm code of Notify 0x03 ([DanaRSPacketNotifyAlarm]), from the Dana-i protocol spec. Null: not an alarm. */
    fun ofNotify(code: Int): DanaAlertKind? = when (code) {
        0x01       -> DanaAlertKind.BATTERY_EMPTY   // Battery 0% Alarm
        0x02       -> DanaAlertKind.PUMP_ERROR
        0x03       -> DanaAlertKind.OCCLUSION
        0x04       -> DanaAlertKind.LOW_BATTERY
        0x05       -> DanaAlertKind.SHUTDOWN
        0x06       -> DanaAlertKind.BASAL_COMPARE
        0x07, 0xFF -> DanaAlertKind.BG_CHECK        // Blood sugar measurement alert
        0x08, 0xFE -> DanaAlertKind.LOW_RESERVOIR   // Remaining insulin level
        0x09       -> DanaAlertKind.EMPTY_RESERVOIR
        0x0A       -> DanaAlertKind.CHECK_SHAFT
        0x0B       -> DanaAlertKind.BASAL_MAX
        0x0C       -> DanaAlertKind.DAILY_MAX
        0xFD       -> DanaAlertKind.MISSED_BOLUS    // Blood sugar check miss alarm
        else       -> null
    }

    /** The error flags of the "PUMP" answer to the pump check, spec page "Encryption Response 0x02", in their order. */
    private val pumpCheckFlags = listOf(
        0x01 to DanaAlertKind.LOW_BATTERY,
        0x02 to DanaAlertKind.OCCLUSION,
        0x04 to DanaAlertKind.PUMP_ERROR,       // System Error
        0x08 to DanaAlertKind.PUMP_ERROR,       // System Error (I2C)
        0x10 to DanaAlertKind.PUMP_CHECK_ERROR,
        0x20 to DanaAlertKind.SHUTDOWN,
        0x40 to DanaAlertKind.PUMP_ERROR        // System Error (Internal Memory)
    )

    /**
     * The alarms of the "PUMP" answer to the pump check, with which the pump refuses the connection: one kind for each
     * flag that is set, in the order of the flags. A Dana-i2 adds 1 byte of [flags]; an older pump sends none (null).
     * No flags, or none set, is a pump error.
     */
    fun ofPumpCheckFlags(flags: Int?): List<DanaAlertKind> =
        pumpCheckFlags.filter { (flag, _) -> flags != null && flags and flag != 0 }.map { it.second }.distinct()
            .ifEmpty { listOf(DanaAlertKind.PUMP_ERROR) }
}
