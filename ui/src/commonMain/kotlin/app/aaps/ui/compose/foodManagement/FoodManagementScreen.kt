package app.aaps.ui.compose.foodManagement

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aaps.core.data.model.FD
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.AapsSearchField
import app.aaps.core.ui.compose.AapsSpacing
import app.aaps.core.ui.compose.AapsTopAppBar
import app.aaps.core.ui.compose.consumeOverscroll
import app.aaps.core.ui.compose.dialogs.RecordRemovalDialog
import app.aaps.core.ui.compose.icons.IcCalculator
import app.aaps.core.ui.compose.stringResource
import app.aaps.ui.UiStrings
import com.ionspin.kotlin.bignum.decimal.BigDecimal

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FoodManagementScreen(
    viewModel: FoodManagementViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToWizard: (carbs: Int, name: String) -> Unit = { _, _ -> },
) {
    var showBarcodeScanner by remember { mutableStateOf(false) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val filteredFoods by viewModel.filteredFoods.collectAsStateWithLifecycle()
    val filteredSubCategories by viewModel.filteredSubCategories.collectAsStateWithLifecycle()

    // The master describes a removal and the user confirms it, as on the other record lists
    RecordRemovalDialog(removal = viewModel.removal, onApplied = {})

    Scaffold(
        topBar = {
            AapsTopAppBar(
                title = {
                    AapsSearchField(
                        query = state.searchQuery,
                        onQueryChange = { viewModel.setSearchQuery(it) },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(CoreUiStrings.back))
                    }
                }
            )
        },
        floatingActionButton = {
            if (state.editAllowed) {
                FloatingActionButton(onClick = { viewModel.openEditor() }) {
                    Icon(Icons.Filled.Add, contentDescription = stringResource(CoreUiStrings.add))
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Why the food cannot be changed here. The list stays readable and usable for the calculator.
                state.readOnlyReason?.let { reason ->
                    Text(
                        text = reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = AapsSpacing.extraLarge, vertical = AapsSpacing.medium)
                    )
                }
                // Filter chips
                if (state.allCategories.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = AapsSpacing.extraLarge),
                        horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)
                    ) {
                        state.allCategories.forEach { cat ->
                            FilterChip(
                                selected = state.filterCategory == cat,
                                onClick = {
                                    viewModel.setFilterCategory(if (state.filterCategory == cat) null else cat)
                                },
                                label = { Text(cat) }
                            )
                        }
                    }
                    if (filteredSubCategories.isNotEmpty() && state.filterCategory != null) {
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = AapsSpacing.extraLarge),
                            horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium)
                        ) {
                            filteredSubCategories.forEach { sub ->
                                FilterChip(
                                    selected = state.filterSubCategory == sub,
                                    onClick = {
                                        viewModel.setFilterSubCategory(if (state.filterSubCategory == sub) null else sub)
                                    },
                                    label = { Text(sub) }
                                )
                            }
                        }
                    }
                }

                // Food list
                if (state.isLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (filteredFoods.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(CoreUiStrings.no_data),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = AapsSpacing.fabClearance),
                        verticalArrangement = Arrangement.spacedBy(AapsSpacing.small)
                    ) {
                        items(filteredFoods, key = { it.id }) { food ->
                            FoodItem(
                                food = food,
                                onEdit = if (state.editAllowed) {
                                    { viewModel.openEditor(food) }
                                } else null,
                                onCalculate = { viewModel.openCalculator(food) }
                            )
                        }
                    }
                }
            }

            if (state.calculatorCollapsed && state.calculatorEntries.isNotEmpty()) {
                FoodCalculatorCollapsedWindow(
                    totalCarbs = state.calculatorTotal,
                    onExpand = viewModel::expandCalculator,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(
                            start = AapsSpacing.extraLarge,
                            end = AapsSpacing.fabClearance,
                            bottom = AapsSpacing.extraLarge
                        )
                )
            }
        }

        // Editor bottom sheet
        if (state.showEditor) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            val focusManager = LocalFocusManager.current
            ModalBottomSheet(
                onDismissRequest = { focusManager.clearFocus(); viewModel.closeEditor() },
                sheetState = sheetState,
            ) {
                FoodEditorContent(
                    state = state,
                    onNameChange = viewModel::updateEditorName,
                    onBrandChange = viewModel::updateEditorBrand,
                    onCategoryChange = viewModel::updateEditorCategory,
                    onSubCategoryChange = viewModel::updateEditorSubCategory,
                    onPortionChange = viewModel::updateEditorPortion,
                    onUnitChange = viewModel::updateEditorUnit,
                    onCarbsChange = viewModel::updateEditorCarbs,
                    onSugarsChange = viewModel::updateEditorSugars,
                    onFatChange = viewModel::updateEditorFat,
                    onProteinChange = viewModel::updateEditorProtein,
                    onEnergyChange = viewModel::updateEditorEnergy,
                    onEnergyKcalChange = viewModel::updateEditorEnergyKcal,
                    onBarcodeChange = viewModel::updateEditorBarcode,
                    onSave = { focusManager.clearFocus(); viewModel.saveFood() },
                    onCancel = { focusManager.clearFocus(); viewModel.closeEditor() },
                    onDelete = if (state.editorFood != null) {
                        { focusManager.clearFocus(); viewModel.deleteAndCloseEditor() }
                    } else null,
                    onFindByBarcode = {
                        viewModel.onBarcodeScanEvent(FoodBarcodeScanEvent.Cancelled)
                        showBarcodeScanner = true
                    },
                    isEditing = state.editorFood != null
                )
            }
        }

        if (showBarcodeScanner) {
            FoodBarcodeScannerDialog(
                onDismiss = {
                    showBarcodeScanner = false
                    viewModel.onBarcodeScanEvent(FoodBarcodeScanEvent.Cancelled)
                },
                onEvent = { event ->
                    showBarcodeScanner = false
                    if (event !is FoodBarcodeScanEvent.Cancelled) viewModel.onBarcodeScanEvent(event)
                }
            )
        }

        if (state.showCalculator) {
            FoodCalculatorSheet(
                state = state,
                onBackToFoodList = viewModel::returnToFoodList,
                onQuantityChange = viewModel::updateCalculatorQuantity,
                onRemove = viewModel::removeCalculatorFood,
                onCancel = viewModel::closeCalculator,
                onContinue = {
                    viewModel.continueCalculator(onNavigateToWizard)
                    viewModel.closeCalculator()
                }
            )
        }
    }
}

/** [onEdit] is null where food cannot be changed: the card then only shows the food, in the same colors. */
@Composable
private fun FoodItem(
    food: FD,
    onEdit: (() -> Unit)?,
    onCalculate: () -> Unit,
) {
    ElevatedCard(
        onClick = onEdit ?: {},
        enabled = onEdit != null,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AapsSpacing.extraLarge)
            .animateContentSize(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            disabledContentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = AapsSpacing.extraLarge, top = AapsSpacing.large, bottom = AapsSpacing.large, end = AapsSpacing.small),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = food.name,
                    style = MaterialTheme.typography.titleSmall
                )
                val details = buildString {
                    if (food.portion > 0) append(stringResource(CoreUiStrings.value_with_unit, food.portion.toString(), food.unit))
                    if (food.category != null) {
                        if (isNotEmpty()) append(" · ")
                        append(food.category)
                        if (food.subCategory != null) append(" / ${food.subCategory}")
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
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = stringResource(
                        CoreUiStrings.value_with_unit,
                        food.carbs.toStringExpanded().removeSuffix(".0"),
                        stringResource(CoreUiStrings.units_grams)
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                val extras = buildList {
                    // F and P were never translated; only the separator and the unit are.
                    val grams = stringResource(CoreUiStrings.units_grams)
                    food.fat?.let { if (it.compareTo(BigDecimal.fromInt(0)) > 0) add(stringResource(InterfacesStrings.confirmation_line, "F", stringResource(CoreUiStrings.value_with_unit, it.toStringExpanded().removeSuffix(".0"), grams))) }
                    food.protein?.let { if (it.compareTo(BigDecimal.fromInt(0)) > 0) add(stringResource(InterfacesStrings.confirmation_line, "P", stringResource(CoreUiStrings.value_with_unit, it.toStringExpanded().removeSuffix(".0"), grams))) }
                    food.energy?.let { if (it > 0) add(stringResource(CoreUiStrings.value_with_unit, it.toString(), "kJ")) }
                }
                if (extras.isNotEmpty()) {
                    Text(
                        text = extras.joinToString(" "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            // Name the food, because every row has this same button. Without it a screen reader
            // says "Bolus wizard" once per row with nothing to tell them apart, and picking the
            // wrong one opens the calculator already filled with the wrong carbs.
            //
            // The food name goes on the IconButton and the verb stays on the Icon: a
            // contentDescription on a merging node is inserted BEFORE its children rather than
            // replacing them, so this reads "Chicken salad, Bolus wizard".
            IconButton(
                onClick = onCalculate,
                modifier = Modifier.semantics { contentDescription = food.name }
            ) {
                Icon(
                    imageVector = IcCalculator,
                    contentDescription = stringResource(CoreUiStrings.boluswizard),
                    modifier = Modifier.size(AapsSpacing.chipIconSize),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
internal fun FoodEditorContent(
    state: FoodManagementUiState,
    onNameChange: (String) -> Unit,
    onBrandChange: (String) -> Unit = {},
    onCategoryChange: (String) -> Unit,
    onSubCategoryChange: (String) -> Unit,
    onPortionChange: (String) -> Unit,
    onUnitChange: (String) -> Unit,
    onCarbsChange: (String) -> Unit,
    onSugarsChange: (String) -> Unit = {},
    onFatChange: (String) -> Unit,
    onProteinChange: (String) -> Unit,
    onEnergyChange: (String) -> Unit,
    onEnergyKcalChange: (String) -> Unit = {},
    onBarcodeChange: (String) -> Unit = {},
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onDelete: (() -> Unit)?,
    onFindByBarcode: () -> Unit = {},
    isEditing: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .consumeOverscroll()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AapsSpacing.xxLarge)
            .padding(bottom = AapsSpacing.xxLarge),
        verticalArrangement = Arrangement.spacedBy(AapsSpacing.large)
    ) {
        Text(
            text = stringResource(if (isEditing) CoreUiStrings.edit_food else CoreUiStrings.add_food),
            style = MaterialTheme.typography.titleLarge
        )

        OutlinedTextField(
            value = state.editorName,
            onValueChange = onNameChange,
            label = { Text(stringResource(CoreUiStrings.name)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = state.editorSaveAttempted && state.editorName.isBlank()
        )
        OutlinedTextField(
            value = state.editorBrand,
            onValueChange = onBrandChange,
            label = { Text(stringResource(CoreUiStrings.brand)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        Row(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.large)) {
            OutlinedTextField(
                value = state.editorCategory,
                onValueChange = onCategoryChange,
                label = { Text(stringResource(CoreUiStrings.category)) },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
            OutlinedTextField(
                value = state.editorSubCategory,
                onValueChange = onSubCategoryChange,
                label = { Text(stringResource(CoreUiStrings.subcategory)) },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.large)) {
            OutlinedTextField(
                value = state.editorPortion,
                onValueChange = onPortionChange,
                label = { Text(stringResource(CoreUiStrings.portion)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
            OutlinedTextField(
                value = state.editorUnit,
                onValueChange = onUnitChange,
                label = { Text(stringResource(CoreUiStrings.unit_label)) },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.large)) {
            OutlinedTextField(
                value = state.editorCarbs,
                onValueChange = onCarbsChange,
                label = { Text(stringResource(CoreUiStrings.label_carbs_g)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
            OutlinedTextField(
                value = state.editorSugars,
                onValueChange = onSugarsChange,
                label = { Text(stringResource(CoreUiStrings.label_sugars_g)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.large)) {
            OutlinedTextField(
                value = state.editorFat,
                onValueChange = onFatChange,
                label = { Text(stringResource(CoreUiStrings.label_fat_g)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
            OutlinedTextField(
                value = state.editorProtein,
                onValueChange = onProteinChange,
                label = { Text(stringResource(CoreUiStrings.label_protein_g)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(AapsSpacing.large)) {
            OutlinedTextField(
                value = state.editorEnergy,
                onValueChange = onEnergyChange,
                label = { Text(stringResource(CoreUiStrings.label_energy_kj)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            OutlinedTextField(
                value = state.editorEnergyKcal,
                onValueChange = onEnergyKcalChange,
                label = { Text(stringResource(CoreUiStrings.label_energy_kcal)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
        }

        OutlinedTextField(
            value = state.editorBarcode,
            onValueChange = onBarcodeChange,
            label = { Text(stringResource(UiStrings.barcode)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )

        Spacer(Modifier.height(AapsSpacing.medium))

        if (state.barcodeLookupStatus != FoodBarcodeLookupStatus.Idle) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AapsSpacing.medium),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.barcodeLookupStatus == FoodBarcodeLookupStatus.Loading) {
                    CircularProgressIndicator(modifier = Modifier.size(AapsSpacing.chipIconSize))
                }
                val message = when (state.barcodeLookupStatus) {
                    FoodBarcodeLookupStatus.Idle -> null
                    FoodBarcodeLookupStatus.Loading -> stringResource(UiStrings.barcode_lookup_loading)
                    FoodBarcodeLookupStatus.NotFound -> stringResource(UiStrings.barcode_lookup_not_found)
                    FoodBarcodeLookupStatus.NoData -> stringResource(UiStrings.barcode_lookup_no_data)
                    FoodBarcodeLookupStatus.LookupFailed ->
                        state.barcodeLookupError ?: stringResource(UiStrings.barcode_lookup_failed)
                    FoodBarcodeLookupStatus.ScannerFailed -> stringResource(UiStrings.barcode_scanner_failed)
                }
                message?.let {
                    Text(
                        text = it,
                        color = when (state.barcodeLookupStatus) {
                            FoodBarcodeLookupStatus.Loading, FoodBarcodeLookupStatus.NoData -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.error
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isEditing && onDelete != null) {
                TextButton(onClick = onDelete) {
                    Text(
                        stringResource(CoreUiStrings.delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            } else if (isEditing) {
                Spacer(Modifier.width(AapsSpacing.extraSmall))
            } else {
                TextButton(
                    enabled = state.barcodeLookupStatus != FoodBarcodeLookupStatus.Loading && !state.isSaving,
                    onClick = onFindByBarcode
                ) {
                    Text(stringResource(UiStrings.find_food_by_barcode))
                }
            }
            Row {
                TextButton(onClick = onCancel) {
                    Text(stringResource(CoreUiStrings.cancel))
                }
                Spacer(Modifier.width(AapsSpacing.medium))
                TextButton(
                    onClick = onSave,
                    enabled = !state.isSaving && (!state.editorSaveAttempted || state.editorName.isNotBlank())
                ) {
                    Text(stringResource(CoreUiStrings.save))
                }
            }
        }
    }
}

@Composable
private fun FoodBarcodeScannerDialog(
    onDismiss: () -> Unit,
    onEvent: (FoodBarcodeScanEvent) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = AapsSpacing.medium,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(AapsSpacing.large),
                verticalArrangement = Arrangement.spacedBy(AapsSpacing.medium)
            ) {
                Text(stringResource(UiStrings.barcode_scanner_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    text = stringResource(UiStrings.barcode_scanner_instructions),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FoodBarcodeScanner(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 480.dp)
                        .height(320.dp),
                    onEvent = onEvent
                )
                Button(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(CoreUiStrings.cancel))
                }
            }
        }
    }
}
