package app.aaps.plugins.dexcomg7

/**
 * Start of the sensor in use, and whether it is near its end, so that it is time to start a new one.
 */
data class DexcomG7SensorLifecycle(
    val startedAtEpochMs: Long,
    val endOfLife: Boolean,
)
