package app.aaps.ui.compose.overview

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.data.model.RM
import app.aaps.ui.compose.testing.AapsScreenFixture
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The pill at the top of the overview, see [OverviewPill]: the profile, and the running mode in words
 * only when it is not the normal one.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class OverviewPillTest {

    @get:Rule
    val compose = createComposeRule()

    private val screen = AapsScreenFixture()

    private fun setPill(
        mode: RM.Mode?,
        modeText: String,
        modeEnabled: Boolean = true,
        onModeClick: () -> Unit = {},
        onProfileClick: () -> Unit = {}
    ) {
        compose.setContent {
            screen.Content {
                OverviewPill(
                    runningMode = mode,
                    runningModeText = modeText,
                    runningModeEnabled = modeEnabled,
                    onRunningModeClick = onModeClick,
                    profileName = "doma",
                    isProfileModified = false,
                    profileProgress = 0f,
                    profileSceneManaged = false,
                    isNoProfile = false,
                    onProfileClick = onProfileClick
                )
            }
        }
    }

    @Test
    fun theNormalModeIsNotInThePill() {
        setPill(RM.Mode.CLOSED_LOOP, "Closed Loop")
        compose.onNodeWithText("Closed Loop").assertDoesNotExist()
        compose.onNodeWithText("doma").assertExists()
    }

    @Test
    fun anotherModeIsNamedAndOpensTheRunningMode() {
        var modeClicked = false
        var profileClicked = false
        setPill(RM.Mode.OPEN_LOOP, "Open Loop", onModeClick = { modeClicked = true }, onProfileClick = { profileClicked = true })
        compose.onNodeWithText("Open Loop").performClick()
        assertThat(modeClicked).isTrue()
        assertThat(profileClicked).isFalse()
    }

    @Test
    fun theProfileOpensTheProfileAndIsReadAsAProfile() {
        var profileClicked = false
        setPill(RM.Mode.CLOSED_LOOP, "Closed Loop", onProfileClick = { profileClicked = true })
        compose.onNode(hasText("doma") and hasContentDescription("Profile", substring = true, ignoreCase = true)).performClick()
        assertThat(profileClicked).isTrue()
    }

    @Test
    fun anUnknownModeShowsAQuestionMarkReadAsUnknown() {
        setPill(null, "Unknown")
        compose.onNodeWithText("?", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Unknown").assertExists()
    }

    @Test
    fun whereTheModeMayNotBeChangedItsNameIsNotATapTarget() {
        var modeClicked = false
        setPill(RM.Mode.SUSPENDED_BY_USER, "Suspended", modeEnabled = false, onModeClick = { modeClicked = true })
        compose.onNodeWithText("Suspended").assertIsNotEnabled()
        compose.onNodeWithText("Suspended").performClick()
        assertThat(modeClicked).isFalse()
    }
}
