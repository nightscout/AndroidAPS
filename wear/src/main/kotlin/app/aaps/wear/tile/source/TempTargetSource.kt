package app.aaps.wear.tile.source

import android.content.Context
import android.content.res.Resources
import androidx.compose.ui.graphics.toArgb
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.ActionTempTargetPreCheck
import app.aaps.core.interfaces.rx.weardata.EventData.ActionTempTargetPreCheck.TempTargetCommand
import app.aaps.core.interfaces.rx.weardata.EventData.TempTargetPresetList.Kind
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.wear.R
import app.aaps.wear.interaction.actions.BackgroundActionActivity
import app.aaps.wear.interaction.actions.TempTargetActivity
import app.aaps.wear.interaction.actions.TempTargetOwnPresetColor
import app.aaps.wear.interaction.actions.TempTargetPickerActivity
import app.aaps.wear.interaction.actions.storedTempTargetPresets
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/** The start of the setting name of a preset that the user made on the phone. The id of the preset follows. */
internal const val PRESET_SETTING_PREFIX = "preset:"

@SingleIn(AppScope::class)
@Inject
class TempTargetSource(context: Context, sp: SP, aapsLogger: AAPSLogger) : StaticTileSource(context, sp, aapsLogger) {

    override val preferencePrefix = "tile_tempt_"

    override fun getActions(resources: Resources): List<StaticAction> {
        val message = resources.getString(R.string.action_tempt_confirmation)
        return listOf(
            StaticAction(
                settingName = "activity",
                buttonText = resources.getString(R.string.temp_target_activity),
                iconRes = R.drawable.ic_target_activity,
                activityClass = BackgroundActionActivity::class.java.name,
                message = message,
                // actionString = "temptarget false 90 8.0 8.0",
                // actionString = "temptarget preset activity",
                action = EventData.ActionTempTargetPreCheck(EventData.ActionTempTargetPreCheck.TempTargetCommand.PRESET_ACTIVITY)
            ),
            StaticAction(
                settingName = "eating_soon",
                buttonText = resources.getString(R.string.temp_target_eating_soon),
                iconRes = R.drawable.ic_target_eatingsoon,
                activityClass = BackgroundActionActivity::class.java.name,
                message = message,
                // actionString = "temptarget false 45 4.5 4.5",
                // actionString = "temptarget preset eating",
                action = EventData.ActionTempTargetPreCheck(EventData.ActionTempTargetPreCheck.TempTargetCommand.PRESET_EATING)
            ),
            StaticAction(
                settingName = "hypo",
                buttonText = resources.getString(R.string.temp_target_hypo),
                iconRes = R.drawable.ic_target_hypo,
                activityClass = BackgroundActionActivity::class.java.name,
                message = message,
                // actionString = "temptarget false 45 7.0 7.0",
                // actionString = "temptarget preset hypo",
                action = EventData.ActionTempTargetPreCheck(EventData.ActionTempTargetPreCheck.TempTargetCommand.PRESET_HYPO)
            ),
            StaticAction(
                settingName = "manual",
                buttonText = resources.getString(R.string.temp_target_manual),
                iconRes = R.drawable.ic_target_manual,
                activityClass = TempTargetActivity::class.java.name,
                action = null
            ),
            // Cancel can be used only while a temp target runs. Without one the button stays in its place, gray:
            // a button that came and went made the other buttons move, and it came late when the tile opened.
            // `DataHandlerWear` writes the flag from the status of the phone and then updates this tile.
            StaticAction(
                settingName = "cancel",
                buttonText = resources.getString(R.string.temp_target_cancel),
                iconRes = R.drawable.ic_target_cancel,
                activityClass = BackgroundActionActivity::class.java.name,
                message = message,
                //actionString = "temptarget cancel",
                action = EventData.ActionTempTargetPreCheck(EventData.ActionTempTargetPreCheck.TempTargetCommand.CANCEL),
                enabled = sp.getBoolean(R.string.key_temp_target_active, false)
            ),
            // Opens the picker with all presets of the phone: the tile has only four places
            StaticAction(
                settingName = "picker",
                buttonText = resources.getString(R.string.temp_target_tile_presets),
                iconRes = R.drawable.ic_temptarget_flat,
                activityClass = TempTargetPickerActivity::class.java.name,
                action = null
            )
        ) + ownPresetActions(resources, message)
    }

    /**
     * One action for each preset that the user made on the phone, in the order of the phone. The three fixed
     * presets of the phone list are not added: they have their own actions above. A preset that is deleted on
     * the phone is not in the list any more, so its place on the tile becomes empty.
     */
    private fun ownPresetActions(resources: Resources, message: String): List<StaticAction> =
        storedTempTargetPresets(sp).filter { it.kind == Kind.CUSTOM }.map { preset ->
            StaticAction(
                settingName = PRESET_SETTING_PREFIX + preset.id,
                buttonText = preset.title.ifBlank { resources.getString(R.string.loop_status_temp_target) },
                iconRes = R.drawable.ic_target_manual,
                activityClass = BackgroundActionActivity::class.java.name,
                message = message,
                action = ActionTempTargetPreCheck(TempTargetCommand.PRESET_ID, presetId = preset.id),
                iconTint = TempTargetOwnPresetColor.toArgb()
            )
        }

    override fun getResourceReferences(resources: Resources): List<Int> {
        return getActions(resources).map { it.iconRes }
    }

    override fun getDefaultConfig(): Map<String, String> {
        return mapOf(
            "tile_tempt_1" to "activity",
            "tile_tempt_2" to "eating_soon",
            "tile_tempt_3" to "hypo",
            "tile_tempt_4" to "manual"
        )
    }
}
