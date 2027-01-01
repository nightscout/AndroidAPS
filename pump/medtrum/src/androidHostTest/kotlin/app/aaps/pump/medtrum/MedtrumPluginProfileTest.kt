package app.aaps.pump.medtrum

import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.keys.MedtrumStringNonKey
import app.aaps.pump.medtrum.services.MedtrumService
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.never
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

/** Which patch gets a new profile, and what AAPS is told. */
class MedtrumPluginProfileTest : MedtrumTestBase() {

    @Mock lateinit var protectionCheck: ProtectionCheck
    @Mock lateinit var bleReadyCheck: BleReadyCheck
    @Mock lateinit var service: MedtrumService
    @Mock lateinit var commandQueue: CommandQueue

    private lateinit var plugin: MedtrumPlugin
    private val profile get() = effectiveProfile.toPump()

    @BeforeEach
    fun createPlugin() {
        plugin = MedtrumPlugin(
            aapsLogger, rh, preferences, commandQueue, dateUtil, medtrumPump, service, temporaryBasalStorage,
            pumpEnactResultProvider, protectionCheck, bleReadyCheck, notificationManager, ch
        )
        whenever(preferences.get(MedtrumStringNonKey.SnInput)).thenReturn("AB12345")
    }

    /**
     * A real patch that failed at its prime got a profile write, refused it, and "Profile not set in the pump" rang for
     * the rest of the evening, also for the next patch (2026-12-30).
     */
    @Test fun aPatchThatGivesNoInsulinAnyMoreGetsNoProfile() = runBlocking<Unit> {
        MedtrumPumpState.entries.filter { it >= MedtrumPumpState.OCCLUSION }.forEach { state ->
            medtrumPump.pumpState = state

            assertWithMessage("$state").that(plugin.isThisProfileSet(profile)).isTrue()
            val result = plugin.setNewBasalProfile(profile)

            assertWithMessage("$state").that(result.success).isTrue()
            assertWithMessage("$state").that(result.enacted).isFalse()
        }
        verifyBlocking(service, never()) { updateBasalsInPump(any()) }
    }

    @Test fun aRunningPatchGetsTheProfile() = runBlocking<Unit> {
        medtrumPump.pumpState = MedtrumPumpState.ACTIVE
        assertThat(plugin.isThisProfileSet(profile)).isFalse()

        whenever(service.updateBasalsInPump(any())).thenReturn(true)
        assertThat(plugin.setNewBasalProfile(profile).enacted).isTrue()

        whenever(service.updateBasalsInPump(any())).thenReturn(false)
        assertThat(plugin.setNewBasalProfile(profile).success).isFalse()
    }
}
