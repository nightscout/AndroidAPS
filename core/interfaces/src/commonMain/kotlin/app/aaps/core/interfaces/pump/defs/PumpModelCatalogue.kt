package app.aaps.core.interfaces.pump.defs

import app.aaps.core.data.pump.defs.PumpModel

/** The pumps that one driver defines. Each driver adds its own to the app, so no shared list has to name them. */
interface PumpModelCatalogue {

    val models: List<PumpModel>
}
