package app.aaps.shared.tests

import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.pump.defs.PumpModelCatalogue
import app.aaps.core.interfaces.pump.defs.PumpModels
import app.aaps.implementation.pump.PumpModelsImpl

/** The real lookup of pumps, with the pumps of the shared [PumpType] and [more], as a driver would add them. */
fun testPumpModels(vararg more: PumpModel): PumpModels {
    val catalogue = object : PumpModelCatalogue {
        override val models: List<PumpModel> = PumpType.entries - PumpType.RECORD_TAGS - PumpType.ACCU_CHEK_INSIGHT_VIRTUAL + more
    }
    return PumpModelsImpl(setOf(catalogue), AAPSLoggerTest())
}
