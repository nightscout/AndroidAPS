package app.aaps.wear.interaction.actions

import android.os.Bundle
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.wear.R
import app.aaps.wear.interaction.utils.MenuListActivity
import app.aaps.core.interfaces.R as InterfacesR

/**
 * One row of the profile picker.
 *
 * @param name the name of the profile, as the phone has it in its profile list
 * @param runsNow true for the profile that runs now
 */
internal data class ProfileChoice(val name: String, val runsNow: Boolean) {

    /**
     * The name that the watch sends to the phone, or null for the profile that runs now.
     *
     * Without a name the phone changes the profile that runs, as it did before the picker. With a name it takes
     * the profile of that name from the profile list. For the profile that runs, that could start edits of the
     * list that the user did not activate yet, only because the wearer changed a percentage.
     */
    val nameForPhone: String? get() = if (runsNow) null else name
}

/**
 * The rows of the profile picker: the stored profiles in the order of the phone, with the profile that runs
 * now marked. When the profile that runs is not in the list (it was deleted or renamed after the switch), it is
 * the first row, so the wearer can still change its percentage and timeshift.
 *
 * @param profiles the names the phone sent. An older phone sends none.
 * @param activeProfile the name of the profile that runs now, or null when the phone did not send it
 */
internal fun profileChoices(profiles: List<String>, activeProfile: String?): List<ProfileChoice> = buildList {
    if (activeProfile != null && activeProfile !in profiles) add(ProfileChoice(activeProfile, runsNow = true))
    profiles.forEach { add(ProfileChoice(it, runsNow = it == activeProfile)) }
}

/**
 * True when the wearer has a choice: there is a profile other than the one that runs now. With one profile,
 * and with an older phone that sends no list, the watch opens the profile switch dialog directly, as before.
 */
internal fun EventData.ActionProfileSwitchOpenActivity.offersChoice(): Boolean = profileChoices(profiles, activeProfile).size > 1

/**
 * Picker with the profiles of the phone. "Profile switch" in the Manage list of the menu and on the actions tile
 * ask the phone for the data, and the answer of the phone opens this picker (see `DataHandlerWear`).
 *
 * The header shows the profile that runs now, with its percentage and timeshift when they are not 100 % and 0.
 * A row opens the profile switch dialog ([ProfileSwitchActivity]) for that profile: with the values in use for
 * the profile that runs, and with 100 % and no timeshift for another profile. The phone asks the wearer to
 * confirm after the dialog, so the picker has no confirm step.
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
        subtitle = data.activeProfile
        val percentage = getString(R.string.loop_status_profile_percentage_value, data.percentage)
        val timeshift = getString(R.string.loop_status_profile_timeshift_value, data.timeShift)
        subtitleSecondary = when {
            data.activeProfile == null                   -> null
            data.percentage != 100 && data.timeShift != 0 -> getString(InterfacesR.string.values_with_slash, percentage, timeshift)
            data.percentage != 100                       -> percentage
            data.timeShift != 0                          -> timeshift
            else                                         -> null
        }
    }

    override fun provideElements(): List<MenuItem> {
        choices = data?.let { profileChoices(it.profiles, it.activeProfile) } ?: emptyList()
        return choices.map {
            MenuItem(
                actionIcon = R.drawable.ic_profile_switch,
                actionItem = it.name,
                secondaryLabel = if (it.runsNow) getString(R.string.profile_picker_active) else null
            )
        }
    }

    override fun doAction(position: String) {
        val data = data ?: return
        val choice = choices.firstOrNull { it.name == position } ?: return
        startActivity(
            if (choice.runsNow) ProfileSwitchActivity.intent(this, data.percentage, data.timeShift, profileName = null)
            else ProfileSwitchActivity.intent(this, PERCENTAGE_OF_NEW_PROFILE, TIMESHIFT_OF_NEW_PROFILE, profileName = choice.nameForPhone)
        )
        finish()
    }

    companion object {

        /** Intent extra: the serialized [EventData.ActionProfileSwitchOpenActivity] of the phone. */
        const val EXTRA_DATA = "profile_switch_data"

        /** A switch to another profile starts with the profile as it is stored, as on the phone. */
        private const val PERCENTAGE_OF_NEW_PROFILE = 100
        private const val TIMESHIFT_OF_NEW_PROFILE = 0
    }
}
