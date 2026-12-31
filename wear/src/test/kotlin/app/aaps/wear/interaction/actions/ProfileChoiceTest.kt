package app.aaps.wear.interaction.actions

import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.ActionProfileSwitchSendInitialData.Use
import app.aaps.core.interfaces.rx.weardata.ProfileInfo
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The rows of the profile picker ([profileChoices]), what a row sends, and when the picker opens ([offersChoice]). */
class ProfileChoiceTest {

    private fun answer(profiles: List<String>, activeProfile: String?) =
        EventData.ActionProfileSwitchOpenActivity(
            timeShift = 0, percentage = 100, duration = 0, profiles = profiles,
            profile = activeProfile?.let { ProfileInfo(name = it, percentage = 100, timeshiftHours = 0, endTime = null, returnsTo = null) }
        )

    @Test
    fun `the profile that runs is the first row and the others keep the order of the phone`() {
        assertThat(profileChoices(listOf("Day", "Night", "Sick"), activeProfile = "Night")).containsExactly(
            ProfileChoice("Night", runsNow = true),
            ProfileChoice("Day", runsNow = false),
            ProfileChoice("Sick", runsNow = false)
        ).inOrder()
    }

    @Test
    fun `without a profile that runs the list is the one of the phone`() {
        assertThat(profileChoices(listOf("Day", "Night"), activeProfile = null)).containsExactly(
            ProfileChoice("Day", runsNow = false),
            ProfileChoice("Night", runsNow = false)
        ).inOrder()
    }

    @Test
    fun `a running profile that is not in the list is the first row`() {
        // It was deleted or renamed after the switch. The wearer can still change its percentage.
        assertThat(profileChoices(listOf("Day", "Night"), activeProfile = "Old")).containsExactly(
            ProfileChoice("Old", runsNow = true, stored = false),
            ProfileChoice("Day", runsNow = false),
            ProfileChoice("Night", runsNow = false)
        ).inOrder()
    }

    @Test
    fun `each profile of the list is sent with its name, also the one that runs`() {
        // Without a name the phone changes its last switch with no end. While "Night" runs for an hour on top of
        // "Day", that is "Day": the wearer changed the percentage of "Night" and got a switch to "Day".
        val rows = profileChoices(listOf("Day", "Night"), activeProfile = "Night")

        assertThat(rows.map { it.nameForPhone }).containsExactly("Night", "Day").inOrder()
    }

    @Test
    fun `a running profile that is not in the list is sent without a name`() {
        // The phone has no profile of that name to take. Without a name it does what it did before the picker.
        val rows = profileChoices(listOf("Day"), activeProfile = "Old")

        assertThat(rows.first().nameForPhone).isNull()
        assertThat(rows.last().nameForPhone).isEqualTo("Day")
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

        assertThat(fromOlderPhone).doesNotContain("\"profile")
        assertThat(EventData.deserialize(fromOlderPhone)).isEqualTo(EventData.ActionProfileSwitchOpenActivity(timeShift = 1, percentage = 110, duration = 0))
    }

    @Test
    fun `a request of an older watch is read with no profile name`() {
        val fromOlderWatch = EventData.ActionProfileSwitchPreCheck(timeShift = 0, percentage = 120, duration = 60).serialize()

        assertThat(fromOlderWatch).doesNotContain("profileName")
        assertThat((EventData.deserialize(fromOlderWatch) as EventData.ActionProfileSwitchPreCheck).profileName).isNull()
    }

    @Test
    fun `a request of an older watch and an answer of an older phone open the picker or the dialog`() {
        // Neither has the field that says what the watch does with the answer
        val fromOlderWatch = EventData.ActionProfileSwitchSendInitialData(timeStamp = 1L).serialize()
        val fromOlderPhone = EventData.ActionProfileSwitchOpenActivity(timeShift = 0, percentage = 100, duration = 0).serialize()

        assertThat(fromOlderWatch).doesNotContain("\"use\"")
        assertThat((EventData.deserialize(fromOlderWatch) as EventData.ActionProfileSwitchSendInitialData).use).isEqualTo(Use.OPEN)
        assertThat((EventData.deserialize(fromOlderPhone) as EventData.ActionProfileSwitchOpenActivity).use).isEqualTo(Use.OPEN)
    }

    @Test
    fun `the use of a request comes through both formats`() {
        val refresh = EventData.ActionProfileSwitchSendInitialData(timeStamp = 1L, use = Use.REFRESH)
        val answer = EventData.ActionProfileSwitchOpenActivity(timeShift = 0, percentage = 100, duration = 0, profiles = listOf("Day"), use = Use.OPEN_FROM_MENU)

        assertThat(EventData.deserialize(refresh.serialize())).isEqualTo(refresh)
        assertThat(EventData.deserializeByte(refresh.serializeByte())).isEqualTo(refresh)
        assertThat(EventData.deserialize(answer.serialize())).isEqualTo(answer)
        assertThat(EventData.deserializeByte(answer.serializeByte())).isEqualTo(answer)
    }

    private fun running(percentage: Int = 100, timeshiftHours: Int = 0, endTime: Long? = null) =
        ProfileInfo(name = "Day", percentage = percentage, timeshiftHours = timeshiftHours, endTime = endTime, returnsTo = null)

    @Test
    fun `a profile that runs as it is stored is not modified`() {
        // No header then: the row of the profile says all
        assertThat(running().isModified()).isFalse()
    }

    @Test
    fun `a percentage, a timeshift and an end each make the profile modified`() {
        // The rule of the yellow profile chip of the phone
        assertThat(running(percentage = 110).isModified()).isTrue()
        assertThat(running(timeshiftHours = -1).isModified()).isTrue()
        assertThat(running(endTime = 1_700_000_000_000L).isModified()).isTrue()
    }

    private val start = 1_700_000_000_000L

    private fun switchUntil(endTime: Long?) = ProfileInfo(name = "Night", percentage = 110, timeshiftHours = 0, endTime = endTime, returnsTo = "Day")

    @Test
    fun `a temporary switch shows the minutes it still runs`() {
        assertThat(switchUntil(start + 59 * 60_000L).minutesLeft(start)).isEqualTo(59)
    }

    @Test
    fun `a switch with no end has no time left to show`() {
        assertThat(switchUntil(null).minutesLeft(start)).isNull()
    }

    @Test
    fun `a switch whose end is over has no time left to show`() {
        // The phone has put the next profile in force by then
        assertThat(switchUntil(start - 1).minutesLeft(start)).isNull()
        assertThat(switchUntil(start + 30_000L).minutesLeft(start)).isNull()
    }
}