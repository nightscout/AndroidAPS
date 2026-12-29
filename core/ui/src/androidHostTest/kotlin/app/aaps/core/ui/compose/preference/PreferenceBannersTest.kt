package app.aaps.core.ui.compose.preference

import android.content.Context
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.PreferenceItem
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.ui.compose.LocalPreferences
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.core.interfaces.configuration.Config as AppConfig
import app.aaps.core.ui.R as CoreUiR

/**
 * The Simple mode banner at the top of a settings list, issue #5745. It replaced the crossed gear,
 * which looked like "settings blocked" and told TalkBack nothing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PreferenceBannersTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val bannerText = context.getString(CoreUiR.string.simple_mode_banner, context.getString(CoreUiR.string.configbuilder_general))
    private val prefs: Preferences = mock()
    private val config: AppConfig = mock()

    private val hidesSomething = PreferenceSubScreenDef(
        key = "overview", title = TextRef.Literal("Overview"), items = listOf(BooleanKey.OverviewShowWizardButton)
    )
    private val hidesNothing = PreferenceSubScreenDef(
        key = "units", title = TextRef.Literal("Units"), items = listOf(StringKey.GeneralUnits)
    )

    private fun show(
        simpleMode: Boolean,
        screens: List<PreferenceItem>,
        hidesScreens: Boolean = false,
        onOpenSimpleMode: (() -> Unit)? = null
    ) {
        whenever(prefs.get(BooleanKey.GeneralSimpleMode)).thenReturn(simpleMode)
        compose.setContent {
            // Not PreviewTheme: it provides its own preferences, with Simple mode off.
            CompositionLocalProvider(LocalPreferences provides prefs, LocalConfig provides config) {
                MaterialTheme {
                    ProvidePreferenceTheme {
                        LazyColumn { addPreferenceBanners(screens, onOpenSimpleMode, hidesScreens) }
                    }
                }
            }
        }
    }

    @Test
    fun `the banner shows when Simple mode hides a setting in the list`() {
        show(simpleMode = true, screens = listOf(hidesSomething))
        compose.onNodeWithText(bannerText).assertExists()
    }

    @Test
    fun `no banner when Simple mode hides nothing in the list`() {
        show(simpleMode = true, screens = listOf(hidesNothing))
        compose.onNodeWithText(bannerText).assertDoesNotExist()
    }

    @Test
    fun `no banner when Simple mode is off`() {
        show(simpleMode = false, screens = listOf(hidesSomething))
        compose.onNodeWithText(bannerText).assertDoesNotExist()
    }

    @Test
    fun `a whole hidden screen shows the banner too`() {
        show(simpleMode = true, screens = listOf(hidesNothing), hidesScreens = true)
        compose.onNodeWithText(bannerText).assertExists()
    }

    @Test
    fun `a tap on the banner opens the switch`() {
        var opened = 0
        show(simpleMode = true, screens = listOf(hidesSomething), onOpenSimpleMode = { opened++ })

        compose.onNodeWithText(bannerText).assertHasClickAction().performClick()

        assertThat(opened).isEqualTo(1)
    }

    @Test
    fun `on the screen with the switch the banner has no link`() {
        show(simpleMode = true, screens = listOf(hidesSomething), onOpenSimpleMode = null)
        compose.onNodeWithText(bannerText).assertHasNoClickAction()
    }
}
