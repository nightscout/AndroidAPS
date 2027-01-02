package app.aaps.pump.tandem.mobi.ui.actions

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.tandem.common.defs.PumpRunningState
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.comm.ui.ResumePumpingResult
import app.aaps.pump.tandem.common.comm.ui.TandemUIDataStore
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.common.driver.LocalTandemDataStore
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.control.ResumePumpingRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SuspendPumpingRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlarmStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlertStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Collections
import app.aaps.core.ui.R as Rco

/**
 * Compose UI test for [StartStopInsulinScreen], run on the JVM with Robolectric (no emulator).
 *
 * The screen reads the pump state from [LocalTandemDataStore]. Each test gives it its own
 * [TandemUIDataStore], so no state goes from one test to the next. The commands the screen sends are
 * recorded by a fake `sendPumpCommands`, which can also act as the pump (for example: it sets the
 * state to Suspended when the stop is sent).
 *
 * Texts come from the string resources, as the screen gets them through [ResourceHelper].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class StartStopInsulinScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private val rh: ResourceHelper = mock()
    private val aapsLogger: AAPSLogger = AAPSLoggerTest()

    private lateinit var ds: TandemUIDataStore

    /** Every command list the screen sent, in order. The screen sends from more than one thread. */
    private val sent: MutableList<Message> = Collections.synchronizedList(mutableListOf())

    /** What the fake pump link answers: true = the command was sent. */
    private var sendResult = true

    /** Runs for each sent list, so a test can act as the pump. */
    private var onSend: (List<Message>) -> Unit = {}

    private var backCount = 0
    private val refreshed: MutableList<RefreshData> = Collections.synchronizedList(mutableListOf())

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        whenever(rh.gs(any<Int>())).thenAnswer { context.getString(it.arguments[0] as Int) }
        ds = TandemUIDataStore()
    }

    private fun setContent() {
        compose.setContent {
            CompositionLocalProvider(LocalTandemDataStore provides ds) {
                MaterialTheme {
                    StartStopInsulinScreen(
                        sendPumpCommands = { messages ->
                            sent.addAll(messages)
                            onSend(messages)
                            sendResult
                        },
                        resourceHelper = rh,
                        aapsLogger = aapsLogger,
                        navigateBack = { backCount++ },
                        refreshMainAppData = { refreshed.add(it) }
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    private fun sentOf(type: Class<out Message>): Int = synchronized(sent) { sent.count { type.isInstance(it) } }

    private fun button(id: Int) = compose.onNode(hasText(text(id)) and hasClickAction())

    // States

    @Test
    fun `a running pump with no temp basal can be stopped`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        setContent()

        compose.onNodeWithText(text(R.string.ca_stop_start_insulin)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ca_suspend_all_insulin_deliveries)).assertIsDisplayed()
        button(R.string.ca_stop_insulin_small).assertIsEnabled()
    }

    @Test
    fun `a running pump with a temp basal cannot be stopped`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        ds.tempRateActive.value = true
        setContent()

        compose.onNodeWithText(text(R.string.ca_before_stopping_stop_tbr)).assertIsDisplayed()
        button(R.string.ca_stop_insulin_small).assertIsNotEnabled()
    }

    @Test
    fun `a stopped pump can be started`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()

        compose.onNodeWithText(text(R.string.ca_resume_all_insulin_deliveries)).assertIsDisplayed()
        button(R.string.ca_resume_insulin).assertIsEnabled()
    }

    @Test
    fun `an unknown pump state shows no button`() {
        setContent()

        compose.onNodeWithText(text(R.string.ca_stop_resume_insulin_deliveries)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ca_stop_insulin_small)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.ca_resume_insulin)).assertDoesNotExist()
    }

    @Test
    fun `the screen asks the pump for its state and its alerts when it opens`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        setContent()

        compose.waitUntil(5_000) { sentOf(HomeScreenMirrorRequest::class.java) >= 1 }
        assertThat(sentOf(AlertStatusRequest::class.java)).isAtLeast(1)
        assertThat(sentOf(AlarmStatusRequest::class.java)).isAtLeast(1)
    }

    @Test
    fun `the back button goes back`() {
        setContent()

        compose.onNodeWithContentDescription(text(R.string.common_back)).performClick()

        assertThat(backCount).isEqualTo(1)
    }

    // Stop

    @Test
    fun `a stop that the pump carries out goes back and refreshes AAPS`() {
        ds.pumpRunningState.value = PumpRunningState.Running
        onSend = { messages ->
            if (messages.any { it is SuspendPumpingRequest }) ds.pumpRunningState.value = PumpRunningState.Suspended
        }
        setContent()

        button(R.string.ca_stop_insulin_small).performClick()

        compose.waitUntil(10_000) { backCount == 1 }
        assertThat(sentOf(SuspendPumpingRequest::class.java)).isEqualTo(1)
        compose.waitUntil(5_000) { refreshed.contains(RefreshData.PUMP_STATE_CHANGED) }
    }

    // Resume

    @Test
    fun `a resume that cannot be sent shows the not sent message, and OK closes it`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        sendResult = false
        setContent()

        button(R.string.ca_resume_insulin).performClick()

        compose.onNodeWithText(text(R.string.ca_resume_failed_title)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ca_resume_failed_not_sent)).assertIsDisplayed()
        assertThat(backCount).isEqualTo(0)

        compose.onNodeWithText(text(Rco.string.ok)).performClick()
        compose.onNodeWithText(text(R.string.ca_resume_failed_title)).assertDoesNotExist()
    }

    @Test
    fun `a resume that the pump refuses shows the refused message`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        onSend = { messages ->
            if (messages.any { it is ResumePumpingRequest }) ds.resumePumpingResult.postValue(ResumePumpingResult(isOk = false, status = 1))
        }
        setContent()

        button(R.string.ca_resume_insulin).performClick()

        compose.waitUntil(10_000) { compose.onAllNodes(hasText(text(R.string.ca_resume_failed_refused))).fetchSemanticsNodes().isNotEmpty() }
        assertThat(backCount).isEqualTo(0)
        assertThat(refreshed).contains(RefreshData.PUMP_STATE_CHANGED)
    }

    @Test
    fun `a resume that the pump carries out goes back`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        onSend = { messages ->
            if (messages.any { it is ResumePumpingRequest }) ds.pumpRunningState.value = PumpRunningState.Running
        }
        setContent()

        button(R.string.ca_resume_insulin).performClick()

        compose.waitUntil(10_000) { backCount == 1 }
        compose.onNodeWithText(text(R.string.ca_resume_failed_title)).assertDoesNotExist()
    }

    @Test
    fun `a resume with no answer asks the pump again and then shows the no answer message`() {
        ds.pumpRunningState.value = PumpRunningState.Suspended
        setContent()
        val readsBefore = sentOf(HomeScreenMirrorRequest::class.java)

        button(R.string.ca_resume_insulin).performClick()

        compose.waitUntil(15_000) { compose.onAllNodes(hasText(text(R.string.ca_resume_failed_no_answer))).fetchSemanticsNodes().isNotEmpty() }
        assertThat(sentOf(HomeScreenMirrorRequest::class.java) - readsBefore).isAtLeast(5)
        assertThat(backCount).isEqualTo(0)
    }
}
