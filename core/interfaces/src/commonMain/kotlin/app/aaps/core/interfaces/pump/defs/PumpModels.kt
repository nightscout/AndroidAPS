package app.aaps.core.interfaces.pump.defs

import app.aaps.core.data.pump.defs.PumpModel

/** All pumps of this build: those of its drivers, and those that only the virtual pump can stand for. */
interface PumpModels {

    val all: List<PumpModel>

    /** The pump with this name, or null when this build does not have it. */
    fun byDescription(description: String): PumpModel?

    /**
     * The pump of the master, on a client. The limits that the master sent win, so the client needs no driver for the
     * pump, and works with the values of the master's version.
     *
     * @param description the name of the pump, as every master sends it
     * @param sent the [app.aaps.core.data.pump.defs.SentPumpModel] of the master in JSON, or blank from an older master
     */
    fun ofMaster(description: String, sent: String): PumpModel
}
