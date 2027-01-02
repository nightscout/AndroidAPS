package app.aaps.pump.tandem.mobi.ui.actions.cartridge

import android.content.Context
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.aaps.core.data.model.ICfg
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.comm.ui.TandemUIDataStore
import app.aaps.pump.tandem.common.driver.LocalTandemDataStore
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.InsulinStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LoadStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.controlStream.DetectingCartridgeStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.EnterChangeCartridgeModeStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.ExitFillTubingModeStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.FillCannulaStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.FillTubingStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LoadStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LoadStatusResponse.LoadState
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever
import kotlinx.coroutines.runBlocking
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.core.ui.R as Rco

/**
 * Compose UI test for [CartridgeActions], the menu of the cartridge workflow, run on the JVM with
 * Robolectric (no emulator).
 *
 * Each test gives the screen its own [TandemUIDataStore] through [LocalTandemDataStore] and its own
 * lifecycle through [LocalLifecycleOwner], so a test can end the screen. A [FakePumpLink] records the
 * commands. The navigation callbacks are counted. The real `CoreCartridgeActionsModel` is used, with
 * mocked parts ([RealCartridgeModel]).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class CartridgeActionsTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var rh: ResourceHelper
    private lateinit var ds: TandemUIDataStore
    private lateinit var models: RealCartridgeModel
    private lateinit var lifecycleOwner: TestLifecycleOwner
    private lateinit var backDispatcher: OnBackPressedDispatcher

    private val pump = FakePumpLink()
    private val navigated: MutableList<String> = mutableListOf()

    private class TestLifecycleOwner : LifecycleOwner {

        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        rh = realStringsResourceHelper(context)
        ds = TandemUIDataStore()
        models = RealCartridgeModel()
        lifecycleOwner = TestLifecycleOwner()
        lifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
    }

    private fun setContent() {
        compose.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            CompositionLocalProvider(LocalTandemDataStore provides ds, LocalLifecycleOwner provides lifecycleOwner) {
                MaterialTheme {
                    CartridgeActions(
                        sendPumpCommands = pump.send,
                        resourceHelper = rh,
                        aapsLogger = AAPSLoggerTest(),
                        navigateToChangeCartridge = { navigated += "change" },
                        navigateToFillTubing = { navigated += "tubing" },
                        navigateToFillCannula = { navigated += "cannula" },
                        navigateToSiteReminder = { navigated += "reminder" },
                        navigateBack = { navigated += "back" },
                        coreCartridgeActionsModel = models.model
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    /** A menu entry that can be clicked, scrolled into view. */
    private fun entry(id: Int): SemanticsNodeInteraction {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(text(id)))
        return compose.onNode(hasText(text(id)) and hasClickAction())
    }

    private fun dialogButton(id: Int): SemanticsNodeInteraction =
        compose.onNode(hasText(text(id)) and hasClickAction() and hasAnyAncestor(isDialog()))

    private fun loadStatus(state: LoadState) {
        ds.loadStatus.value = LoadStatusResponse(true, state, 0)
    }

    // What the menu allows

    @Test
    fun `with no workflow active on the pump every entry can be opened`() {
        ds.loadStatus.value = LoadStatusResponse(false, LoadState.CHANGE_CARTRIDGE, 0)
        setContent()

        entry(R.string.cc_title).assertHasClickAction()
        entry(R.string.ft_title).assertHasClickAction()
        entry(R.string.fc_title).assertHasClickAction()
        entry(R.string.sr_title).assertHasClickAction()
    }

    @Test
    fun `during a cartridge change only the change can be opened`() {
        loadStatus(LoadState.CHANGE_CARTRIDGE)
        setContent()

        entry(R.string.cc_title).assertHasClickAction()
        compose.onNodeWithText(text(R.string.ft_title)).assertHasNoClickAction()
        compose.onNodeWithText(text(R.string.fc_title)).assertHasNoClickAction()
        compose.onAllNodes(hasText(text(R.string.ca_disabled_change_in_progress))).fetchSemanticsNodes().let { assertThat(it).hasSize(2) }
    }

    @Test
    fun `after the cartridge is loaded the tubing must be filled next`() {
        loadStatus(LoadState.LOAD_CARTRIDGE)
        setContent()

        compose.onNodeWithText(text(R.string.cc_title)).assertHasNoClickAction()
        compose.onNodeWithText(text(R.string.ca_disabled_load_then_fill_tubing)).assertIsDisplayed()
        entry(R.string.ft_title).assertHasClickAction()
        compose.onNodeWithText(text(R.string.fc_title)).assertHasNoClickAction()
        compose.onNodeWithText(text(R.string.ca_disabled_change_in_progress)).assertIsDisplayed()
    }

    @Test
    fun `during the tubing fill only the tubing fill can be opened`() {
        loadStatus(LoadState.PRIME_TUBING)
        setContent()

        compose.onNodeWithText(text(R.string.cc_title)).assertHasNoClickAction()
        entry(R.string.ft_title).assertHasClickAction()
        compose.onNodeWithText(text(R.string.fc_title)).assertHasNoClickAction()
        compose.onAllNodes(hasText(text(R.string.ca_disabled_fill_tubing_in_progress))).fetchSemanticsNodes().let { assertThat(it).hasSize(2) }
    }

    @Test
    fun `during the cannula fill only the cannula fill can be opened`() {
        loadStatus(LoadState.PRIME_CANNULA)
        setContent()

        compose.onNodeWithText(text(R.string.cc_title)).assertHasNoClickAction()
        compose.onNodeWithText(text(R.string.ft_title)).assertHasNoClickAction()
        entry(R.string.fc_title).assertHasClickAction()
        compose.onAllNodes(hasText(text(R.string.ca_disabled_fill_cannula_in_progress))).fetchSemanticsNodes().let { assertThat(it).hasSize(2) }
    }

    @Test
    fun `the menu follows a new load status from the pump`() {
        setContent()
        entry(R.string.cc_title).assertHasClickAction()

        loadStatus(LoadState.PRIME_TUBING)
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.cc_title)).assertHasNoClickAction()
    }

    // Opening an entry

    @Test
    fun `change cartridge clears the old change state, asks the pump and opens the screen`() {
        ds.enterChangeCartridgeState.value = EnterChangeCartridgeModeStateStreamResponse(2)
        ds.detectingCartridgeState.value = DetectingCartridgeStateStreamResponse(100)
        setContent()
        val before = pump.count(TimeSinceResetRequest::class.java)

        entry(R.string.cc_title).performClick()
        compose.waitForIdle()

        assertThat(navigated).containsExactly("change")
        assertThat(ds.enterChangeCartridgeState.value).isNull()
        assertThat(ds.detectingCartridgeState.value).isNull()
        assertThat(pump.count(TimeSinceResetRequest::class.java) - before).isEqualTo(1)
    }

    @Test
    fun `fill tubing clears the old fill state and opens the screen`() {
        ds.fillTubingState.value = FillTubingStateStreamResponse()
        ds.exitFillTubingState.value = ExitFillTubingModeStateStreamResponse(1)
        ds.inFillTubingMode.value = true
        setContent()

        entry(R.string.ft_title).performClick()
        compose.waitForIdle()

        assertThat(navigated).containsExactly("tubing")
        assertThat(ds.fillTubingState.value).isNull()
        assertThat(ds.exitFillTubingState.value).isNull()
        assertThat(ds.inFillTubingMode.value).isFalse()
    }

    @Test
    fun `fill cannula clears the old fill state and opens the screen`() {
        ds.fillCannulaState.value = FillCannulaStateStreamResponse(2)
        setContent()

        entry(R.string.fc_title).performClick()
        compose.waitForIdle()

        assertThat(navigated).containsExactly("cannula")
        assertThat(ds.fillCannulaState.value).isNull()
    }

    @Test
    fun `site reminder opens its screen`() {
        setContent()

        entry(R.string.sr_title).performClick()

        assertThat(navigated).containsExactly("reminder")
    }

    // Opening the menu

    @Test
    fun `the menu asks the pump for its load state when it opens`() {
        setContent()

        compose.waitUntil(5_000) { pump.count(InsulinStatusRequest::class.java) >= 1 }
        assertThat(pump.count(LoadStatusRequest::class.java)).isAtLeast(2)
        assertThat(pump.count(HomeScreenMirrorRequest::class.java)).isAtLeast(1)
    }

    @Test
    fun `a request to load the insulin data loads the model one time`() {
        val fiasp = ICfg("Fiasp", 5 * 3600_000L, 55 * 60_000L)
        val lyumjev = ICfg("Lyumjev", 5 * 3600_000L, 45 * 60_000L)
        whenever(models.insulinManager.insulins).thenReturn(arrayListOf(fiasp, lyumjev))
        runBlocking { whenever(models.persistenceLayer.getTherapyEventDataFromTime(any(), any())).thenReturn(emptyList()) }
        ds.requestInsulinLoadData.value = true
        setContent()

        compose.waitUntil(5_000) { models.model.availableInsulins.value.size == 2 }
        assertThat(ds.requestInsulinLoadData.value).isFalse()
    }

    @Test
    fun `without a request the model is not loaded`() {
        setContent()

        assertThat(models.model.availableInsulins.value).isEmpty()
    }

    // Leaving the menu

    @Test
    fun `back goes back when nothing was done`() {
        setContent()

        compose.onNodeWithContentDescription(text(R.string.common_back)).performClick()

        assertThat(navigated).containsExactly("back")
    }

    @Test
    fun `back after a cartridge change without a tubing fill warns first, and ok goes back`() {
        ds.completedCartridgeActions.value = setOf(CompletedCartridgeAction.CHANGE_CARTRIDGE)
        setContent()

        compose.onNodeWithContentDescription(text(R.string.common_back)).performClick()

        compose.onNodeWithText(text(R.string.ca_incomplete_load_warning_title)).assertIsDisplayed()
        assertThat(navigated).isEmpty()
        dialogButton(Rco.string.ok).performClick()
        assertThat(navigated).containsExactly("back")
    }

    @Test
    fun `cancel in the warning stays in the menu`() {
        ds.completedCartridgeActions.value = setOf(CompletedCartridgeAction.CHANGE_CARTRIDGE)
        setContent()

        compose.runOnIdle { backDispatcher.onBackPressed() }
        dialogButton(R.string.common_cancel).performClick()

        assertThat(navigated).isEmpty()
        compose.onNodeWithText(text(R.string.ca_incomplete_load_warning_title)).assertDoesNotExist()
    }

    @Test
    fun `back after the change and the tubing fill goes back without a warning`() {
        ds.completedCartridgeActions.value = setOf(CompletedCartridgeAction.CHANGE_CARTRIDGE, CompletedCartridgeAction.FILL_TUBING)
        setContent()

        compose.runOnIdle { backDispatcher.onBackPressed() }
        compose.waitForIdle()

        assertThat(navigated).containsExactly("back")
    }

    @Test
    fun `the done marks of this visit are cleared when the menu is closed for good`() {
        ds.completedCartridgeActions.value = setOf(CompletedCartridgeAction.CHANGE_CARTRIDGE)
        setContent()

        compose.runOnIdle { lifecycleOwner.registry.currentState = Lifecycle.State.DESTROYED }
        compose.waitForIdle()

        assertThat(ds.completedCartridgeActions.value).isEmpty()
    }
}
