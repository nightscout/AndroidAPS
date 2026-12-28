package app.aaps.ui.compose.foodManagement

import app.aaps.core.data.model.FD
import app.aaps.core.data.model.IDs
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.bolus.BatchAction
import app.aaps.core.interfaces.bolus.BatchExecutor
import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.clientcontrol.FailureReason
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventShowDialog
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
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

    private val paired = MutableStateFlow(true)
    private val reachable = MutableStateFlow(true)
    private val role = MutableStateFlow(ClientRole.Caregiver)
    @Mock private lateinit var preferences: Preferences

    private lateinit var sut: FoodManagementViewModel
    private val dispatcher = StandardTestDispatcher()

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
        return FoodManagementViewModel(persistenceLayer, aapsLogger, batchExecutor, nsClient, rh, rxBus, config, preferences).also { sut = it }
    }

    private fun runPending() = dispatcher.scheduler.advanceUntilIdle()

    @Test
    fun `default uiState is loading with empty filters`() {
        build(client = false)
        val state = sut.uiState.value
        assertThat(state.isLoading).isTrue()
        assertThat(state.searchQuery).isEmpty()
        assertThat(state.filterCategory).isEqualTo(GroupFilter.All)
        assertThat(state.filterSubCategory).isEqualTo(GroupFilter.All)
        assertThat(state.sortFoodsByName).isFalse()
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
        sut.setFilterSubCategory(GroupFilter.Named("Sub"))
        sut.setFilterCategory(GroupFilter.Named("Fruit"))

        val state = sut.uiState.value
        assertThat(state.filterCategory).isEqualTo(GroupFilter.Named("Fruit"))
        assertThat(state.filterSubCategory).isEqualTo(GroupFilter.All)
    }

    @Test
    fun `setFilterSubCategory updates the state`() {
        build(client = false)
        sut.setFilterSubCategory(GroupFilter.Named("Berries"))

        assertThat(sut.uiState.value.filterSubCategory).isEqualTo(GroupFilter.Named("Berries"))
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
        assertThat(state.editorFat).isEqualTo("0")
        assertThat(state.editorProtein).isEqualTo("1")
        assertThat(state.editorEnergy).isEqualTo("105")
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
        assertThat(state.editorSaveAttempted).isFalse()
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
        val food = FD(id = 3, name = "Apple", portion = 100.0, carbs = 12, gi = 2, ids = IDs(nightscoutId = "f1"))
        sut.openEditor(food)
        sut.updateEditorCarbs("14")
        sut.updateEditorFat("")

        sut.saveFood()
        runPending()

        val captor = argumentCaptor<List<BatchAction>>()
        verify(batchExecutor).prepare(captor.capture(), eq(Sources.Food), eq("Edit Food"))
        val save = captor.firstValue.single() as BatchAction.FoodSave
        assertThat(save.food).isEqualTo(BatchAction.Remove.Ref(nsId = "f1", localId = 3))
        assertThat(save.carbs).isEqualTo(14)
        assertThat(save.fat).isNull()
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
        sut.openEditor(FD(id = 3, name = "Apple", portion = 100.0, carbs = 12, ids = IDs(nightscoutId = "f1")))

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

    // ---- Filters "All / None / a group", the sort, and a filter left on an empty group ----

    private val apple = FD(id = 50, name = "apple", category = "Fruit", subCategory = "Fresh", portion = 100.0, unit = "g", carbs = 12)
    private val prune = FD(id = 51, name = "Prune", category = "Fruit", portion = 100.0, unit = "g", carbs = 60)
    private val nut = FD(id = 52, name = "Écrou salé", portion = 100.0, unit = "g", carbs = 1)

    /** A screen that has loaded [foods] (the database gives the newest first). */
    private fun screenWith(vararg foods: FD, changes: Flow<List<FD>> = emptyFlow()): FoodManagementViewModel {
        runBlocking { whenever(persistenceLayer.getFoods()).thenReturn(foods.toList()) }
        whenever(persistenceLayer.observeChanges(FD::class)).thenReturn(changes)
        whenever(config.AAPSCLIENT).thenReturn(false)
        val vm = FoodManagementViewModel(persistenceLayer, aapsLogger, batchExecutor, nsClient, rh, rxBus, config, preferences)
        dispatcher.scheduler.runCurrent()
        return vm
    }

    /** Keeps [flow] collected, as the screen does: the derived lists are only computed while shown. */
    private fun <T> shown(flow: StateFlow<T>): StateFlow<T> {
        CoroutineScope(dispatcher).launch { flow.collect {} }
        dispatcher.scheduler.runCurrent()
        return flow
    }

    @Test
    fun `the None category shows only the foods without a category`() {
        val vm = screenWith(nut, prune, apple)
        val foods = shown(vm.filteredFoods)

        vm.setFilterCategory(GroupFilter.None)
        dispatcher.scheduler.runCurrent()

        assertThat(foods.value.map { it.name }).containsExactly("Écrou salé")
        assertThat(shown(vm.categoryChoices).value).isEqualTo(GroupChoices(listOf("Fruit"), hasNone = true))
    }

    @Test
    fun `the None subcategory shows the foods of the category without a subcategory`() {
        val vm = screenWith(nut, prune, apple)
        val foods = shown(vm.filteredFoods)
        val subChoices = shown(vm.subCategoryChoices)

        vm.setFilterCategory(GroupFilter.Named("Fruit"))
        dispatcher.scheduler.runCurrent()
        assertThat(subChoices.value).isEqualTo(GroupChoices(listOf("Fresh"), hasNone = true))

        vm.setFilterSubCategory(GroupFilter.None)
        dispatcher.scheduler.runCurrent()
        assertThat(foods.value.map { it.name }).containsExactly("Prune")
    }

    @Test
    fun `the foods are newest first or A to Z, and the choice is kept`() {
        val vm = screenWith(nut, prune, apple)
        val foods = shown(vm.filteredFoods)
        assertThat(foods.value.map { it.name }).containsExactly("Écrou salé", "Prune", "apple").inOrder()

        vm.setSortFoodsByName(true)
        dispatcher.scheduler.runCurrent()

        assertThat(foods.value.map { it.name }).containsExactly("apple", "Écrou salé", "Prune").inOrder()
        verify(preferences).put(BooleanNonKey.FoodSortByName, true)
    }

    @Test
    fun `the sort chosen before is used when the screen opens`() {
        whenever(preferences.get(BooleanNonKey.FoodSortByName)).thenReturn(true)

        val vm = screenWith(nut, prune, apple)

        assertThat(vm.uiState.value.sortFoodsByName).isTrue()
        assertThat(shown(vm.filteredFoods).value.map { it.name }).containsExactly("apple", "Écrou salé", "Prune").inOrder()
    }

    @Test
    fun `a category filter is removed when its last food moves to another category`() {
        val changes = MutableSharedFlow<List<FD>>(extraBufferCapacity = 1)
        val cake = FD(id = 40, name = "Cake", category = "Bakery", subCategory = "Sweet", portion = 100.0, unit = "g", carbs = 50)
        val vm = screenWith(cake, nut, changes = changes)
        vm.setFilterCategory(GroupFilter.Named("Bakery"))
        vm.setFilterSubCategory(GroupFilter.Named("Sweet"))

        runBlocking { whenever(persistenceLayer.getFoods()).thenReturn(listOf(cake.copy(category = "Dessert"), nut)) }
        changes.tryEmit(emptyList())
        dispatcher.scheduler.advanceTimeBy(1_100)
        dispatcher.scheduler.runCurrent()

        assertThat(vm.uiState.value.filterCategory).isEqualTo(GroupFilter.All)
        assertThat(vm.uiState.value.filterSubCategory).isEqualTo(GroupFilter.All)
    }

    @Test
    fun `a category filter stays while it still has foods`() {
        val changes = MutableSharedFlow<List<FD>>(extraBufferCapacity = 1)
        val cake = FD(id = 40, name = "Cake", category = "Bakery", portion = 100.0, unit = "g", carbs = 50)
        val bun = FD(id = 41, name = "Bun", category = "Bakery", portion = 100.0, unit = "g", carbs = 55)
        val vm = screenWith(cake, bun, changes = changes)
        vm.setFilterCategory(GroupFilter.Named("Bakery"))

        runBlocking { whenever(persistenceLayer.getFoods()).thenReturn(listOf(cake.copy(category = "Dessert"), bun)) }
        changes.tryEmit(emptyList())
        dispatcher.scheduler.advanceTimeBy(1_100)
        dispatcher.scheduler.runCurrent()

        assertThat(vm.uiState.value.filterCategory).isEqualTo(GroupFilter.Named("Bakery"))
    }

    // ---- Editor: the groups already used are proposed, and kept with their spelling ----

    @Test
    fun `the categories proposed are the ones used, once each, A to Z`() {
        val vm = screenWith(
            apple, prune, nut,
            FD(id = 53, name = "Bun", category = "Bakery", portion = 100.0, unit = "g", carbs = 55),
            FD(id = 54, name = "Kiwi", category = "fruit ", portion = 100.0, unit = "g", carbs = 10),
            FD(id = 55, name = "Pepper", category = "Épices", portion = 100.0, unit = "g", carbs = 2),
        )

        assertThat(vm.categorySuggestions()).containsExactly("Bakery", "Épices", "Fruit").inOrder()
    }

    @Test
    fun `only the subcategories of the chosen category are proposed`() {
        val vm = screenWith(apple, prune, FD(id = 53, name = "Bun", category = "Bakery", subCategory = "Sweet", portion = 100.0, unit = "g", carbs = 55))

        assertThat(vm.subCategoriesOf(" fruit")).containsExactly("Fresh")
        assertThat(vm.subCategoriesOf("")).isEmpty()
    }

    @Test
    fun `a group typed with other capitals is saved with the spelling already used`() {
        stubSaveApplied()
        val vm = screenWith(apple)
        vm.openEditor(null)
        vm.updateEditorName("Pear")
        vm.updateEditorCategory("fruit ")
        vm.updateEditorSubCategory("FRESH")
        vm.updateEditorCarbs("10")

        vm.saveFood()
        dispatcher.scheduler.runCurrent()

        val saved = savedFood()
        assertThat(saved.category).isEqualTo("Fruit")
        assertThat(saved.subCategory).isEqualTo("Fresh")
    }

    @Test
    fun `a new group is saved as typed, and an empty one as no group`() {
        stubSaveApplied()
        val vm = screenWith(apple)
        vm.openEditor(null)
        vm.updateEditorName("Crisps")
        vm.updateEditorCategory(" Snacks ")
        vm.updateEditorSubCategory(" ")

        vm.saveFood()
        dispatcher.scheduler.runCurrent()

        val saved = savedFood()
        assertThat(saved.category).isEqualTo("Snacks")
        assertThat(saved.subCategory).isNull()
    }

    private fun stubSaveApplied() = runBlocking<Unit> {
        whenever(batchExecutor.prepare(any(), eq(Sources.Food), any())).thenReturn(ActionProgress.Prepared(id = 7))
        whenever(batchExecutor.commit(eq(7L), eq(Sources.Food), any(), any())).thenReturn(ActionProgress.Applied)
    }

    /** The food that the save sent to the master. */
    private fun savedFood(): BatchAction.FoodSave {
        val captor = argumentCaptor<List<BatchAction>>()
        runBlocking { verify(batchExecutor).prepare(captor.capture(), eq(Sources.Food), any()) }
        return captor.firstValue.single() as BatchAction.FoodSave
    }
}
