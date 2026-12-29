package app.aaps.plugins.sync.nsclientV3.clientcontrol.compose

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.core.ui.CoreUiStringIds
import app.aaps.plugins.sync.SyncStringIds
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the pairing screen offers after an error. Only a QR code repairs a token, so only then it offers the scanner. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h480dp")
class PairWithMasterErrorContentTest {

    @get:Rule
    val compose = createComposeRule()

    private var scans = 0
    private var retries = 0
    private var cancels = 0

    @Before
    fun setUp() {
        TextRefIdRegistry.register("sync") { name -> SyncStringIds.idOf(name) }
        TextRefIdRegistry.register("coreUi") { name -> CoreUiStringIds.idOf(name) }
    }

    private fun sync(name: String): String = RuntimeEnvironment.getApplication().getString(SyncStringIds.idOf(name)!!)

    private fun setContent(reason: PairWithMasterViewModel.ErrorReason, withScanner: Boolean = true, fontScale: Float = 1f) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MaterialTheme {
                    ErrorContent(reason = reason, onScanQr = if (withScanner) ({ scans++ }) else null, onRetry = { retries++ }, onCancel = { cancels++ })
                }
            }
        }
    }

    /** On a small screen with a large font the text is longer than the screen: every button must still be in reach. */
    @Test
    fun aTokenThatCannotBeUsedOffersTheScanner() {
        setContent(PairWithMasterViewModel.ErrorReason.TokenNotUsable, fontScale = 2f)

        compose.onNodeWithText(sync("pair_with_master_error_token")).assertExists()
        compose.onNodeWithText(sync("client_setup_scan_button")).performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText(sync("pair_with_master_retry")).performScrollTo().assertIsDisplayed().performClick()
        assertThat(scans).isEqualTo(1)
        assertThat(retries).isEqualTo(1)
    }

    @Test
    fun withoutACameraThereIsNoScannerButton() {
        setContent(PairWithMasterViewModel.ErrorReason.TokenNotUsable, withScanner = false)

        compose.onNodeWithText(sync("pair_with_master_error_token")).assertIsDisplayed()
        compose.onNodeWithText(sync("client_setup_scan_button")).assertDoesNotExist()
        compose.onNodeWithText(sync("pair_with_master_retry")).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun anotherErrorDoesNotOfferTheScanner() {
        setContent(PairWithMasterViewModel.ErrorReason.NetworkUnavailable)

        compose.onNodeWithText(sync("pair_with_master_error_network")).assertIsDisplayed()
        compose.onNodeWithText(sync("client_setup_scan_button")).assertDoesNotExist()
        compose.onNodeWithText(sync("pair_with_master_retry")).assertIsDisplayed()
    }
}
