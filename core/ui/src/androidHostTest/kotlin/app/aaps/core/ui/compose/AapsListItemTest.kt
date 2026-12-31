package app.aaps.core.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AapsListItemTest {

    @get:Rule
    val compose = createComposeRule()

    /** 48 dp for the touch area of the switch and 8 dp above and below. Material's own row makes it 56 dp. */
    @Test
    fun aSwitchKeepsItsFullTouchSize() {
        compose.setContent {
            MaterialTheme {
                AapsListItem(
                    headlineContent = { Text("Title") },
                    trailingContent = { Switch(checked = true, onCheckedChange = {}) },
                    modifier = Modifier.testTag("row")
                )
            }
        }

        compose.onNodeWithTag("row").assertHeightIsEqualTo(64.dp)
    }

    @Test
    fun theTitleStarts16DpAfterTheIcon() {
        var clicks = 0
        compose.setContent {
            MaterialTheme {
                AapsListItem(
                    headlineContent = { Text("Title", Modifier.testTag("title")) },
                    leadingContent = { Box(Modifier.size(24.dp)) },
                    modifier = Modifier.clickable { clicks++ }
                )
            }
        }

        compose.onNodeWithTag("title", useUnmergedTree = true).assertLeftPositionInRootIsEqualTo((16 + 24 + 16).dp)
        compose.onNodeWithText("Title").performClick()
        assertThat(clicks).isEqualTo(1)
    }
}
