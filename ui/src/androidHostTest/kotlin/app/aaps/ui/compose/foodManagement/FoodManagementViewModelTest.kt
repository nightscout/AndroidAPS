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
        return FoodManagementViewModel(persistenceLayer, aapsLogger, batchExecutor, nsClient, rh, rxBus, config).also { sut = it }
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
        val food = FD(id = 3, name = "Apple", portion = 100.0, carbs = 12.0, gi = 2, ids = IDs(nightscoutId = "f1"))
        sut.openEditor(food)
        sut.updateEditorCarbs("14")
        sut.updateEditorFat("")

        sut.saveFood()
        runPending()

        val captor = argumentCaptor<List<BatchAction>>()
        verify(batchExecutor).prepare(captor.capture(), eq(Sources.Food), eq("Edit Food"))
        val save = captor.firstValue.single() as BatchAction.FoodSave
        assertThat(save.food).isEqualTo(BatchAction.Remove.Ref(nsId = "f1", localId = 3))
        assertThat(save.carbs).isEqualTo(14.0)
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
        sut.openEditor(FD(id = 3, name = "Apple", portion = 100.0, carbs = 12.0, ids = IDs(nightscoutId = "f1")))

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

    // region decimals and the new fields

    private val chocolate = FD(
        id = 7, name = "Chocolate", portion = 100.0, carbs = 57.5, fat = 31.0, protein = 6.3, energy = 2252.0,
        barcode = "3017620422003", image = "https://example.org/c.jpg", note = "for sport", fiber = 3.4, sugars = 56.3,
        ids = IDs(nightscoutId = "c1")
    )

    @Test
    fun `openEditor shows the decimals and the note of the food`() {
        build(client = false)
        sut.openEditor(chocolate)

        val state = sut.uiState.value
        assertThat(state.editorCarbs).isEqualTo("57.5")
        assertThat(state.editorFat).isEqualTo("31")
        assertThat(state.editorProtein).isEqualTo("6.3")
        assertThat(state.editorEnergy).isEqualTo("2252")
        assertThat(state.editorNote).isEqualTo("for sport")
    }

    @Test
    fun `saving keeps decimals typed with a comma, the note, and the fields the editor does not show`() = runBlocking<Unit> {
        whenever(batchExecutor.prepare(any(), eq(Sources.Food), any())).thenReturn(ActionProgress.Prepared(id = 7))
        whenever(batchExecutor.commit(eq(7L), eq(Sources.Food), any(), any())).thenReturn(ActionProgress.Applied)
        build(client = false)
        runPending()
        sut.openEditor(chocolate)
        sut.updateEditorCarbs("14,8")
        sut.updateEditorFat("")
        sut.updateEditorNote("  half a bar  ")

        sut.saveFood()
        runPending()

        val captor = argumentCaptor<List<BatchAction>>()
        verify(batchExecutor).prepare(captor.capture(), eq(Sources.Food), eq("Edit Food"))
        val save = captor.firstValue.single() as BatchAction.FoodSave
        assertThat(save.carbs).isEqualTo(14.8)
        assertThat(save.fat).isNull()
        assertThat(save.protein).isEqualTo(6.3)
        assertThat(save.note).isEqualTo("half a bar")
        assertThat(save.barcode).isEqualTo("3017620422003")
        assertThat(save.image).isEqualTo("https://example.org/c.jpg")
        assertThat(save.fiber).isEqualTo(3.4)
        assertThat(save.sugars).isEqualTo(56.3)
        assertThat(save.newFieldsKnown).isTrue()
    }

    @Test
    fun `the wizard gets whole grams`() {
        assertThat(FoodValues.wizardCarbs(14.5)).isEqualTo(15)
        assertThat(FoodValues.wizardCarbs(14.4)).isEqualTo(14)
    }

    @Test
    fun `a value that is negative or not a number is not read`() {
        assertThat(FoodValues.parse("-1")).isNull()
        assertThat(FoodValues.parse("abc")).isNull()
        assertThat(FoodValues.parse("")).isNull()
        assertThat(FoodValues.parse(" 0,4 ")).isEqualTo(0.4)
    }

    // endregion
}
