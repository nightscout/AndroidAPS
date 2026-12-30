package app.aaps.core.ui.compose.preference

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.R
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.ui.compose.LocalProfileUtil
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.core.interfaces.configuration.Config as AppConfig
import app.aaps.core.ui.R as CoreUiR

/** Robolectric render tests for the remaining preference composables (adaptive variants + base widgets). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class MorePreferenceComponentsTest {

    @get:Rule
    val compose = createComposeRule()

    private val prefs: Preferences = mock()
    private val config: AppConfig = mock()
    private val profileUtil: ProfileUtil = mock()

    private fun render(block: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(
            LocalPreferences provides prefs,
            LocalConfig provides config,
            LocalProfileUtil provides profileUtil
        ) {
            PreviewTheme { block() }
        }
    }

    @Test
    fun adaptiveUnitDoubleItemRenders() {
        render { AdaptiveUnitDoublePreferenceItem(unitKey = UnitDoubleKey.OverviewLowMark) }
        compose.onRoot().assertIsDisplayed()
    }

    @Test
    fun adaptiveMasterPasswordItemRenders() {
        render {
            AdaptiveMasterPasswordPreferenceItem(
                checkPassword = { _, _ -> true },
                hashPassword = { it },
                onShowMessage = {}
            )
        }
        compose.onRoot().assertIsDisplayed()
    }

    /** A message at the bottom of the screen can be behind the keyboard, so the reason is in the dialog. */
    @Test
    fun aWrongMasterPasswordIsToldInTheDialog() {
        val context = RuntimeEnvironment.getApplication()
        val wrongPassword = context.getString(R.string.wrongpassword)
        val messages = mutableListOf<String>()
        whenever(prefs.get(StringKey.ProtectionMasterPassword)).thenReturn("right")
        render {
            // PreviewTheme has preferences of its own, without a password.
            CompositionLocalProvider(LocalPreferences provides prefs) {
                AdaptiveMasterPasswordPreferenceItem(
                    checkPassword = { entered, stored -> entered == stored },
                    hashPassword = { it },
                    onShowMessage = { messages += it }
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.password_set)).performClick()
        compose.onNodeWithText(wrongPassword).assertDoesNotExist()

        compose.onNode(hasSetTextAction()).performTextInput("wrong")
        compose.onNodeWithText(context.getString(R.string.ok)).performClick()

        compose.onNodeWithText(wrongPassword).assertIsDisplayed()
        assertThat(messages).isEmpty()

        // Opened again, it starts without the old reason.
        compose.onNodeWithText(context.getString(R.string.cancel)).performClick()
        compose.onNodeWithText(context.getString(R.string.password_set)).performClick()
        compose.onNodeWithText(wrongPassword).assertDoesNotExist()
    }

    @Test
    fun adaptiveStringListItemRenders() {
        render {
            AdaptiveStringListPreferenceItem(
                stringKey = StringKey.GeneralInstanceName,
                entries = mapOf("a" to "Alpha", "b" to "Beta")
            )
        }
        compose.onRoot().assertIsDisplayed()
    }

    @Test
    fun inlineStringItemRenders() {
        render { InlineStringPreferenceItem(stringKey = StringKey.GeneralInstanceName) }
        compose.onRoot().assertIsDisplayed()
    }

    @Test
    fun inlineStringListItemRenders() {
        render {
            InlineStringListPreferenceItem(
                stringKey = StringKey.GeneralInstanceName,
                entries = mapOf("a" to "Alpha", "b" to "Beta")
            )
        }
        compose.onRoot().assertIsDisplayed()
    }

    @Test
    fun sliderWithButtonsRenders() {
        render {
            PreferenceSliderWithButtons(
                value = 1.0,
                onValueChange = {},
                valueRange = 0.0..10.0
            )
        }
        compose.onRoot().assertIsDisplayed()
    }

    /**
     * The preference slider saves on release only. A touch drag cannot be driven here (under
     * Robolectric the Material3 Slider gets no touch events at all), so this uses the accessibility
     * SetProgress action. It runs the same code a drag runs when the finger is lifted:
     * onValueChange, then onValueChangeFinished.
     */
    @Test
    fun sliderSavesTheReleasedValueOnce() {
        val calls = mutableListOf<Double>()
        render {
            var value by remember { mutableStateOf(1.0) }
            PreferenceSliderWithButtons(
                value = value,
                onValueChange = { calls.add(it); value = it },
                valueRange = 0.0..10.0
            )
        }

        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            .performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(0.5f) }
        compose.waitForIdle()

        assertThat(calls).containsExactly(5.0)
    }

    /**
     * The slider runs on a 0..1 position, so on its own a screen reader read "30 percent" - where the
     * thumb sits - with no name. It must say the setting's name and the real value.
     */
    @Test
    fun sliderSpeaksItsNameAndTheRealValue() {
        render {
            PreferenceSliderWithButtons(
                value = 3.0,
                onValueChange = {},
                valueRange = 0.0..10.0,
                showValue = true,
                dialogLabel = "Max bolus"
            )
        }

        val slider = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        slider.assert(hasContentDescription("Max bolus"))
        slider.assert(
            SemanticsMatcher("speaks the value, not the position") {
                val state = it.config.getOrNull(SemanticsProperties.StateDescription)
                state != null && state.startsWith("3") && !state.contains("%")
            }
        )
    }

    @Test
    fun clickableCategoryHeaderRendersTitle() {
        render {
            ClickablePreferenceCategoryHeader(
                title = TextRef.AndroidRes(CoreUiR.string.treatments),
                expanded = false,
                onToggle = {}
            )
        }
        compose.onRoot().assertIsDisplayed()
    }

    @Test
    fun syncBadgeRendersWhenVisible() {
        render { SyncBadge(visible = true) }
        compose.onRoot().assertIsDisplayed()
    }

    @Test
    fun basicPreferenceRendersAndFiresClick() {
        var clicked = false
        render {
            BasicPreference(
                textContainer = { Text("BasicPref") },
                onClick = { clicked = true }
            )
        }
        compose.onNodeWithText("BasicPref").assertIsDisplayed()
        compose.onNodeWithText("BasicPref").performClick()
        assertThat(clicked).isTrue()
    }

    @Test
    fun collapsibleCardShowsContentWhenExpanded() {
        render {
            CollapsibleCardSectionContent(
                title = TextRef.AndroidRes(CoreUiR.string.treatments),
                expanded = true,
                onToggle = {},
                content = { Text("cardbody") }
            )
        }
        compose.onNodeWithText("cardbody").assertIsDisplayed()
    }
}
