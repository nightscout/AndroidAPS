package app.aaps.ui.search

import android.content.Context
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import app.aaps.core.ui.R as CoreUiR

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class M3SearchBarTest {

    @get:Rule
    val compose = createComposeRule()

    private val field = TextFieldState()
    private val queries = mutableListOf<String>()
    private var active by mutableStateOf(false)

    private fun show() = compose.setContent {
        MaterialTheme {
            M3SearchBar(
                queryField = field,
                isActive = active,
                onQueryChange = { queries += it },
                onClearClick = {},
                onActiveChange = { active = it }
            )
        }
    }

    @Test
    fun aTapOpensTheSearchAndTheTypedTextIsReported() {
        show()
        assertThat(queries).isEmpty()

        compose.onNode(hasSetTextAction()).performClick()
        compose.onNode(hasSetTextAction()).assertIsFocused()
        assertThat(active).isTrue()

        compose.onNode(hasSetTextAction()).performTextInput("bas")
        compose.onNode(hasSetTextAction()).performTextInput("al")
        compose.waitForIdle()
        assertThat(queries.last()).isEqualTo("basal")
    }

    @Test
    fun aRecentSearchIsShownInTheField() {
        active = true
        show()

        compose.runOnIdle { field.setTextAndPlaceCursorAtEnd("temp target") }

        compose.onNode(hasSetTextAction()).assertTextContains("temp target")
    }

    @Test
    fun theCrossClosesTheSearch() {
        active = true
        show()

        val clear = (RuntimeEnvironment.getApplication() as Context).getString(CoreUiR.string.clear)
        compose.onNodeWithContentDescription(clear).performClick()

        assertThat(active).isFalse()
    }
}
