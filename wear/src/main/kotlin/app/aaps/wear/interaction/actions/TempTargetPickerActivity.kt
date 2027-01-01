package app.aaps.wear.interaction.actions

import android.content.Intent
import android.os.Bundle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.lifecycleScope
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventWearToMobile
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.ActionTempTargetPreCheck
import app.aaps.core.interfaces.rx.weardata.EventData.ActionTempTargetPreCheck.TempTargetCommand
import app.aaps.core.interfaces.rx.weardata.EventData.TempTargetPresetList.Kind
import app.aaps.core.interfaces.rx.weardata.EventData.TempTargetPresetList.PresetEntry
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.wear.R
import app.aaps.wear.comm.DataLayerListenerServiceWear
import app.aaps.wear.complications.TargetComplication
import app.aaps.wear.data.ComplicationDataRepository
import app.aaps.wear.interaction.activities.AutosensTargetColor
import app.aaps.wear.interaction.activities.TempTargetColor
import app.aaps.wear.interaction.utils.MenuListActivity
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** One row of the temp target picker. */
internal sealed interface TempTargetChoice {

    /** Different for each row of one list. The menu finds the tapped row by it. */
    val key: String

    /** Ends the temp target that runs. */
    data object Cancel : TempTargetChoice {

        override val key = "cancel"
    }

    /** A preset of the list the phone sent. */
    data class Preset(val entry: PresetEntry) : TempTargetChoice {

        override val key = "preset:${entry.id}"
    }

    /** One of the three fixed presets by its own command, for a phone that sends no list. */
    data class Fixed(val command: TempTargetCommand) : TempTargetChoice {

        override val key = "fixed:${command.name}"
    }

    /** Opens the dialog where the wearer sets the duration and the target. */
    data object Custom : TempTargetChoice {

        override val key = "custom"
    }
}

/** The purple of the phone (dark theme) for a preset that the user made. The picker and the tile use it. */
internal val TempTargetOwnPresetColor = Color(0xFFBA68C8)

/** The preset list the phone sent last, as the watch stored it. It is empty before the first list. */
internal fun storedTempTargetPresets(sp: SP): List<PresetEntry> =
    (EventData.deserialize(sp.getString(R.string.key_temp_target_presets, "")) as? EventData.TempTargetPresetList)?.entries ?: emptyList()

/** The fixed presets in the order the phone shows them. */
private val FIXED_PRESETS = listOf(TempTargetCommand.PRESET_EATING, TempTargetCommand.PRESET_ACTIVITY, TempTargetCommand.PRESET_HYPO)

/**
 * The rows of the picker, from the top: Cancel while a temp target runs, the presets in the phone's order, and
 * the custom temp target.
 *
 * @param presets the list the phone sent. It is empty with an older phone, and then the three fixed presets show.
 * @param tempTargetActive whether a temp target runs now
 */
internal fun tempTargetChoices(presets: List<PresetEntry>, tempTargetActive: Boolean): List<TempTargetChoice> = buildList {
    if (tempTargetActive) add(TempTargetChoice.Cancel)
    if (presets.isEmpty()) FIXED_PRESETS.forEach { add(TempTargetChoice.Fixed(it)) }
    else presets.forEach { add(TempTargetChoice.Preset(it)) }
    add(TempTargetChoice.Custom)
}

/** What the watch sends to the phone for this row, or null for the row that opens the dialog. */
internal fun TempTargetChoice.toCommand(): ActionTempTargetPreCheck? = when (this) {
    TempTargetChoice.Cancel    -> ActionTempTargetPreCheck(TempTargetCommand.CANCEL)
    is TempTargetChoice.Preset -> ActionTempTargetPreCheck(TempTargetCommand.PRESET_ID, presetId = entry.id)
    is TempTargetChoice.Fixed  -> ActionTempTargetPreCheck(command)
    TempTargetChoice.Custom    -> null
}

/**
 * Picker with the temp targets the wearer can start. A tap on a temp target complication opens it (see
 * `ComplicationAction.TEMP_TARGET`), and so do "Temp Target" in the Manage list of the menu,
 * "Temp Target" on the actions tile and the "Presets" button of the temp target tile.
 *
 * The header shows the target in use now. The rows are the phone's presets in the phone's order, a custom temp
 * target ([TempTargetActivity]) and, while a temp target runs, Cancel. A row sends its command through
 * [BackgroundActionActivity], as the temp target tile does. The phone asks the wearer to confirm on the watch,
 * so the picker has no confirm step.
 *
 * While a scene runs, the scene owns the temp target. The picker still opens, because a Hypo temp target is allowed
 * then. Each other row opens the scene picker and sends nothing: [BackgroundActionActivity] and
 * [TempTargetActivity] decide that, see `isOwnedByRunningScene`.
 *
 * On open it shows what the watch has stored. It also asks the phone for the presets and the status, and shows
 * them when the answer comes.
 *
 * After a choice the picker closes when a complication or a tile opened it, and stays when the menu opened it
 * (see `finishAfterChoice`).
 */
class TempTargetPickerActivity : MenuListActivity() {

    @Inject lateinit var complicationDataRepository: ComplicationDataRepository

    private var presets: List<PresetEntry>? = null
    private var tempTargetActive: Boolean? = null
    private var choices: List<TempTargetChoice> = emptyList()

    /** True when the phone answered. The stored status is older and must not replace the answer. */
    private var statusFromPhone = false

    override fun onCreate(savedInstanceState: Bundle?) {
        setTitle(R.string.loop_status_temp_target)
        super.onCreate(savedInstanceState)
        if (closedWhileWearControlIsOff()) return
        // Built from the event directly: reading SP here could race with the SP write of DataHandlerWear for
        // the same event. lifecycleScope is Main and ends with the activity.
        rxBus.toFlow(EventData.TempTargetPresetList::class)
            .collectResilient(lifecycleScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) {
                presets = it.entries
                refreshElements()
            }
        rxBus.toFlow(EventData.Status::class)
            .collectResilient(lifecycleScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) {
                // Only the own dataset counts: the picker cannot change a temp target of an external instance
                if (it.dataset == 0) {
                    statusFromPhone = true
                    showStatus(it)
                }
            }
        rxBus.send(EventWearToMobile(EventData.TempTargetPresetRequest(System.currentTimeMillis())))
        // The status in memory is there for the first frame. The read of the store gives its answer a moment after
        // the screen is drawn, and the line with the target then came in a blink after the title.
        val inMemory = complicationDataRepository.ownStatus
        if (inMemory != null) showStatus(inMemory)
        else lifecycleScope.launch {
            val stored = complicationDataRepository.complicationData.first().statusData
            if (!statusFromPhone) showStatus(stored)
        }
    }

    /** The target in use under the title, with the time left and the scene icon for a temp target. */
    private fun showStatus(status: EventData.Status) {
        val active = status.tempTargetDuration >= 0
        if (active != tempTargetActive) {
            tempTargetActive = active
            refreshElements()
        }
        subtitle = status.tempTarget.takeIf { it.isNotBlank() }?.let {
            getString(R.string.temp_target_picker_target, it, glucoseUnitLabel(sp.getBoolean(R.string.key_units_mgdl, true)))
        }
        subtitleColor = when (status.tempTargetLevel) {
            LEVEL_TEMP_TARGET -> TempTargetColor
            LEVEL_ADJUSTED    -> AutosensTargetColor
            else              -> null
        }
        // A temp target without an end (a scene without a duration) has no time to show
        val minutesLeft = status.tempTargetDuration.takeIf { TargetComplication.hasEnd(it) }?.let { (it / MS_PER_MINUTE).toInt() }
        subtitleSecondary =
            if (subtitle != null && minutesLeft != null) getString(R.string.loop_status_duration_remaining, formatDurationMinutes(this, minutesLeft))
            else null
        subtitleSecondaryIcon = if (subtitleSecondary != null && status.tempTargetFromScene) R.drawable.ic_scene_purple else null
    }

    override fun provideElements(): List<MenuItem> {
        val list = presets ?: storedTempTargetPresets(sp).also { presets = it }
        val active = tempTargetActive ?: sp.getBoolean(R.string.key_temp_target_active, false).also { tempTargetActive = it }
        choices = tempTargetChoices(list, active)
        return choices.map { it.toMenuItem() }
    }

    /** The list the watch stored when the phone last sent it, or an empty list. */
    private fun TempTargetChoice.toMenuItem(): MenuItem = when (this) {
        TempTargetChoice.Cancel    -> MenuItem(R.drawable.ic_target_cancel, getString(R.string.temp_target_cancel), key = key)

        is TempTargetChoice.Preset -> MenuItem(
            actionIcon = entry.kind.iconRes(),
            actionItem = entry.title.ifBlank { getString(R.string.loop_status_temp_target) },
            iconTint = if (entry.kind == Kind.CUSTOM) TempTargetOwnPresetColor.toArgb() else null,
            secondaryLabel = getString(R.string.temp_target_preset_detail, entry.target, formatDurationMinutes(this@TempTargetPickerActivity, entry.durationMinutes)),
            key = key
        )

        is TempTargetChoice.Fixed  -> MenuItem(
            actionIcon = when (command) {
                TempTargetCommand.PRESET_EATING   -> R.drawable.ic_target_eatingsoon
                TempTargetCommand.PRESET_ACTIVITY -> R.drawable.ic_target_activity
                else                              -> R.drawable.ic_target_hypo
            },
            actionItem = getString(
                when (command) {
                    TempTargetCommand.PRESET_EATING   -> R.string.temp_target_eating_soon
                    TempTargetCommand.PRESET_ACTIVITY -> R.string.temp_target_activity
                    else                              -> R.string.temp_target_hypo
                }
            ),
            key = key
        )

        TempTargetChoice.Custom    -> MenuItem(R.drawable.ic_target_manual, getString(R.string.temp_target_custom), key = key)
    }

    private fun Kind.iconRes(): Int = when (this) {
        Kind.EATING_SOON -> R.drawable.ic_target_eatingsoon
        Kind.ACTIVITY    -> R.drawable.ic_target_activity
        Kind.HYPO        -> R.drawable.ic_target_hypo
        Kind.CUSTOM      -> R.drawable.ic_target_manual
    }

    override fun doAction(position: String) {
        val choice = choices.firstOrNull { it.key == position } ?: return
        val command = choice.toCommand()
        val intent =
            if (command == null) Intent(this, TempTargetActivity::class.java)
            else Intent(this, BackgroundActionActivity::class.java).apply {
                putExtra(DataLayerListenerServiceWear.KEY_ACTION, command.serialize())
                putExtra(DataLayerListenerServiceWear.KEY_MESSAGE, getString(R.string.action_tempt_confirmation))
            }
        startActivity(intent)
        finishAfterChoice()
    }

    /** Back on the picker after a choice: the presets and the target in use as they are now. */
    override fun onShownAgain() {
        rxBus.send(EventWearToMobile(EventData.TempTargetPresetRequest(System.currentTimeMillis())))
    }

    private companion object {

        /** `EventData.Status.tempTargetLevel`: a temp target runs. */
        const val LEVEL_TEMP_TARGET = 2

        /** `EventData.Status.tempTargetLevel`: the loop changed the profile's target. */
        const val LEVEL_ADJUSTED = 1

        const val MS_PER_MINUTE = 60_000L
    }
}
