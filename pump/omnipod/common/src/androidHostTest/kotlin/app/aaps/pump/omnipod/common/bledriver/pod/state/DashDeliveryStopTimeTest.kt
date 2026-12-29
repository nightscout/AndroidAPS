package app.aaps.pump.omnipod.common.bledriver.pod.state

import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever

/**
 * The time a pod with a fault stopped, as the pod state keeps it. The preferences are one text in memory, so a store and
 * a load go through the real JSON.
 */
class DashDeliveryStopTimeTest : TestBase() {

    @Mock lateinit var preferences: Preferences
    private var stored = ""

    @BeforeEach
    fun setUp() {
        whenever(preferences.get(DashStringNonPreferenceKey.PodState)).thenAnswer { stored }
        whenever(preferences.getIfExists(DashStringNonPreferenceKey.PodState)).thenAnswer { stored }
        whenever(preferences.put(eq(DashStringNonPreferenceKey.PodState), any())).thenAnswer { stored = it.getArgument(1); Unit }
    }

    private fun newState() = OmnipodDashPodStateManagerImpl(aapsLogger, rxBus, preferences)

    /** A real pod that ran empty at minute 4756. The answer is of minute 4800 when [minute] is not changed. */
    private fun fault(minute: Int = 4800): AlarmStatusResponse {
        val hex = "0216020d0000000e079a181294000012c0040009000194c1".replaceRange(30, 34, "%04x".format(minute))
        return AlarmStatusResponse(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
    }

    /** The same answer with no fault code and no minute of a fault. */
    private fun noFault(): AlarmStatusResponse {
        val hex = "021602080000000e079a000000000012c0040009000194c1"
        return AlarmStatusResponse(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
    }

    private fun stateReadMinutesAgo(minutes: Int) = newState().also {
        it.podState.lastUpdatedSystem = System.currentTimeMillis() - minutes * MINUTE_MS
    }

    @Test
    fun `the first answer with the fault gives the time and it survives an app restart`() {
        stateReadMinutesAgo(54).updateFromAlarmStatusResponse(fault())

        assertThat(newState().deliveryStoppedAt).isWithin(TOLERANCE_MS).of(System.currentTimeMillis() - 43 * MINUTE_MS)
    }

    @Test
    fun `a later answer does not bring the time back after it is used`() {
        val state = stateReadMinutesAgo(54)
        state.updateFromAlarmStatusResponse(fault())
        state.deliveryStoppedAt = null

        state.updateFromAlarmStatusResponse(fault(minute = 4801))
        newState().updateFromAlarmStatusResponse(fault(minute = 4802))

        assertThat(newState().deliveryStoppedAt).isNull()
    }

    @Test
    fun `a second answer with the fault does not move a time that is not used yet`() {
        val state = stateReadMinutesAgo(54)
        state.updateFromAlarmStatusResponse(fault())
        val first = state.deliveryStoppedAt

        state.updateFromAlarmStatusResponse(fault(minute = 4830))

        assertThat(first).isNotNull()
        assertThat(newState().deliveryStoppedAt).isEqualTo(first)
    }

    /** An alarm status can say that the pod has no fault. A real pod whose activation took too long did (2026-12-26). */
    @Test
    fun `an alarm status with no fault does not hide a later fault`() {
        val state = stateReadMinutesAgo(54)
        state.updateFromAlarmStatusResponse(noFault())
        assertThat(state.alarmType).isEqualTo(AlarmType.NONE)
        assertThat(state.deliveryStoppedAt).isNull()
        state.podState.lastUpdatedSystem = System.currentTimeMillis() - 54 * MINUTE_MS

        state.updateFromAlarmStatusResponse(fault())
        val first = state.deliveryStoppedAt
        state.updateFromAlarmStatusResponse(fault(minute = 4830))

        assertThat(first).isNotNull()
        assertThat(newState().alarmType).isEqualTo(AlarmType.ALARM_EMPTY_RESERVOIR)
        assertThat(newState().deliveryStoppedAt).isEqualTo(first)
    }

    @Test
    fun `a new pod does not keep the time`() {
        val state = stateReadMinutesAgo(54)
        state.updateFromAlarmStatusResponse(fault())

        state.reset()

        assertThat(newState().deliveryStoppedAt).isNull()
    }

    private companion object {

        const val MINUTE_MS = 60_000L
        const val TOLERANCE_MS = 5_000L
    }
}
