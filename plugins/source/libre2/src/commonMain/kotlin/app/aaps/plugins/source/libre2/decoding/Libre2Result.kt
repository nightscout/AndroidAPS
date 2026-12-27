package app.aaps.plugins.source.libre2.decoding

/** What the decoding of a scan or of a frame gives. */
class Libre2Result(
    /** 0 = a normal result, 1 = only a first state was made (no glucose yet). */
    val status: Int,
    /** Sensor start in seconds since [SENSOR_EPOCH_SECONDS]. */
    val start: Long,
    /** Sensor minute of the current reading. */
    val minute: Int,
    /** mg/dL, 0 when there is no value. */
    val glucose: Int,
    val quality: Int,
    val rateHundredths: Int,
    val rateQuality: Int,
    /** 1 = falling fast, 2 = falling, 3 = flat, 4 = rising, 5 = rising fast, 0 = unknown. */
    val trend: Int,
    val history: List<HistoryPoint>,
    /** The new algorithm state. The next scan or frame of the same sensor needs it. */
    val state: ByteArray,
    /**
     * How many minutes ago [minute] was, for a scan of a sensor that makes no more records. Such a sensor gives its last
     * value again in each scan. 0 while the sensor runs.
     */
    val minutesAfterEnd: Int = 0
) {

    class HistoryPoint(val minute: Int, val quality: Int, val glucose: Int) {

        val isValid: Boolean get() = quality == 0 && glucose != 0
    }

    val hasGlucose: Boolean get() = status == 0 && quality == 0 && glucose != 0

    /** mg/dL per minute, or null when the sensor gives no rate. */
    val rate: Double? get() = if (rateQuality == 0) rateHundredths / 100.0 else null
}
