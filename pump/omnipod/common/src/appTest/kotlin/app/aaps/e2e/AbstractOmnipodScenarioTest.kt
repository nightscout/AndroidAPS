package app.aaps.e2e

import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.AbstractPumpScenarioTest
import app.aaps.e2e.scenario.AppScenario
import app.aaps.testcategories.AppRestart
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import kotlin.math.abs

/**
 * The scenarios of [AbstractPumpScenarioTest], with checks of the basal drift that hold for each Omnipod pod: the basal
 * the pod gave minus the basal it should have given, as the driver counts it.
 */
abstract class AbstractOmnipodScenarioTest : AbstractPumpScenarioTest() {

    /** The basal the pod gave minus the basal it should have given, as the driver counts it. */
    protected abstract fun basalDrift(): Double

    /**
     * Also checks that the driver counts the pulses of the bolus as bolus after the restart. A real Dash pod
     * (2026-12-21) had 16 bolus pulses counted as basal: the record of the bolus was not stored before the kill. Nothing
     * here can make the driver reset the drift (that happens only before a basal correction, after a temp basal), so
     * the drift after the bolus is that of the basal alone: less than the 2 pulses at which the driver resets it.
     */
    @Test
    @AppRestart
    override fun appKilledDuringABolus() {
        super.appKilledDuringABolus()
        if (AppScenario.killRestartPart() != 2) return
        assertWithMessage("basal drift after the restart").that(abs(basalDrift())).isLessThan(2 * PULSE_UNITS)
    }

    /**
     * A pod with a fault gives no insulin, so the basal it should give stays as it is. A real Dash pod (2026-12-20) showed
     * a shortfall after its fault that grew with the profile basal, and was not real. Takes some minutes: the basal grows
     * with the phone's clock.
     */
    @Test
    fun aPodWithAFaultAddsNoExpectedBasal() {
        scenario.bringUp()
        scenario.pair()
        assertWithMessage("the pod gets an occlusion").that(scenario.control.raise(EmulatedAlarm.OCCLUSION)).isTrue()
        scenario.readStatusOnNewLink()
        val atFault = basalDrift()

        // At the test basal rate the basal grows by more than 0.01 U in this time.
        Thread.sleep(FAULT_WAIT_MS)
        scenario.readStatus()

        assertWithMessage("basal drift after ${FAULT_WAIT_MS / 1000} s on a pod with a fault").that(basalDrift()).isWithin(0.001).of(atFault)
        // The alarm screen or its notification would stay into the next test.
        testGraphs.uiInteraction.stopAlarm("scenario end")
    }

    /**
     * A temp basal that is cancelled before its first pulse gives nothing: a real Dash pod (2026-12-20) counts each temp
     * basal from its command, and the basal does not make it up. AAPS counts the time at the temp basal rate, so the
     * pod falls behind by almost one pulse each time. The driver must make that up with basal corrections of one pulse,
     * and must not give more than the pod fell behind.
     *
     * Omnipod 5 runs on the same pod emulator. Its pulse timing was compared with a real Dash pod only, so for Omnipod 5
     * this checks the driver with a pod that acts as a Dash pod.
     *
     * Takes some minutes: the pod gives its pulses by the phone's clock.
     */
    @Test
    fun aTempBasalCancelledBeforeItsFirstPulseIsMadeUpByBasalCorrections() {
        scenario.bringUp()
        scenario.pair()
        val before = scenario.control.state().boluses.size

        repeat(CYCLES) {
            assertWithMessage("temp basal").that(scenario.tempBasal(CORRECTION_TEMP_BASAL_RATE, 30).success).isTrue()
            val rate = checkNotNull(scenario.control.state().tempBasal?.absolute) { "No temp basal on the pod" }
            // One pulse of 0.05 U at this rate takes this long. Cancel a little before it.
            val pulseMs = (PULSE_UNITS / rate * HOUR_MS).toLong()
            Thread.sleep(pulseMs - CANCEL_BEFORE_PULSE_MS)
            assertWithMessage("cancel").that(scenario.cancelTempBasal().success).isTrue()
        }
        scenario.awaitTrue("a basal correction", CORRECTION_TIMEOUT_MS) {
            scenario.readStatus()
            scenario.control.state().boluses.size > before
        }

        val corrections = scenario.control.state().boluses.drop(before)
        corrections.forEach { assertWithMessage("a correction is one pulse").that(it).isWithin(0.001).of(PULSE_UNITS) }
        assertWithMessage("no more corrections than the pod fell behind").that(corrections.size).isAtMost(CYCLES)
    }

    private companion object {

        const val PULSE_UNITS = 0.05
        const val FAULT_WAIT_MS = 90_000L

        const val CYCLES = 3
        const val CORRECTION_TEMP_BASAL_RATE = 2.0
        const val HOUR_MS = 3_600_000.0
        const val CANCEL_BEFORE_PULSE_MS = 10_000L
        /** The driver waits 2 minutes between two corrections. */
        const val CORRECTION_TIMEOUT_MS = 5 * 60_000L
    }
}
