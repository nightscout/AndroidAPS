package app.aaps.pump.omnipod.dash.history.database

import androidx.room3.ColumnTypeConverter
import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ProfileSegmentsText
import app.aaps.pump.omnipod.common.history.data.ResolvedResult

class Converters {

    @ColumnTypeConverter
    fun toBolusType(s: String) = enumValueOf<BolusType>(s)

    @ColumnTypeConverter
    fun fromBolusType(bolusType: BolusType) = bolusType.name

    @ColumnTypeConverter
    fun toInitialResult(s: String) = enumValueOf<InitialResult>(s)

    @ColumnTypeConverter
    fun fromInitialResult(initialResult: InitialResult) = initialResult.name

    @ColumnTypeConverter
    fun toResolvedResult(s: String?) = s?.let { enumValueOf<ResolvedResult>(it) }

    @ColumnTypeConverter
    fun fromResolvedResult(resolvedResult: ResolvedResult?) = resolvedResult?.name

    @ColumnTypeConverter
    fun toOmnipodCommandType(s: String) = enumValueOf<OmnipodCommandType>(s)

    @ColumnTypeConverter
    fun fromOmnipodCommandType(omnipodCommandType: OmnipodCommandType) = omnipodCommandType.name

    @ColumnTypeConverter
    fun toSegments(s: String?): List<Profile.ProfileValue> = ProfileSegmentsText.read(s)

    @ColumnTypeConverter
    fun fromBasalValues(segments: List<Profile.ProfileValue>): String = ProfileSegmentsText.write(segments)
}
