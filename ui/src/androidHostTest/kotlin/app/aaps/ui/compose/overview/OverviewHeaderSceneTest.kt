package app.aaps.ui.compose.overview

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.overview.SmbState
import app.aaps.core.ui.compose.navigation.NavigationRequest
import app.aaps.ui.compose.main.TempTargetChipState
import app.aaps.ui.compose.overview.chips.CobUiState
import app.aaps.ui.compose.overview.chips.IobUiState
import app.aaps.ui.compose.overview.chips.SensitivityUiState
import app.aaps.ui.compose.testing.AapsScreenFixture
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * While a scene runs it owns the temp target and the profile: their chips open the scenes sheet, where the scene is
 * changed, instead of the screens whose changes the scene would refuse. A hypo temp target is the one change a scene
 * does not lock, so its chip still opens the temp targets, where it is ended.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class OverviewHeaderSceneTest {

    @get:Rule
    val compose = createComposeRule()

    private val screen = AapsScreenFixture()
    private val navigated = mutableListOf<NavigationRequest>()
    private var scenesOpened = 0

    private fun setHeader(sceneRunning: Boolean, reason: TT.Reason = TT.Reason.ACTIVITY) {
        compose.setContent {
            screen.Content {
                OverviewHeader(
                    layout = HeaderLayout.UNDER_BG,
                    runningMode = RM.Mode.CLOSED_LOOP,
                    runningModeText = "Closed Loop",
                    runningModeRemaining = "",
                    runningModeSceneManaged = false,
                    smbState = SmbState.ON,
                    profileName = "doma",
                    isProfileModified = false,
                    profileProgress = 0f,
                    sceneRunning = sceneRunning,
                    onOpenScenes = { scenesOpened++ },
                    tempTargetText = "7.5",
                    tempTargetState = TempTargetChipState.Active,
                    tempTargetProgress = 0f,
                    tempTargetReason = reason,
                    iobUiState = IobUiState(),
                    cobUiState = CobUiState(),
                    sensitivityUiState = SensitivityUiState(),
                    onNavigate = { navigated += it },
                    onTbrChipClick = {},
                    onIobChipClick = {},
                    commandsAllowed = true,
                    bg = {}
                )
            }
        }
    }

    @Test
    fun withoutASceneTheChipsOpenTheirScreens() {
        setHeader(sceneRunning = false)

        compose.onNodeWithText("7.5", substring = true).performClick()
        compose.onNodeWithText("doma").performClick()

        assertThat(scenesOpened).isEqualTo(0)
        assertThat(navigated).containsExactly(
            NavigationRequest.Element(ElementType.TEMP_TARGET_MANAGEMENT),
            NavigationRequest.Element(ElementType.PROFILE_MANAGEMENT)
        ).inOrder()
    }

    @Test
    fun whileASceneRunsTheChipsOpenTheScenesSheet() {
        setHeader(sceneRunning = true)

        compose.onNodeWithText("7.5", substring = true).performClick()
        compose.onNodeWithText("doma").performClick()

        assertThat(scenesOpened).isEqualTo(2)
        assertThat(navigated).isEmpty()
    }

    @Test
    fun aHypoTargetStillOpensTheTempTargets() {
        setHeader(sceneRunning = true, reason = TT.Reason.HYPOGLYCEMIA)

        compose.onNodeWithText("7.5", substring = true).performClick()

        assertThat(scenesOpened).isEqualTo(0)
        assertThat(navigated).containsExactly(NavigationRequest.Element(ElementType.TEMP_TARGET_MANAGEMENT))
    }
}
