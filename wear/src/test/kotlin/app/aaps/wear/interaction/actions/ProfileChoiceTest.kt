package app.aaps.wear.interaction.actions

import app.aaps.core.interfaces.rx.weardata.EventData
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The rows of the profile picker ([profileChoices]), what a row sends, and when the picker opens ([offersChoice]). */
class ProfileChoiceTest {

    private fun answer(profiles: List<String>, activeProfile: String?) =
        EventData.ActionProfileSwitchOpenActivity(timeShift = 0, percentage = 100, duration = 0, profiles = profiles, activeProfile = activeProfile)

    @Test
    fun `the profiles keep the order of the phone and the one that runs is marked`() {
        assertThat(profileChoices(listOf("Day", "Night", "Sick"), activeProfile = "Night")).containsExactly(
            ProfileChoice("Day", runsNow = false),
            ProfileChoice("Night", runsNow = true),
            ProfileChoice("Sick", runsNow = false)
        ).inOrder()
    }

    @Test
    fun `a running profile that is not in the list is the first row`() {
        // It was deleted or renamed after the switch. The wearer can still change its percentage.
        assertThat(profileChoices(listOf("Day", "Night"), activeProfile = "Old")).containsExactly(
            ProfileChoice("Old", runsNow = true),
            ProfileChoice("Day", runsNow = false),
            ProfileChoice("Night", runsNow = false)
        ).inOrder()
    }

    @Test
    fun `the profile that runs is sent without a name, another profile with its name`() {
        // No name = change the profile that runs, as before the picker. A name = take that profile from the list.
        assertThat(ProfileChoice("Night", runsNow = true).nameForPhone).isNull()
        assertThat(ProfileChoice("Day", runsNow = false).nameForPhone).isEqualTo("Day")
    }

    @Test
    fun `two profiles open the picker`() {
        assertThat(answer(listOf("Day", "Night"), activeProfile = "Day").offersChoice()).isTrue()
    }

    @Test
    fun `one profile that runs opens the dialog directly`() {
        assertThat(answer(listOf("Day"), activeProfile = "Day").offersChoice()).isFalse()
    }

    @Test
    fun `an older phone that sends no list opens the dialog directly`() {
        assertThat(answer(emptyList(), activeProfile = null).offersChoice()).isFalse()
    }

    @Test
    fun `one stored profile and another one that runs open the picker`() {
        assertThat(answer(listOf("Day"), activeProfile = "Old").offersChoice()).isTrue()
    }

    @Test
    fun `an answer of an older phone is read with no list`() {
        // An answer without the two new fields is what an older phone sends
        val fromOlderPhone = EventData.ActionProfileSwitchOpenActivity(timeShift = 1, percentage = 110, duration = 0).serialize()

        assertThat(fromOlderPhone).doesNotContain("profiles")
        assertThat(fromOlderPhone).doesNotContain("activeProfile")
        assertThat(EventData.deserialize(fromOlderPhone)).isEqualTo(EventData.ActionProfileSwitchOpenActivity(timeShift = 1, percentage = 110, duration = 0))
    }

    @Test
    fun `a request of an older watch is read with no profile name`() {
        val fromOlderWatch = EventData.ActionProfileSwitchPreCheck(timeShift = 0, percentage = 120, duration = 60).serialize()

        assertThat(fromOlderWatch).doesNotContain("profileName")
        assertThat((EventData.deserialize(fromOlderWatch) as EventData.ActionProfileSwitchPreCheck).profileName).isNull()
    }
}
