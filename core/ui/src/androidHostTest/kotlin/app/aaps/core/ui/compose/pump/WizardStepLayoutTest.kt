package app.aaps.core.ui.compose.pump

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Where [WizardStepLayout] puts the content of a step. The content was only as wide as its longest
 * text, so the waiting circle under a short text was left of the middle of the screen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class WizardStepLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun circleIsInTheMiddle(scrollable: Boolean) {
        compose.setContent {
            MaterialTheme {
                WizardStepLayout(scrollable = scrollable) {
                    Text("Wait")
                    Box(
                        Modifier
                            .size(64.dp)
                            .align(Alignment.CenterHorizontally)
                            .testTag("circle")
                    )
                }
            }
        }

        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        val circle = compose.onNodeWithTag("circle").getUnclippedBoundsInRoot()
        val offMiddle = (circle.left + circle.right) / 2 - (screen.left + screen.right) / 2
        assertThat(offMiddle.value).isWithin(1f).of(0f)
    }

    @Test
    fun centeredContentUnderAShortTextIsInTheMiddle() = circleIsInTheMiddle(scrollable = true)

    @Test
    fun centeredContentIsInTheMiddleWithoutScrolling() = circleIsInTheMiddle(scrollable = false)
}
