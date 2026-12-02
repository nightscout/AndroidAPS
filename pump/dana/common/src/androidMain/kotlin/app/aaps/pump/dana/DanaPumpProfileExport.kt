package app.aaps.pump.dana

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.format.NumberFormat
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.interfaces.profile.ProfileStore
import app.aaps.pump.dana.DanaPump.Companion.PROFILE_PREFIX
import app.aaps.pump.dana.DanaPump.Companion.UNITS_MGDL
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The profile stored in the pump, as a profile store.
 *
 * Nothing calls it. Its caller, the "View profile" button of the old Dana screen, was not carried over to the Compose
 * screen (092d84adc4), so it is kept here, on Android and unchanged, until it is decided whether the button comes
 * back. Note that it labels the evening carb ratio "14:00" while its time is 17:00, unlike the ISF list.
 */
fun DanaPump.createConvertedProfile(): ProfileStore? {
    pumpProfiles?.let {
        val json = JSONObject()
        val store = JSONObject()
        val profile = JSONObject()
        //        Morning / 6:00–10:59
        //        Afternoon / 11:00–16:59
        //        Evening / 17:00–21:59
        //        Night / 22:00–5:59
        try {
            json.put("defaultProfile", PROFILE_PREFIX + (activeProfile + 1))
            json.put("store", store)
            profile.put("dia", Constants.DEFAULT_DIA)
            val carbRatios = JSONArray()
            if (!profile24) {
                carbRatios.put(JSONObject().put("time", "00:00").put("timeAsSeconds", 0).put("value", nightCIR))
                carbRatios.put(JSONObject().put("time", "06:00").put("timeAsSeconds", 6 * 3600).put("value", morningCIR))
                carbRatios.put(JSONObject().put("time", "11:00").put("timeAsSeconds", 11 * 3600).put("value", afternoonCIR))
                carbRatios.put(JSONObject().put("time", "14:00").put("timeAsSeconds", 17 * 3600).put("value", eveningCIR))
                carbRatios.put(JSONObject().put("time", "22:00").put("timeAsSeconds", 22 * 3600).put("value", nightCIR))
            } else { // 24 values
                for (i in 0..23) {
                    carbRatios.put(
                        JSONObject()
                            .put("time", String.format("%02d", i) + ":00")
                            .put("timeAsSeconds", i * 3600)
                            .put("value", cir24[i])
                    )
                }
            }
            profile.put("carbratio", carbRatios)
            val sens = JSONArray()
            if (!profile24) {
                sens.put(JSONObject().put("time", "00:00").put("timeAsSeconds", 0).put("value", nightCF))
                sens.put(JSONObject().put("time", "06:00").put("timeAsSeconds", 6 * 3600).put("value", morningCF))
                sens.put(JSONObject().put("time", "11:00").put("timeAsSeconds", 11 * 3600).put("value", afternoonCF))
                sens.put(JSONObject().put("time", "17:00").put("timeAsSeconds", 17 * 3600).put("value", eveningCF))
                sens.put(JSONObject().put("time", "22:00").put("timeAsSeconds", 22 * 3600).put("value", nightCF))
            } else { // 24 values
                for (i in 0..23) {
                    sens.put(
                        JSONObject()
                            .put("time", String.format("%02d", i) + ":00")
                            .put("timeAsSeconds", i * 3600)
                            .put("value", cf24[i])
                    )
                }
            }
            profile.put("sens", sens)
            val basals = JSONArray()
            val basalValues = if (basal48Enable) 48 else 24
            val basalIncrement = if (basal48Enable) 30 * 60 else 60 * 60
            for (h in 0 until basalValues) {
                var time: String
                val df = NumberFormat.INTEGER_2_DIGITS
                time = if (basal48Enable) {
                    df.format(h.toLong() / 2) + ":" + df.format(30 * (h % 2).toLong())
                } else {
                    df.format(h.toLong()) + ":00"
                }
                basals.put(
                    JSONObject()
                        .put("time", time)
                        .put("timeAsSeconds", h * basalIncrement)
                        .put("value", it[activeProfile][h])
                )
            }
            profile.put("basal", basals)
            profile.put(
                "target_low",
                JSONArray().put(
                    JSONObject()
                        .put("time", "00:00")
                        .put("timeAsSeconds", 0)
                        .put("value", currentTarget)
                )
            )
            profile.put(
                "target_high",
                JSONArray().put(
                    JSONObject()
                        .put("time", "00:00")
                        .put("timeAsSeconds", 0)
                        .put("value", currentTarget)
                )
            )
            profile.put("units", if (units == UNITS_MGDL) GlucoseUnit.MGDL.asText else GlucoseUnit.MMOL.asText)
            store.put(PROFILE_PREFIX + (activeProfile + 1), profile)
        } catch (e: JSONException) {
            aapsLogger.error("Unhandled exception", e)
        } catch (e: Exception) {
            return null
        }
        return profileStoreProvider().with(Json.parseToJsonElement(json.toString()).jsonObject)
    }
    return null
}
