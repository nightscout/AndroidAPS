package app.aaps.pump.virtual

import app.aaps.core.data.pump.defs.GenericPump
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.interfaces.pump.defs.PumpModelCatalogue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding

/** Puts the pumps that no driver supports into the list of the pumps that AAPS knows. A driver lists its own pumps. */
@ContributesIntoSet(AppScope::class, binding = binding<PumpModelCatalogue>())
@Inject
class VirtualPumpCatalogue : PumpModelCatalogue {

    override val models: List<PumpModel> = listOf(GenericPump) + PumpWithoutDriver.entries
}
