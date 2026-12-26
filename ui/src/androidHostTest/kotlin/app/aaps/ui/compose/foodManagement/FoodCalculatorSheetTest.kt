package app.aaps.ui.compose.foodManagement

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.interfaces.R as InterfacesR
import app.aaps.core.ui.R as CoreUiR
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
internal class FoodCalculatorSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var backLabel: String
    private lateinit var cancelLabel: String
    private lateinit var continueLabel: String
    private lateinit var calculatorLabel: String
    private lateinit var collapsedTotal: String

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        backLabel = context.getString(CoreUiR.string.back_to_food_list)
        cancelLabel = context.getString(CoreUiR.string.cancel)
        continueLabel = context.getString(CoreUiR.string.continue_to_wizard)
        calculatorLabel = context.getString(CoreUiR.string.food_calculator)
        collapsedTotal = context.getString(InterfacesR.string.format_carbs, 6)
    }

    @Test
    fun `sheet actions call their matching callbacks`() {
        var backCount = 0
        var cancelCount = 0
        var continueCount = 0

        compose.setContent {
            MaterialTheme {
                FoodCalculatorSheet(
                    state = FoodManagementUiState(),
                    onBackToFoodList = { backCount++ },
                    onQuantityChange = { _, _ -> },
                    onRemove = {},
                    onCancel = { cancelCount++ },
                    onContinue = { continueCount++ }
                )
            }
        }

        compose.onNodeWithText(backLabel).performClick()
        compose.onNodeWithText(cancelLabel).performClick()
        compose.onNodeWithText(continueLabel).performClick()

        assertThat(backCount).isEqualTo(1)
        assertThat(cancelCount).isEqualTo(1)
        assertThat(continueCount).isEqualTo(1)
    }

    @Test
    fun `collapsed window shows only total and expands when clicked`() {
        var expandCount = 0

        compose.setContent {
            MaterialTheme {
                FoodCalculatorCollapsedWindow(
                    totalCarbs = 6,
                    onExpand = { expandCount++ }
                )
            }
        }

        compose.onNodeWithContentDescription(calculatorLabel).assertIsDisplayed()
        compose.onNodeWithText(collapsedTotal)
            .assertIsDisplayed()
            .performClick()
        compose.onNodeWithText(calculatorLabel).assertDoesNotExist()
        compose.onNodeWithText(backLabel).assertDoesNotExist()

        assertThat(expandCount).isEqualTo(1)
    }
}
