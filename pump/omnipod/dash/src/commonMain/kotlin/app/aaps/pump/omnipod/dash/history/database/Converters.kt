package app.aaps.pump.omnipod.dash.history.database

import androidx.room.TypeConverter
import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ProfileSegmentsText
import app.aaps.pump.omnipod.common.history.data.ResolvedResult

class Converters {

    @TypeConverter
    fun toBolusType(s: String) = enumValueOf<BolusType>(s)

    @TypeConverter
    fun fromBolusType(bolusType: BolusType) = bolusType.name

    @TypeConverter
    fun toInitialResult(s: String) = enumValueOf<InitialResult>(s)

    @TypeConverter
    fun fromInitialResult(initialResult: InitialResult) = initialResult.name

    @TypeConverter
    fun toResolvedResult(s: String?) = s?.let { enumValueOf<ResolvedResult>(it) }

    @TypeConverter
    fun fromResolvedResult(resolvedResult: ResolvedResult?) = resolvedResult?.name

    @TypeConverter
    fun toOmnipodCommandType(s: String) = enumValueOf<OmnipodCommandType>(s)

    @TypeConverter
    fun fromOmnipodCommandType(omnipodCommandType: OmnipodCommandType) = omnipodCommandType.name

    @TypeConverter
    fun toSegments(s: String?): List<Profile.ProfileValue> = ProfileSegmentsText.read(s)

    @TypeConverter
    fun fromBasalValues(segments: List<Profile.ProfileValue>): String = ProfileSegmentsText.write(segments)
}
