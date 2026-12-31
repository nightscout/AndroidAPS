package app.aaps.implementation.pump

import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.SentPumpModel
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.defs.PumpModelCatalogue
import app.aaps.core.interfaces.pump.defs.PumpModels
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.json.Json

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class PumpModelsImpl(
    private val catalogues: Set<PumpModelCatalogue>,
    private val aapsLogger: AAPSLogger
) : PumpModels {

    // A newer master may send limits that this build does not know. A limit that the pump does not have is not sent.
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    override val all: List<PumpModel> by lazy { catalogues.flatMap { it.models } }

    override fun byDescription(description: String): PumpModel? = all.firstOrNull { it.description == description }

    override fun ofMaster(description: String, sent: String): PumpModel =
        sent.takeIf { it.isNotBlank() }
            ?.let { text ->
                runCatching { json.decodeFromString(SentPumpModel.serializer(), text) }
                    .onFailure { aapsLogger.error(LTag.PUMP, "The pump of the master cannot be read", it) }
                    .getOrNull()
            }
            ?.takeIf { it.description == description }
            ?: byDescription(description)
            ?: PumpType.GENERIC_AAPS
}
