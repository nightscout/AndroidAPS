package app.aaps.pump.virtual

import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.pump.defs.PumpModelCatalogue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding

/**
 * The pumps that still have their definition in the shared [PumpType], and those that no driver supports.
 *
 * It leaves out the tags for records, which are no pumps, and the old type of the Insight: it has the name of the real
 * one, and a client of an Insight master must step like the pump.
 */
@ContributesIntoSet(AppScope::class, binding = binding<PumpModelCatalogue>())
@Inject
class PumpTypeCatalogue : PumpModelCatalogue {

    override val models: List<PumpModel> = PumpType.entries - PumpType.RECORD_TAGS - PumpType.ACCU_CHEK_INSIGHT_VIRTUAL
}
