package app.aaps.pump.medtrum.comm.enums

enum class AlarmState {
    NONE,
    PUMP_LOW_BATTERY,       // Mapped from error flag 1
    PUMP_LOW_RESERVOIR,     // Mapped from error flag 2
    PUMP_EXPIRES_SOON,      // Mapped from error flag 3
    LOW_BG_SUSPENDED,       // Mapped from pump status 64
    LOW_BG_SUSPENDED2,      // Mapped from pump status 65
    AUTO_SUSPENDED,         // Mapped from pump status 66
    HOURLY_MAX_SUSPENDED,   // Mapped from pump status 67
    DAILY_MAX_SUSPENDED,    // Mapped from pump status 68
    SUSPENDED,              // Mapped from pump status 69
    PAUSED,                 // Mapped from pump status 70
    OCCLUSION,              // Mapped from pump status 96
    EXPIRED,                // Mapped from pump status 97
    RESERVOIR_EMPTY,        // Mapped from pump status 98
    PATCH_FAULT,            // Mapped from pump status 99
    PATCH_FAULT2,           // Mapped from pump status 100
    BASE_FAULT,             // Mapped from pump status 101
    BATTERY_OUT,            // Mapped from pump status 102
    NO_CALIBRATION;         // Mapped from pump status 103

    companion object {

        /** The warnings that the patch reports as flags in its status, next to its state. */
        val WARNINGS = listOf(PUMP_LOW_BATTERY, PUMP_LOW_RESERVOIR, PUMP_EXPIRES_SOON)

        /** The alarm of a patch that is in [state], or null when the state is no alarm. */
        fun of(state: MedtrumPumpState): AlarmState? = when (state) {
            MedtrumPumpState.LOW_BG_SUSPENDED     -> LOW_BG_SUSPENDED
            MedtrumPumpState.LOW_BG_SUSPENDED2    -> LOW_BG_SUSPENDED2
            MedtrumPumpState.AUTO_SUSPENDED       -> AUTO_SUSPENDED
            MedtrumPumpState.HOURLY_MAX_SUSPENDED -> HOURLY_MAX_SUSPENDED
            MedtrumPumpState.DAILY_MAX_SUSPENDED  -> DAILY_MAX_SUSPENDED
            MedtrumPumpState.SUSPENDED            -> SUSPENDED
            MedtrumPumpState.PAUSED               -> PAUSED
            MedtrumPumpState.OCCLUSION            -> OCCLUSION
            MedtrumPumpState.EXPIRED              -> EXPIRED
            MedtrumPumpState.RESERVOIR_EMPTY      -> RESERVOIR_EMPTY
            MedtrumPumpState.PATCH_FAULT          -> PATCH_FAULT
            MedtrumPumpState.PATCH_FAULT2         -> PATCH_FAULT2
            MedtrumPumpState.BASE_FAULT           -> BASE_FAULT
            MedtrumPumpState.BATTERY_OUT          -> BATTERY_OUT
            MedtrumPumpState.NO_CALIBRATION       -> NO_CALIBRATION
            else                                  -> null
        }
    }
}
