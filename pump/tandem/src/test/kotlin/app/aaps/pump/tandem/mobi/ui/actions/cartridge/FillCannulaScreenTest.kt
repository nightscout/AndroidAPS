package app.aaps.pump.tandem.mobi.ui.actions.cartridge

import android.content.Context
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.SemanticsMatcher
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.tandem.common.defs.PumpRunningState
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.comm.ui.TandemUIDataStore
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.common.driver.LocalTandemDataStore
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.request.control.FillCannulaRequest
import com.jwoglom.pumpx2.pump.messages.request.control.ResumePumpingRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SuspendPumpingRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlarmStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlertStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LoadStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.controlStream.FillCannulaStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.FillCannulaStateStreamResponse.FillCannulaState
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Collections

/**
 * Compose UI test for [FillCannulaScreen], run on the JVM with Robolectric (no emulator).
 *
 * Each test gives the screen its own [TandemUIDataStore] through [LocalTandemDataStore]. A [FakePumpLink]
 * records the commands and can act as the pump. The view model is a [RecordingCartridgeModel], so a
 * test can switch the site location step on and check the calls to the model. The system back button
 * is pressed through the back dispatcher of the test activity.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class FillCannulaScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var rh: ResourceHelper
    private lateinit var ds: TandemUIDataStore
    private lateinit var backDispatcher: OnBackPressedDispatcher

    private val pump = FakePumpLink()
    private var model = RecordingCartridgeModel()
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
                    FillCannulaScreen(
                        sendPumpCommands = pump.send,
                        resourceHelper = rh,
                        aapsLogger = AAPSLoggerTest(),
                        navigateBack = { backCount++ },
                        onStepChanged = { steps.add(it) },
                        coreCartridgeActionsModel = model,
                        refreshMainAppData = { refreshed.add(it) }
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int, vararg args: Any?): String = context.getString(id, *args)

    private fun button(text: String): SemanticsNodeInteraction =
        compose.onNode(hasText(text) and hasClickAction() and !hasAnyAncestor(isDialog()))

    private fun button(id: Int): SemanticsNodeInteraction = button(text(id))

    private fun dialogButton(id: Int): SemanticsNodeInteraction =
        compose.onNode(hasText(text(id)) and hasClickAction() and hasAnyAncestor(isDialog()))

    private fun fillButton(units: Double): SemanticsNodeInteraction = button(text(R.string.fc_btn_fill_cannula_u, units))

    private fun pressSystemBack() {
        compose.runOnIdle { backDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun exists(text: String): Boolean = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun cannulaFilled() = FillCannulaStateStreamResponse(FillCannulaState.CANNULA_FILLED.id)

    // Before the fill

    @Test
    fun `a running pump must be stopped first, so fill is off and stop insulin is offered`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        setContent()

        compose.onNodeWithText(text(R.string.ca_before_stop_delivery, text(R.string.fc_action))).assertIsDisplayed()
        button(R.string.ca_btn_suspend_insulin).assertIsEnabled()
        button(R.string.fc_title).assertIsNotEnabled()
        assertThat(steps).containsExactly(1)
    }

    @Test
    fun `the screen asks for the alerts and the pump state when it opens`() {
        setContent()

        compose.waitUntil(5_000) { pump.count(LoadStatusRequest::class.java) >= 1 }
        assertThat(pump.count(AlertStatusRequest::class.java)).isAtLeast(1)
        assertThat(pump.count(AlarmStatusRequest::class.java)).isAtLeast(1)
    }

    @Test
    fun `stop insulin asks first, sends one stop and refreshes AAPS`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        pump.onSend = { messages ->
            if (messages.any { it is SuspendPumpingRequest }) ds.pumpRunningState.value = PumpRunningState.Suspended
        }
        setContent()

        button(R.string.ca_btn_suspend_insulin).performClick()
        compose.onNodeWithText(text(R.string.ca_suspend_confirm_title)).assertIsDisplayed()
        dialogButton(R.string.ca_btn_suspend_insulin).performClick()

        compose.waitUntil(5_000) { refreshed.contains(RefreshData.PUMP_STATE_CHANGED) }
        assertThat(pump.count(SuspendPumpingRequest::class.java)).isEqualTo(1)
        compose.onNodeWithText(text(R.string.fc_cannula_fill_amount)).assertIsDisplayed()
    }

    @Test
    fun `cancel in the stop dialog sends nothing`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        setContent()

        button(R.string.ca_btn_suspend_insulin).performClick()
        dialogButton(R.string.common_cancel).performClick()

        assertThat(pump.count(SuspendPumpingRequest::class.java)).isEqualTo(0)
        compose.onNodeWithText(text(R.string.ca_suspend_confirm_title)).assertDoesNotExist()
    }

    @Test
    fun `an active alarm blocks stop insulin`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        ds.notificationBundle.value = notificationsOf(AlarmResponseType.OCCLUSION_ALARM)
        setContent()

        button(R.string.ca_btn_suspend_insulin).assertIsNotEnabled()
    }

    @Test
    fun `fill is off until an amount is chosen`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        button(R.string.fc_title).assertIsNotEnabled()
        button(R.string.fc_quick_amount_0_3).performScrollTo().performClick()

        fillButton(0.3).assertIsEnabled()
    }

    @Test
    fun `a quick amount fills the cannula with that amount, sent one time`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        pump.onSend = { messages ->
            if (messages.any { it is FillCannulaRequest }) ds.fillCannulaState.value = FillCannulaStateStreamResponse(0)
        }
        setContent()

        button(R.string.fc_quick_amount_0_3).performScrollTo().performClick()
        fillButton(0.3).performClick()

        compose.waitUntil(5_000) { pump.count(FillCannulaRequest::class.java) == 1 }
        assertThat(pump.all(FillCannulaRequest::class.java).single().primeSizeMilliUnits).isEqualTo(300)
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.fc_filling_state, 0)).assertIsDisplayed()
        assertThat(steps).containsExactly(1, 2).inOrder()
    }

    @Test
    fun `a typed amount is used for the fill`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("0.7")
        fillButton(0.7).performClick()

        compose.waitUntil(5_000) { pump.count(FillCannulaRequest::class.java) == 1 }
        assertThat(pump.all(FillCannulaRequest::class.java).single().primeSizeMilliUnits).isEqualTo(700)
    }

    @Test
    fun `an amount above 3 U is not allowed`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("3.5")

        button(R.string.fc_title).assertIsNotEnabled()
        assertThat(pump.count(FillCannulaRequest::class.java)).isEqualTo(0)
    }

    @Test
    fun `clearing the amount turns fill off again`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        button(R.string.fc_quick_amount_1_0).performScrollTo().performClick()
        fillButton(1.0).assertIsEnabled()
        compose.onNode(hasSetTextAction()).performScrollTo().performTextReplacement("")

        button(R.string.fc_title).assertIsNotEnabled()
    }

    @Test
    fun `the slider sets the amount in steps of 0,1 U`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(0.46f) }

        fillButton(0.5).assertIsEnabled()
    }

    @Test
    fun `the slider at zero is not a valid amount`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }

        button(R.string.fc_title).assertIsNotEnabled()
    }

    @Test
    fun `an active alarm blocks the fill`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()
        button(R.string.fc_quick_amount_0_3).performScrollTo().performClick()

        ds.notificationBundle.value = notificationsOf(AlarmResponseType.OCCLUSION_ALARM)
        compose.waitForIdle()

        fillButton(0.3).assertIsNotEnabled()
    }

    @Test
    fun `a second press on fill before the pump answers sends no second fill`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()
        button(R.string.fc_quick_amount_0_3).performScrollTo().performClick()

        fillButton(0.3).performClick()
        compose.waitForIdle()
        if (exists(text(R.string.fc_btn_fill_cannula_u, 0.3))) fillButton(0.3).performClick()
        compose.waitForIdle()

        assertThat(pump.count(FillCannulaRequest::class.java)).isEqualTo(1)
    }

    // While filling

    @Test
    fun `while filling the screen shows the amount`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        pump.onSend = { messages ->
            if (messages.any { it is FillCannulaRequest }) ds.fillCannulaState.value = FillCannulaStateStreamResponse(0)
        }
        setContent()
        button(R.string.fc_quick_amount_0_3).performScrollTo().performClick()
        fillButton(0.3).performClick()
        compose.waitUntil(5_000) { ds.fillCannulaState.value != null }
        compose.waitForIdle()

        assertThat(exists("FAILED to get string fc_filling_with")).isFalse()
        compose.onNode(hasText("0.3", substring = true)).assertIsDisplayed()
    }

    @Test
    fun `back while filling asks, and cancel goes back without a command`() {
        ds.fillCannulaState.value = FillCannulaStateStreamResponse(0)
        setContent()
        val sentBefore = pump.sent.size

        compose.onNodeWithContentDescription(text(R.string.common_back)).assertDoesNotExist()
        pressSystemBack()
        compose.onNodeWithText(text(R.string.fc_cancel_confirm_title)).assertIsDisplayed()
        dialogButton(R.string.common_cancel).performClick()

        assertThat(backCount).isEqualTo(1)
        val commands = pump.sent.drop(sentBefore).filterNot {
            it is AlertStatusRequest || it is AlarmStatusRequest || it is HomeScreenMirrorRequest || it is LoadStatusRequest || it is TimeSinceResetRequest
        }
        assertThat(commands).isEmpty()
    }

    @Test
    fun `back while filling and then continue stays`() {
        ds.fillCannulaState.value = FillCannulaStateStreamResponse(0)
        setContent()

        pressSystemBack()
        dialogButton(R.string.common_continue).performClick()

        assertThat(backCount).isEqualTo(0)
        compose.onNodeWithText(text(R.string.fc_cancel_confirm_title)).assertDoesNotExist()
    }

    @Test
    fun `back before the fill goes back at once`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        compose.onNodeWithContentDescription(text(R.string.common_back)).performClick()

        assertThat(backCount).isEqualTo(1)
    }

    // Filled, without the site step

    @Test
    fun `a filled cannula offers resume, and the resume is sent one time and ends the workflow`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.fillCannulaState.value = cannulaFilled()
        pump.onSend = { messages ->
            if (messages.any { it is ResumePumpingRequest }) ds.pumpRunningState.value = PumpRunningState.Running
        }
        setContent()

        compose.onNodeWithText(text(R.string.fc_setup_complete_body)).assertExists()
        button(R.string.ca_btn_resume_insulin).performClick()
        compose.onNodeWithText(text(R.string.ca_resume_confirm_title)).assertIsDisplayed()
        dialogButton(R.string.ca_btn_resume_insulin).performClick()

        compose.waitUntil(5_000) { backCount == 1 }
        assertThat(pump.count(ResumePumpingRequest::class.java)).isEqualTo(1)
        assertThat(ds.completedCartridgeActions.value).contains(CompletedCartridgeAction.FILL_CANNULA)
        assertThat(refreshed).contains(RefreshData.PUMP_STATE_CHANGED)
        assertThat(ds.loadStatus.value).isNull()
    }

    @Test
    fun `cancel in the resume dialog sends nothing`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.fillCannulaState.value = cannulaFilled()
        setContent()

        button(R.string.ca_btn_resume_insulin).performClick()
        dialogButton(R.string.common_cancel).performClick()

        assertThat(pump.count(ResumePumpingRequest::class.java)).isEqualTo(0)
        assertThat(backCount).isEqualTo(0)
    }

    @Test
    fun `resume is off when the pump does not report itself as stopped`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        ds.fillCannulaState.value = cannulaFilled()
        setContent()

        button(R.string.ca_btn_resume_insulin).assertIsNotEnabled()
    }

    @Test
    fun `a resume that the pump does not carry out does not go back as if it worked`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.fillCannulaState.value = cannulaFilled()
        setContent()

        button(R.string.ca_btn_resume_insulin).performClick()
        dialogButton(R.string.ca_btn_resume_insulin).performClick()

        // The screen asks the pump 5 times, one time each second.
        compose.waitUntil(10_000) { pump.count(HomeScreenMirrorRequest::class.java) >= 6 }
        Thread.sleep(1_500)
        compose.waitForIdle()
        assertThat(backCount).isEqualTo(0)
        assertThat(ds.completedCartridgeActions.value ?: emptySet<CompletedCartridgeAction>()).doesNotContain(CompletedCartridgeAction.FILL_CANNULA)
        compose.onNodeWithText(text(R.string.ca_resume_failed_title)).assertIsDisplayed()
    }

    @Test
    fun `done without resume warns, and exit anyway ends the workflow without a resume`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.fillCannulaState.value = cannulaFilled()
        setContent()

        button(R.string.common_done).performClick()
        compose.onNodeWithText(text(R.string.fc_exit_without_resume_body)).assertIsDisplayed()
        dialogButton(R.string.fc_btn_exit_anyway).performClick()

        assertThat(backCount).isEqualTo(1)
        assertThat(pump.count(ResumePumpingRequest::class.java)).isEqualTo(0)
        assertThat(ds.completedCartridgeActions.value).contains(CompletedCartridgeAction.FILL_CANNULA)
    }

    @Test
    fun `done without resume and then cancel stays`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.fillCannulaState.value = cannulaFilled()
        setContent()

        button(R.string.common_done).performClick()
        dialogButton(R.string.common_cancel).performClick()

        assertThat(backCount).isEqualTo(0)
        compose.onNodeWithText(text(R.string.fc_exit_without_resume_body)).assertDoesNotExist()
    }

    @Test
    fun `back after the fill goes back without a question`() {
        ds.fillCannulaState.value = cannulaFilled()
        setContent()

        pressSystemBack()

        assertThat(backCount).isEqualTo(1)
    }

    // Filled, with the site step

    @Test
    fun `with the site step, a filled cannula offers the site choice and accept saves it`() {
        model = RecordingCartridgeModel(showSiteLocationStep = true)
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.fillCannulaState.value = cannulaFilled()
        setContent()

        compose.onNodeWithText(text(R.string.fc_cannula_filled_continue)).assertIsDisplayed()
        button(R.string.ft_to_site_selection).performClick()
        compose.waitForIdle()
        assertThat(model.calls).containsExactly("hideNotifications")
        compose.onNodeWithText(text(R.string.ca_notifications_none)).assertDoesNotExist()

        button(R.string.fc_accept_site).performClick()
        compose.waitForIdle()

        assertThat(model.calls).containsExactly("hideNotifications", "completeSiteLocation").inOrder()
        compose.onNodeWithText(text(R.string.fc_setup_complete_body)).assertExists()
        button(R.string.ca_btn_resume_insulin).assertIsEnabled()
        assertThat(steps).containsExactly(3, 4, 5).inOrder()
    }

    @Test
    fun `with the site step, skip goes on without a site`() {
        model = RecordingCartridgeModel(showSiteLocationStep = true)
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.fillCannulaState.value = cannulaFilled()
        setContent()

        button(R.string.ft_to_site_selection).performClick()
        button(R.string.fc_skip_site).performClick()
        compose.waitForIdle()

        assertThat(model.calls).containsExactly("hideNotifications", "skipSiteLocation").inOrder()
        button(R.string.ca_btn_resume_insulin).assertIsEnabled()
    }

    @Test
    fun `with the site step, complete fill jumps to the last step without a site`() {
        model = RecordingCartridgeModel(showSiteLocationStep = true)
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.fillCannulaState.value = cannulaFilled()
        setContent()

        button(R.string.fc_complete_fill).performClick()
        compose.waitForIdle()

        assertThat(model.calls).isEmpty()
        assertThat(steps.last()).isEqualTo(5)
        button(R.string.common_done).performClick()
        dialogButton(R.string.fc_btn_exit_anyway).performClick()
        assertThat(backCount).isEqualTo(1)
    }

    @Test
    fun `in the last step resume asks first and sends one resume`() {
        model = RecordingCartridgeModel(showSiteLocationStep = true)
        ds.pumpRunningState.value = PumpRunningState.Suspended
        ds.fillCannulaState.value = cannulaFilled()
        pump.onSend = { messages ->
            if (messages.any { it is ResumePumpingRequest }) ds.pumpRunningState.value = PumpRunningState.Running
        }
        setContent()
        button(R.string.fc_complete_fill).performClick()

        button(R.string.ca_btn_resume_insulin).performClick()
        dialogButton(R.string.ca_btn_resume_insulin).performClick()

        compose.waitUntil(5_000) { backCount == 1 }
        assertThat(pump.count(ResumePumpingRequest::class.java)).isEqualTo(1)
    }
}
