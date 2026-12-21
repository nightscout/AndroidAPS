package app.aaps.pump.omnipod.omnipod5.bledriver.pod.state

import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.omnipod5.keys.O5StringNonPreferenceKey
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import java.nio.ByteBuffer

/**
 * The basal tracking on a pod with a fault. Such a pod gives no insulin any more, so the basal it should give does not
 * grow. A real Dash pod (2026-12-20) showed a basal drift of -0.37 U after 4.5 hours after an occlusion fault, which was
 * not real. This shows that the Omnipod 5 driver does not do that.
 */
class O5FaultedPodBasalTrackingTest : TestBase() {

    @Mock lateinit var storage: Preferences
    private var savedState: String? = null

    private lateinit var sut: PersistedO5PodStateManager

    @BeforeEach
    fun setUp() {
        whenever(storage.put(eq(O5StringNonPreferenceKey.PodState), any())).thenAnswer {
            savedState = it.getArgument(1)
            Unit
        }
        whenever(storage.getIfExists(O5StringNonPreferenceKey.PodState)).thenAnswer { savedState }
        whenever(storage.get(O5StringNonPreferenceKey.PodState)).thenAnswer { savedState ?: "" }
        sut = PersistedO5PodStateManager(aapsLogger, storage)
        sut.activationProgress = ActivationProgress.COMPLETED
        sut.basalProgram = BasalProgram(listOf(BasalProgram.Segment(0, 48, BASAL_HUNDREDTHS)))
        sut.cumulativeBolusPulsesDelivered = 10
        sut.basalExpected = EXPECTED
        lastReadHoursAgo(3)
    }

    private fun lastReadHoursAgo(hours: Int) {
        sut.podState.lastStatusResponseReceived = System.currentTimeMillis() - hours * HOUR_MS
    }

    private fun status() = DefaultStatusResponse(
        ByteBuffer.allocate(10)
            .put(0x1d.toByte())
            .put(((DeliveryStatus.BASAL_ACTIVE.value.toInt() shl 4) or 8).toByte())
            .putInt((110 shl 15) or (4 shl 11))
            .putInt(1000)
            .array()
    )

    private fun alarm() = AlarmStatusResponse(hexToBytes("021602080100000501BD00000003FF01950000000000670A"))

    @Test
    fun `on a running pod the expected basal grows with the basal`() {
        sut.updateFromDefaultStatusResponse(status())

        assertWithMessage("expected basal after 3 hours at 0.20 U/h").that(sut.basalExpected).isWithin(0.001).of(EXPECTED + 0.60)
    }

    @Test
    fun `the answer that reports the fault adds no expected basal`() {
        sut.updateFromAlarmStatusResponse(alarm())

        assertWithMessage("expected basal after the answer with the fault").that(sut.basalExpected).isWithin(0.001).of(EXPECTED)
    }

    @Test
    fun `later answers of a pod with a fault add no expected basal`() {
        sut.updateFromAlarmStatusResponse(alarm())
        lastReadHoursAgo(3)

        sut.updateFromAlarmStatusResponse(alarm())

        assertWithMessage("expected basal 3 hours after the fault").that(sut.basalExpected).isWithin(0.001).of(EXPECTED)
    }

    private fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private companion object {

        const val BASAL_HUNDREDTHS = 20
        const val EXPECTED = 2.80
        const val HOUR_MS = 3_600_000L
    }
}
