package app.aaps.pump.tandem.mobi.ui.actions.cartridge

import android.content.Context
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.tandem.common.defs.PumpRunningState
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.comm.ui.TandemUIDataStore
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.common.driver.LocalTandemDataStore
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.control.EnterFillTubingModeRequest
import com.jwoglom.pumpx2.pump.messages.request.control.ExitFillTubingModeRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlarmStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlertStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LoadStatusRequest
import com.jwoglom.pumpx2.pump.messages.response.controlStream.ExitFillTubingModeStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.ExitFillTubingModeStateStreamResponse.ExitFillTubingModeState
import com.jwoglom.pumpx2.pump.messages.response.controlStream.FillTubingStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LoadStatusResponse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Collections
import app.aaps.core.ui.R as Rco

/**
 * Compose UI test for [FillTubingScreen], run on the JVM with Robolectric (no emulator).
 *
 * Each test gives the screen its own [TandemUIDataStore] through [LocalTandemDataStore]. A [FakePumpLink]
 * records the commands and can act as the pump: it sets the fill tubing state in the data store as the
 * real pump answers would. A test sets the state of the pump button (held down or let go) itself. The
 * view model is a [RecordingCartridgeModel]. The system back button is pressed through the back
 * dispatcher of the test activity.
 *
 * The site location step of this screen is switched off in the code (`displaySiteStep = false`), so it
 * cannot be reached and is not tested.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class FillTubingScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var rh: ResourceHelper
    private lateinit var ds: TandemUIDataStore
    private lateinit var backDispatcher: OnBackPressedDispatcher

    private val pump = FakePumpLink()
    private val model = RecordingCartridgeModel()
    private var backCount = 0
    private val refreshed: MutableList<RefreshData> = Collections.synchronizedList(mutableListOf())
    private val steps: MutableList<Int> = mutableListOf()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        rh = realStringsResourceHelper(context)
        ds = TandemUIDataStore()
    }

    private fun setContent() {
        compose.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalTandemDataStore provides ds) {
                MaterialTheme {
                    FillTubingScreen(
                        sendPumpCommands = pump.send,
                        resourceHelper = rh,
                        aapsLogger = AAPSLoggerTest(),
                        navigateBack = { backCount++ },
                        refreshMainAppData = { refreshed.add(it) },
                        onStepChanged = { steps.add(it) },
                        coreCartridgeActionsModel = model
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int, vararg args: Any?): String = context.getString(id, *args)

    private fun button(id: Int): SemanticsNodeInteraction =
        compose.onNode(hasText(text(id)) and hasClickAction() and !hasAnyAncestor(isDialog()))

    private fun dialogButton(id: Int): SemanticsNodeInteraction =
        compose.onNode(hasText(text(id)) and hasClickAction() and hasAnyAncestor(isDialog()))

    private fun pressSystemBack() {
        compose.runOnIdle { backDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun pumpButton(down: Boolean) = FillTubingStateStreamResponse(FillTubingStateStreamResponse.buildCargo(if (down) 1 else 0))

    private fun exitState(state: ExitFillTubingModeState) = ExitFillTubingModeStateStreamResponse(state.id)

    /** The pump goes into fill tubing mode when asked, and out of it with the given result. */
    private fun pumpAnswers(exitWith: ExitFillTubingModeState): (List<Message>) -> Unit = { messages ->
        if (messages.any { it is EnterFillTubingModeRequest }) ds.inFillTubingMode.value = true
        if (messages.any { it is ExitFillTubingModeRequest }) {
            ds.inFillTubingMode.value = false
            ds.exitFillTubingState.value = exitState(exitWith)
        }
    }

    // Before the start

    @Test
    fun `a running pump must be stopped first, so begin is off`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        setContent()

        compose.onNodeWithText(text(R.string.ca_before_stop_delivery, text(R.string.ft_action))).assertIsDisplayed()
        button(R.string.ft_btn_begin).assertIsNotEnabled()
        assertThat(steps).containsExactly(1)
    }

    @Test
    fun `an active alarm blocks begin`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.notificationBundle.value = notificationsOf(AlarmResponseType.OCCLUSION_ALARM)
        setContent()

        button(R.string.ft_btn_begin).assertIsNotEnabled()
    }

    @Test
    fun `the screen asks for the alerts and the pump state when it opens`() {
        setContent()

        compose.waitUntil(5_000) { pump.count(LoadStatusRequest::class.java) >= 1 }
        assertThat(pump.count(AlertStatusRequest::class.java)).isAtLeast(1)
        assertThat(pump.count(AlarmStatusRequest::class.java)).isAtLeast(1)
        assertThat(pump.count(HomeScreenMirrorRequest::class.java)).isAtLeast(1)
    }

    @Test
    fun `begin asks to disconnect first, and yes sends one enter fill tubing`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        pump.onSend = pumpAnswers(ExitFillTubingModeState.TUBING_FILLED)
        setContent()

        compose.onNodeWithText(text(R.string.ca_disconnect_pump_from_site, text(R.string.ft_btn_begin))).assertIsDisplayed()
        button(R.string.ft_btn_begin).performClick()
        compose.onNodeWithText(text(R.string.ft_disconnect_confirm_title)).assertIsDisplayed()
        assertThat(pump.count(EnterFillTubingModeRequest::class.java)).isEqualTo(0)

        dialogButton(Rco.string.yes).performClick()

        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(R.string.ft_hold_pump_button))).fetchSemanticsNodes().isNotEmpty() }
        assertThat(pump.count(EnterFillTubingModeRequest::class.java)).isEqualTo(1)
        compose.onNodeWithText(text(R.string.ft_no_filled_insulin)).assertIsDisplayed()
    }

    @Test
    fun `no in the disconnect dialog sends nothing`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        button(R.string.ft_btn_begin).performClick()
        dialogButton(Rco.string.no).performClick()

        compose.onNodeWithText(text(R.string.ft_disconnect_confirm_title)).assertDoesNotExist()
        assertThat(pump.count(EnterFillTubingModeRequest::class.java)).isEqualTo(0)
    }

    @Test
    fun `while the pump does not answer, begin shows a spinner and cannot be pressed again`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        button(R.string.ft_btn_begin).performClick()
        dialogButton(Rco.string.yes).performClick()
        compose.waitForIdle()

        button(R.string.ft_btn_begin).assertDoesNotExist()
        assertThat(pump.count(EnterFillTubingModeRequest::class.java)).isEqualTo(1)
    }

    // Filling

    @Test
    fun `while the pump button is held the screen shows that it fills`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.inFillTubingMode.value = true
        ds.fillTubingState.value = pumpButton(down = true)
        setContent()

        compose.onNodeWithText(text(R.string.ft_filling)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ft_keep_holding_button)).assertIsDisplayed()
        button(R.string.ft_btn_complete).assertDoesNotExist()
        assertThat(steps).containsExactly(2)
    }

    @Test
    fun `complete is off when the pump button was let go but no insulin was seen to flow`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.inFillTubingMode.value = true
        ds.fillTubingState.value = pumpButton(down = false)
        setContent()

        compose.onNodeWithText(text(R.string.ft_release_confirm_prompt)).assertIsDisplayed()
        button(R.string.ft_btn_complete).assertIsNotEnabled()
        button(R.string.ft_btn_restart).assertIsEnabled()
    }

    @Test
    fun `the full fill goes through all steps and marks the tubing as filled`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.completedCartridgeActions.value = setOf(CompletedCartridgeAction.CHANGE_CARTRIDGE)
        ds.loadStatus.value = LoadStatusResponse(true, LoadStatusResponse.LoadState.PRIME_TUBING, 0)
        pump.onSend = pumpAnswers(ExitFillTubingModeState.TUBING_FILLED)
        setContent()

        button(R.string.ft_btn_begin).performClick()
        dialogButton(Rco.string.yes).performClick()
        compose.waitUntil(5_000) { ds.inFillTubingMode.value == true }

        ds.fillTubingState.value = pumpButton(down = true)
        compose.waitForIdle()
        ds.fillTubingState.value = pumpButton(down = false)
        compose.waitForIdle()

        button(R.string.ft_btn_complete).assertIsEnabled().performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(R.string.ft_complete))).fetchSemanticsNodes().isNotEmpty() }
        assertThat(pump.count(ExitFillTubingModeRequest::class.java)).isEqualTo(1)
        assertThat(refreshed).contains(RefreshData.PUMP_SITE_CHANGED)

        button(R.string.common_done).performClick()

        assertThat(backCount).isEqualTo(1)
        assertThat(ds.completedCartridgeActions.value)
            .containsExactly(CompletedCartridgeAction.CHANGE_CARTRIDGE, CompletedCartridgeAction.FILL_TUBING)
        assertThat(ds.loadStatus.value).isNull()
        assertThat(steps).containsExactly(1, 2, 4).inOrder()
    }

    @Test
    fun `while the pump does not answer, complete shows a spinner and sends only one exit`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.inFillTubingMode.value = true
        setContent()
        ds.fillTubingState.value = pumpButton(down = true)
        compose.waitForIdle()
        ds.fillTubingState.value = pumpButton(down = false)
        compose.waitForIdle()

        button(R.string.ft_btn_complete).performClick()
        compose.waitForIdle()

        button(R.string.ft_btn_complete).assertDoesNotExist()
        assertThat(pump.count(ExitFillTubingModeRequest::class.java)).isEqualTo(1)
    }

    @Test
    fun `done is off when the pump runs again after the fill`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        ds.exitFillTubingState.value = exitState(ExitFillTubingModeState.TUBING_FILLED)
        setContent()

        button(R.string.common_done).assertIsNotEnabled()
    }

    @Test
    fun `while the pump finishes the fill the screen asks to wait and offers no button`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.exitFillTubingState.value = exitState(ExitFillTubingModeState.NOT_COMPLETE)
        setContent()

        compose.onNodeWithText(text(R.string.ft_finalizing_wait)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ft_finalizing_status_NOT_COMPLETE)).assertIsDisplayed()
        button(R.string.common_done).assertDoesNotExist()
        assertThat(steps).containsExactly(3)
    }

    // Restart

    @Test
    fun `restart leaves fill mode, and the restart button then enters fill mode again`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.inFillTubingMode.value = true
        ds.fillTubingState.value = pumpButton(down = false)
        pump.onSend = pumpAnswers(ExitFillTubingModeState.NOT_COMPLETE)
        setContent()

        button(R.string.ft_btn_restart).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(R.string.ft_restart_text))).fetchSemanticsNodes().isNotEmpty() }
        assertThat(pump.count(ExitFillTubingModeRequest::class.java)).isEqualTo(1)

        ds.exitFillTubingState.value = exitState(ExitFillTubingModeState.TUBING_FILLED)
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.ca_disconnect_pump_from_site, text(R.string.ft_btn_restart))).assertIsDisplayed()
        assertThat(refreshed).doesNotContain(RefreshData.PUMP_SITE_CHANGED)

        pump.onSend = pumpAnswers(ExitFillTubingModeState.TUBING_FILLED)
        button(R.string.ft_btn_restart).performClick()
        compose.waitForIdle()

        assertThat(pump.count(EnterFillTubingModeRequest::class.java)).isEqualTo(1)
        assertThat(ds.exitFillTubingState.value).isNull()
        assertThat(ds.inFillTubingMode.value).isTrue()
    }

    @Test
    fun `after a restart the screen asks again to hold the pump button`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.inFillTubingMode.value = true
        pump.onSend = pumpAnswers(ExitFillTubingModeState.TUBING_FILLED)
        setContent()
        ds.fillTubingState.value = pumpButton(down = true)
        compose.waitForIdle()
        ds.fillTubingState.value = pumpButton(down = false)
        compose.waitForIdle()

        // The user is not happy with the fill and starts again.
        button(R.string.ft_btn_restart).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(R.string.ft_btn_restart)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        button(R.string.ft_btn_restart).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ft_hold_pump_button)).assertIsDisplayed()
        button(R.string.ft_btn_complete).assertDoesNotExist()
    }

    @Test
    fun `restart is off when the pump does not report itself as stopped`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        ds.inFillTubingMode.value = true
        ds.fillTubingState.value = pumpButton(down = false)
        setContent()

        button(R.string.ft_btn_restart).assertIsNotEnabled()
        button(R.string.ft_btn_complete).assertIsNotEnabled()
    }

    // Back and cancel

    @Test
    fun `back before the start goes back at once`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        compose.onNodeWithContentDescription(text(R.string.common_back)).performClick()

        assertThat(backCount).isEqualTo(1)
    }

    @Test
    fun `back in fill mode asks, and cancel leaves fill mode and goes back`() {
        ds.inFillTubingMode.value = true
        setContent()

        compose.onNodeWithContentDescription(text(R.string.common_back)).assertDoesNotExist()
        pressSystemBack()
        compose.onNodeWithText(text(R.string.ft_cancel_confirm_title)).assertIsDisplayed()
        dialogButton(R.string.common_cancel).performClick()

        compose.waitUntil(5_000) { backCount == 1 }
        assertThat(pump.count(ExitFillTubingModeRequest::class.java)).isEqualTo(1)
    }

    @Test
    fun `back in fill mode and then continue stays`() {
        ds.inFillTubingMode.value = true
        setContent()

        pressSystemBack()
        dialogButton(R.string.common_continue).performClick()

        assertThat(backCount).isEqualTo(0)
        assertThat(pump.count(ExitFillTubingModeRequest::class.java)).isEqualTo(0)
    }

    @Test
    fun `back after the fill also asks, because the exit state is still set`() {
        ds.exitFillTubingState.value = exitState(ExitFillTubingModeState.TUBING_FILLED)
        setContent()

        pressSystemBack()

        compose.onNodeWithText(text(R.string.ft_cancel_confirm_title)).assertIsDisplayed()
        assertThat(backCount).isEqualTo(0)
    }
}
