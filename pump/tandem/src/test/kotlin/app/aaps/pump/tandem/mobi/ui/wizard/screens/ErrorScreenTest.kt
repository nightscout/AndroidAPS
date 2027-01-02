package app.aaps.pump.tandem.mobi.ui.wizard.screens

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.events.PairingError
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Compose UI test for [ErrorScreen], run on the JVM with Robolectric (no emulator).
 *
 * The test holds the error and the retry count in Compose states, so it can show each kind of error.
 * It records which of the three actions (edit PIN, retry, cancel and rescan) the user picked.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ErrorScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private var error by mutableStateOf<PairingError>(PairingError.UnknownError)
    private var retryCount by mutableIntStateOf(1)
    private val actions = mutableListOf<String>()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    private fun setContent() {
        compose.setContent {
            MaterialTheme {
                ErrorScreen(
                    error = error,
                    retryCount = retryCount,
                    onEditPIN = { actions.add("editPin") },
                    onRetry = { actions.add("retry") },
                    onCancelAndRescan = { actions.add("rescan") }
                )
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    @Test
    fun `each kind of error shows its own message`() {
        setContent()
        val messages = listOf(
            PairingError.IncorrectPIN to R.string.tandem_wizard_error_incorrect_pin,
            PairingError.ConnectionTimeout to R.string.tandem_wizard_error_timeout,
            PairingError.BluetoothError to R.string.tandem_wizard_error_bluetooth,
            PairingError.UnknownError to R.string.tandem_wizard_error_unknown
        )

        for ((value, textId) in messages) {
            error = value
            compose.waitForIdle()
            compose.onNodeWithText(text(textId)).assertIsDisplayed()
            compose.onNodeWithText(text(R.string.tandem_wizard_error_title)).assertIsDisplayed()
        }
    }

    @Test
    fun `a wrong PIN offers to edit the PIN`() {
        error = PairingError.IncorrectPIN
        setContent()

        compose.onNodeWithText(text(R.string.tandem_wizard_edit_pin)).performClick()

        assertThat(actions).containsExactly("editPin")
    }

    @Test
    fun `an error that is not a wrong PIN does not offer to edit the PIN`() {
        error = PairingError.ConnectionTimeout
        setContent()

        compose.onNodeWithText(text(R.string.tandem_wizard_edit_pin)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.tandem_wizard_retry)).assertIsDisplayed()
    }

    @Test
    fun `retry asks for a new pairing attempt`() {
        error = PairingError.BluetoothError
        setContent()

        compose.onNodeWithText(text(R.string.tandem_wizard_retry)).performClick()

        assertThat(actions).containsExactly("retry")
    }

    @Test
    fun `cancel and rescan goes back to the scan`() {
        setContent()

        compose.onNodeWithText(text(R.string.tandem_wizard_cancel_rescan)).performClick()

        assertThat(actions).containsExactly("rescan")
    }

    @Test
    fun `the attempt number is shown only after the first failed attempt`() {
        retryCount = 1
        setContent()
        compose.onNodeWithText(context.getString(R.string.tandem_wizard_retry_count, 1)).assertDoesNotExist()

        retryCount = 2
        compose.waitForIdle()

        compose.onNodeWithText(context.getString(R.string.tandem_wizard_retry_count, 2)).assertIsDisplayed()
    }
}
