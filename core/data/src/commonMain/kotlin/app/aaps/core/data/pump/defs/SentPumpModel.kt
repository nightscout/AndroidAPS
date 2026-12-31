package app.aaps.core.data.pump.defs

import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource
import kotlinx.serialization.Serializable

/** The pump of a master, as it goes to the clients. A client may have no driver for it, so all that it needs is here. */
@Serializable
data class SentPumpModel(
    override val id: PumpModelId,
    override val description: String,
    val logName: String,
    override val limits: PumpLimits
) : PumpModel {

    constructor(model: PumpModel) : this(model.id, model.description, model.source.name, model.limits)

    override val source: LogSource get() = DriverLogSource(logName)
}
