package app.aaps.wear.interaction.actions

import android.os.Bundle
import android.text.format.DateFormat
import androidx.lifecycle.lifecycleScope
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventWearToMobile
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.ActionProfileSwitchSendInitialData.Use
import app.aaps.core.interfaces.rx.weardata.ProfileInfo
import app.aaps.wear.R
import app.aaps.wear.interaction.activities.ProfileAccentColor
import app.aaps.wear.interaction.activities.TempTargetColor
import app.aaps.wear.interaction.utils.MenuListActivity
import kotlinx.coroutines.CoroutineStart
import java.util.Date
import app.aaps.core.interfaces.R as InterfacesR

/**
 * One row of the profile picker.
 *
 * @param name the name of the profile, as the phone has it in its profile list
 * @param runsNow true for the profile that runs now
 * @param stored true when the profile is in the profile list of the phone. Only the profile that runs can be
 * missing there: it was deleted or renamed after the switch.
 */
internal data class ProfileChoice(val name: String, val runsNow: Boolean, val stored: Boolean = true) {

    /**
     * The name that the watch sends to the phone, or null for a profile that the phone does not have in its list.
     *
     * The profile that runs goes with its name too. Without a name the phone changes its last profile switch that
     * has no end. While a temporary switch to another profile runs, that is not the profile that runs: the wearer
     * changed "Night", the confirmation said "Night", and the phone made a switch to "Day".
     *
     * Without a name for the profile that is not in the list, the phone does what it did before the picker, and
     * tells the wearer when it cannot.
     */
    val nameForPhone: String? get() = if (stored) name else null
}

/**
 * The rows of the profile picker: the profile that runs now first, then the other stored profiles in the order
 * of the phone. The profile that runs is the first row also when it is not in the list (it was deleted or renamed
 * after the switch).
 *
 * @param profiles the names the phone sent. An older phone sends none.
 * @param activeProfile the name of the profile that runs now, or null when the phone did not send it
 */
internal fun profileChoices(profiles: List<String>, activeProfile: String?): List<ProfileChoice> = buildList {
    if (activeProfile != null) add(ProfileChoice(activeProfile, runsNow = true, stored = activeProfile in profiles))
    profiles.filter { it != activeProfile }.forEach { add(ProfileChoice(it, runsNow = false)) }
}

/** The rows of the picker for this answer of the phone. */
internal fun EventData.ActionProfileSwitchOpenActivity.choices(): List<ProfileChoice> = profileChoices(profiles, profile?.name)

/**
 * True when the wearer has a choice: there is a profile other than the one that runs now. With one profile,
 * and with an older phone that sends no list, the watch opens the profile switch dialog directly, as before.
 */
internal fun EventData.ActionProfileSwitchOpenActivity.offersChoice(): Boolean = choices().size > 1

/**
 * The minutes that a temporary profile switch still runs at [now], or null when the switch has no end or its
 * end is over. The phone has then put the next profile in force already.
 */
internal fun ProfileInfo.minutesLeft(now: Long): Int? =
    endTime?.let { ((it - now) / MS_PER_MINUTE).toInt() }?.takeIf { it > 0 }

/**
 * True when the profile does not run as it is stored: its percentage is not 100 %, it has a timeshift, or the
 * switch is temporary. The profile chip of the phone is yellow by the same rule.
 */
internal fun ProfileInfo.isModified(): Boolean = percentage != 100 || timeshiftHours != 0 || endTime != null

private const val MS_PER_MINUTE = 60_000L

/** The row of the profile that runs as it is stored. The colour is the one of the profile card of Loop Status. */
private val ActiveProfileRowBg = ProfileAccentColor.copy(alpha = 0.3f)

/** The row of the profile that runs with a change (see [isModified]): the yellow of its name in the header. */
private val ModifiedProfileRowBg = TempTargetColor.copy(alpha = 0.3f)

/**
 * Picker with the profiles of the phone. "Profile switch" in the Manage list of the menu and on the actions tile
 * ask the phone for the data, and the answer of the phone opens this picker (see `DataHandlerWear`).
 *
 * The first row is the profile that runs now. It has its own colour and the text "Active", as the card of the
 * active profile has on the phone.
 *
 * A header shows only while the profile runs with a change (see [isModified]). It has the same data as the profile
 * card of Loop Status: the name, the percentage and the timeshift when they are not 100 % and 0, and for a
 * temporary switch the time it still runs and the profile that returns after it. The name is yellow, as the
 * target of a temp target is in the temp target picker.
 *
 * A row opens the profile switch dialog ([ProfileSwitchActivity]) for that profile: with the values in use for
 * the profile that runs, and with 100 % and no timeshift for another profile. The phone asks the wearer to
 * confirm after the dialog, so the picker has no confirm step.
 *
 * After a choice the picker closes when a tile opened it, and stays when the menu opened it (see
 * `finishAfterChoice`). When it is new and each time it shows again it asks the phone for its data, so it shows
 * the profile that runs after a switch.
 *
 * The watch sends the name of the profile, not its place in the list. So a list that changed on the phone
 * after the picker opened cannot start another profile: the phone refuses a name that it does not have.
 *
 * While a scene runs this picker does not open: the scene owns the profile, and the menu and the tile open the
 * scene picker (see `isOwnedByRunningScene`).
 */
class ProfilePickerActivity : MenuListActivity() {

    private var data: EventData.ActionProfileSwitchOpenActivity? = null
    private var choices: List<ProfileChoice> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        setTitle(R.string.status_profile_switch)
        data = intent.getStringExtra(EXTRA_DATA)?.let { runCatching { EventData.deserialize(it) }.getOrNull() } as? EventData.ActionProfileSwitchOpenActivity
        super.onCreate(savedInstanceState)
        if (closedWhileWearControlIsOff()) return
        val data = data ?: run {
            finish()
            return
        }
        showProfile(data.profile)
        // The answer to requestData. lifecycleScope is Main and ends with the activity.
        rxBus.toFlow(EventData.ActionProfileSwitchOpenActivity::class)
            .collectResilient(lifecycleScope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) {
                if (it.use == Use.REFRESH) {
                    this.data = it
                    showProfile(it.profile)
                    refreshElements()
                }
            }
        // Also when the picker is new. The phone counts the picker as open from this request, and sends the new
        // profile when the pump has taken a switch that waits: a picker that a tile opened got none. And a picker
        // that the system made again from its old intent gets the data of now.
        requestData()
    }

    /** Asks the phone for the profile that runs and the profile list as they are now. The answer opens nothing. */
    private fun requestData() {
        rxBus.send(EventWearToMobile(EventData.ActionProfileSwitchSendInitialData(System.currentTimeMillis(), Use.REFRESH)))
    }

    /**
     * The profile that runs now under the title, as the profile card of Loop Status shows it. A profile that
     * runs as it is stored has no header: its row says all there is to say.
     */
    private fun showProfile(profile: ProfileInfo?) {
        if (profile == null || !profile.isModified()) {
            subtitle = null
            subtitleColor = null
            subtitleSecondary = null
            subtitleMoreLines = emptyList()
            return
        }
        subtitle = profile.name
        subtitleColor = TempTargetColor
        val percentage = getString(R.string.loop_status_profile_percentage_value, profile.percentage)
        val timeshift = getString(R.string.loop_status_profile_timeshift_value, profile.timeshiftHours)
        subtitleSecondary = when {
            profile.percentage != 100 && profile.timeshiftHours != 0 -> getString(InterfacesR.string.values_with_slash, percentage, timeshift)
            profile.percentage != 100                                -> percentage
            profile.timeshiftHours != 0                              -> timeshift
            else                                                     -> null
        }
        val timeLeft = profile.endTime?.let { endTime ->
            profile.minutesLeft(System.currentTimeMillis())?.let { minutes ->
                getString(R.string.loop_status_duration_until, formatDurationMinutes(this, minutes), DateFormat.getTimeFormat(this).format(Date(endTime)))
            }
        }
        val returnsTo = profile.returnsTo?.let { getString(R.string.profile_picker_returns_to, it) }
        subtitleMoreLines = listOfNotNull(timeLeft, returnsTo)
    }

    override fun provideElements(): List<MenuItem> {
        val data = data
        choices = data?.choices() ?: emptyList()
        val activeBackground = if (data?.profile?.isModified() == true) ModifiedProfileRowBg else ActiveProfileRowBg
        return choices.map {
            MenuItem(
                actionIcon = R.drawable.ic_profile_switch,
                actionItem = it.name,
                secondaryLabel = if (it.runsNow) getString(R.string.profile_picker_active) else null,
                background = if (it.runsNow) activeBackground else null
            )
        }
    }

    override fun doAction(position: String) {
        val data = data ?: return
        val choice = choices.firstOrNull { it.name == position } ?: return
        startActivity(
            if (choice.runsNow) ProfileSwitchActivity.intent(this, data.percentage, data.timeShift, profileName = choice.nameForPhone)
            else ProfileSwitchActivity.intent(this, PERCENTAGE_OF_NEW_PROFILE, TIMESHIFT_OF_NEW_PROFILE, profileName = choice.nameForPhone)
        )
        finishAfterChoice()
    }

    /** Back on the picker after a choice: the profile that runs and the profile list as they are now. */
    override fun onShownAgain() = requestData()

    companion object {

        /** Intent extra: the serialized [EventData.ActionProfileSwitchOpenActivity] of the phone. */
        const val EXTRA_DATA = "profile_switch_data"

        /** A switch to another profile starts with the profile as it is stored, as on the phone. */
        private const val PERCENTAGE_OF_NEW_PROFILE = 100
        private const val TIMESHIFT_OF_NEW_PROFILE = 0
    }
}
