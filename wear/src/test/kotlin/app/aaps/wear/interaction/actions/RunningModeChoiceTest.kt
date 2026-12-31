package app.aaps.wear.interaction.actions

import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.RunningModeList.AvailableRunningMode
import app.aaps.core.interfaces.rx.weardata.EventData.RunningModeList.AvailableRunningMode.RunningMode
import app.aaps.core.interfaces.sharedPreferences.SP
import app.aaps.wear.R
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * A choice from an old list of running modes must not become another mode. The lists are the ones that the
 * phone sends: the position of a mode depends on the running mode at that moment.
 */
internal class RunningModeChoiceTest {

    private fun list(timeStamp: Long, vararg modes: RunningMode) = EventData.RunningModeList(timeStamp, modes.map { AvailableRunningMode(it) })

    // The list of the phone in each running mode, as the tile and the picker get it
    private val whileOpenLoop = list(OLD, RunningMode.LOOP_DISABLE, RunningMode.LOOP_CLOSED, RunningMode.LOOP_LGS, RunningMode.PUMP_DISCONNECT, RunningMode.LOOP_USER_SUSPEND)
    private val whileSuspended = list(OLD, RunningMode.PUMP_DISCONNECT, RunningMode.LOOP_USER_SUSPEND, RunningMode.LOOP_RESUME)
    private val whileClosedLoop = list(NEW, RunningMode.LOOP_DISABLE, RunningMode.LOOP_OPEN, RunningMode.LOOP_LGS, RunningMode.PUMP_DISCONNECT, RunningMode.LOOP_USER_SUSPEND)

    private fun choiceFrom(list: EventData.RunningModeList, mode: RunningMode, duration: Int? = null) =
        EventData.RunningModeSelected(list.timeStamp, list.states.indexOfFirst { it.state == mode }, duration, mode)

    @Test
    fun `a choice from the newest list stays as it is`() {
        val choice = choiceFrom(whileClosedLoop, RunningMode.LOOP_LGS)

        assertThat(choice.forNewestList(whileClosedLoop)).isEqualTo(choice)
    }

    @Test
    fun `a mode that moved gets the time stamp and the position of the newest list`() {
        // Suspend is at position 1 in the old list and at position 4 in the newest list
        val choice = choiceFrom(whileSuspended, RunningMode.LOOP_USER_SUSPEND, duration = 60)

        val sent = choice.forNewestList(whileClosedLoop)

        assertThat(sent.timeStamp).isEqualTo(NEW)
        assertThat(sent.index).isEqualTo(4)
        assertThat(whileClosedLoop.states[sent.index].state).isEqualTo(RunningMode.LOOP_USER_SUSPEND)
        assertThat(sent.duration).isEqualTo(60)
        assertThat(sent.mode).isEqualTo(RunningMode.LOOP_USER_SUSPEND)
    }

    @Test
    fun `a mode that the newest list does not have keeps its old time stamp`() {
        // "Closed Loop" from the list while Open Loop ran. Closed Loop runs now, so the list does not offer it.
        // Position 1 of the newest list is Open Loop: the phone must refuse this choice, not read that position.
        val closedLoop = choiceFrom(whileOpenLoop, RunningMode.LOOP_CLOSED)
        // "Resume" from the list while the loop was suspended. Position 2 of the newest list is LGS.
        val resume = choiceFrom(whileSuspended, RunningMode.LOOP_RESUME)

        assertThat(closedLoop.forNewestList(whileClosedLoop)).isEqualTo(closedLoop)
        assertThat(resume.forNewestList(whileClosedLoop)).isEqualTo(resume)
        assertThat(closedLoop.timeStamp).isEqualTo(OLD)
    }

    @Test
    fun `a choice never names a position that holds another mode`() {
        listOf(whileOpenLoop, whileSuspended).forEach { old ->
            old.states.forEach { entry ->
                val sent = choiceFrom(old, entry.state).forNewestList(whileClosedLoop)
                // Moved to the newest list: the position holds the chosen mode. Not moved: the time stamp is old.
                if (sent.timeStamp == NEW) assertThat(whileClosedLoop.states[sent.index].state).isEqualTo(entry.state)
                else assertThat(sent.timeStamp).isEqualTo(OLD)
            }
        }
    }

    @Test
    fun `a choice without a mode keeps its old time stamp`() {
        // A tile that an older app drew: the watch cannot tell which mode the wearer saw
        val choice = EventData.RunningModeSelected(OLD, 1)

        assertThat(choice.forNewestList(whileClosedLoop)).isEqualTo(choice)
    }

    @Test
    fun `a choice stays as it is when the watch has no list`() {
        val choice = choiceFrom(whileSuspended, RunningMode.LOOP_RESUME)

        assertThat(choice.forNewestList(null)).isEqualTo(choice)
    }

    @Test
    fun `the stored list is read from the settings of the watch`() {
        val sp: SP = mock()
        whenever(sp.getString(R.string.key_running_mode_data, "")).thenReturn(whileClosedLoop.serialize())

        assertThat(storedRunningModes(sp)).isEqualTo(whileClosedLoop)
    }

    @Test
    fun `no stored list gives null`() {
        val sp: SP = mock()
        whenever(sp.getString(R.string.key_running_mode_data, "")).thenReturn("")

        assertThat(storedRunningModes(sp)).isNull()
    }

    private companion object {

        const val OLD = 1_000L
        const val NEW = 2_000L
    }
}
