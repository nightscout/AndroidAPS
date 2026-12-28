package app.aaps.plugins.source.libre2.compose

import app.aaps.plugins.source.libre2.Libre2ScanFailure
import app.aaps.plugins.source.libre2.Libre2ScanOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Libre2WizardStateTest {

    private val asked = Libre2ScanOutcome.NeedsConsent("A", activate = true, pair = true, tagId = "01")
    private val success = Libre2ScanOutcome.Success("A", activated = true, streaming = true, readings = 3)
    private val read = Libre2WizardState().next()
    private val confirm = read.scanDone(asked)
    private val write = confirm.next()

    @Test
    fun aNewSensorGoesThroughAllSteps() {
        assertFalse(Libre2WizardState().waitsForScan)
        assertEquals(Libre2WizardStep.READ, read.step)
        assertEquals(Libre2WizardStep.CONFIRM, confirm.step)
        assertFalse(confirm.waitsForScan)
        assertEquals(Libre2WizardStep.WRITE, write.step)
        val done = write.scanDone(success)
        assertEquals(Libre2WizardStep.DONE, done.step)
        assertEquals(success, done.result)
    }

    @Test
    fun onlyTheSecondScanHasTheYes() {
        assertNull(read.consent)
        assertNull(confirm.consent)
        assertEquals(asked.consent, write.consent)
        assertNull(write.back().consent)
        assertNull(write.back().back().asked)
        assertNull(write.scanDone(success).consent)
    }

    @Test
    fun aConnectedSensorNeedsNoQuestion() {
        assertEquals(Libre2WizardStep.DONE, read.scanDone(success.copy(activated = false, streaming = false)).step)
    }

    @Test
    fun aFailedScanStaysOnItsStep() {
        val failure = Libre2ScanOutcome.Failure(Libre2ScanFailure.READ_FAILED)
        assertEquals(Libre2WizardStep.READ, read.scanDone(failure).step)
        val failed = write.scanDone(failure)
        assertEquals(Libre2WizardStep.WRITE, failed.step)
        assertEquals(Libre2ScanFailure.READ_FAILED, failed.failure)
        assertEquals(asked.consent, failed.consent)
        assertNull(failed.scanStarted().failure)
    }

    /** The sensor was read, but it will send nothing over Bluetooth: that is not done. */
    @Test
    fun aFailedPairingIsNotDone() {
        val failed = write.scanDone(success.copy(streaming = false, pairingFailed = true))
        assertEquals(Libre2WizardStep.WRITE, failed.step)
        assertTrue(failed.pairingFailed)
        assertEquals(asked.consent, failed.consent)
        assertEquals(Libre2WizardStep.DONE, failed.scanStarted().scanDone(success).step)
    }

    @Test
    fun anotherSensorInTheSecondScanIsAskedAbout() {
        val other = Libre2ScanOutcome.NeedsConsent("B", activate = true, pair = true, tagId = "02")
        val state = write.scanDone(other)
        assertEquals(Libre2WizardStep.CONFIRM, state.step)
        assertTrue(state.otherSensor)
        assertEquals(other, state.asked)
        assertEquals(other.consent, state.next().consent)
        assertFalse(write.scanDone(asked).otherSensor)
    }
}
