package app.aaps.implementation.bolus

import app.aaps.core.data.model.BS
import app.aaps.core.data.model.CAL
import app.aaps.core.data.model.FD
import app.aaps.core.data.model.IDs
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.data.ui.ConfirmationRole
import app.aaps.core.interfaces.bolus.BatchAction
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.calibration.AddEntryResult
import app.aaps.core.interfaces.calibration.Calibration
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.source.XDripSource
import app.aaps.core.interfaces.sync.XDripBroadcast
import app.aaps.core.interfaces.utils.Translator
import app.aaps.core.ui.CoreUiStrings
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * [MasterRecordWriter] is where a removal and a calibration actually happen, for the master's own screens and for
 * every paired client. A client sends only Nightscout ids, so the master must find its own copies by them, must not
 * touch a record it does not have, and must say so in the confirmation the client shows.
 */
class MasterRecordWriterTest : TestBaseWithProfile() {

    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var translator: Translator
    @Mock lateinit var uel: UserEntryLogger
    @Mock lateinit var xDripSource: XDripSource
    @Mock lateinit var xDripBroadcast: XDripBroadcast
    @Mock lateinit var calibration: Calibration

    private lateinit var sut: MasterRecordWriter

    @BeforeEach
    fun setUp() {
        whenever(activePlugin.activeCalibration).thenReturn(calibration)
        sut = MasterRecordWriter(
            persistenceLayer, baseText, dateUtil, profileUtil, profileFunction, decimalFormatter, translator, activePlugin,
            uel, xDripSource, xDripBroadcast, aapsLogger
        )
    }

    private fun bolus(id: Long, nsId: String?, valid: Boolean = true) =
        BS(id = id, ids = IDs(nightscoutId = nsId), isValid = valid, timestamp = now, amount = 2.0, type = BS.Type.NORMAL, iCfg = someICfg)

    private fun relayed(vararg nsIds: String) = BatchAction.Remove(BatchAction.Remove.Kind.BOLUS, nsIds.map { BatchAction.Remove.Ref(nsId = it) })

    @Test
    fun `a relayed record the master has is described from the master's own copy`() = runTest {
        whenever(persistenceLayer.getBolusByNSId("ns1")).thenReturn(bolus(1L, "ns1"))

        val plan = sut.planRemovals(listOf(relayed("ns1")))

        assertThat(plan.found).isEqualTo(1)
        assertThat(plan.lines).hasSize(2)
        assertThat(plan.lines[0].role).isEqualTo(ConfirmationRole.PRIMARY)
        assertThat(plan.lines[0].text).contains("2")
    }

    @Test
    fun `a relayed record the master does not have, or has removed already, is counted and named`() = runTest {
        whenever(persistenceLayer.getBolusByNSId("ns1")).thenReturn(bolus(1L, "ns1"))
        whenever(persistenceLayer.getBolusByNSId("gone")).thenReturn(null)
        whenever(persistenceLayer.getBolusByNSId("removed")).thenReturn(bolus(2L, "removed", valid = false))

        val plan = sut.planRemovals(listOf(relayed("ns1", "gone", "removed")))

        assertThat(plan.found).isEqualTo(1)
        assertThat(plan.notHave).isEqualTo(2)
        assertThat(plan.lines.last().text).isEqualTo(baseText.gs(CoreUiStrings.remove_not_on_master, 2))
    }

    @Test
    fun `on the master's own screen a record removed in the meantime is left out without a word`() = runTest {
        whenever(persistenceLayer.getBolusById(5L)).thenReturn(null)

        val plan = sut.planRemovals(listOf(BatchAction.Remove(BatchAction.Remove.Kind.BOLUS, listOf(BatchAction.Remove.Ref(nsId = null, localId = 5L)))))

        assertThat(plan).isEqualTo(MasterRecordWriter.RemovalPlan(lines = emptyList(), found = 0, notHave = 0))
    }

    @Test
    fun `more than five records are shown as a count`() = runTest {
        val ids = (1..6).map { "ns$it" }
        ids.forEachIndexed { i, nsId -> whenever(persistenceLayer.getBolusByNSId(nsId)).thenReturn(bolus(i.toLong() + 1, nsId)) }

        val plan = sut.planRemovals(listOf(relayed(*ids.toTypedArray())))

        assertThat(plan.lines.map { it.text }).containsExactly(baseText.gs(CoreUiStrings.confirm_remove_multiple_items, 6))
    }

    @Test
    fun `remove invalidates the master's own copy found by its Nightscout id`() = runTest {
        whenever(persistenceLayer.getBolusByNSId("ns1")).thenReturn(bolus(1L, "ns1"))

        sut.remove(listOf(relayed("ns1")), Sources.NSClient)

        verify(persistenceLayer).invalidateBolus(eq(1L), eq(Action.BOLUS_REMOVED), eq(Sources.NSClient), anyOrNull(), any())
    }

    @Test
    fun `remove skips a record that is already removed`() = runTest {
        whenever(persistenceLayer.getBolusByNSId("ns1")).thenReturn(bolus(1L, "ns1", valid = false))

        sut.remove(listOf(relayed("ns1")), Sources.NSClient)

        verify(persistenceLayer, never()).invalidateBolus(any(), any(), any(), anyOrNull(), any())
    }

    @Test
    fun `on the master's own screen a record is found by its local id`() = runTest {
        whenever(persistenceLayer.getBolusById(7L)).thenReturn(bolus(7L, null))

        sut.remove(listOf(BatchAction.Remove(BatchAction.Remove.Kind.BOLUS, listOf(BatchAction.Remove.Ref(nsId = null, localId = 7L)))), Sources.Treatments)

        verify(persistenceLayer).invalidateBolus(eq(7L), eq(Action.BOLUS_REMOVED), eq(Sources.Treatments), anyOrNull(), any())
    }

    @Test
    fun `a calibration entry is removed through the calibration table`() = runTest {
        val entry = CAL(id = 3L, ids = IDs(nightscoutId = "cal3"), timestamp = now, fingerstickMgdl = 110.0, sensorMgdlAtPairing = 100.0)
        whenever(persistenceLayer.getCalibrationEntryByNSId("cal3")).thenReturn(entry)

        sut.remove(listOf(BatchAction.Remove(BatchAction.Remove.Kind.CALIBRATION, listOf(BatchAction.Remove.Ref(nsId = "cal3")))), Sources.NSClient)

        verify(persistenceLayer).invalidateCalibrationEntry(eq(3L), eq(Action.CALIBRATION_REMOVED), eq(Sources.NSClient), anyOrNull(), any())
    }

    @Test
    fun `the start events are matched by the master's own text`() = runTest {
        sut.removeStartEvents(Sources.NSClient)

        verify(persistenceLayer).invalidateTherapyEventsWithNote(baseText.gs(CoreUiStrings.androidaps_start), Action.RESTART_EVENTS_REMOVED, Sources.NSClient)
    }

    @Test
    fun `a calibration the master cannot take now is refused with its reason`() = runTest {
        whenever(calibration.checkPreconditions()).thenReturn(AddEntryResult.Rejected.NoSession)

        assertThat(sut.calibrationRefusal()).isEqualTo(baseText.gs(CoreUiStrings.cal_reject_no_session))
    }

    @Test
    fun `a calibration the master can take is not refused`() = runTest {
        whenever(calibration.checkPreconditions()).thenReturn(AddEntryResult.Accepted)

        assertThat(sut.calibrationRefusal()).isNull()
    }

    @Test
    fun `a stored calibration is logged and also sent to xDrip when xDrip is the BG source`() = runTest {
        whenever(calibration.addEntry(eq(120.0), any())).thenReturn(AddEntryResult.Accepted)
        whenever(xDripSource.isEnabled()).thenReturn(true)
        var failure: MasterActionExecutor.Failure? = null

        sut.addCalibration(BatchAction.Calibration(120.0), Sources.NSClient) { failure = it }

        assertThat(failure).isNull()
        verify(uel).log(eq(Action.CALIBRATION), eq(Sources.NSClient), anyOrNull(), any<ValueWithUnit>())
        verify(xDripBroadcast).sendCalibration(any())
    }

    @Test
    fun `a calibration refused when it is stored reports the reason`() = runTest {
        whenever(calibration.addEntry(eq(120.0), any())).thenReturn(AddEntryResult.Rejected.NoSensorPair)
        var failure: MasterActionExecutor.Failure? = null

        sut.addCalibration(BatchAction.Calibration(120.0), Sources.NSClient) { failure = it }

        assertThat(failure?.comment).isEqualTo(baseText.gs(CoreUiStrings.cal_reject_no_pair))
        verify(xDripBroadcast, never()).sendCalibration(any())
    }

    // ----- Food: the master is the only phone that writes food, a client sends its change here -----

    private val apple = FD(id = 4L, ids = IDs(nightscoutId = "f1"), name = "Apple", portion = 100.0, carbs = 12.0, gi = 2)

    private fun save(food: BatchAction.Remove.Ref?, name: String = "Apple", carbs: Double = 14.0) =
        BatchAction.FoodSave(
            food = food, name = name, category = " Fruit ", subCategory = " ", portion = 150.0, unit = "g", carbs = carbs,
            fat = null, protein = 1.0, energy = 200.0
        )

    @Test
    fun `a food the master has is found by its Nightscout id and removed`() = runTest {
        whenever(persistenceLayer.getFoods()).thenReturn(listOf(apple))

        sut.remove(listOf(BatchAction.Remove(BatchAction.Remove.Kind.FOOD, listOf(BatchAction.Remove.Ref(nsId = "f1")))), Sources.NSClient)

        verify(persistenceLayer).invalidateFood(4L, Action.FOOD_REMOVED, Sources.NSClient)
    }

    @Test
    fun `a food removal is described by the food name and its carbs`() = runTest {
        whenever(persistenceLayer.getFoods()).thenReturn(listOf(apple))

        val plan = sut.planRemovals(listOf(BatchAction.Remove(BatchAction.Remove.Kind.FOOD, listOf(BatchAction.Remove.Ref(nsId = "f1")))))

        assertThat(plan.found).isEqualTo(1)
        assertThat(plan.lines[0].role).isEqualTo(ConfirmationRole.PRIMARY)
        assertThat(plan.lines[0].text).contains("Apple")
    }

    @Test
    fun `a change of a food keeps the values the screen does not show`() = runTest {
        whenever(persistenceLayer.getFoods()).thenReturn(listOf(apple))
        var failure: MasterActionExecutor.Failure? = null

        sut.saveFoods(listOf(save(BatchAction.Remove.Ref(nsId = "f1"))), Sources.NSClient) { failure = it }

        assertThat(failure).isNull()
        val captor = argumentCaptor<FD>()
        verify(persistenceLayer).insertOrUpdateFood(captor.capture())
        val stored = captor.firstValue
        assertThat(stored.id).isEqualTo(4L)
        assertThat(stored.ids.nightscoutId).isEqualTo("f1")
        assertThat(stored.gi).isEqualTo(2)
        assertThat(stored.carbs).isEqualTo(14.0)
        assertThat(stored.portion).isEqualTo(150.0)
        assertThat(stored.category).isEqualTo("Fruit")
        assertThat(stored.subCategory).isNull()
        assertThat(stored.fat).isNull()
        verify(uel).log(eq(Action.FOOD), eq(Sources.NSClient), eq("Apple"), any<List<ValueWithUnit>>())
    }

    @Test
    fun `a food without a reference is stored as a new food`() = runTest {
        sut.saveFoods(listOf(save(food = null, name = "Pear")), Sources.Food) { }

        val captor = argumentCaptor<FD>()
        verify(persistenceLayer).insertOrUpdateFood(captor.capture())
        assertThat(captor.firstValue.id).isEqualTo(0L)
        assertThat(captor.firstValue.ids.nightscoutId).isNull()
        assertThat(captor.firstValue.name).isEqualTo("Pear")
    }

    /** Storing it again would bring back a food that someone removed. */
    @Test
    fun `a change of a food the master does not have is refused and not stored`() = runTest {
        whenever(persistenceLayer.getFoods()).thenReturn(emptyList())
        var failure: MasterActionExecutor.Failure? = null

        val plan = sut.planFoodSaves(listOf(save(BatchAction.Remove.Ref(nsId = "gone"))))
        sut.saveFoods(listOf(save(BatchAction.Remove.Ref(nsId = "gone"))), Sources.NSClient) { failure = it }

        assertThat(plan.refusal).isEqualTo(baseText.gs(CoreUiStrings.food_not_on_master, "Apple"))
        assertThat(failure?.comment).isEqualTo(baseText.gs(CoreUiStrings.food_not_on_master, "Apple"))
        verify(persistenceLayer, never()).insertOrUpdateFood(any())
    }

    @Test
    fun `a food save is described by its name and carbs`() = runTest {
        val plan = sut.planFoodSaves(listOf(save(food = null, name = "Pear", carbs = 9.0)))

        assertThat(plan.refusal).isNull()
        assertThat(plan.lines).hasSize(2)
        assertThat(plan.lines[0].text).contains("Pear")
        assertThat(plan.lines[1].text).contains("9")
    }

    @Test
    fun `a food save with decimals shows the decimals`() = runTest {

        val plan = sut.planFoodSaves(listOf(save(food = null, name = "Pear", carbs = 14.8)))

        assertThat(plan.lines[1].text).contains("14.8")
    }

    private val chocolate = apple.copy(name = "Chocolate", barcode = "3017620422003", note = "for sport", fiber = 3.4, sugars = 56.3, image = "https://example.org/c.jpg")

    @Test
    fun `a change stores the barcode, the note, the fiber, the sugars and the picture that it carries`() = runTest {
        whenever(persistenceLayer.getFoods()).thenReturn(listOf(chocolate))

        sut.saveFoods(
            listOf(save(BatchAction.Remove.Ref(nsId = "f1"), carbs = 57.5).copy(barcode = "123", note = null, fiber = 4.0, sugars = 50.5, image = null)),
            Sources.NSClient
        ) { }

        val stored = argumentCaptor<FD>().apply { verify(persistenceLayer).insertOrUpdateFood(capture()) }.firstValue
        assertThat(stored.carbs).isEqualTo(57.5)
        assertThat(stored.barcode).isEqualTo("123")
        assertThat(stored.note).isNull()
        assertThat(stored.fiber).isEqualTo(4.0)
        assertThat(stored.sugars).isEqualTo(50.5)
        assertThat(stored.image).isNull()
    }

    /** An older client does not know these fields: its change must not remove them. */
    @Test
    fun `a change from an older client keeps the barcode, the note, the fiber, the sugars and the picture`() = runTest {
        whenever(persistenceLayer.getFoods()).thenReturn(listOf(chocolate))

        sut.saveFoods(listOf(save(BatchAction.Remove.Ref(nsId = "f1")).copy(newFieldsKnown = false)), Sources.NSClient) { }

        val stored = argumentCaptor<FD>().apply { verify(persistenceLayer).insertOrUpdateFood(capture()) }.firstValue
        assertThat(stored.barcode).isEqualTo("3017620422003")
        assertThat(stored.note).isEqualTo("for sport")
        assertThat(stored.fiber).isEqualTo(3.4)
        assertThat(stored.sugars).isEqualTo(56.3)
        assertThat(stored.image).isEqualTo("https://example.org/c.jpg")
    }
}
