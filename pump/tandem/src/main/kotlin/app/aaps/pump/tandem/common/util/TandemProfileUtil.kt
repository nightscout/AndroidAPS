package app.aaps.pump.tandem.common.util

import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.interfaces.pump.defs.determineCorrectBasalSize
import app.aaps.core.interfaces.profile.Profile
import java.util.Locale

/** The basal rates of 24 hours as text, to compare the profile of AAPS with the one of the pump. */
object TandemProfileUtil {

    /** The rate of each hour of [profile], as [pumpModel] can give it. */
    fun basalsByHourAsString(profile: Profile, pumpModel: PumpModel): String {
        val values = profile.getBasalValues()
        return (0..23).joinToString(" ") { hour ->
            val rate = values.lastOrNull { it.timeAsSeconds <= hour * 60 * 60 }?.value ?: 0.0
            format(pumpModel.determineCorrectBasalSize(rate))
        }
    }

    fun basalsByHourAsString(basalsByHour: DoubleArray?): String = basalsByHour?.joinToString(" ") { format(it) } ?: " null "

    private fun format(rate: Double): String = String.format(Locale.ENGLISH, "%.3f", rate)
}
