package app.aaps.ui.compose.foodManagement

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.core.data.model.FD
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.core.ui.R as CoreUiR
import app.aaps.ui.R as UiR
import app.aaps.ui.UiStringIds

/** Robolectric composable test for [FoodEditorContent]: renders the editor fields + save/cancel actions. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class FoodEditorContentTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var saveLabel: String
    private lateinit var cancelLabel: String
    private lateinit var sugarsLabel: String
    private lateinit var barcodeSearchButtonLabel: String
    private lateinit var barcodeLabel: String

    @Before
    fun setUp() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        TextRefIdRegistry.register("ui") { name -> UiStringIds.idOf(name) }
        saveLabel = ctx.getString(CoreUiR.string.save)
        cancelLabel = ctx.getString(CoreUiR.string.cancel)
        sugarsLabel = ctx.getString(CoreUiR.string.label_sugars_g)
        barcodeSearchButtonLabel = ctx.getString(UiR.string.find_food_by_barcode)
        barcodeLabel = ctx.getString(UiR.string.barcode)
    }

    @Test
    fun rendersEditorWithSaveAndCancel() {
        var barcodeRequested = false
        compose.setContent {
            MaterialTheme {
                FoodEditorContent(
                    state = FoodManagementUiState(),
                    onNameChange = {},
                    onCategoryChange = {},
                    onSubCategoryChange = {},
                    onPortionChange = {},
                    onUnitChange = {},
                    onCarbsChange = {},
                    onFatChange = {},
                    onProteinChange = {},
                    onEnergyChange = {},
                    onSave = {},
                    onCancel = {},
                    onDelete = null,
                    onFindByBarcode = { barcodeRequested = true },
                    isEditing = false
                )
            }
        }
        compose.onNodeWithText(saveLabel).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(cancelLabel).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(sugarsLabel).assertExists()
        compose.onNodeWithText(barcodeLabel).assertExists()
        compose.onNodeWithText(barcodeSearchButtonLabel).performScrollTo().assertIsDisplayed().performClick()
        assert(barcodeRequested)
    }

    @Test
    fun editModeDoesNotShowBarcodeAction() {
        compose.setContent {
            MaterialTheme {
                FoodEditorContent(
                    state = FoodManagementUiState(
                        editorFood = FD(id = 1, name = "Rice", portion = 100.0, unit = "g", carbs = BigDecimal.fromInt(28))
                    ),
                    onNameChange = {},
                    onCategoryChange = {},
                    onSubCategoryChange = {},
                    onPortionChange = {},
                    onUnitChange = {},
                    onCarbsChange = {},
                    onFatChange = {},
                    onProteinChange = {},
                    onEnergyChange = {},
                    onSave = {},
                    onCancel = {},
                    onDelete = {},
                    isEditing = true
                )
            }
        }

        compose.onAllNodesWithText(barcodeSearchButtonLabel).assertCountEquals(0)
    }

    @Test
    fun rendersCalculatorWithTotalAndContinue() {
        var continued = false
        compose.setContent {
            MaterialTheme {
                FoodCalculatorContent(
                    state = FoodManagementUiState(
                        showCalculator = true,
                        calculatorEntries = listOf(
                            FoodCalculatorEntry(
                                food = FD(id = 1, name = "Rice", portion = 100.0, unit = "g", carbs = BigDecimal.fromInt(12)),
                                quantityText = "50",
                                rawCarbs = BigDecimal.fromInt(6)
                            )
                        ),
                        calculatorTotal = 6
                    ),
                    onBackToFoodList = {},
                    onQuantityChange = { _, _ -> },
                    onRemove = {},
                    onCancel = {},
                    onContinue = { continued = true }
                )
            }
        }

        compose.onNodeWithText("Rice").assertIsDisplayed()
        compose.onAllNodesWithText("6 g").assertCountEquals(2)
        compose.onNodeWithText("Continue to Bolus Wizard").performClick()
        assert(continued)
    }
}
