package app.aaps.pump.equil.database

import androidx.room3.ColumnTypeConverter
import app.aaps.core.interfaces.profile.Profile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class Converters {

    @ColumnTypeConverter
    fun toBolusType(s: String) = enumValueOf<BolusType>(s)

    @ColumnTypeConverter
    fun fromBolusType(bolusType: BolusType) = bolusType.name

    /**
     * The basal of a profile write, as JSON: `[{"timeAsSeconds":0,"value":1.0}]`.
     *
     * Gson wrote this text before. The layout is the same, so the rows that Gson wrote stay readable. A field that is
     * not in the text reads as 0, as with Gson.
     */
    @ColumnTypeConverter
    fun toSegments(s: String?): List<Profile.ProfileValue> {
        s ?: return emptyList()
        return Json.parseToJsonElement(s).jsonArray.map {
            val segment = it.jsonObject
            Profile.ProfileValue(
                segment[TIME]?.jsonPrimitive?.int ?: 0,
                segment[VALUE]?.jsonPrimitive?.double ?: 0.0
            )
        }
    }

    /** Writes the same text as Gson did, in the same field order. */
    @ColumnTypeConverter
    fun fromBasalValues(segments: List<Profile.ProfileValue>): String =
        buildJsonArray {
            segments.forEach { segment ->
                addJsonObject {
                    put(TIME, segment.timeAsSeconds)
                    put(VALUE, segment.value)
                }
            }
        }.toString()

    private companion object {

        const val TIME = "timeAsSeconds"
        const val VALUE = "value"
    }
}
