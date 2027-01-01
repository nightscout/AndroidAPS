package app.aaps.database.persistence.converters

import app.aaps.core.data.pump.defs.PumpModelId

/**
 * The pumps that the database knows by another name than the rest of the app. The rows of every user have these names,
 * so the list never changes. A new pump has one name and needs no line here.
 */
private val OLD_NAMES = mapOf(
    PumpModelId("ACCU_CHEK_INSIGHT_VIRTUAL") to "ACCU_CHEK_INSIGHT",
    PumpModelId("ACCU_CHEK_INSIGHT") to "ACCU_CHEK_INSIGHT_BLUETOOTH",
    PumpModelId("MEDTRONIC_512_712") to "MEDTRONIC_512_517",
    PumpModelId("EOFLOW_EOPATCH2") to "EOPATCH2",
    PumpModelId("MEDTRUM_NANO") to "MEDTRUM",
    PumpModelId("CAREMEDI_CARELEVO") to "CARELEVO"
)

private val MODELS_BY_OLD_NAME = OLD_NAMES.entries.associate { (model, oldName) -> oldName to model }

fun PumpModelId.toDb(): String = OLD_NAMES[this] ?: name

fun pumpModelIdFromDb(name: String): PumpModelId = MODELS_BY_OLD_NAME[name] ?: PumpModelId(name)
