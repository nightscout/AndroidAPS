package app.aaps.ui.compose.foodManagement

import app.aaps.core.data.model.FD
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import app.aaps.core.data.model.IDs
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.bolus.BatchAction
import app.aaps.core.interfaces.bolus.BatchExecutor
import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.clientcontrol.FailureReason
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventShowDialog
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.ui.CoreUiStrings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
internal class FoodManagementViewModelTest {

    @Mock private lateinit var persistenceLayer: PersistenceLayer
    @Mock private lateinit var aapsLogger: AAPSLogger
    @Mock private lateinit var batchExecutor: BatchExecutor
    @Mock private lateinit var nsClient: NsClient
    @Mock private lateinit var rh: TextResolver
    @Mock private lateinit var rxBus: RxBus
    @Mock private lateinit var config: Config
    @Mock private lateinit var openFoodFactsClient: OpenFoodFactsClient

    private val dispatcher = StandardTestDispatcher()
    private val paired = MutableStateFlow(true)
    private val reachable = MutableStateFlow(true)
    private val role = MutableStateFlow(ClientRole.Caregiver)

    private lateinit var sut: FoodManagementViewModel

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        // StandardTestDispatcher defers the init{} launches until the scheduler runs, so construction stays clean
        // and the synchronous update methods are tested against the default state. The observeChanges() cold flow
        // is still built synchronously during init, so it must be stubbed non-null.
        Dispatchers.setMain(dispatcher)
        whenever(persistenceLayer.observeChanges(FD::class)).thenReturn(emptyFlow())
        whenever(nsClient.masterOrPairedClientFlow).thenReturn(paired)
        whenever(nsClient.masterReachable).thenReturn(reachable)
        whenever(nsClient.clientRole).thenReturn(role)
        whenever(rh.gs(CoreUiStrings.clientcontrol_fail_not_paired)).thenReturn("not paired")
        whenever(rh.gs(CoreUiStrings.clientcontrol_fail_not_reachable)).thenReturn("master offline")
        whenever(rh.gs(CoreUiStrings.clientcontrol_fail_not_allowed_for_role)).thenReturn("role")
        whenever(rh.gs(CoreUiStrings.add_food)).thenReturn("Add Food")
        whenever(rh.gs(CoreUiStrings.edit_food)).thenReturn("Edit Food")
        whenever(rh.gs(CoreUiStrings.removerecord)).thenReturn("Remove")
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun build(client: Boolean): FoodManagementViewModel {
        whenever(config.AAPSCLIENT).thenReturn(client)
        return FoodManagementViewModel(
            persistenceLayer,
            aapsLogger,
            batchExecutor,
            nsClient,
            rh,
            rxBus,
            config,
            openFoodFactsClient
        ).also { sut = it }
    }

    private fun runPending() = dispatcher.scheduler.advanceUntilIdle()

    @Test
    fun `default uiState is loading with empty filters`() {
        build(client = false)
        val state = sut.uiState.value
        assertThat(state.isLoading).isTrue()
        assertThat(state.searchQuery).isEmpty()
        assertThat(state.filterCategory).isNull()
        assertThat(state.filterSubCategory).isNull()
        assertThat(state.showEditor).isFalse()
        // Closed until the state is known
        assertThat(state.editAllowed).isFalse()
    }

    @Test
    fun `setSearchQuery updates the state`() {
        build(client = false)
        sut.setSearchQuery("apple")

        assertThat(sut.uiState.value.searchQuery).isEqualTo("apple")
    }

    @Test
    fun `setFilterCategory sets category and clears subcategory`() {
        build(client = false)
        sut.setFilterSubCategory("Sub")
        sut.setFilterCategory("Fruit")

        val state = sut.uiState.value
        assertThat(state.filterCategory).isEqualTo("Fruit")
        assertThat(state.filterSubCategory).isNull()
    }

    @Test
    fun `setFilterSubCategory updates the state`() {
        build(client = false)
        sut.setFilterSubCategory("Berries")

        assertThat(sut.uiState.value.filterSubCategory).isEqualTo("Berries")
    }

    @Test
    fun `editor update setters update the state`() {
        build(client = false)
        sut.updateEditorName("Banana")
        sut.updateEditorCategory("Fruit")
        sut.updateEditorSubCategory("Tropical")
        sut.updateEditorPortion("120")
        sut.updateEditorUnit("g")
        sut.updateEditorCarbs("27")
        sut.updateEditorSugars("10")
        sut.updateEditorFat("0")
        sut.updateEditorProtein("1")
        sut.updateEditorEnergy("105")

        val state = sut.uiState.value
        assertThat(state.editorName).isEqualTo("Banana")
        assertThat(state.editorCategory).isEqualTo("Fruit")
        assertThat(state.editorSubCategory).isEqualTo("Tropical")
        assertThat(state.editorPortion).isEqualTo("120")
        assertThat(state.editorUnit).isEqualTo("g")
        assertThat(state.editorCarbs).isEqualTo("27")
        assertThat(state.editorSugars).isEqualTo("10")
        assertThat(state.editorFat).isEqualTo("0")
        assertThat(state.editorProtein).isEqualTo("1")
        assertThat(state.editorEnergy).isEqualTo("105")
    }

    @Test
    fun `opening a food keeps decimal nutrient values in the editor`() {
        build(client = false)
        sut.openEditor(
            FD(
                id = 4,
                name = "Apple",
                portion = 100.0,
                carbs = BigDecimal.parseString("30.9"),
                sugars = BigDecimal.parseString("57.5"),
                fat = BigDecimal.parseString("10.6"),
                protein = BigDecimal.parseString("1.2")
            )
        )

        val state = sut.uiState.value
        assertThat(state.editorCarbs).isEqualTo("30.9")
        assertThat(state.editorSugars).isEqualTo("57.5")
        assertThat(state.editorFat).isEqualTo("10.6")
        assertThat(state.editorProtein).isEqualTo("1.2")
    }

    @Test
    fun `openEditor with null resets editor fields to defaults and shows editor`() {
        build(client = false)
        sut.updateEditorName("stale")
        sut.openEditor(null)

        val state = sut.uiState.value
        assertThat(state.showEditor).isTrue()
        assertThat(state.editorFood).isNull()
        assertThat(state.editorName).isEmpty()
        assertThat(state.editorUnit).isEqualTo("g")
        assertThat(state.editorPortion).isEqualTo("100")
        assertThat(state.editorSaveAttempted).isFalse()
    }

    @Test
    fun `scanned product fills available food fields and keeps fields missing from the result`() = runBlocking<Unit> {
        whenever(openFoodFactsClient.findByBarcode("12345678")).thenReturn(
            OpenFoodFactsResult.Found(
                OpenFoodFactsProduct(
                    name = "Oat drink",
                    brand = null,
                    carbs = BigDecimal.parseString("6.7"),
                    sugars = null,
                    fat = BigDecimal.parseString("1.4"),
                    protein = null,
                    energy = 180.0,
                    energyKcal = null
                )
            )
        )
        build(client = false)
        runPending()
        sut.openEditor()
        sut.updateEditorBrand("User brand")
        sut.updateEditorSugars("2")

        sut.onBarcodeScanEvent(FoodBarcodeScanEvent.Scanned("12345678"))
        runPending()

        val state = sut.uiState.value
        assertThat(state.editorName).isEqualTo("Oat drink")
        assertThat(state.editorBrand).isEqualTo("User brand")
        assertThat(state.editorCarbs).isEqualTo("6.7")
        assertThat(state.editorSugars).isEqualTo("2")
        assertThat(state.editorFat).isEqualTo("1.4")
        assertThat(state.editorProtein).isEmpty()
        assertThat(state.editorEnergy).isEqualTo("180")
        assertThat(state.editorEnergyKcal).isEmpty()
        assertThat(state.editorBarcode).isEqualTo("12345678")
        assertThat(state.barcodeLookupStatus).isEqualTo(FoodBarcodeLookupStatus.Idle)
        verify(aapsLogger).info(LTag.HTTP, "Open Food Facts lookup started for barcode=12345678")
        verify(aapsLogger).info(LTag.HTTP, "Open Food Facts product found")
    }

    @Test
    fun `not found lookup keeps the scanned barcode in the editor`() = runBlocking<Unit> {
        whenever(openFoodFactsClient.findByBarcode("12345678"))
            .thenReturn(OpenFoodFactsResult.NotFound)
        build(client = false)
        runPending()
        sut.openEditor()

        sut.onBarcodeScanEvent(FoodBarcodeScanEvent.Scanned("12345678"))
        runPending()

        assertThat(sut.uiState.value.barcodeLookupStatus).isEqualTo(FoodBarcodeLookupStatus.NotFound)
        assertThat(sut.uiState.value.editorBarcode).isEqualTo("12345678")
        verify(aapsLogger).info(LTag.HTTP, "Open Food Facts product not found")
    }

    @Test
    fun `logs Open Food Facts request failure details`() = runBlocking<Unit> {
        whenever(openFoodFactsClient.findByBarcode("12345678"))
            .thenReturn(OpenFoodFactsResult.Failed("http_status=503"))
        build(client = false)
        runPending()
        sut.openEditor()

        sut.onBarcodeScanEvent(FoodBarcodeScanEvent.Scanned("12345678"))
        runPending()

        assertThat(sut.uiState.value.barcodeLookupStatus).isEqualTo(FoodBarcodeLookupStatus.LookupFailed)
        assertThat(sut.uiState.value.editorBarcode).isEqualTo("12345678")
        verify(aapsLogger).info(LTag.HTTP, "Open Food Facts lookup started for barcode=12345678")
        verify(aapsLogger).error(LTag.HTTP, "Open Food Facts lookup failed: http_status=503")
    }

    @Test
    fun `shows Open Food Facts API error name in editor`() = runBlocking<Unit> {
        whenever(openFoodFactsClient.findByBarcode("3329770077003"))
            .thenReturn(
                OpenFoodFactsResult.Failed(
                    diagnostic = "http_status=404",
                    message = "Product found with a different product type"
                )
            )
        build(client = false)
        runPending()
        sut.openEditor()

        sut.onBarcodeScanEvent(FoodBarcodeScanEvent.Scanned("3329770077003"))
        runPending()

        assertThat(sut.uiState.value.barcodeLookupStatus).isEqualTo(FoodBarcodeLookupStatus.LookupFailed)
        assertThat(sut.uiState.value.barcodeLookupError).isEqualTo("Product found with a different product type")
        assertThat(sut.uiState.value.editorBarcode).isEqualTo("3329770077003")
    }

    @Test
    fun `shows guidance when the product has no food data`() = runBlocking<Unit> {
        whenever(openFoodFactsClient.findByBarcode("4840022006569"))
            .thenReturn(OpenFoodFactsResult.NoData)
        build(client = false)
        runPending()
        sut.openEditor()

        sut.onBarcodeScanEvent(FoodBarcodeScanEvent.Scanned("4840022006569"))
        runPending()

        assertThat(sut.uiState.value.barcodeLookupStatus).isEqualTo(FoodBarcodeLookupStatus.NoData)
        assertThat(sut.uiState.value.editorBarcode).isEqualTo("4840022006569")
        verify(aapsLogger).info(LTag.HTTP, "Open Food Facts product found without importable food data")
    }

    @Test
    fun `barcode lookup is ignored when the editor is editing an existing food`() = runBlocking<Unit> {
        build(client = false)
        runPending()
        sut.openEditor(FD(id = 3, name = "Oat drink", portion = 100.0, carbs = BigDecimal.fromInt(6)))

        sut.onBarcodeScanEvent(FoodBarcodeScanEvent.Scanned("12345678"))
        runPending()

        verify(openFoodFactsClient, never()).findByBarcode(any())
    }

    @Test
    fun `scanner failure is shown in editor state`() {
        build(client = false)
        val error = IllegalStateException("scanner unavailable")

        sut.openEditor()
        sut.onBarcodeScanEvent(FoodBarcodeScanEvent.Failed(error))

        assertThat(sut.uiState.value.barcodeLookupStatus).isEqualTo(FoodBarcodeLookupStatus.ScannerFailed)
        verify(aapsLogger).error(LTag.UI, "Barcode scanner failed", error)
    }

    @Test
    fun `closeEditor hides the editor`() {
        build(client = false)
        sut.openEditor(null)
        sut.closeEditor()

        assertThat(sut.uiState.value.showEditor).isFalse()
    }

    // ----- Who can change food -----

    @Test
    fun `the master can change food`() {
        build(client = false)
        runPending()

        assertThat(sut.uiState.value.editAllowed).isTrue()
        assertThat(sut.uiState.value.readOnlyReason).isNull()
    }

    @Test
    fun `a paired client with a reachable master and the caregiver role can change food`() {
        build(client = true)
        runPending()

        assertThat(sut.uiState.value.editAllowed).isTrue()
    }

    /** Each reason that keeps a client from reaching the master makes the list read-only, and says why. */
    @Test
    fun `a client that cannot reach the master only shows the food`() {
        build(client = true)

        paired.value = false
        runPending()
        assertThat(sut.uiState.value.editAllowed).isFalse()
        assertThat(sut.uiState.value.readOnlyReason).isEqualTo("not paired")

        paired.value = true
        reachable.value = false
        runPending()
        assertThat(sut.uiState.value.readOnlyReason).isEqualTo("master offline")

        reachable.value = true
        role.value = ClientRole.MealAssistant
        runPending()
        assertThat(sut.uiState.value.readOnlyReason).isEqualTo("role")

        role.value = ClientRole.Caregiver
        runPending()
        assertThat(sut.uiState.value.editAllowed).isTrue()
    }

    // ----- Saving and removing go through the master -----

    @Test
    fun `saving sends the food to the master and closes the editor when it is stored`() = runBlocking<Unit> {
        whenever(batchExecutor.prepare(any(), eq(Sources.Food), any())).thenReturn(ActionProgress.Prepared(id = 7))
        whenever(batchExecutor.commit(eq(7L), eq(Sources.Food), any(), any())).thenReturn(ActionProgress.Applied)
        build(client = true)
        runPending()
        val food = FD(
            id = 3,
            name = "Apple",
            portion = 100.0,
            carbs = BigDecimal.parseString("12.3"),
            sugars = BigDecimal.parseString("5.1"),
            fat = BigDecimal.parseString("1.2"),
            protein = BigDecimal.parseString("2.3"),
            gi = 2,
            ids = IDs(nightscoutId = "f1")
        )
        sut.openEditor(food)
        sut.updateEditorCarbs("14.3")
        sut.updateEditorSugars("6.2")
        sut.updateEditorFat("10.6")
        sut.updateEditorProtein("57.5")

        sut.saveFood()
        runPending()

        val captor = argumentCaptor<List<BatchAction>>()
        verify(batchExecutor).prepare(captor.capture(), eq(Sources.Food), eq("Edit Food"))
        val save = captor.firstValue.single() as BatchAction.FoodSave
        assertThat(save.food).isEqualTo(BatchAction.Remove.Ref(nsId = "f1", localId = 3))
        assertThat(save.carbs.toStringExpanded()).isEqualTo("14.3")
        assertThat(save.sugars?.toStringExpanded()).isEqualTo("6.2")
        assertThat(save.fat?.toStringExpanded()).isEqualTo("10.6")
        assertThat(save.protein?.toStringExpanded()).isEqualTo("57.5")
        verify(persistenceLayer, never()).insertOrUpdateFood(any())
        assertThat(sut.uiState.value.showEditor).isFalse()
        assertThat(sut.uiState.value.isSaving).isFalse()
    }

    @Test
    fun `a refused save keeps the editor open and says why`() = runBlocking<Unit> {
        whenever(batchExecutor.prepare(any(), eq(Sources.Food), any())).thenReturn(ActionProgress.Rejected(FailureReason.ExecutionFailed, "no"))
        build(client = false)
        runPending()
        sut.openEditor(null)
        sut.updateEditorName("Pear")

        sut.saveFood()
        runPending()

        verify(rxBus).send(any<EventShowDialog.Ok>())
        assertThat(sut.uiState.value.showEditor).isTrue()
    }

    @Test
    fun `nothing is sent while food cannot be changed`() = runBlocking<Unit> {
        paired.value = false
        build(client = true)
        runPending()
        sut.openEditor(null)
        sut.updateEditorName("Pear")

        sut.saveFood()
        runPending()

        verify(batchExecutor, never()).prepare(any(), any(), any())
    }

    @Test
    fun `removing asks the master to describe the removal`() = runBlocking<Unit> {
        whenever(batchExecutor.prepare(any(), eq(Sources.Food), any())).thenReturn(ActionProgress.Prepared(id = 9))
        build(client = false)
        runPending()
        sut.openEditor(FD(id = 3, name = "Apple", portion = 100.0, carbs = BigDecimal.fromInt(12), ids = IDs(nightscoutId = "f1")))

        sut.deleteAndCloseEditor()
        runPending()

        val captor = argumentCaptor<List<BatchAction>>()
        verify(batchExecutor).prepare(captor.capture(), eq(Sources.Food), any())
        val remove = captor.firstValue.single() as BatchAction.Remove
        assertThat(remove.kind).isEqualTo(BatchAction.Remove.Kind.FOOD)
        assertThat(remove.records).containsExactly(BatchAction.Remove.Ref(nsId = "f1", localId = 3))
        assertThat(sut.removal.confirmation.value?.id).isEqualTo(9)
        assertThat(sut.uiState.value.showEditor).isFalse()
    }

    @Test
    fun `gram food scales from configured portion`() {
        val food = FD(id = 1, name = "Juice", portion = 100.0, unit = "g", carbs = BigDecimal.fromInt(12))

        assertThat(FoodCalculator().calculateCarbs(food, "50").compareTo(BigDecimal.fromInt(6))).isEqualTo(0)
    }

    @Test
    fun `piece food scales from configured portion`() {
        val food = FD(id = 1, name = "Apple", portion = 2.0, unit = "pcs", carbs = BigDecimal.fromInt(12))

        assertThat(FoodCalculator().calculateCarbs(food, "1").compareTo(BigDecimal.fromInt(6))).isEqualTo(0)
    }

    @Test
    fun `unsupported unit and zero portion contribute zero`() {
        val unsupported = FD(id = 1, name = "Milk", portion = 250.0, unit = "ml", carbs = BigDecimal.fromInt(12))
        val zeroPortion = FD(id = 2, name = "Bread", portion = 0.0, unit = "g", carbs = BigDecimal.fromInt(12))

        assertThat(FoodCalculator().calculateCarbs(unsupported, "100").compareTo(BigDecimal.fromInt(0))).isEqualTo(0)
        assertThat(FoodCalculator().calculateCarbs(zeroPortion, "100").compareTo(BigDecimal.fromInt(0))).isEqualTo(0)
    }

    @Test
    fun `new gram and piece entries use their defaults`() {
        build(client = false)
        val gram = FD(id = 1, name = "Rice", portion = 100.0, unit = "g", carbs = BigDecimal.fromInt(12))
        val piece = FD(id = 2, name = "Cookie", portion = 2.0, unit = "pcs", carbs = BigDecimal.fromInt(12))

        sut.openCalculator(gram)
        assertThat(sut.uiState.value.calculatorEntries.single().quantityText).isEqualTo("0")

        sut.closeCalculator()
        sut.openCalculator(piece)
        assertThat(sut.uiState.value.calculatorEntries.single().quantityText).isEqualTo("1")
    }

    @Test
    fun `quantity removal and total updates are transient`() {
        build(client = false)
        val first = FD(id = 1, name = "Rice", portion = 100.0, unit = "g", carbs = BigDecimal.fromInt(12))
        val second = FD(id = 2, name = "Apple", portion = 2.0, unit = "pcs", carbs = BigDecimal.fromInt(12))

        sut.openCalculator(first)
        sut.updateCalculatorQuantity(first.id, "50")
        sut.openCalculator(second)

        assertThat(sut.uiState.value.calculatorEntries).hasSize(2)
        assertThat(sut.uiState.value.calculatorTotal).isEqualTo(12)

        sut.updateCalculatorQuantity(first.id, "25")
        assertThat(sut.uiState.value.calculatorTotal).isEqualTo(9)

        sut.removeCalculatorFood(first.id)
        assertThat(sut.uiState.value.calculatorEntries).hasSize(1)
        assertThat(sut.uiState.value.calculatorTotal).isEqualTo(6)
    }

    @Test
    fun `final sum is rounded half up once`() {
        val entries = listOf(
            FoodCalculatorEntry(FD(id = 1, name = "One", portion = 1.0, unit = "g", carbs = BigDecimal.fromInt(104)), "1", BigDecimal.parseString("10.4")),
            FoodCalculatorEntry(FD(id = 2, name = "Two", portion = 1.0, unit = "g", carbs = BigDecimal.fromInt(105)), "1", BigDecimal.parseString("10.5"))
        )

        assertThat(FoodCalculator().totalCarbs(entries)).isEqualTo(21)
    }

    @Test
    fun `continue sends rounded total and selected food notes`() {
        build(client = false)
        val first = FD(id = 1, name = "Rice", portion = 100.0, unit = "g", carbs = BigDecimal.fromInt(12))
        sut.openCalculator(first)
        sut.updateCalculatorQuantity(first.id, "50")
        var navigatedCarbs = -1
        var navigatedNotes = ""

        sut.continueCalculator { carbs, notes ->
            navigatedCarbs = carbs
            navigatedNotes = notes
        }

        assertThat(navigatedCarbs).isEqualTo(6)
        assertThat(navigatedNotes).contains("Rice")
        assertThat(navigatedNotes).contains("6 g")
    }

    @Test
    fun `close calculator removes transient state`() {
        build(client = false)
        sut.openCalculator(FD(id = 1, name = "Rice", portion = 100.0, unit = "g", carbs = BigDecimal.fromInt(12)))
        sut.closeCalculator()

        assertThat(sut.uiState.value.showCalculator).isFalse()
        assertThat(sut.uiState.value.calculatorCollapsed).isFalse()
        assertThat(sut.uiState.value.calculatorEntries).isEmpty()
        assertThat(sut.uiState.value.calculatorTotal).isEqualTo(0)
    }

    @Test
    fun `return to food list preserves entries and lets another food be added`() {
        build(client = false)
        val first = FD(id = 1, name = "Rice", portion = 100.0, unit = "g", carbs = BigDecimal.fromInt(12))
        val second = FD(id = 2, name = "Apple", portion = 2.0, unit = "pcs", carbs = BigDecimal.fromInt(12))

        sut.openCalculator(first)
        sut.updateCalculatorQuantity(first.id, "50")
        sut.returnToFoodList()

        assertThat(sut.uiState.value.showCalculator).isFalse()
        assertThat(sut.uiState.value.calculatorCollapsed).isTrue()
        assertThat(sut.uiState.value.calculatorEntries).hasSize(1)
        assertThat(sut.uiState.value.calculatorEntries.single().quantityText).isEqualTo("50")

        sut.openCalculator(second)

        assertThat(sut.uiState.value.showCalculator).isTrue()
        assertThat(sut.uiState.value.calculatorCollapsed).isFalse()
        assertThat(sut.uiState.value.calculatorEntries).hasSize(2)
        assertThat(sut.uiState.value.calculatorTotal).isEqualTo(12)
    }

    @Test
    fun `collapsed calculator reopens with selected foods and quantities`() {
        build(client = false)
        val food = FD(id = 1, name = "Rice", portion = 100.0, unit = "g", carbs = BigDecimal.fromInt(12))
        sut.openCalculator(food)
        sut.updateCalculatorQuantity(food.id, "50")
        sut.returnToFoodList()

        sut.expandCalculator()

        val state = sut.uiState.value
        assertThat(state.showCalculator).isTrue()
        assertThat(state.calculatorCollapsed).isFalse()
        assertThat(state.calculatorEntries.single().quantityText).isEqualTo("50")
        assertThat(state.calculatorTotal).isEqualTo(6)
    }

    @Test
    fun `opening the same food again keeps its quantity`() {
        build(client = false)
        val food = FD(id = 1, name = "Rice", portion = 100.0, unit = "g", carbs = BigDecimal.fromInt(12))

        sut.openCalculator(food)
        sut.updateCalculatorQuantity(food.id, "75")
        sut.returnToFoodList()
        sut.openCalculator(food)

        assertThat(sut.uiState.value.calculatorEntries).hasSize(1)
        assertThat(sut.uiState.value.calculatorEntries.single().quantityText).isEqualTo("75")
    }
}
