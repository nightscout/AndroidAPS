package app.aaps.pump.equil.driver.definition

import app.aaps.pump.equil.manager.JodaDurationSerializer
import kotlinx.serialization.Serializable
import kotlin.time.Duration

/** The basal [rate] in U/h from [startTime] after midnight. Saved in the pump state, see `JodaDurationSerializer`. */
@Serializable
data class BasalScheduleEntry(val rate: Double, @Serializable(with = JodaDurationSerializer::class) val startTime: Duration)
