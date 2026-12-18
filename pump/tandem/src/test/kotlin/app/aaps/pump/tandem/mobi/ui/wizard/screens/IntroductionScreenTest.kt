package app.aaps.pump.tandem.mobi.ui.wizard.screens

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.pump.tandem.R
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
 * Compose UI test for [IntroductionScreen], run on the JVM with Robolectric (no emulator).
 *
 * The screen gets all its data as parameters. The test holds `isRePairing` in a Compose state, so it can
 * change it while the screen is shown, and counts the calls of the begin callback.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class IntroductionScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private var isRePairing by mutableStateOf(false)
    private var beginCount = 0

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    private fun setContent() {
        compose.setContent {
            MaterialTheme {
                IntroductionScreen(isRePairing = isRePairing, onBeginPairing = { beginCount++ })
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int): String = context.getString(id)

    @Test
    fun `a first pairing shows the introduction title and not the re-pairing title`() {
        setContent()

        compose.onNodeWithText(text(R.string.tandem_wizard_intro_title)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.tandem_wizard_repair_title)).assertDoesNotExist()
    }

    @Test
    fun `a re-pairing shows the re-pairing title`() {
        isRePairing = true
        setContent()

        compose.onNodeWithText(text(R.string.tandem_wizard_repair_title)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.tandem_wizard_intro_title)).assertDoesNotExist()
    }

    @Test
    fun `the title changes when the re-pairing flag changes`() {
        setContent()

        isRePairing = true
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.tandem_wizard_repair_title)).assertIsDisplayed()
    }

    @Test
    fun `the begin button starts the pairing one time`() {
        setContent()

        compose.onNodeWithText(text(R.string.tandem_wizard_begin_pairing)).performClick()

        assertThat(beginCount).isEqualTo(1)
    }
}
