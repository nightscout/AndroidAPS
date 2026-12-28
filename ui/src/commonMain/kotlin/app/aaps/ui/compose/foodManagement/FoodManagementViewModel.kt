package app.aaps.ui.compose.foodManagement

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.FD
import app.aaps.core.data.model.toFoodDecimalOrNull
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.bolus.BatchAction
import app.aaps.core.interfaces.bolus.BatchExecutor
import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.observeChanges
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.clientcontrol.RecordRemoval
import app.aaps.core.ui.clientcontrol.showActionFailure
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Inject
class FoodManagementViewModel(
    private val persistenceLayer: PersistenceLayer,
    private val aapsLogger: AAPSLogger,
    private val batchExecutor: BatchExecutor,
    private val nsClient: NsClient,
    private val rh: TextResolver,
    private val rxBus: RxBus,
    private val config: Config,
    private val openFoodFactsClient: OpenFoodFactsClient,
) : ViewModel() {

    private val foodCalculator = FoodCalculator()
    private var barcodeLookupJob: Job? = null
    private val _uiState = MutableStateFlow(FoodManagementUiState())
    val uiState: StateFlow<FoodManagementUiState> = _uiState.asStateFlow()

    /**
     * Removing a food: the master describes it, the user confirms it, the master removes it. Food is shared, and the
     * master is its only writer, as for every other record (see `RecordRemovalDialog`).
     */
    val removal = RecordRemoval(batchExecutor, rh, rxBus, config, viewModelScope, Sources.Food)

    /** Derived: foods filtered by current search query and category/subcategory filters */
    val filteredFoods: StateFlow<List<FD>> = uiState
        .map { s ->
            s.foods.filter { food ->
                (s.searchQuery.isBlank() || food.name.contains(s.searchQuery, ignoreCase = true))
                    && (s.filterCategory == null || food.category == s.filterCategory)
                    && (s.filterSubCategory == null || food.subCategory == s.filterSubCategory)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Derived: subcategories available for the currently selected category filter */
    val filteredSubCategories: StateFlow<List<String>> = uiState
        .map { s ->
            val foods = s.foods
            val cat = s.filterCategory
            val relevant = if (cat != null) foods.filter { it.category == cat } else foods
            relevant.mapNotNull { it.subCategory }.filter { it.isNotBlank() }.distinct().sorted()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        loadData()
        observeChanges()
        observeAccess()
    }

    /**
     * Food can be changed where the change reaches the master and from there every phone: on the master, or on a
     * client that is paired, whose master is reachable and whose role allows it. Otherwise the list stays readable.
     */
    private fun observeAccess() {
        combine(nsClient.masterOrPairedClientFlow, nsClient.masterReachable, nsClient.clientRole) { paired, reachable, role ->
            readOnlyReason(paired, reachable, role)
        }
            .onEach { reason -> _uiState.update { it.copy(editAllowed = reason == null, readOnlyReason = reason) } }
            .launchIn(viewModelScope)
    }

    private fun readOnlyReason(paired: Boolean, reachable: Boolean, role: ClientRole): String? = when {
        !config.AAPSCLIENT                  -> null
        !paired                             -> rh.gs(CoreUiStrings.clientcontrol_fail_not_paired)
        !reachable                          -> rh.gs(CoreUiStrings.clientcontrol_fail_not_reachable)
        !role.allows(ClientRole.Caregiver) -> rh.gs(CoreUiStrings.clientcontrol_fail_not_allowed_for_role)
        else                                -> null
    }

    @OptIn(FlowPreview::class)
    private fun observeChanges() {
        persistenceLayer.observeChanges<FD>()
            .debounce(1000L)
            .onEach { loadData() }
            .launchIn(viewModelScope)
    }

    private fun loadData() {
        viewModelScope.launch {
            try {
                val foods = persistenceLayer.getFoods()
                val categories = foods.mapNotNull { it.category }.filter { it.isNotBlank() }.distinct().sorted()
                val subCategories = foods.mapNotNull { it.subCategory }.filter { it.isNotBlank() }.distinct().sorted()
                _uiState.update {
                    it.copy(
                        foods = foods,
                        allCategories = categories,
                        allSubCategories = subCategories,
                        isLoading = false
                    )
                }
            } catch (e: Exception) {
                aapsLogger.error(LTag.UI, "Failed to load foods", e)
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setFilterCategory(category: String?) {
        _uiState.update { it.copy(filterCategory = category, filterSubCategory = null) }
    }

    fun setFilterSubCategory(subCategory: String?) {
        _uiState.update { it.copy(filterSubCategory = subCategory) }
    }

    fun openEditor(food: FD? = null) {
        barcodeLookupJob?.cancel()
        barcodeLookupJob = null
        if (food != null) {
            _uiState.update {
                it.copy(
                    editorFood = food,
                    editorName = food.name,
                    editorBrand = food.brand ?: "",
                    editorCategory = food.category ?: "",
                    editorSubCategory = food.subCategory ?: "",
                    editorPortion = food.portion.toString(),
                    editorUnit = food.unit,
                    editorCarbs = food.carbs.editorValue(),
                    editorSugars = food.sugars.editorValueOrNull() ?: "",
                    editorFat = food.fat.editorValueOrNull() ?: "",
                    editorProtein = food.protein.editorValueOrNull() ?: "",
                    editorEnergy = food.energy?.toString() ?: "",
                    editorEnergyKcal = food.energyKcal?.toString() ?: "",
                    editorBarcode = food.barcode ?: "",
                    editorSaveAttempted = false,
                    barcodeLookupStatus = FoodBarcodeLookupStatus.Idle,
                    barcodeLookupError = null,
                    showEditor = true
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    editorFood = null,
                    editorName = "",
                    editorBrand = "",
                    editorCategory = "",
                    editorSubCategory = "",
                    editorPortion = "100",
                    editorUnit = "g",
                    editorCarbs = "",
                    editorSugars = "",
                    editorFat = "",
                    editorProtein = "",
                    editorEnergy = "",
                    editorEnergyKcal = "",
                    editorBarcode = "",
                    editorSaveAttempted = false,
                    barcodeLookupStatus = FoodBarcodeLookupStatus.Idle,
                    barcodeLookupError = null,
                    showEditor = true
                )
            }
        }
    }

    fun closeEditor() {
        barcodeLookupJob?.cancel()
        barcodeLookupJob = null
        _uiState.update {
            it.copy(
                showEditor = false,
                barcodeLookupStatus = FoodBarcodeLookupStatus.Idle,
                barcodeLookupError = null
            )
        }
    }

    internal fun onBarcodeScanEvent(event: FoodBarcodeScanEvent) {
        when (event) {
            FoodBarcodeScanEvent.Cancelled -> _uiState.update {
                it.copy(barcodeLookupStatus = FoodBarcodeLookupStatus.Idle, barcodeLookupError = null)
            }
            is FoodBarcodeScanEvent.Failed -> {
                aapsLogger.error(LTag.UI, "Barcode scanner failed", event.cause)
                _uiState.update {
                    it.copy(barcodeLookupStatus = FoodBarcodeLookupStatus.ScannerFailed, barcodeLookupError = null)
                }
            }
            is FoodBarcodeScanEvent.Scanned -> lookupFoodByBarcode(event.barcode)
        }
    }

    private fun lookupFoodByBarcode(barcode: String) {
        val state = uiState.value
        if (!state.showEditor || state.editorFood != null || !state.editAllowed || state.isSaving) return

        val code = barcode.trim()
        barcodeLookupJob?.cancel()
        aapsLogger.info(LTag.HTTP, "Open Food Facts lookup started for barcode=$code")
        barcodeLookupJob = viewModelScope.launch {
            _uiState.update {
                it.copy(barcodeLookupStatus = FoodBarcodeLookupStatus.Loading, barcodeLookupError = null)
            }
            when (val result = openFoodFactsClient.findByBarcode(code)) {
                is OpenFoodFactsResult.Found -> {
                    aapsLogger.info(LTag.HTTP, "Open Food Facts product found")
                    _uiState.update { current ->
                        if (!current.showEditor || current.editorFood != null) return@update current
                        current.copy(
                            editorName = result.product.name ?: current.editorName,
                            editorBrand = result.product.brand ?: current.editorBrand,
                            editorCarbs = result.product.carbs.editorValueOrNull() ?: current.editorCarbs,
                            editorSugars = result.product.sugars.editorValueOrNull() ?: current.editorSugars,
                            editorFat = result.product.fat.editorValueOrNull() ?: current.editorFat,
                            editorProtein = result.product.protein.editorValueOrNull() ?: current.editorProtein,
                            editorEnergy = result.product.energy.wholeEditorValue() ?: current.editorEnergy,
                            editorEnergyKcal = result.product.energyKcal.wholeEditorValue() ?: current.editorEnergyKcal,
                            editorBarcode = code,
                            barcodeLookupStatus = FoodBarcodeLookupStatus.Idle,
                            barcodeLookupError = null
                        )
                    }
                }

                OpenFoodFactsResult.NotFound -> {
                    aapsLogger.info(LTag.HTTP, "Open Food Facts product not found")
                    _uiState.update {
                        if (it.showEditor && it.editorFood == null) it.copy(
                            barcodeLookupStatus = FoodBarcodeLookupStatus.NotFound,
                            editorBarcode = code,
                            barcodeLookupError = null
                        ) else it
                    }
                }

                OpenFoodFactsResult.NoData -> {
                    aapsLogger.info(LTag.HTTP, "Open Food Facts product found without importable food data")
                    _uiState.update {
                        if (it.showEditor && it.editorFood == null) it.copy(
                            barcodeLookupStatus = FoodBarcodeLookupStatus.NoData,
                            editorBarcode = code,
                            barcodeLookupError = null
                        ) else it
                    }
                }

                is OpenFoodFactsResult.Failed -> {
                    aapsLogger.error(LTag.HTTP, "Open Food Facts lookup failed: ${result.diagnostic}")
                    _uiState.update {
                        if (it.showEditor && it.editorFood == null) it.copy(
                            barcodeLookupStatus = FoodBarcodeLookupStatus.LookupFailed,
                            editorBarcode = code,
                            barcodeLookupError = result.message
                        ) else it
                    }
                }
            }
        }
    }

    private fun BigDecimal.editorValue(): String = toStringExpanded().removeSuffix(".0")
    private fun BigDecimal?.editorValueOrNull(): String? = this?.editorValue()
    private fun Double?.wholeEditorValue(): String? = this?.roundToInt()?.toString()
    private fun String.foodValueOrNull(): BigDecimal? = toFoodDecimalOrNull()

    fun updateEditorName(v: String) = _uiState.update { it.copy(editorName = v) }
    fun updateEditorBrand(v: String) = _uiState.update { it.copy(editorBrand = v) }
    fun updateEditorCategory(v: String) = _uiState.update { it.copy(editorCategory = v) }
    fun updateEditorSubCategory(v: String) = _uiState.update { it.copy(editorSubCategory = v) }
    fun updateEditorPortion(v: String) = _uiState.update { it.copy(editorPortion = v) }
    fun updateEditorUnit(v: String) = _uiState.update { it.copy(editorUnit = v) }
    fun updateEditorCarbs(v: String) = _uiState.update { it.copy(editorCarbs = v) }
    fun updateEditorSugars(v: String) = _uiState.update { it.copy(editorSugars = v) }
    fun updateEditorFat(v: String) = _uiState.update { it.copy(editorFat = v) }
    fun updateEditorProtein(v: String) = _uiState.update { it.copy(editorProtein = v) }
    fun updateEditorEnergy(v: String) = _uiState.update { it.copy(editorEnergy = v) }
    fun updateEditorEnergyKcal(v: String) = _uiState.update { it.copy(editorEnergyKcal = v) }
    fun updateEditorBarcode(v: String) = _uiState.update { it.copy(editorBarcode = v) }

    /**
     * Send the editor's food to the master, which stores it and shares it through Nightscout. On the master this runs
     * on the phone, on a client it is a round trip. The editor closes when the master stored the food: on a client the
     * food then comes back through Nightscout. Saving the editor is the confirmation, so no dialog asks again.
     */
    fun saveFood() {
        _uiState.update { it.copy(editorSaveAttempted = true) }
        val state = uiState.value
        val name = state.editorName.trim()
        if (name.isBlank() || !state.editAllowed || state.isSaving) return

        val edited = state.editorFood
        val action = BatchAction.FoodSave(
            food = edited?.let { BatchAction.Remove.Ref(nsId = it.ids.nightscoutId, localId = it.id) },
            name = name,
            brand = state.editorBrand.trim().ifBlank { null },
            category = state.editorCategory.trim().ifBlank { null },
            subCategory = state.editorSubCategory.trim().ifBlank { null },
            portion = state.editorPortion.toDoubleOrNull() ?: 0.0,
            unit = state.editorUnit.trim().ifBlank { "g" },
            carbs = state.editorCarbs.foodValueOrNull() ?: BigDecimal.fromInt(0),
            sugars = state.editorSugars.foodValueOrNull(),
            fat = state.editorFat.foodValueOrNull(),
            protein = state.editorProtein.foodValueOrNull(),
            energy = state.editorEnergy.toIntOrNull(),
            energyKcal = state.editorEnergyKcal.toIntOrNull(),
            barcode = state.editorBarcode.trim().ifBlank { null },
        )
        val label = rh.gs(if (edited != null) CoreUiStrings.edit_food else CoreUiStrings.add_food)
        _uiState.update { it.copy(isSaving = true) }
        viewModelScope.launch {
            try {
                when (val prepared = batchExecutor.prepare(listOf(action), Sources.Food, label)) {
                    is ActionProgress.Prepared -> when (val committed = batchExecutor.commit(prepared.id, Sources.Food, label)) {
                        ActionProgress.Applied     -> _uiState.update { it.copy(showEditor = false) }
                        is ActionProgress.Rejected -> showActionFailure(committed, label, rh, rxBus, config)
                        else                       -> Unit // Unconfirmed: the round-trip modal tells the user
                    }

                    is ActionProgress.Rejected -> showActionFailure(prepared, label, rh, rxBus, config)
                    else                       -> Unit
                }
            } catch (e: Exception) {
                aapsLogger.error(LTag.UI, "Failed to save food", e)
            } finally {
                _uiState.update { it.copy(isSaving = false) }
            }
        }
    }

    /** Ask the master to remove the food in the editor. It describes the removal, and the user confirms it. */
    fun deleteAndCloseEditor() {
        val state = uiState.value
        val food = state.editorFood ?: return
        if (!state.editAllowed) return
        BatchAction.Remove.of(BatchAction.Remove.Kind.FOOD, listOf(food))?.let { removal.request(listOf(it)) }
        closeEditor()
    }

    fun openCalculator(food: FD) {
        val entries = foodCalculator.addFood(uiState.value.calculatorEntries, food)
        _uiState.update {
            it.copy(
                showCalculator = true,
                calculatorCollapsed = false,
                calculatorEntries = entries,
                calculatorTotal = foodCalculator.totalCarbs(entries)
            )
        }
    }

    fun returnToFoodList() {
        _uiState.update {
            it.copy(
                showCalculator = false,
                calculatorCollapsed = it.calculatorEntries.isNotEmpty()
            )
        }
    }

    fun expandCalculator() {
        _uiState.update {
            it.copy(
                showCalculator = true,
                calculatorCollapsed = false
            )
        }
    }

    fun closeCalculator() {
        _uiState.update {
            it.copy(
                showCalculator = false,
                calculatorCollapsed = false,
                calculatorEntries = emptyList(),
                calculatorTotal = 0
            )
        }
    }

    fun updateCalculatorQuantity(foodId: Long, quantity: String) {
        val entries = foodCalculator.updateQuantity(uiState.value.calculatorEntries, foodId, quantity)
        _uiState.update {
            it.copy(
                calculatorEntries = entries,
                calculatorTotal = foodCalculator.totalCarbs(entries)
            )
        }
    }

    fun removeCalculatorFood(foodId: Long) {
        val entries = foodCalculator.removeFood(uiState.value.calculatorEntries, foodId)
        _uiState.update {
            it.copy(
                calculatorEntries = entries,
                calculatorTotal = foodCalculator.totalCarbs(entries)
            )
        }
    }

    fun continueCalculator(onNavigateToWizard: (carbs: Int, notes: String) -> Unit) {
        val state = uiState.value
        val notes = foodCalculator.wizardNotes(state.calculatorEntries)
        onNavigateToWizard(state.calculatorTotal, notes)
    }
}

@Immutable
data class FoodManagementUiState(
    val foods: List<FD> = emptyList(),
    val isLoading: Boolean = true,
    // Filters
    val searchQuery: String = "",
    val filterCategory: String? = null,
    val filterSubCategory: String? = null,
    val allCategories: List<String> = emptyList(),
    val allSubCategories: List<String> = emptyList(),
    // Editor
    val showEditor: Boolean = false,
    val editorFood: FD? = null,
    val editorName: String = "",
    val editorBrand: String = "",
    val editorCategory: String = "",
    val editorSubCategory: String = "",
    val editorPortion: String = "",
    val editorUnit: String = "g",
    val editorCarbs: String = "",
    val editorSugars: String = "",
    val editorFat: String = "",
    val editorProtein: String = "",
    val editorEnergy: String = "",
    val editorEnergyKcal: String = "",
    val editorBarcode: String = "",
    val editorSaveAttempted: Boolean = false,
    val barcodeLookupStatus: FoodBarcodeLookupStatus = FoodBarcodeLookupStatus.Idle,
    val barcodeLookupError: String? = null,
    val isSaving: Boolean = false,
    // Whether food can be changed here, and why not (null when it can). Closed until the state is known.
    val editAllowed: Boolean = false,
    val readOnlyReason: String? = null,
    // Calculator
    val showCalculator: Boolean = false,
    val calculatorCollapsed: Boolean = false,
    val calculatorEntries: List<FoodCalculatorEntry> = emptyList(),
    val calculatorTotal: Int = 0,
)

enum class FoodBarcodeLookupStatus {
    Idle,
    Loading,
    NotFound,
    NoData,
    LookupFailed,
    ScannerFailed
}
