package app.aaps.pump.equil.compose

import app.aaps.core.data.model.TE
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The reservoir change flow depends on whether a new infusion set (base plate and cannula) was put
 * on (#5199). The Equil allows changing only the reservoir or battery; then the cannula is already
 * full and in the body.
 */
internal class EquilWorkflowTest {

    @Test
    fun `reservoir change with a new infusion set records the site and primes the cannula`() {
        val steps = EquilWorkflow.CHANGE_INSULIN.steps(siteRotationEnabled = true, insulinSelectionEnabled = false, newInfusionSet = true)

        assertEquals(listOf(EquilWizardStep.CHANGE_INSULIN, EquilWizardStep.ASSEMBLE, EquilWizardStep.FILL,
            EquilWizardStep.SITE_LOCATION, EquilWizardStep.ATTACH, EquilWizardStep.AIR, EquilWizardStep.CONFIRM), steps.toList())
    }

    @Test
    fun `reservoir change without a new infusion set purges the air before the pump is on the base`() {
        // Priming a cannula that is already in the body would push insulin into the body, so no AIR step. The needle of
        // the pump is empty after the change, so its air goes out while the pump is off the base (#5854).
        val steps = EquilWorkflow.CHANGE_INSULIN.steps(siteRotationEnabled = true, insulinSelectionEnabled = false, newInfusionSet = false)

        assertEquals(listOf(EquilWizardStep.CHANGE_INSULIN, EquilWizardStep.ASSEMBLE, EquilWizardStep.FILL,
            EquilWizardStep.PURGE_AIR, EquilWizardStep.ATTACH, EquilWizardStep.CONFIRM), steps.toList())
    }

    @Test
    fun `pairing always records the site and primes the cannula`() {
        val steps = EquilWorkflow.PAIR.steps(siteRotationEnabled = true, insulinSelectionEnabled = false, newInfusionSet = false)

        assertContains(steps, EquilWizardStep.SITE_LOCATION)
        assertContains(steps, EquilWizardStep.AIR)
        assertFalse(EquilWizardStep.PURGE_AIR in steps)
    }

    @Test
    fun `reservoir change without a new infusion set logs only an insulin change`() {
        assertEquals(listOf(TE.Type.INSULIN_CHANGE), EquilWorkflow.CHANGE_INSULIN.therapyEvents(newInfusionSet = false).toList())
    }

    @Test
    fun `reservoir change with a new infusion set logs cannula and insulin change`() {
        // In any order, as the Truth check before: containsExactly without inOrder.
        assertEquals(
            listOf(TE.Type.CANNULA_CHANGE, TE.Type.INSULIN_CHANGE).sorted(),
            EquilWorkflow.CHANGE_INSULIN.therapyEvents(newInfusionSet = true).sorted()
        )
    }

    @Test
    fun `pairing logs cannula and insulin change and unpairing logs nothing`() {
        assertEquals(
            listOf(TE.Type.CANNULA_CHANGE, TE.Type.INSULIN_CHANGE).sorted(),
            EquilWorkflow.PAIR.therapyEvents(newInfusionSet = false).sorted()
        )
        assertTrue(EquilWorkflow.UNPAIR.therapyEvents(newInfusionSet = true).isEmpty())
    }
}
