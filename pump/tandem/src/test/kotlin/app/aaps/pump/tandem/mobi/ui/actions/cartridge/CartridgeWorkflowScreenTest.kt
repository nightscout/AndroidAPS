package app.aaps.pump.tandem.mobi.ui.actions.cartridge

import android.content.Context
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.tandem.R
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Compose UI test for [CartridgeWorkflowScreen], the frame that the three cartridge screens share, and
 * for [PrimaryActionButton] and [SecondaryActionButton]. Run on the JVM with Robolectric (no emulator).
 *
 * The test fills the body and action slots with simple texts and buttons and gives the notifications
 * as a list. The view model is a [RecordingCartridgeModel], so a test can say whether the "no
 * notifications" line is hidden.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class CartridgeWorkflowScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var rh: ResourceHelper

    private val pump = FakePumpLink()
    private var backCount = 0
    private var actionCount = 0
    private val steps: MutableList<Int> = mutableListOf()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        rh = realStringsResourceHelper(context)
    }

    private fun setContent(
        showHeader: Boolean = true,
        showBack: Boolean = true,
        notifications: List<Any> = emptyList(),
        model: RecordingCartridgeModel = RecordingCartridgeModel(),
        loading: Boolean = false,
        startStep: Int = 1
    ) {
        compose.setContent {
            var step by mutableIntStateOf(startStep)
            MaterialTheme {
                CartridgeWorkflowScreen(
                    title = TITLE,
                    innerPadding = PaddingValues(),
                    refreshing = false,
                    onRefresh = {},
                    onBack = { backCount++ },
                    resourceHelper = rh,
                    notifications = notifications,
                    sendPumpCommands = pump.send,
                    refreshScope = rememberCoroutineScope(),
                    showHeader = showHeader,
                    currentStep = step,
                    showBack = showBack,
                    body = { Text(BODY) },
                    actions = {
                        PrimaryActionButton(text = NEXT, onClick = { actionCount++; step++ }, loading = loading)
                        SecondaryActionButton(text = OTHER, onClick = { actionCount++ }, enabled = false)
                    },
                    onStepChanged = { steps.add(it) },
                    coreCartridgeActionsModel = model
                )
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    @Test
    fun `the frame shows the title, the body and the actions`() {
        setContent()

        compose.onNodeWithText(TITLE).assertIsDisplayed()
        compose.onNodeWithText(BODY).assertIsDisplayed()
        compose.onNode(hasText(NEXT) and hasClickAction()).assertIsEnabled()
        compose.onNode(hasText(OTHER) and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun `the back button of the header calls back`() {
        setContent()

        compose.onNodeWithContentDescription(text(R.string.common_back)).performClick()

        assertThat(backCount).isEqualTo(1)
    }

    @Test
    fun `without back the header has no back button`() {
        setContent(showBack = false)

        compose.onNodeWithText(TITLE).assertIsDisplayed()
        compose.onNodeWithContentDescription(text(R.string.common_back)).assertDoesNotExist()
    }

    @Test
    fun `without the header there is no title and no back button`() {
        setContent(showHeader = false)

        compose.onNodeWithText(TITLE).assertDoesNotExist()
        compose.onNodeWithContentDescription(text(R.string.common_back)).assertDoesNotExist()
        compose.onNodeWithText(BODY).assertIsDisplayed()
    }

    @Test
    fun `the step is reported when the screen opens and each time it changes`() {
        setContent(startStep = 2)

        compose.onNode(hasText(NEXT) and hasClickAction()).performClick()
        compose.waitForIdle()
        compose.onNode(hasText(NEXT) and hasClickAction()).performClick()
        compose.waitForIdle()

        assertThat(steps).containsExactly(2, 3, 4).inOrder()
    }

    @Test
    fun `with no notifications the frame says so`() {
        setContent()

        compose.onNodeWithText(text(R.string.ca_notifications_none)).assertIsDisplayed()
    }

    @Test
    fun `the no notifications line is hidden when the model hides it`() {
        setContent(model = RecordingCartridgeModel(notificationHidden = true))

        compose.onNodeWithText(text(R.string.ca_notifications_none)).assertDoesNotExist()
    }

    @Test
    fun `an active alarm opens the blocking dialog in place of the no notifications line`() {
        setContent(notifications = listOf(AlarmResponseType.OCCLUSION_ALARM))

        compose.onNodeWithText(text(R.string.ca_dismiss_notifications_title)).assertIsDisplayed()
        compose.onNodeWithText(AlarmResponseType.OCCLUSION_ALARM.name).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ca_notifications_none)).assertDoesNotExist()
    }

    @Test
    fun `a loading button shows no text and cannot be pressed`() {
        setContent(loading = true)

        compose.onNodeWithText(NEXT).assertDoesNotExist()
        assertThat(actionCount).isEqualTo(0)
    }

    private companion object {

        const val TITLE = "Workflow title"
        const val BODY = "Workflow body"
        const val NEXT = "Next"
        const val OTHER = "Other"
    }
}
