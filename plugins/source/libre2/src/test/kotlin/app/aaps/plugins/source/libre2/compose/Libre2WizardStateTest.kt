package app.aaps.plugins.source.libre2.compose

import app.aaps.plugins.source.libre2.Libre2ScanFailure
import app.aaps.plugins.source.libre2.Libre2ScanOutcome
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Libre2WizardStateTest {

    private val asked = Libre2ScanOutcome.NeedsConsent("A", activate = true, pair = true, tagId = "01")
    private val success = Libre2ScanOutcome.Success("A", activated = true, streaming = true, readings = 3)
    private val read = Libre2WizardState().next()
    private val confirm = read.scanDone(asked)
    private val write = confirm.next()

    @Test
    fun aNewSensorGoesThroughAllSteps() {
        assertThat(Libre2WizardState().waitsForScan).isFalse()
        assertThat(read.step).isEqualTo(Libre2WizardStep.READ)
        assertThat(confirm.step).isEqualTo(Libre2WizardStep.CONFIRM)
        assertThat(confirm.waitsForScan).isFalse()
        assertThat(write.step).isEqualTo(Libre2WizardStep.WRITE)
        val done = write.scanDone(success)
        assertThat(done.step).isEqualTo(Libre2WizardStep.DONE)
        assertThat(done.result).isEqualTo(success)
    }

    @Test
    fun onlyTheSecondScanHasTheYes() {
        assertThat(read.consent).isNull()
        assertThat(confirm.consent).isNull()
        assertThat(write.consent).isEqualTo(asked.consent)
        assertThat(write.back().consent).isNull()
        assertThat(write.back().back().asked).isNull()
        assertThat(write.scanDone(success).consent).isNull()
    }

    @Test
    fun aConnectedSensorNeedsNoQuestion() {
        assertThat(read.scanDone(success.copy(activated = false, streaming = false)).step).isEqualTo(Libre2WizardStep.DONE)
    }

    @Test
    fun aFailedScanStaysOnItsStep() {
        val failure = Libre2ScanOutcome.Failure(Libre2ScanFailure.READ_FAILED)
        assertThat(read.scanDone(failure).step).isEqualTo(Libre2WizardStep.READ)
        val failed = write.scanDone(failure)
        assertThat(failed.step).isEqualTo(Libre2WizardStep.WRITE)
        assertThat(failed.failure).isEqualTo(Libre2ScanFailure.READ_FAILED)
        assertThat(failed.consent).isEqualTo(asked.consent)
        assertThat(failed.scanStarted().failure).isNull()
    }

    /** The sensor was read, but it will send nothing over Bluetooth: that is not done. */
    @Test
    fun aFailedPairingIsNotDone() {
        val failed = write.scanDone(success.copy(streaming = false, pairingFailed = true))
        assertThat(failed.step).isEqualTo(Libre2WizardStep.WRITE)
        assertThat(failed.pairingFailed).isTrue()
        assertThat(failed.consent).isEqualTo(asked.consent)
        assertThat(failed.scanStarted().scanDone(success).step).isEqualTo(Libre2WizardStep.DONE)
    }

    @Test
    fun anotherSensorInTheSecondScanIsAskedAbout() {
        val other = Libre2ScanOutcome.NeedsConsent("B", activate = true, pair = true, tagId = "02")
        val state = write.scanDone(other)
        assertThat(state.step).isEqualTo(Libre2WizardStep.CONFIRM)
        assertThat(state.otherSensor).isTrue()
        assertThat(state.asked).isEqualTo(other)
        assertThat(state.next().consent).isEqualTo(other.consent)
        assertThat(write.scanDone(asked).otherSensor).isFalse()
    }
}
