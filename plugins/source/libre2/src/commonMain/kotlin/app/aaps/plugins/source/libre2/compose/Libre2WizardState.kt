package app.aaps.plugins.source.libre2.compose

import app.aaps.plugins.source.libre2.Libre2Consent
import app.aaps.plugins.source.libre2.Libre2ScanFailure
import app.aaps.plugins.source.libre2.Libre2ScanOutcome

/** The steps of the scan wizard, in order. */
enum class Libre2WizardStep {

    /** What must be ready before a scan. */
    PREPARE,

    /** The first scan. It only reads the sensor. */
    READ,

    /** The question: start or connect this sensor? */
    CONFIRM,

    /** The second scan. It writes to the sensor the user agreed to. */
    WRITE,

    /** The result. */
    DONE
}

/**
 * The scan wizard at one moment. Pure: each function gives the next state. It has the result of the last scan, so a
 * result is not lost while the screen is not shown.
 *
 * The rule for consent is in `Libre2Manager.scan`. This state gives the user's yes only to the [Libre2WizardStep.WRITE]
 * scan, and only for the sensor the user was asked about.
 */
data class Libre2WizardState(
    val step: Libre2WizardStep = Libre2WizardStep.PREPARE,
    /** The sensor the user is asked about, or said yes to. */
    val asked: Libre2ScanOutcome.NeedsConsent? = null,
    /** True when the second scan met another sensor than the one the user agreed to. */
    val otherSensor: Boolean = false,
    /** Why the last scan failed. The user can scan again on the same step. */
    val failure: Libre2ScanFailure? = null,
    /** True when the sensor was read, but did not take the Bluetooth pairing. */
    val pairingFailed: Boolean = false,
    val result: Libre2ScanOutcome.Success? = null
) {

    val waitsForScan: Boolean get() = step == Libre2WizardStep.READ || step == Libre2WizardStep.WRITE

    /** The user's yes, for the second scan only. */
    val consent: Libre2Consent? get() = asked?.consent.takeIf { step == Libre2WizardStep.WRITE }

    /** To leave now would leave a sensor that is not connected. */
    val askBeforeLeaving: Boolean get() = step == Libre2WizardStep.CONFIRM || step == Libre2WizardStep.WRITE

    fun next(): Libre2WizardState = when (step) {
        Libre2WizardStep.PREPARE -> Libre2WizardState(Libre2WizardStep.READ)
        Libre2WizardStep.CONFIRM -> copy(step = Libre2WizardStep.WRITE, otherSensor = false)
        else                     -> this
    }

    fun back(): Libre2WizardState = when (step) {
        Libre2WizardStep.READ    -> Libre2WizardState(Libre2WizardStep.PREPARE)
        Libre2WizardStep.CONFIRM -> Libre2WizardState(Libre2WizardStep.READ)
        Libre2WizardStep.WRITE   -> copy(step = Libre2WizardStep.CONFIRM, failure = null, pairingFailed = false)
        else                     -> this
    }

    fun scanStarted(): Libre2WizardState = copy(failure = null, pairingFailed = false)

    fun scanDone(outcome: Libre2ScanOutcome): Libre2WizardState = when (outcome) {
        is Libre2ScanOutcome.Failure      -> copy(failure = outcome.reason)

        is Libre2ScanOutcome.NeedsConsent -> Libre2WizardState(
            step = Libre2WizardStep.CONFIRM,
            asked = outcome,
            otherSensor = step == Libre2WizardStep.WRITE && asked != null && asked.serial != outcome.serial
        )

        // The yes stays good, so the next scan tries the pairing again.
        is Libre2ScanOutcome.Success      ->
            if (outcome.pairingFailed) copy(pairingFailed = true)
            else copy(step = Libre2WizardStep.DONE, result = outcome)
    }
}
