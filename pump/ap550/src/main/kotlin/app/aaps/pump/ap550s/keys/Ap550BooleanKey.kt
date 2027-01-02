package app.aaps.pump.ap550s.keys

import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.ap550s.R

/**
 * Boolean settings shown on the AP550 preference screen.
 *
 * Stored keys use the `ap550_` prefix, matching the rest of the AP550 keys.
 */
enum class Ap550BooleanKey(
    override val key: String,
    override val defaultValue: Boolean,
    private val titleResId: Int
) : BooleanPreferenceKey {

    /**
     * Show temp basals as a percentage of the base basal instead of U/h.
     *
     * The pump itself only understands percentages, so this only changes what AAPS sends and shows.
     * Default true because the pump model is a percent pump - see `PumpType.AP550S`.
     */
    BasalIsPercent("ap550_basal_is_percent", true, titleResId = R.string.ap550_basal_is_percent_title);

    override val title: TextRef = TextRef.AndroidRes(titleResId)
}