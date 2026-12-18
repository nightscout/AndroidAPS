package app.aaps.pump.omnipod.dash.history.database

import androidx.room.TypeConverter
import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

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

    /** Reads the text that Gson wrote. A missing or empty number is 0, as Gson read it. */
    @TypeConverter
    fun toSegments(s: String?): List<Profile.ProfileValue> {
        s ?: return emptyList()
        return Json.parseToJsonElement(s).jsonArray.map { element ->
            val value = element.jsonObject
            Profile.ProfileValue(
                (value["timeAsSeconds"] as? JsonPrimitive)?.intOrNull ?: 0,
                (value["value"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
            )
        }
    }

    /** Writes the text that Gson wrote: the fields in their order, `[{"timeAsSeconds":0,"value":1.0}]`. */
    @TypeConverter
    fun fromBasalValues(segments: List<Profile.ProfileValue>): String =
        buildJsonArray {
            segments.forEach { segment ->
                addJsonObject {
                    put("timeAsSeconds", segment.timeAsSeconds)
                    put("value", segment.value)
                }
            }
        }.toString()
}
