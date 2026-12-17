package app.aaps.plugins.source.libre2.keys

import app.aaps.plugins.source.libre2.R
import app.aaps.core.keys.UnitType
import app.aaps.core.keys.interfaces.IntPreferenceKey
import app.aaps.core.keys.interfaces.TextRef

enum class Libre2IntKey(
    override val key: String,
    override val defaultValue: Int,
    override val min: Int,
    override val max: Int,
    private val titleResId: Int,
    private val summaryResId: Int? = null,
    override val unitType: UnitType = UnitType.NONE,
) : IntPreferenceKey {

    /**
     * Minutes between two stored values. 1 (default) stores every value from the sensor, with the
     * sensor's own trend arrow. 2 to 5 store one value every that many minutes, see
     * `Libre2IntervalFilter`.
     */
    ReadingInterval(
        key = "libre2_reading_interval",
        defaultValue = 1,
        min = 1,
        max = 5,
        titleResId = R.string.libre2_reading_interval_title,
        summaryResId = R.string.libre2_reading_interval_summary,
        unitType = UnitType.MIN
    ),
    ;

    override val title: TextRef = TextRef.AndroidRes(titleResId)
    override val summary: TextRef? = summaryResId?.let { TextRef.AndroidRes(it) }
}
