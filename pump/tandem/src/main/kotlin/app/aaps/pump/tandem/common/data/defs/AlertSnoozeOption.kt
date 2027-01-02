package app.aaps.pump.tandem.common.data.defs

enum class AlertSnoozeOption(val value: Int) {
    UNKNOWN(-1),
    DISABLED(0),
    ENABLED_10_MIN(10),
    ENABLED_20_MIN(20);

    companion object {
        fun fromValue(value: Int): AlertSnoozeOption =
            entries.firstOrNull { it.value == value } ?: UNKNOWN
    }
}