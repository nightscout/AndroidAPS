package app.aaps.ui.compose.foodManagement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.clearFocusOnTap
import app.aaps.core.ui.compose.consumeOverscroll
import app.aaps.core.ui.compose.icons.IcCalculator
import app.aaps.core.ui.compose.stringResource

@Composable
internal fun FoodCalculatorCollapsedWindow(
    totalCarbs: Int,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(
        onClick = onExpand,
        modifier = modifier,
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AapsSpacing.large),
            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.small, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = IcCalculator,
                contentDescription = stringResource(CoreUiStrings.food_calculator),
                modifier = Modifier.size(AapsSpacing.chipIconSize),
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = stringResource(InterfacesStrings.format_carbs, totalCarbs),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FoodCalculatorSheet(
    state: FoodManagementUiState,
    onBackToFoodList: () -> Unit,
    onQuantityChange: (foodId: Long, quantity: String) -> Unit,
    onRemove: (foodId: Long) -> Unit,
    onCancel: () -> Unit,
    onContinue: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focusManager = LocalFocusManager.current
    ModalBottomSheet(
        onDismissRequest = { focusManager.clearFocus(); onBackToFoodList() },
        sheetState = sheetState,
    ) {
        FoodCalculatorContent(
            state = state,
            onBackToFoodList = { focusManager.clearFocus(); onBackToFoodList() },
            onQuantityChange = onQuantityChange,
            onRemove = onRemove,
            onCancel = { focusManager.clearFocus(); onCancel() },
            onContinue = { focusManager.clearFocus(); onContinue() }
        )
    }
}

@Composable
internal fun FoodCalculatorContent(
    state: FoodManagementUiState,
    onBackToFoodList: () -> Unit,
    onQuantityChange: (foodId: Long, quantity: String) -> Unit,
    onRemove: (foodId: Long) -> Unit,
    onCancel: () -> Unit,
    onContinue: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clearFocusOnTap(focusManager)
            .navigationBarsPadding()
            .imePadding()
            .consumeOverscroll()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AapsSpacing.xxLarge)
            .padding(bottom = AapsSpacing.xxLarge),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        Text(
            text = stringResource(CoreUiStrings.food_calculator),
            style = MaterialTheme.typography.titleLarge
        )

        state.calculatorEntries.forEach { entry ->
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(AapsSpacing.extraSmall),
                    verticalArrangement = Arrangement.spacedBy(AapsSpacing.extraSmall)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.small),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.food.name,
                                style = MaterialTheme.typography.titleSmall
                            )
                            val details = buildString {
                                if (entry.food.portion > 0) {
                                    append(
                                        stringResource(
                                            CoreUiStrings.value_with_unit,
                                            entry.food.portion.toString(),
                                            entry.food.unit
                                        )
                                    )
                                }
                                if (entry.food.category != null) {
                                    if (isNotEmpty()) append(" · ")
                                    append(entry.food.category)
                                    if (entry.food.subCategory != null) append(" / ${entry.food.subCategory}")
                                }
                            }
                            if (details.isNotEmpty()) {
                                Text(
                                    text = details,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(0.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(horizontalAlignment = Alignment.End) {
                                OutlinedTextField(
                                    value = entry.quantityText,
                                    onValueChange = { onQuantityChange(entry.food.id, it) },
                                    label = { Text(stringResource(CoreUiStrings.quantity)) },
                                    suffix = {
                                        Text(if (entry.food.unit.trim().lowercase() == "pcs") "pcs" else "g")
                                    },
                                    modifier = Modifier.width(96.dp),
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                                )
                                Text(
                                    text = stringResource(
                                        CoreUiStrings.value_with_unit,
                                        FoodCalculator.formatCarbs(entry.rawCarbs),
                                        "g"
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = { onRemove(entry.food.id) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = stringResource(CoreUiStrings.remove),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }

        TextButton(onClick = onBackToFoodList) {
            Text(stringResource(CoreUiStrings.back_to_food_list))
        }

        Text(
            text = stringResource(CoreUiStrings.total_carbs),
            style = MaterialTheme.typography.titleSmall
        )
        Text(
            text = stringResource(InterfacesStrings.format_carbs, state.calculatorTotal),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onCancel) {
                Text(stringResource(CoreUiStrings.cancel))
            }
            TextButton(onClick = onContinue) {
                Text(stringResource(CoreUiStrings.continue_to_wizard))
            }
        }
    }
}
