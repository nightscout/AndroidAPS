package app.aaps.core.interfaces.tempTargets

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.SceneAction
import app.aaps.core.data.model.TT
import app.aaps.core.data.model.TTPreset
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Parse JSON string into a list of TTPreset.
 * Note: the display name is NOT set here — it depends on core:ui strings.
 * Use `withDisplayName` in the ui module to set it for display purposes.
 * @return List of TTPreset objects, or empty list if parsing fails
 */
fun String.toTTPresets(): List<TTPreset> {
    return try {
        if (isEmpty() || this == "[]") {
            emptyList()
        } else {
            (Json.parseToJsonElement(this) as JsonArray).map { element ->
                val obj = element.jsonObject
                // `content` rather than the typed accessors so a quoted number still reads, which is
                // what org.json's getDouble/getLong did and what documents in the wild contain.
                TTPreset(
                    id = obj.getValue("id").jsonPrimitive.content,
                    name = (obj["name"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content,
                    reason = TT.Reason.fromString(obj.getValue("reason").jsonPrimitive.content),
                    targetValue = obj.getValue("targetValue").jsonPrimitive.content.toDouble(),
                    duration = obj.getValue("duration").jsonPrimitive.content.toDouble().toLong(),
                    isDeletable = obj.getValue("isDeletable").jsonPrimitive.content.toBooleanStrict()
                )
            }
        }
    } catch (_: Exception) {
        emptyList()
    }
}

/**
 * Convert a list of TTPreset to JSON string.
 * nameRes is NOT persisted — Android resource IDs change between builds.
 */
fun List<TTPreset>.toJson(): String =
    buildJsonArray {
        this@toJson.forEach { preset ->
            addJsonObject {
                put("id", preset.id)
                // Absent rather than null, as before - the reader treats the two the same either way.
                preset.name?.let { put("name", it) }
                put("reason", preset.reason.text)
                put("targetValue", preset.targetValue)
                put("duration", preset.duration)
                put("isDeletable", preset.isDeletable)
            }
        }
    }.toString()

/**
 * Get all TT presets from preferences.
 */
fun Preferences.ttPresets(): List<TTPreset> =
    get(StringNonKey.TempTargetPresets).toTTPresets()

/**
 * Get TT preset target value in mg/dL for the given reason.
 * Returns default value if preset not found.
 */
fun Preferences.ttTargetMgdl(reason: TT.Reason): Double =
    ttPresets().firstOrNull { it.reason == reason }?.targetValue
        ?: defaultTTTargetMgdl(reason)

/**
 * Get TT preset duration in minutes for the given reason.
 * Returns default value if preset not found.
 */
fun Preferences.ttDurationMinutes(reason: TT.Reason): Int =
    ttPresets().firstOrNull { it.reason == reason }?.let { (it.duration / 60_000).toInt() }
        ?: defaultTTDurationMinutes(reason)

/**
 * The preset this scene action is linked to, or null when there is none.
 *
 * A scene saved before the link existed has no preset id. Its reason still names the preset when the
 * reason is activity, eating soon or hypo: there is one fixed preset for each, and it cannot be
 * deleted. A custom preset cannot be found this way, because all custom presets share one reason.
 * Such a scene stays on its stored value until the user picks the preset again.
 */
fun SceneAction.TempTarget.linkedPreset(presets: List<TTPreset>): TTPreset? =
    if (presetId != null) presets.firstOrNull { it.id == presetId }
    else presets.firstOrNull { !it.isDeletable && it.reason == reason }

/**
 * This action with the value its preset has now. The action comes back unchanged when it has no
 * preset, or the preset was deleted - the stored value is then the best one there is.
 *
 * The editor, the confirmation and the run all read the target through here, so they cannot disagree.
 */
fun SceneAction.TempTarget.withPresetValue(presets: List<TTPreset>): SceneAction.TempTarget {
    val preset = linkedPreset(presets) ?: return this
    return copy(reason = preset.reason, targetMgdl = preset.targetValue, presetId = preset.id)
}

private fun defaultTTTargetMgdl(reason: TT.Reason): Double = when (reason) {
    TT.Reason.EATING_SOON  -> Constants.DEFAULT_TT_EATING_SOON_TARGET
    TT.Reason.ACTIVITY     -> Constants.DEFAULT_TT_ACTIVITY_TARGET
    TT.Reason.HYPOGLYCEMIA -> Constants.DEFAULT_TT_HYPO_TARGET
    else                   -> Constants.DEFAULT_TT_EATING_SOON_TARGET
}

private fun defaultTTDurationMinutes(reason: TT.Reason): Int = when (reason) {
    TT.Reason.EATING_SOON  -> Constants.DEFAULT_TT_EATING_SOON_DURATION
    TT.Reason.ACTIVITY     -> Constants.DEFAULT_TT_ACTIVITY_DURATION
    TT.Reason.HYPOGLYCEMIA -> Constants.DEFAULT_TT_HYPO_DURATION
    else                   -> Constants.DEFAULT_TT_EATING_SOON_DURATION
}
