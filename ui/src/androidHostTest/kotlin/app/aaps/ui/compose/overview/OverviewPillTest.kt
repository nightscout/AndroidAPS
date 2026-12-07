package app.aaps.ui.compose.overview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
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
 * The pill at the top of the overview, see [OverviewPill]: the running mode - the loop icon with SMB in
 * closed loop, else its name and time left - and the profile.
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
        remaining: String = "",
        smbState: SmbState = SmbState.OFF,
        modeEnabled: Boolean = true,
        onModeClick: () -> Unit = {},
        onProfileClick: () -> Unit = {}
    ) {
        compose.setContent {
            screen.Content {
                OverviewPill(
                    runningMode = mode,
                    runningModeText = modeText,
                    runningModeRemaining = remaining,
                    runningModeSceneManaged = false,
                    smbState = smbState,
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

    /** What the closed-loop icon says, in order. */
    private fun loopIconDescription(): List<String> =
        compose.onNode(hasClickAction() and hasContentDescription("Closed Loop")).fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    @Test
    fun theNormalModeIsNotNamedInThePill() {
        setPill(RM.Mode.CLOSED_LOOP, "Closed Loop")
        compose.onNodeWithText("Closed Loop").assertDoesNotExist()
        compose.onNodeWithText("doma").assertExists()
    }

    /** The loop icon every user knows says what the arrow at BG is, and opens the running mode as the arrow does. */
    @Test
    fun theNormalModeIsTheLoopIconThatOpensTheRunningMode() {
        var modeClicked = false
        var profileClicked = false
        setPill(RM.Mode.CLOSED_LOOP, "Closed Loop", onModeClick = { modeClicked = true }, onProfileClick = { profileClicked = true })
        compose.onNode(hasClickAction() and hasContentDescription("Closed Loop")).performClick()
        assertThat(modeClicked).isTrue()
        assertThat(profileClicked).isFalse()
    }

    @Test
    fun smbIsSaidWithTheLoopIconInItsThreeStates() {
        var smb by mutableStateOf(SmbState.ON)
        compose.setContent {
            screen.Content {
                OverviewPill(
                    runningMode = RM.Mode.CLOSED_LOOP, runningModeText = "Closed Loop", runningModeRemaining = "", runningModeSceneManaged = false,
                    smbState = smb, runningModeEnabled = true, onRunningModeClick = {}, profileName = "doma", isProfileModified = false,
                    profileProgress = 0f, profileSceneManaged = false, isNoProfile = false, onProfileClick = {}
                )
            }
        }
        assertThat(loopIconDescription()).containsExactly("Closed Loop", "SMB").inOrder()
        smb = SmbState.BLOCKED
        compose.waitForIdle()
        assertThat(loopIconDescription()).containsExactly("Closed Loop", "SMB not allowed now").inOrder()
        smb = SmbState.OFF
        compose.waitForIdle()
        assertThat(loopIconDescription()).containsExactly("Closed Loop")
    }

    /** A node with no size is left out of what a phone's screen reader gets: the triangle is as large as it is drawn. */
    @Test
    fun theSmbTriangleIsANodeAScreenReaderGets() {
        setPill(RM.Mode.CLOSED_LOOP, "Closed Loop", smbState = SmbState.BLOCKED)
        compose.onNodeWithContentDescription("SMB not allowed now", useUnmergedTree = true).assertIsDisplayed()
    }

    /** SMB runs only in closed loop: another mode does not show it, its name says enough. */
    @Test
    fun anotherModeShowsNoSmb() {
        setPill(RM.Mode.OPEN_LOOP, "Open Loop", smbState = SmbState.BLOCKED)
        compose.onNodeWithContentDescription("SMB", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun theTimeLeftFollowsTheModeNameAndIsReadWithIt() {
        setPill(RM.Mode.SUSPENDED_BY_USER, "Suspended", remaining = "25 min")
        compose.onNode(hasClickAction() and hasText("Suspended") and hasText("25 min")).assertExists()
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
