package app.aaps.wear.interaction.actions

import app.aaps.core.interfaces.rx.weardata.EventData.ActionTempTargetPreCheck
import app.aaps.core.interfaces.rx.weardata.EventData.ActionTempTargetPreCheck.TempTargetCommand
import app.aaps.core.interfaces.rx.weardata.EventData.TempTargetPresetList.Kind
import app.aaps.core.interfaces.rx.weardata.EventData.TempTargetPresetList.PresetEntry
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The rows of the temp target picker ([tempTargetChoices]) and what each row sends ([toCommand]). */
class TempTargetChoiceTest {

    private val eatingSoon = PresetEntry("eatingsoon", "Eating Soon", "5.0", 45, Kind.EATING_SOON)
    private val bike = PresetEntry("abc", "Bike", "7.8", 90)

    @Test
    fun `the presets keep the order of the phone and the custom temp target is last`() {
        assertThat(tempTargetChoices(listOf(eatingSoon, bike), tempTargetActive = false)).containsExactly(
            TempTargetChoice.Preset(eatingSoon),
            TempTargetChoice.Preset(bike),
            TempTargetChoice.Custom
        ).inOrder()
    }

    @Test
    fun `cancel is the first row while a temp target runs`() {
        assertThat(tempTargetChoices(listOf(bike), tempTargetActive = true)).containsExactly(
            TempTargetChoice.Cancel,
            TempTargetChoice.Preset(bike),
            TempTargetChoice.Custom
        ).inOrder()
    }

    @Test
    fun `without a list from the phone the three fixed presets show`() {
        assertThat(tempTargetChoices(emptyList(), tempTargetActive = false)).containsExactly(
            TempTargetChoice.Fixed(TempTargetCommand.PRESET_EATING),
            TempTargetChoice.Fixed(TempTargetCommand.PRESET_ACTIVITY),
            TempTargetChoice.Fixed(TempTargetCommand.PRESET_HYPO),
            TempTargetChoice.Custom
        ).inOrder()
    }

    @Test
    fun `each row has its own key also when two presets have the same name`() {
        val sameName = bike.copy(id = "def")
        val keys = tempTargetChoices(listOf(bike, sameName), tempTargetActive = true).map { it.key }
        assertThat(keys).containsNoDuplicates()
    }

    @Test
    fun `a preset of the list sends its id`() {
        assertThat(TempTargetChoice.Preset(bike).toCommand()).isEqualTo(ActionTempTargetPreCheck(TempTargetCommand.PRESET_ID, presetId = "abc"))
    }

    @Test
    fun `a fixed preset sends its own command for a phone without the list`() {
        assertThat(TempTargetChoice.Fixed(TempTargetCommand.PRESET_HYPO).toCommand()).isEqualTo(ActionTempTargetPreCheck(TempTargetCommand.PRESET_HYPO))
    }

    @Test
    fun `cancel sends the cancel command`() {
        assertThat(TempTargetChoice.Cancel.toCommand()).isEqualTo(ActionTempTargetPreCheck(TempTargetCommand.CANCEL))
    }

    @Test
    fun `the custom temp target sends nothing because it opens the dialog`() {
        assertThat(TempTargetChoice.Custom.toCommand()).isNull()
    }
}
