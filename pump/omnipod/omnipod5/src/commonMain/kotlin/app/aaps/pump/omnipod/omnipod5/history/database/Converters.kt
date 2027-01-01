package app.aaps.pump.omnipod.omnipod5.history.database

import androidx.room3.ColumnTypeConverter
import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ProfileSegmentsText
import app.aaps.pump.omnipod.common.history.data.ResolvedResult

class Converters {

    @ColumnTypeConverter fun toInitialResult(value: String) = enumValueOf<InitialResult>(value)
    @ColumnTypeConverter fun fromInitialResult(value: InitialResult) = value.name
    @ColumnTypeConverter fun toResolvedResult(value: String?) = value?.let { enumValueOf<ResolvedResult>(it) }
    @ColumnTypeConverter fun fromResolvedResult(value: ResolvedResult?) = value?.name
    @ColumnTypeConverter
    fun toBolusType(value: String?): BolusType? = when (value) {
        "BASAL_DRIFT_COMPENSATION" -> BolusType.BASAL_CORRECTION
        else -> value?.let { enumValueOf<BolusType>(it) }
    }

    // Keep the stored name used by older Omnipod 5 builds.
    @ColumnTypeConverter
    fun fromBolusType(value: BolusType?): String? = when (value) {
        BolusType.BASAL_CORRECTION -> "BASAL_DRIFT_COMPENSATION"
        else -> value?.name
    }

    @ColumnTypeConverter fun toCommandType(value: String) = enumValueOf<OmnipodCommandType>(value)
    @ColumnTypeConverter fun fromCommandType(value: OmnipodCommandType) = value.name

    @ColumnTypeConverter
    fun toSegments(value: String?): List<Profile.ProfileValue> = ProfileSegmentsText.read(value)

    @ColumnTypeConverter
    fun fromSegments(value: List<Profile.ProfileValue>): String = ProfileSegmentsText.write(value)
}
