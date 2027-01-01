package app.aaps.wear.interaction.actions

import android.os.Bundle
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.lifecycleScope
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventWearToMobile
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.RunningModeList.AvailableRunningMode.RunningMode
import app.aaps.core.interfaces.rx.weardata.LoopStatusData
import app.aaps.wear.R
import app.aaps.wear.data.ComplicationDataRepository
import app.aaps.wear.interaction.utils.MenuListActivity
import app.aaps.wear.tile.Action
import app.aaps.wear.tile.source.RunningModeSource
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Small picker with the allowed running-mode changes. Opened by a tap on the
 * running-mode complication (see `ComplicationAction.RUNNING_MODE`).
 *
 * The rows reuse the tile's launch contract wholesale ([RunningModeSource.getSelectedActions]):
 * timed modes open [RunningModeTimedActivity], the others go through [BackgroundActionActivity].
 * Both re-read the latest list timestamp from SP at send time, and the phone parks the change
 * for a wear confirmation - so the picker itself needs no confirm step.
 *
 * Works standalone: on open it shows the SP-cached list, asks the phone for a fresh
 * [EventData.RunningModeList] and refreshes the rows when the answer arrives.
 *
 * While it is open it follows the status of the phone: a mode change shows in the header at once, and the
 * picker asks for the list again, because the modes the wearer can choose depend on the mode in use.
 *
 * After a choice the picker closes when the complication opened it, and stays when the menu opened
 * it (see `finishAfterChoice`).
 */
class RunningModePickerActivity : MenuListActivity() {

    @Inject lateinit var runningModeSource: RunningModeSource
    @Inject lateinit var complicationDataRepository: ComplicationDataRepository

    private var modeList: EventData.RunningModeList? = null
    private var rows: List<PickerRow> = emptyList()

    /** The status the phone sent while the picker is open. The stored status is older and must not replace it. */
    private var statusFromPhone: EventData.Status? = null

    /** The mode that the header shows, or null before the first status. */
    private var shownMode: LoopStatusData.LoopMode? = null

    private class PickerRow(val label: String, val iconTint: Int, val action: Action)

    override fun onCreate(savedInstanceState: Bundle?) {
        setTitle(R.string.label_running_mode_title)
        super.onCreate(savedInstanceState)
        if (closedWhileWearControlIsOff()) return
        // Refresh the rows when a fresh list arrives. Built from the event payload directly -
        // reading SP here could race with DataHandlerWear's SP write for the same event.
        // lifecycleScope is Main and dies with the activity.
        rxBus.toFlow(EventData.RunningModeList::class)
            .collectResilient(lifecycleScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) {
                modeList = it
                refreshElements()
                updateSubtitle()
            }
        // The phone sends a status when the mode changes: after a choice of the wearer, when the pump has done it,
        // and after a change on the phone. Without this the picker showed the mode from before the change until
        // the wearer opened it again.
        rxBus.toFlow(EventData.Status::class)
            .collectResilient(lifecycleScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) {
                // Only the own dataset counts: the picker cannot change the mode of an external instance
                if (it.dataset == 0) {
                    val modeChanged = shownMode != null && it.loopMode != shownMode
                    statusFromPhone = it
                    showStatus(it)
                    // The modes that the wearer can choose depend on the mode in use
                    if (modeChanged) rxBus.send(EventWearToMobile(EventData.RunningModeRequest(System.currentTimeMillis())))
                }
            }
        rxBus.send(EventWearToMobile(EventData.RunningModeRequest(System.currentTimeMillis())))
        updateSubtitle()
    }

    /**
     * Shows the mode in use from the newest status: the one the phone sent while the picker is open, or the one in
     * memory. That one is there for the first frame. Only with none in memory the store is read, and its answer
     * comes a moment after the screen is drawn.
     */
    private fun updateSubtitle() {
        val known = statusFromPhone ?: complicationDataRepository.ownStatus
        if (known != null) showStatus(known)
        else lifecycleScope.launch {
            val stored = complicationDataRepository.complicationData.first().statusData
            showStatus(statusFromPhone ?: stored)
        }
    }

    /** The mode in use under the title, with the remaining time when the mode is temporary. */
    private fun showStatus(status: EventData.Status) {
        shownMode = status.loopMode
        val modeLabel = status.loopMode.labelRes()?.let { getString(it) }
        val remaining = status.modeEndTime?.let { ((it - System.currentTimeMillis()) / 60_000).toInt() }?.takeIf { it > 0 }
        subtitle = modeLabel
        subtitleColor = if (modeLabel != null) status.loopMode.toTextColor() else null
        subtitleSecondary = if (modeLabel != null && remaining != null)
            getString(R.string.loop_status_duration_remaining, formatDurationMinutes(this, remaining))
        else null
        // The scene icon after the remaining time when the active scene set this mode, as in Loop Status
        subtitleSecondaryIcon = if (subtitleSecondary != null && status.modeFromScene) R.drawable.ic_scene_purple else null
    }

    @StringRes
    private fun LoopStatusData.LoopMode.labelRes(): Int? = when (this) {
        LoopStatusData.LoopMode.CLOSED         -> R.string.loop_status_closed
        LoopStatusData.LoopMode.OPEN           -> R.string.loop_status_open
        LoopStatusData.LoopMode.LGS            -> R.string.loop_status_lgs
        LoopStatusData.LoopMode.DISABLED       -> R.string.loop_status_disabled
        LoopStatusData.LoopMode.SUSPENDED      -> R.string.loop_status_suspended
        LoopStatusData.LoopMode.PUMP_SUSPENDED -> R.string.loop_status_pump_suspended
        LoopStatusData.LoopMode.DST_SUSPENDED  -> R.string.loop_status_dst_suspended
        LoopStatusData.LoopMode.DISCONNECTED   -> R.string.loop_status_disconnected
        LoopStatusData.LoopMode.SUPERBOLUS     -> R.string.loop_status_superbolus
        LoopStatusData.LoopMode.UNKNOWN        -> null
    }

    override fun provideElements(): List<MenuItem> {
        val list = modeList ?: runningModeSource.currentModes().also { modeList = it }
        // getSelectedActions is aligned with list.states by index. Pair state and action FIRST,
        // then sort for display - the selection index inside each action keeps pointing at the
        // phone's list position. Explicit icon tint: the ic_loop_* drawables carry a theme tint
        // that would otherwise paint every icon in the same color instead of the tile colors.
        rows = runningModeSource.getSelectedActions(list)
            .mapIndexed { index, action -> list.states[index].state to action }
            .sortedBy { (state, _) -> state.pickerOrder() }
            .map { (state, action) -> PickerRow(getString(state.labelRes()), state.colorArgb(), action) }
        return rows.map { MenuItem(it.action.iconRes, it.label, iconTint = it.iconTint) }
    }

    /** Display order in the picker: the way back to normal looping first, then the temporary modes. */
    private fun RunningMode.pickerOrder(): Int = when (this) {
        RunningMode.LOOP_CLOSED       -> 0
        RunningMode.LOOP_RESUME       -> 1
        RunningMode.PUMP_RECONNECT    -> 2
        RunningMode.PUMP_DISCONNECT   -> 3
        RunningMode.LOOP_USER_SUSPEND -> 4
        RunningMode.LOOP_LGS          -> 5
        RunningMode.LOOP_OPEN         -> 6
        RunningMode.LOOP_DISABLE      -> 7
        else                          -> 8
    }

    override fun doAction(position: String) {
        val row = rows.firstOrNull { it.label == position } ?: return
        open(row.action)
        finishAfterChoice()
    }

    /** Back on the picker after a choice: the modes the wearer can choose now, and the mode in use. */
    override fun onShownAgain() {
        rxBus.send(EventWearToMobile(EventData.RunningModeRequest(System.currentTimeMillis())))
        updateSubtitle()
    }

    /** Same colors as the tile icons (suspend icon is red; LoopSuspendedColor yellow is only for text). */
    private fun RunningMode.colorArgb(): Int = when (this) {
        RunningMode.LOOP_CLOSED       -> LoopClosedColor.toArgb()
        RunningMode.LOOP_LGS          -> LoopLgsColor.toArgb()
        RunningMode.LOOP_OPEN         -> LoopOpenColor.toArgb()
        RunningMode.LOOP_DISABLE      -> LoopDisabledColor.toArgb()
        RunningMode.LOOP_USER_SUSPEND -> LoopDisabledColor.toArgb()
        RunningMode.PUMP_DISCONNECT   -> LoopDisconnectedColor.toArgb()
        RunningMode.LOOP_RESUME,
        RunningMode.PUMP_RECONNECT    -> LoopClosedColor.toArgb()
        else                          -> LoopUnknownColor.toArgb()
    }

    @StringRes
    private fun RunningMode.labelRes(): Int = when (this) {
        RunningMode.LOOP_CLOSED       -> R.string.loop_status_closed
        RunningMode.LOOP_LGS          -> R.string.loop_status_lgs
        RunningMode.LOOP_OPEN         -> R.string.loop_status_open
        RunningMode.LOOP_DISABLE      -> R.string.loop_status_disabled
        RunningMode.LOOP_USER_SUSPEND -> R.string.title_activity_suspend_loop
        RunningMode.PUMP_DISCONNECT   -> R.string.title_activity_disconnect_pump
        RunningMode.LOOP_RESUME       -> R.string.running_mode_resume
        RunningMode.PUMP_RECONNECT    -> R.string.running_mode_reconnect
        // Not selectable - the phone never sends these in the list
        else                          -> R.string.loop_status_unknown
    }
}
