package app.aaps.wear.interaction.menus

import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.wear.interaction.actions.BackgroundActionActivity
import app.aaps.wear.tile.Action
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The rows of the Treatments list: the QuickWizard entries first, then the dialogs. */
class TreatmentMenuRowsTest {

    private fun quickWizardButton(guid: String, name: String, amount: String, icon: Int = QUICK_WIZARD_ICON) = Action(
        buttonText = name,
        buttonTextSub = amount,
        activityClass = BackgroundActionActivity::class.java.name,
        iconRes = icon,
        action = EventData.ActionQuickWizardPreCheck(guid)
    )

    private fun buttons(vararg buttons: Action): Map<String, Action> =
        buttons.associateBy { TreatmentMenuActivity.quickWizardKey(it)!! }

    private val dialogs = listOf(CALCULATOR_ICON to "Calculator", ECARBS_ICON to "eCarbs", TREATMENT_ICON to "Treatment")

    @Test
    fun theQuickWizardRowsComeFirstAndTheDialogsAfterThem() {
        val rows = TreatmentMenuActivity.treatmentRows(buttons(quickWizardButton("g1", "Breakfast", "30g"), quickWizardButton("g2", "Snack", "1.5U")), dialogs)

        assertThat(rows.map { it.actionItem }).containsExactly("Breakfast", "Snack", "Calculator", "eCarbs", "Treatment").inOrder()
    }

    @Test
    fun aQuickWizardRowHasTheIconAndTheAmountOfItsButton() {
        val row = TreatmentMenuActivity.treatmentRows(buttons(quickWizardButton("g1", "Snack", "1.5U", icon = INSULIN_ICON)), dialogs).first()

        assertThat(row.actionIcon).isEqualTo(INSULIN_ICON)
        assertThat(row.secondaryLabel).isEqualTo("1.5U")
    }

    @Test
    fun onlyTheFirstDialogRowHasALineAboveIt() {
        val rows = TreatmentMenuActivity.treatmentRows(buttons(quickWizardButton("g1", "Breakfast", "30g")), dialogs)

        assertThat(rows.map { it.dividerAbove }).containsExactly(false, true, false, false).inOrder()
    }

    @Test
    fun withoutQuickWizardRowsTheListIsTheDialogsWithNoLine() {
        val rows = TreatmentMenuActivity.treatmentRows(emptyMap(), dialogs)

        assertThat(rows.map { it.actionItem }).containsExactly("Calculator", "eCarbs", "Treatment").inOrder()
        assertThat(rows.none { it.dividerAbove }).isTrue()
    }

    // A tap gives the list the key of the row. The name cannot be the key: two entries can have the same name, and
    // an entry can have the name of a dialog row.
    @Test
    fun aQuickWizardRowWithTheNameOfADialogRowHasItsOwnKey() {
        val rows = TreatmentMenuActivity.treatmentRows(buttons(quickWizardButton("g1", "Calculator", "30g"), quickWizardButton("g2", "Calculator", "45g")), dialogs)

        assertThat(rows.map { it.key }).containsNoDuplicates()
        assertThat(rows.first { it.secondaryLabel == null }.key).isEqualTo("Calculator")
    }

    @Test
    fun aButtonThatIsNotAQuickWizardRequestHasNoKey() {
        val other = Action(activityClass = BackgroundActionActivity::class.java.name, iconRes = QUICK_WIZARD_ICON, action = EventData.ActionTempTargetPreCheck(EventData.ActionTempTargetPreCheck.TempTargetCommand.CANCEL))

        assertThat(TreatmentMenuActivity.quickWizardKey(other)).isNull()
    }

    private companion object {

        const val QUICK_WIZARD_ICON = 1
        const val INSULIN_ICON = 2
        const val CALCULATOR_ICON = 3
        const val ECARBS_ICON = 4
        const val TREATMENT_ICON = 5
    }
}
