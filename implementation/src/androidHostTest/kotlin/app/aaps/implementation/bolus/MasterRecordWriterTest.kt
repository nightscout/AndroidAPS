package app.aaps.implementation.bolus

import app.aaps.core.data.model.BS
import app.aaps.core.data.model.CAL
import app.aaps.core.data.model.FD
import app.aaps.core.data.model.IDs
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.data.ui.ConfirmationLine
import app.aaps.core.data.ui.ConfirmationRole
import app.aaps.core.interfaces.bolus.BatchAction
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.calibration.AddEntryResult
import app.aaps.core.interfaces.calibration.Calibration
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.CalibrationMode
import app.aaps.core.interfaces.source.CgmSecondSensor.SwitchOffer
import app.aaps.core.interfaces.source.CgmSecondSensorSwitch
import app.aaps.core.interfaces.source.PromotionRejectReason
import app.aaps.core.interfaces.source.PromotionResult
import app.aaps.core.interfaces.source.SwitchPreview
import app.aaps.core.interfaces.utils.Translator
import app.aaps.core.ui.CoreUiStrings
import app.aaps.implementation.ImplementationStrings
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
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

    /** The active calibration plugin, as the Linear one: a real plugin, not the default one that stores nothing. */
    private val calibration: Calibration = calibrationPlugin(defaultPlugin = false)

    private fun calibrationPlugin(defaultPlugin: Boolean): Calibration {
        val plugin = mock<PluginBase>(extraInterfaces = arrayOf(Calibration::class))
        whenever(plugin.pluginDescription).thenReturn(PluginDescription().apply { this.defaultPlugin = defaultPlugin })
        return plugin as Calibration
    }

    private lateinit var sut: MasterRecordWriter

    @BeforeEach
    fun setUp() {
        whenever(activePlugin.activeCalibration).thenReturn(calibration)
        sut = MasterRecordWriter(
            persistenceLayer, baseText, dateUtil, profileUtil, profileFunction, decimalFormatter, translator, activePlugin,
            uel, aapsLogger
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

    // ----- switch to the second CGM sensor -----

    private val question = listOf(ConfirmationLine(ConfirmationRole.PRIMARY, "Switch to the pre-soak sensor?"))

    /** A CGM source with a second sensor. Its texts are the names of the results. */
    private fun sourceWithSecondSensor(): CgmSecondSensorSwitch {
        val source = mock<BgSource>(extraInterfaces = arrayOf(CgmSecondSensorSwitch::class))
        whenever(activePlugin.activeBgSource).thenReturn(source)
        return (source as CgmSecondSensorSwitch).also { switch ->
            whenever(switch.switchResultText(any())).thenAnswer { "text of ${it.arguments[0]}" }
        }
    }

    /** Only the early switch gives up a rule of the source, and only it was confirmed with that warning. */
    @Test
    fun `the plan of the switch has the text of the source and its kind`() = runTest {
        val source = sourceWithSecondSensor()
        for ((offer, early) in listOf(SwitchOffer.NORMAL to false, SwitchOffer.EARLY to true, SwitchOffer.SENSOR_OUT to false)) {
            whenever(source.previewSwitch()).thenReturn(SwitchPreview.Offered(offer, question))

            assertThat(sut.planSecondSensorSwitch()).isEqualTo(MasterRecordWriter.SecondSensorSwitchPlan(question, allowEarly = early, refusal = null))
        }
        verify(source, never()).promoteStagingToProduction(any())
    }

    @Test
    fun `a switch that the source refuses now has its reason`() = runTest {
        val source = sourceWithSecondSensor()
        val reason = PromotionRejectReason.STAGING_NO_RECENT_GLUCOSE
        whenever(source.previewSwitch()).thenReturn(SwitchPreview.Refused(reason))

        assertThat(sut.planSecondSensorSwitch().refusal).isEqualTo("text of ${PromotionResult.Rejected(reason)}")
    }

    /** The source was changed on the master, and the client has not heard of it yet. */
    @Test
    fun `a source without a second sensor refuses the switch`() = runTest {
        bgSource(CalibrationMode.AAPS)
        var failure: MasterActionExecutor.Failure? = null

        assertThat(sut.planSecondSensorSwitch().refusal).isEqualTo(baseText.gs(ImplementationStrings.second_sensor_switch_none))
        sut.switchToSecondSensor(allowEarly = false, Sources.NSClient) { failure = it }

        assertThat(failure?.comment).isEqualTo(baseText.gs(ImplementationStrings.second_sensor_switch_none))
    }

    @Test
    fun `a switch that is done reports nothing`() = runTest {
        val source = sourceWithSecondSensor()
        whenever(source.promoteStagingToProduction(any())).thenReturn(PromotionResult.Ok)
        var failure: MasterActionExecutor.Failure? = null

        sut.switchToSecondSensor(allowEarly = true, Sources.NSClient) { failure = it }

        assertThat(failure).isNull()
        verify(source).promoteStagingToProduction(true)
    }

    /** Done with a problem must not reach a client as "not applied". */
    @Test
    fun `a switch refused at the end and a switch done with a problem are told apart`() = runTest {
        val source = sourceWithSecondSensor()
        for ((result, partial) in listOf(
            PromotionResult.Rejected(PromotionRejectReason.STAGING_SENSOR_FAILED) to false,
            PromotionResult.OkFollowUpFailed(productionIdentityPresent = true) to true
        )) {
            whenever(source.promoteStagingToProduction(any())).thenReturn(result)
            var failure: MasterActionExecutor.Failure? = null

            sut.switchToSecondSensor(allowEarly = false, Sources.NSClient) { failure = it }

            assertThat(failure).isEqualTo(MasterActionExecutor.Failure("text of $result", partial = partial))
        }
    }

    /** Nobody knows what was done, so the user is sent to check. */
    @Test
    fun `a switch that throws says that something went wrong`() = runTest {
        val source = sourceWithSecondSensor()
        whenever(source.promoteStagingToProduction(any())).thenThrow(IllegalStateException("boom"))
        var failure: MasterActionExecutor.Failure? = null

        sut.switchToSecondSensor(allowEarly = false, Sources.NSClient) { failure = it }

        assertThat(failure).isEqualTo(MasterActionExecutor.Failure(baseText.gs(ImplementationStrings.second_sensor_switch_error)))
    }

    // ----- calibration: AAPS, the BG source does not calibrate -----

    /** The BG source and its calibration mode. A Mockito mock does not run interface defaults. */
    private fun bgSource(mode: CalibrationMode): BgSource = mock<BgSource>().also {
        whenever(it.calibrationMode).thenReturn(mode)
        whenever(activePlugin.activeBgSource).thenReturn(it)
    }

    @Test
    fun `a calibration the master cannot take now is refused with its reason`() = runTest {
        bgSource(CalibrationMode.AAPS)
        whenever(calibration.checkPreconditions()).thenReturn(AddEntryResult.Rejected.NoSession)

        assertThat(sut.calibrationRefusal(BatchAction.Calibration(120.0))).isEqualTo(baseText.gs(CoreUiStrings.cal_reject_no_session))
    }

    @Test
    fun `a calibration the master can take is not refused`() = runTest {
        bgSource(CalibrationMode.AAPS)
        whenever(calibration.checkPreconditions()).thenReturn(AddEntryResult.Accepted)

        assertThat(sut.calibrationRefusal(BatchAction.Calibration(120.0))).isNull()
    }

    @Test
    fun `a calibration stored by the calibration plugin is logged`() = runTest {
        val source = bgSource(CalibrationMode.AAPS)
        whenever(calibration.addEntry(eq(120.0), any())).thenReturn(AddEntryResult.Accepted)
        var failure: MasterActionExecutor.Failure? = null

        sut.addCalibration(BatchAction.Calibration(120.0), Sources.NSClient) { failure = it }

        assertThat(failure).isNull()
        verify(uel).log(eq(Action.CALIBRATION), eq(Sources.NSClient), anyOrNull(), any<ValueWithUnit>())
        verify(source, never()).calibrate(any())
    }

    @Test
    fun `a calibration refused when it is stored reports the reason`() = runTest {
        bgSource(CalibrationMode.AAPS)
        whenever(calibration.addEntry(eq(120.0), any())).thenReturn(AddEntryResult.Rejected.NoSensorPair)
        var failure: MasterActionExecutor.Failure? = null

        sut.addCalibration(BatchAction.Calibration(120.0), Sources.NSClient) { failure = it }

        assertThat(failure?.comment).isEqualTo(baseText.gs(CoreUiStrings.cal_reject_no_pair))
    }

    /**
     * No calibration plugin: the default one would take the value and store nothing, so it would look done and be
     * lost. An SMS CAL or a client with an out-of-date plugin selection can send one.
     */
    @Test
    fun `a calibration with no calibration plugin is refused, not lost`() = runTest {
        bgSource(CalibrationMode.AAPS)
        val noCalibration = calibrationPlugin(defaultPlugin = true)
        whenever(activePlugin.activeCalibration).thenReturn(noCalibration)
        var failure: MasterActionExecutor.Failure? = null

        assertThat(sut.calibrationRefusal(BatchAction.Calibration(120.0))).isEqualTo(baseText.gs(CoreUiStrings.cal_reject_no_plugin))
        sut.addCalibration(BatchAction.Calibration(120.0), Sources.SMS) { failure = it }

        assertThat(failure?.comment).isEqualTo(baseText.gs(CoreUiStrings.cal_reject_no_plugin))
        verify(noCalibration, never()).addEntry(any(), any())
        verify(uel).log(eq(Action.CALIBRATION), eq(Sources.SMS), anyOrNull(), any<ValueWithUnit>())
    }

    // ----- calibration: the value -----

    /** "CAL 100" sent by SMS with mmol/L is 1800 mg/dL: a typo, refused before it can bend the fit or reach a sensor. */
    @Test
    fun `a calibration outside what the dialog offers is refused before it goes anywhere`() = runTest {
        val source = bgSource(CalibrationMode.SOURCE)
        doReturn("mg/dL").whenever(rh).gs(CoreUiStrings.bg_mgdl)
        val typo = BatchAction.Calibration(1800.0)
        val expected = baseText.gs(
            CoreUiStrings.cal_reject_out_of_range,
            profileUtil.fromMgdlToStringWithUnits(1800.0), profileUtil.fromMgdlToStringWithUnits(36.0), profileUtil.fromMgdlToStringWithUnits(500.0)
        )
        var failure: MasterActionExecutor.Failure? = null

        assertThat(sut.calibrationRefusal(typo)).isEqualTo(expected)
        sut.addCalibration(typo, Sources.SMS) { failure = it }

        assertThat(failure?.comment).isEqualTo(expected)
        verify(source, never()).calibrationRefusal()
        verify(source, never()).calibrate(any())
        verify(calibration, never()).addEntry(any(), any())
    }

    /** A sensor that takes 40 to 400 mg/dL (an Eversense): a value it would refuse is refused before the confirmation. */
    @Test
    fun `a self-calibrating source narrows the range to what it takes`() = runTest {
        val source = bgSource(CalibrationMode.SOURCE)
        whenever(source.calibrationRangeMgdl).thenReturn(40.0..400.0)
        doReturn("mg/dL").whenever(rh).gs(CoreUiStrings.bg_mgdl)
        val expected = baseText.gs(
            CoreUiStrings.cal_reject_out_of_range,
            profileUtil.fromMgdlToStringWithUnits(39.0), profileUtil.fromMgdlToStringWithUnits(40.0), profileUtil.fromMgdlToStringWithUnits(400.0)
        )

        assertThat(sut.calibrationRefusal(BatchAction.Calibration(39.0))).isEqualTo(expected)
        assertThat(sut.calibrationRefusal(BatchAction.Calibration(401.0))).isNotNull()
        assertThat(sut.calibrationRefusal(BatchAction.Calibration(40.0))).isNull()
        assertThat(sut.calibrationRefusal(BatchAction.Calibration(400.0))).isNull()
    }

    /** The ends of the range are what the dialog offers, so they are taken. */
    @Test
    fun `the ends of the range are taken`() = runTest {
        bgSource(CalibrationMode.AAPS)
        doReturn("mg/dL").whenever(rh).gs(CoreUiStrings.bg_mgdl)
        whenever(calibration.checkPreconditions()).thenReturn(AddEntryResult.Accepted)

        assertThat(sut.calibrationRefusal(BatchAction.Calibration(36.0))).isNull()
        assertThat(sut.calibrationRefusal(BatchAction.Calibration(500.0))).isNull()
        assertThat(sut.calibrationRefusal(BatchAction.Calibration(35.0))).isNotNull()
    }

    // ----- calibration: SOURCE, a CGM driver or xDrip takes it -----

    @Test
    fun `a source that takes calibrations decides the refusal, not the calibration plugin`() = runTest {
        val source = bgSource(CalibrationMode.SOURCE)
        whenever(source.calibrationRefusal()).thenReturn("transmitter busy")

        assertThat(sut.calibrationRefusal(BatchAction.Calibration(120.0))).isEqualTo("transmitter busy")
        verify(calibration, never()).checkPreconditions()
    }

    @Test
    fun `a calibration goes to the source that takes calibrations and is logged`() = runTest {
        val source = bgSource(CalibrationMode.SOURCE)
        whenever(source.calibrate(120.0)).thenReturn(null)
        var failure: MasterActionExecutor.Failure? = null

        sut.addCalibration(BatchAction.Calibration(120.0), Sources.NSClient) { failure = it }

        assertThat(failure).isNull()
        verify(source).calibrate(120.0)
        verify(calibration, never()).addEntry(any(), any())
        verify(uel).log(eq(Action.CALIBRATION), eq(Sources.NSClient), anyOrNull(), any<ValueWithUnit>())
    }

    /** xDrip+ gets the broadcast also when it ignores it, so the user reads what it needs before and after. */
    @Test
    fun `the confirmation of a calibration the source takes carries the source's note`() {
        val source = bgSource(CalibrationMode.SOURCE)
        whenever(source.calibrationNote()).thenReturn("turn it on")
        doReturn("mg/dL").whenever(rh).gs(CoreUiStrings.bg_mgdl)

        val lines = sut.calibrationLines(BatchAction.Calibration(120.0))

        assertThat(lines.map { it.role }).containsExactly(ConfirmationRole.PRIMARY, ConfirmationRole.INFO).inOrder()
        assertThat(lines.last().text).isEqualTo("turn it on")
    }

    @Test
    fun `the note of a source that does not take the calibration is not shown`() {
        val source = bgSource(CalibrationMode.AAPS)
        whenever(source.calibrationNote()).thenReturn("turn it on")
        doReturn("mg/dL").whenever(rh).gs(CoreUiStrings.bg_mgdl)

        assertThat(sut.calibrationLines(BatchAction.Calibration(120.0)).map { it.role }).containsExactly(ConfirmationRole.PRIMARY)
    }

    @Test
    fun `a calibration the source refuses reports the source's reason`() = runTest {
        val source = bgSource(CalibrationMode.SOURCE)
        whenever(source.calibrate(120.0)).thenReturn("sensor refused")
        var failure: MasterActionExecutor.Failure? = null

        sut.addCalibration(BatchAction.Calibration(120.0), Sources.NSClient) { failure = it }

        assertThat(failure?.comment).isEqualTo("sensor refused")
    }

    // ----- calibration: OWN_APP, the vendor app calibrates -----

    /** Only a client can send one: on this phone the button opens the vendor app. It must not look done. */
    @Test
    fun `a calibration for a sensor calibrated in its own app is refused, not dropped`() = runTest {
        val source = bgSource(CalibrationMode.OWN_APP)
        var failure: MasterActionExecutor.Failure? = null

        assertThat(sut.calibrationRefusal(BatchAction.Calibration(120.0))).isEqualTo(baseText.gs(CoreUiStrings.cal_reject_in_cgm_app))
        sut.addCalibration(BatchAction.Calibration(120.0), Sources.NSClient) { failure = it }

        assertThat(failure?.comment).isEqualTo(baseText.gs(CoreUiStrings.cal_reject_in_cgm_app))
        verify(calibration, never()).addEntry(any(), any())
        verify(source, never()).calibrate(any())
    }

    // ----- calibration: PUMP, the sensor is calibrated on the pump -----

    /** A Medtronic sensor read through the pump: neither AAPS nor an app can take it, and the user is told where. */
    @Test
    fun `a calibration for a sensor calibrated on the pump is refused with where to do it`() = runTest {
        val source = bgSource(CalibrationMode.PUMP)
        var failure: MasterActionExecutor.Failure? = null

        assertThat(sut.calibrationRefusal(BatchAction.Calibration(120.0))).isEqualTo(baseText.gs(CoreUiStrings.cal_reject_on_pump))
        sut.addCalibration(BatchAction.Calibration(120.0), Sources.NSClient) { failure = it }

        assertThat(failure?.comment).isEqualTo(baseText.gs(CoreUiStrings.cal_reject_on_pump))
        verify(calibration, never()).checkPreconditions()
        verify(calibration, never()).addEntry(any(), any())
        verify(source, never()).calibrate(any())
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

    private val chocolate = apple.copy(name = "Chocolate", barcode = "3017620422003", note = "for sport", fiber = 3.4, image = "https://example.org/c.jpg")

    @Test
    fun `a change stores the barcode, the note, the fiber and the picture that it carries`() = runTest {
        whenever(persistenceLayer.getFoods()).thenReturn(listOf(chocolate))

        sut.saveFoods(
            listOf(save(BatchAction.Remove.Ref(nsId = "f1"), carbs = 57.5).copy(barcode = "123", note = null, fiber = 4.0, image = null)),
            Sources.NSClient
        ) { }

        val stored = argumentCaptor<FD>().apply { verify(persistenceLayer).insertOrUpdateFood(capture()) }.firstValue
        assertThat(stored.carbs).isEqualTo(57.5)
        assertThat(stored.barcode).isEqualTo("123")
        assertThat(stored.note).isNull()
        assertThat(stored.fiber).isEqualTo(4.0)
        assertThat(stored.image).isNull()
    }

    /** An older client does not know these fields: its change must not remove them. */
    @Test
    fun `a change from an older client keeps the barcode, the note, the fiber and the picture`() = runTest {
        whenever(persistenceLayer.getFoods()).thenReturn(listOf(chocolate))

        sut.saveFoods(listOf(save(BatchAction.Remove.Ref(nsId = "f1")).copy(newFieldsKnown = false)), Sources.NSClient) { }

        val stored = argumentCaptor<FD>().apply { verify(persistenceLayer).insertOrUpdateFood(capture()) }.firstValue
        assertThat(stored.barcode).isEqualTo("3017620422003")
        assertThat(stored.note).isEqualTo("for sport")
        assertThat(stored.fiber).isEqualTo(3.4)
        assertThat(stored.image).isEqualTo("https://example.org/c.jpg")
    }
}
