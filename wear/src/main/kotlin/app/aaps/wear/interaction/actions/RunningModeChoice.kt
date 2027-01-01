package app.aaps.wear.interaction.actions

import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.wear.R

/**
 * The choice of a running mode as the phone must get it.
 *
 * A tile keeps its actions until it is drawn again, and the duration screen can stay open. In that time the
 * phone can send a new list of running modes, with a new time stamp and with other modes at the positions. The
 * phone refuses a choice with an old time stamp ("Please try again"). To spare the wearer that error, the choice
 * moves to the [newest] list. It must then keep the mode, not the position:
 *
 * - The chosen mode is in the newest list: the choice gets the time stamp of that list and the position of the
 *   mode in it.
 * - The chosen mode is not in the newest list, or the watch has no list: the choice stays as it is. The phone
 *   refuses its old time stamp.
 * - The choice has no mode (a tile that an older app drew): the choice stays as it is, for the same reason.
 */
internal fun EventData.RunningModeSelected.forNewestList(newest: EventData.RunningModeList?): EventData.RunningModeSelected {
    val chosen = mode ?: return this
    val list = newest ?: return this
    val position = list.states.indexOfFirst { it.state == chosen }
    return if (position >= 0) copy(timeStamp = list.timeStamp, index = position) else this
}

/** The newest list of running modes that the phone sent, or null when the watch has none. */
internal fun storedRunningModes(sp: SP): EventData.RunningModeList? =
    EventData.deserialize(sp.getString(R.string.key_running_mode_data, "")) as? EventData.RunningModeList
