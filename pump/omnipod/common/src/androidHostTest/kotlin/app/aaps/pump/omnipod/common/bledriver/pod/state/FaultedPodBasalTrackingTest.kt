package app.aaps.pump.omnipod.common.bledriver.pod.state

import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import java.util.EnumSet

/**
 * The basal tracking on a pod with a fault. Such a pod gives no insulin any more, so after AAPS has stored the fault the
 * basal it should give does not grow. A basal correction is not given on it (see `needsBasalCorrection`), but the log
 * showed a shortfall that grew with the profile basal, which is not real.
 *
 * How the answer that reports the fault itself counts is not checked here. It adds the basal up to that answer, see
 * `updateBasalExpected`.
 *
 * Seen on a real Dash pod (2026-12-20): after an occlusion fault the basal drift showed -0.37 U after 4.5 hours.
 */
class FaultedPodBasalTrackingTest : TestBase() {

    @Mock lateinit var preferences: Preferences

    private lateinit var sut: OmnipodDashPodStateManagerImpl

    @BeforeEach
    fun setUp() {
        sut = OmnipodDashPodStateManagerImpl(aapsLogger, rxBus, preferences)
        sut.activationProgress = ActivationProgress.COMPLETED
        sut.podState.timeZoneOffset = 0
        sut.podState.basalProgram = BasalProgram(listOf(BasalProgram.Segment(0, 48, BASAL_HUNDREDTHS)))
        sut.podState.podStatus = PodStatus.RUNNING_ABOVE_MIN_VOLUME
        sut.podState.deliveryStatus = DeliveryStatus.BASAL_ACTIVE
        sut.podState.pulsesDelivered = 1494
        sut.podState.bolusPulsesDelivered = 1438
        sut.podState.basalExpected = EXPECTED
        // The last status read was 3 hours ago.
        sut.podState.lastUpdatedSystem = System.currentTimeMillis() - 3 * HOUR_MS
    }

    private fun answer(podStatus: PodStatus, deliveryStatus: DeliveryStatus) {
        sut.updatePodState(
            deliveryStatus = deliveryStatus,
            podStatus = podStatus,
            totalPulsesDelivered = 1494,
            reservoirPulsesRemaining = 196,
            sequenceNumberOfLastProgrammingCommand = 0,
            minutesSinceActivation = 1300,
            activeAlerts = EnumSet.noneOf(AlertType::class.java),
            bolusPulsesRemaining = 38
        )
    }

    @Test
    fun `on a running pod the expected basal grows with the basal`() {
        answer(PodStatus.RUNNING_ABOVE_MIN_VOLUME, DeliveryStatus.BASAL_ACTIVE)

        assertWithMessage("expected basal after 3 hours at 0.20 U/h").that(sut.podState.basalExpected).isWithin(0.001).of(EXPECTED + 0.60)
    }

    @Test
    fun `later answers of a pod with a fault add no expected basal`() {
        answer(PodStatus.ALARM, DeliveryStatus.SUSPENDED)
        val atFault = checkNotNull(sut.podState.basalExpected) { "No expected basal after the fault" }
        sut.podState.basalExpectedUpdatedAt = System.currentTimeMillis() - 3 * HOUR_MS

        answer(PodStatus.ALARM, DeliveryStatus.SUSPENDED)

        assertWithMessage("expected basal 3 hours after the fault").that(sut.podState.basalExpected).isWithin(0.001).of(atFault)
    }

    @Test
    fun `an update of the expected basal outside a status read adds nothing on a pod with a fault`() {
        sut.podState.podStatus = PodStatus.ALARM

        sut.updateBasalExpected(System.currentTimeMillis())

        assertWithMessage("expected basal 3 hours after the last read").that(sut.podState.basalExpected).isWithin(0.001).of(EXPECTED)
    }

    private companion object {

        const val BASAL_HUNDREDTHS = 20
        const val EXPECTED = 2.80
        const val HOUR_MS = 3_600_000L
    }
}
