package app.aaps.core.data.pump.defs

import app.aaps.core.data.ue.LogSource

/**
 * One model of a pump, as its driver defines it. The shared code knows a pump only by this.
 *
 * A driver with several pumps has one for each. The definition stands in the module of the driver, and a pump that no
 * driver supports has its definition in the module of the virtual pump.
 */
interface PumpModel {

    /** Stands in each saved treatment. Never change it, and never give it to another pump. Two drivers for the same pump share it. */
    val id: PumpModelId

    /** The name that the user sees. It is stored too, and an older client finds the pump by it, so never change it. */
    val description: String

    /** Whom the user log names for what this pump did. */
    val source: LogSource

    val limits: PumpLimits
}
