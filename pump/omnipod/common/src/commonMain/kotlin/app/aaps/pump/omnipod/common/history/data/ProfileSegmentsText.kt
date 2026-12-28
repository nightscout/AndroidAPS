package app.aaps.pump.omnipod.common.history.data

import app.aaps.core.interfaces.profile.Profile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The basal segments of a history row as text. The history databases of Dash and Omnipod 5 store it, and the rows on
 * the phones were written by Gson, so this reads that text and writes the same text.
 */
object ProfileSegmentsText {

    /** Reads the text that Gson wrote. A missing or empty number is 0, as Gson read it. */
    fun read(text: String?): List<Profile.ProfileValue> {
        text ?: return emptyList()
        return Json.parseToJsonElement(text).jsonArray.map { element ->
            val value = element.jsonObject
            Profile.ProfileValue(
                (value["timeAsSeconds"] as? JsonPrimitive)?.intOrNull ?: 0,
                (value["value"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
            )
        }
    }

    /** Writes the text that Gson wrote: the fields in their order, `[{"timeAsSeconds":0,"value":1.0}]`. */
    fun write(segments: List<Profile.ProfileValue>): String =
        buildJsonArray {
            segments.forEach { segment ->
                addJsonObject {
                    put("timeAsSeconds", segment.timeAsSeconds)
                    put("value", segment.value)
                }
            }
        }.toString()
}
