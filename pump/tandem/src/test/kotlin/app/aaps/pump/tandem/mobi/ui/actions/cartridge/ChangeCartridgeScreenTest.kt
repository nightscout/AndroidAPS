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
import app.aaps.core.data.model.ICfg
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.tandem.common.defs.PumpRunningState
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.TandemLogSource
import app.aaps.pump.tandem.common.comm.ui.TandemUIDataStore
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.common.driver.LocalTandemDataStore
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.control.EnterChangeCartridgeModeRequest
import com.jwoglom.pumpx2.pump.messages.request.control.ExitChangeCartridgeModeRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SuspendPumpingRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlarmStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlertStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LoadStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TempRateRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.controlStream.DetectingCartridgeStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.EnterChangeCartridgeModeStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.EnterChangeCartridgeModeStateStreamResponse.ChangeCartridgeState
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Collections
import app.aaps.core.ui.R as Rco

/**
 * Compose UI test for [ChangeCartridgeScreen], run on the JVM with Robolectric (no emulator).
 *
 * Each test gives the screen its own [TandemUIDataStore] through [LocalTandemDataStore]. A [FakePumpLink]
 * records the commands and acts as the pump: it sets the pump state in the data store as the real pump
 * answers would. The real `CoreCartridgeActionsModel` is used, with mocked parts ([RealCartridgeModel]).
 * The system back button is pressed through the back dispatcher of the test activity.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ChangeCartridgeScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var rh: ResourceHelper
    private lateinit var ds: TandemUIDataStore
    private lateinit var models: RealCartridgeModel
    private lateinit var backDispatcher: OnBackPressedDispatcher

    private val pump = FakePumpLink()
    private var backCount = 0
    private val refreshed: MutableList<RefreshData> = Collections.synchronizedList(mutableListOf())
    private val steps: MutableList<Int> = mutableListOf()

    private val fiasp = ICfg("Fiasp", 5 * 3600_000L, 55 * 60_000L)
    private val lyumjev = ICfg("Lyumjev", 5 * 3600_000L, 45 * 60_000L)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        rh = realStringsResourceHelper(context)
        ds = TandemUIDataStore()
        models = RealCartridgeModel()
    }

    private fun setContent() {
        compose.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalTandemDataStore provides ds) {
                MaterialTheme {
                    ChangeCartridgeScreen(
                        sendPumpCommands = pump.send,
                        resourceHelper = rh,
                        aapsLogger = AAPSLoggerTest(),
                        navigateBack = { backCount++ },
                        refreshMainAppData = { refreshed.add(it) },
                        onStepChanged = { steps.add(it) },
                        coreCartridgeActionsModel = models.model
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

    /** The pump goes into change mode when asked, and later shows the cartridge as ready to change. */
    private fun pumpEntersChangeMode(messages: List<Message>) {
        if (messages.any { it is EnterChangeCartridgeModeRequest }) ds.inChangeCartridgeMode.value = true
    }

    // Before the start

    @Test
    fun `a running pump must be stopped first, so begin is off and stop insulin is offered`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        setContent()

        compose.onNodeWithText(text(R.string.ca_before_stop_delivery, text(R.string.cc_action))).assertIsDisplayed()
        button(R.string.ca_btn_suspend_insulin).assertIsEnabled()
        button(R.string.cc_btn_begin).assertIsNotEnabled()
        assertThat(steps).containsExactly(1)
    }

    @Test
    fun `a running temp basal must be stopped first, so stop insulin is off and the screen says why`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        ds.tempRateActive.value = true
        setContent()

        compose.onNodeWithText(text(R.string.ca_before_stopping_stop_tbr)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ca_before_stop_delivery, text(R.string.cc_action))).assertDoesNotExist()
        button(R.string.ca_btn_suspend_insulin).assertIsNotEnabled()
        button(R.string.cc_btn_begin).assertIsNotEnabled()
    }

    @Test
    fun `when the temp basal ends, stop insulin is offered again`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        ds.tempRateActive.value = true
        setContent()
        button(R.string.ca_btn_suspend_insulin).assertIsNotEnabled()

        ds.tempRateActive.value = false

        compose.onNodeWithText(text(R.string.ca_before_stop_delivery, text(R.string.cc_action))).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ca_before_stopping_stop_tbr)).assertDoesNotExist()
        button(R.string.ca_btn_suspend_insulin).assertIsEnabled()
    }

    @Test
    fun `the screen reads the temp basal itself and does not keep an old value`() {
        // An old value from another screen says that a temp basal runs. The pump says that none runs.
        ds.pumpRunningState.value = PumpRunningState.Running
        ds.tempRateActive.value = true
        pump.onSend = { messages ->
            if (messages.any { it is TempRateRequest }) ds.tempRateActive.value = false
        }
        setContent()

        compose.waitUntil(5_000) { pump.count(TempRateRequest::class.java) >= 1 }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.ca_before_stopping_stop_tbr)).assertDoesNotExist()
        button(R.string.ca_btn_suspend_insulin).assertIsEnabled()
    }

    @Test
    fun `a stopped pump can begin, and no stop button is shown`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        compose.onNodeWithText(text(R.string.ca_disconnect_pump_from_site, text(R.string.cc_btn_begin))).assertIsDisplayed()
        button(R.string.cc_btn_begin).assertIsEnabled()
        button(R.string.ca_btn_suspend_insulin).assertDoesNotExist()
    }

    @Test
    fun `an active alarm blocks begin and stop insulin`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        ds.notificationBundle.value = notificationsOf(AlarmResponseType.OCCLUSION_ALARM)
        setContent()

        button(R.string.ca_btn_suspend_insulin).assertIsNotEnabled()
        button(R.string.cc_btn_begin).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.ca_dismiss_notifications_title)).assertIsDisplayed()
    }

    @Test
    fun `an active alarm on a stopped pump blocks begin`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.notificationBundle.value = notificationsOf(AlarmResponseType.OCCLUSION_ALARM)
        setContent()

        button(R.string.cc_btn_begin).assertIsNotEnabled()
        assertThat(pump.count(EnterChangeCartridgeModeRequest::class.java)).isEqualTo(0)
    }

    @Test
    fun `the screen asks for the alerts and the pump state when it opens`() {
        setContent()

        compose.waitUntil(5_000) { pump.count(LoadStatusRequest::class.java) >= 1 }
        assertThat(pump.count(AlertStatusRequest::class.java)).isAtLeast(1)
        assertThat(pump.count(AlarmStatusRequest::class.java)).isAtLeast(1)
        assertThat(pump.count(HomeScreenMirrorRequest::class.java)).isAtLeast(1)
        assertThat(pump.count(TimeSinceResetRequest::class.java)).isAtLeast(1)
        assertThat(pump.count(TempRateRequest::class.java)).isAtLeast(1)
    }

    // Stop insulin

    @Test
    fun `stop insulin asks first, and the confirm sends one stop`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        pump.onSend = { messages ->
            if (messages.any { it is SuspendPumpingRequest }) ds.pumpRunningState.value = PumpRunningState.Suspended
        }
        setContent()

        button(R.string.ca_btn_suspend_insulin).performClick()
        compose.onNodeWithText(text(R.string.ca_suspend_confirm_title)).assertIsDisplayed()
        assertThat(pump.count(SuspendPumpingRequest::class.java)).isEqualTo(0)

        dialogButton(R.string.ca_btn_suspend_insulin).performClick()

        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(R.string.cc_btn_begin)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        assertThat(pump.count(SuspendPumpingRequest::class.java)).isEqualTo(1)
        button(R.string.cc_btn_begin).assertIsEnabled()
        button(R.string.ca_btn_suspend_insulin).assertDoesNotExist()
    }

    @Test
    fun `cancel in the stop dialog sends nothing`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        setContent()

        button(R.string.ca_btn_suspend_insulin).performClick()
        dialogButton(R.string.common_cancel).performClick()

        compose.onNodeWithText(text(R.string.ca_suspend_confirm_title)).assertDoesNotExist()
        assertThat(pump.count(SuspendPumpingRequest::class.java)).isEqualTo(0)
    }

    // The change flow

    @Test
    fun `begin sends one enter change mode, and the screen shows that the pump prepares`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        pump.onSend = ::pumpEntersChangeMode
        setContent()

        button(R.string.cc_btn_begin).performClick()

        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(R.string.cc_preparing_cc))).fetchSemanticsNodes().isNotEmpty() }
        assertThat(pump.count(EnterChangeCartridgeModeRequest::class.java)).isEqualTo(1)
        button(R.string.cc_btn_begin).assertDoesNotExist()
    }

    @Test
    fun `while the pump does not answer, begin shows a spinner and cannot be pressed again`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        button(R.string.cc_btn_begin).performClick()
        compose.waitForIdle()

        // The button shows a spinner in place of its text, so there is nothing to press.
        button(R.string.cc_btn_begin).assertDoesNotExist()
        assertThat(pump.count(EnterChangeCartridgeModeRequest::class.java)).isEqualTo(1)
    }

    @Test
    fun `the full change goes through all steps and marks the cartridge as changed`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        pump.onSend = { messages ->
            pumpEntersChangeMode(messages)
            if (messages.any { it is ExitChangeCartridgeModeRequest }) {
                ds.detectingCartridgeState.value = DetectingCartridgeStateStreamResponse(50)
            }
        }
        setContent()

        button(R.string.cc_btn_begin).performClick()
        compose.waitUntil(5_000) { ds.inChangeCartridgeMode.value == true }

        ds.enterChangeCartridgeState.value = EnterChangeCartridgeModeStateStreamResponse(ChangeCartridgeState.READY_TO_CHANGE.id)
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.cc_can_remove_cart)).assertIsDisplayed()

        button(R.string.cc_btn_cart_inserted).performClick()
        compose.waitForIdle()
        assertThat(pump.count(ExitChangeCartridgeModeRequest::class.java)).isEqualTo(1)
        compose.onNodeWithText(text(R.string.cc_detect_insulin_cart)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.common_percent_complete, "50")).assertIsDisplayed()
        assertThat(refreshed).doesNotContain(RefreshData.PUMP_CANNULA_CHANGED)

        ds.detectingCartridgeState.value = DetectingCartridgeStateStreamResponse(100)
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.cc_complete)).assertIsDisplayed()
        assertThat(refreshed).contains(RefreshData.PUMP_CANNULA_CHANGED)

        button(R.string.common_done).performClick()
        compose.waitUntil(5_000) { backCount == 1 }
        assertThat(ds.completedCartridgeActions.value).containsExactly(CompletedCartridgeAction.CHANGE_CARTRIDGE)
        assertThat(ds.loadStatus.value).isNull()
        assertThat(steps).containsExactly(1, 2, 3, 4).inOrder()
    }

    @Test
    fun `with more than one insulin the change ends with the insulin choice, and done switches the insulin`() {
        models.withTwoInsulins(active = fiasp, other = lyumjev)
        ds.inChangeCartridgeMode.value = true
        ds.detectingCartridgeState.value = DetectingCartridgeStateStreamResponse(100)
        setContent()

        button(R.string.cc_to_insulin_selection).performClick()
        compose.waitForIdle()
        assertThat(ds.completedCartridgeActions.value).containsExactly(CompletedCartridgeAction.CHANGE_CARTRIDGE)
        compose.onNodeWithText(context.getString(Rco.string.select_insulin_description)).assertIsDisplayed()
        assertThat(steps).contains(5)
        assertThat(backCount).isEqualTo(0)

        models.model.selectInsulin(lyumjev)
        button(R.string.common_done).performClick()
        compose.waitForIdle()

        assertThat(backCount).isEqualTo(1)
        runBlocking { verify(models.profileFunction).createProfileSwitchWithNewInsulin(eq(lyumjev), eq(TandemLogSource)) }
    }

    @Test
    fun `done in the insulin choice with the same insulin makes no profile switch`() {
        models.withTwoInsulins(active = fiasp, other = lyumjev)
        ds.detectingCartridgeState.value = DetectingCartridgeStateStreamResponse(100)
        setContent()

        button(R.string.cc_to_insulin_selection).performClick()
        button(R.string.common_done).performClick()
        compose.waitForIdle()

        assertThat(backCount).isEqualTo(1)
        runBlocking { verify(models.profileFunction, never()).createProfileSwitchWithNewInsulin(any(), any()) }
    }

    // Back and cancel

    @Test
    fun `back before the start goes back at once`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        compose.onNodeWithContentDescription(text(R.string.common_back)).performClick()

        assertThat(backCount).isEqualTo(1)
        assertThat(pump.count(ExitChangeCartridgeModeRequest::class.java)).isEqualTo(0)
    }

    @Test
    fun `back in change mode asks, and cancel leaves change mode and goes back`() {
        ds.inChangeCartridgeMode.value = true
        ds.enterChangeCartridgeState.value = EnterChangeCartridgeModeStateStreamResponse(ChangeCartridgeState.READY_TO_CHANGE.id)
        setContent()

        // In change mode the header has no back button, only the system back works.
        compose.onNodeWithContentDescription(text(R.string.common_back)).assertDoesNotExist()
        pressSystemBack()
        compose.onNodeWithText(text(R.string.cc_cancel_confirm_title)).assertIsDisplayed()

        dialogButton(R.string.common_cancel).performClick()

        compose.waitUntil(5_000) { backCount == 1 }
        assertThat(pump.count(ExitChangeCartridgeModeRequest::class.java)).isEqualTo(1)
    }

    @Test
    fun `back in change mode and then continue stays in the change`() {
        ds.inChangeCartridgeMode.value = true
        setContent()

        pressSystemBack()
        dialogButton(R.string.common_continue).performClick()

        compose.onNodeWithText(text(R.string.cc_cancel_confirm_title)).assertDoesNotExist()
        assertThat(backCount).isEqualTo(0)
        assertThat(pump.count(ExitChangeCartridgeModeRequest::class.java)).isEqualTo(0)
    }

    @Test
    fun `back after the cartridge was found goes back without a question`() {
        ds.inChangeCartridgeMode.value = true
        ds.detectingCartridgeState.value = DetectingCartridgeStateStreamResponse(100)
        setContent()

        pressSystemBack()

        assertThat(backCount).isEqualTo(1)
        compose.onNodeWithText(text(R.string.cc_cancel_confirm_title)).assertDoesNotExist()
    }
}
