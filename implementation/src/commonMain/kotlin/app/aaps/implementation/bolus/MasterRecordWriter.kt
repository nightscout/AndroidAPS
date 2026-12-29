package app.aaps.implementation.bolus

import app.aaps.core.data.model.BCR
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.CA
import app.aaps.core.data.model.CAL
import app.aaps.core.data.model.EB
import app.aaps.core.data.model.FD
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.PS
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TB
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TT
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.data.ui.ConfirmationLine
import app.aaps.core.data.ui.ConfirmationRole
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.bolus.BatchAction
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.calibration.AddEntryResult
import app.aaps.core.interfaces.calibration.calibrationRange
import app.aaps.core.interfaces.calibration.isCalibrationPluginActive
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.source.CalibrationMode
import app.aaps.core.interfaces.source.CgmSecondSensor
import app.aaps.core.interfaces.source.CgmSecondSensorSwitch
import app.aaps.core.interfaces.source.PromotionResult
import app.aaps.core.interfaces.source.SwitchPreview
import app.aaps.core.interfaces.source.activeBgSourceOrNull
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.Translator
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.extensions.friendlyDescription
import app.aaps.core.ui.extensions.toStringFull
import app.aaps.implementation.ImplementationStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.math.floor
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * The batch actions that change stored records without a pump command: removing records, adding a calibration, and the
 * switch to the second CGM sensor, which is a sensor change.
 *
 * Only the master runs this, for its own screens and for every paired client, so the records the loop uses change
 * only on the device that doses. A client never removes anything itself: the master's change comes back to it
 * through Nightscout, like every other change the master makes.
 */
@SingleIn(AppScope::class)
@Inject
class MasterRecordWriter(
    private val persistenceLayer: PersistenceLayer,
    private val rh: TextResolver,
    private val dateUtil: DateUtil,
    private val profileUtil: ProfileUtil,
    private val profileFunction: ProfileFunction,
    private val decimalFormatter: DecimalFormatter,
    private val translator: Translator,
    private val activePlugin: ActivePlugin,
    private val uel: UserEntryLogger,
    private val aapsLogger: AAPSLogger
) {

    /** A record found in this database, ready to describe and to remove. */
    private sealed interface Stored {

        val timestamp: Long
        val isValid: Boolean

        data class Bolus(val record: BS) : Stored {

            override val timestamp get() = record.timestamp
            override val isValid get() = record.isValid
        }

        data class Carbs(val record: CA) : Stored {

            override val timestamp get() = record.timestamp
            override val isValid get() = record.isValid
        }

        data class BolusCalculatorResult(val record: BCR) : Stored {

            override val timestamp get() = record.timestamp
            override val isValid get() = record.isValid
        }

        data class TemporaryTarget(val record: TT) : Stored {

            override val timestamp get() = record.timestamp
            override val isValid get() = record.isValid
        }

        data class TemporaryBasal(val record: TB) : Stored {

            override val timestamp get() = record.timestamp
            override val isValid get() = record.isValid
        }

        data class ExtendedBolus(val record: EB) : Stored {

            override val timestamp get() = record.timestamp
            override val isValid get() = record.isValid
        }

        data class ProfileSwitch(val record: PS) : Stored {

            override val timestamp get() = record.timestamp
            override val isValid get() = record.isValid
        }

        data class RunningMode(val record: RM) : Stored {

            override val timestamp get() = record.timestamp
            override val isValid get() = record.isValid
        }

        data class TherapyEvent(val record: TE) : Stored {

            override val timestamp get() = record.timestamp
            override val isValid get() = record.isValid
        }

        data class GlucoseValue(val record: GV) : Stored {

            override val timestamp get() = record.timestamp
            override val isValid get() = record.isValid
        }

        data class Calibration(val record: CAL) : Stored {

            override val timestamp get() = record.timestamp
            override val isValid get() = record.isValid
        }

        /** A food has no time of its own: the time it was stored only puts several in order. */
        data class Food(val record: FD) : Stored {

            override val timestamp get() = record.dateCreated
            override val isValid get() = record.isValid
        }
    }

    // ----- Removing records -----

    /**
     * What the master will remove: the confirmation [lines], how many records it [found], and how many records sent
     * by a client it does [notHave].
     */
    data class RemovalPlan(val lines: List<ConfirmationLine>, val found: Int, val notHave: Int)

    /**
     * Find [removals] here and describe them: each record, or a count when there are many.
     *
     * A record sent by a client (it has no local id) that is not here, or is already removed, is counted and named in
     * one line. It is not removed: only the master's own copies are, and a client never removes anything itself. On
     * the master's own screens a missing record was removed in the meantime, so it is left out without a word.
     */
    suspend fun planRemovals(removals: List<BatchAction.Remove>): RemovalPlan {
        val found = mutableListOf<Stored>()
        var notHave = 0
        removals.forEach { removal ->
            removal.records.forEach { ref ->
                val stored = find(removal.kind, ref)?.takeIf { it.isValid }
                when {
                    stored != null      -> found += stored
                    ref.localId == null -> notHave++
                }
            }
        }
        val lines = buildList {
            if (found.size <= MAX_LISTED) found.sortedBy { it.timestamp }.forEach { addAll(describe(it)) }
            else add(ConfirmationLine(ConfirmationRole.PRIMARY, rh.gs(CoreUiStrings.confirm_remove_multiple_items, found.size)))
            if (notHave > 0) add(ConfirmationLine(ConfirmationRole.NORMAL, notHaveText(notHave)))
        }
        return RemovalPlan(lines, found.size, notHave)
    }

    /** "The master does not have [count] of these entries. They are not removed." */
    fun notHaveText(count: Int): String = rh.gs(CoreUiStrings.remove_not_on_master, count)

    /**
     * Remove the master's own copies of [removals]. A record that is not here or already removed is skipped: the
     * wanted end state is reached either way, so it is not an error.
     */
    suspend fun remove(removals: List<BatchAction.Remove>, source: Sources) {
        removals.forEach { removal ->
            removal.records.forEach { ref -> find(removal.kind, ref)?.takeIf { it.isValid }?.let { invalidate(it, source) } }
        }
    }

    /** The confirmation line for removing every "AndroidAPS started" event. */
    fun removeStartEventsLine(): ConfirmationLine =
        ConfirmationLine(ConfirmationRole.PRIMARY, rh.gs(InterfacesStrings.confirmation_line, rh.gs(CoreUiStrings.removerecord), rh.gs(CoreUiStrings.androidaps_start)))

    /** Remove every "AndroidAPS started" event, matched by the master's own text (the events carry it in its language). */
    suspend fun removeStartEvents(source: Sources) {
        persistenceLayer.invalidateTherapyEventsWithNote(rh.gs(CoreUiStrings.androidaps_start), Action.RESTART_EVENTS_REMOVED, source)
    }

    /** Look the record up by local id when this device built the action, else by its Nightscout id. */
    private suspend fun find(kind: BatchAction.Remove.Kind, ref: BatchAction.Remove.Ref): Stored? = when (kind) {
        BatchAction.Remove.Kind.BOLUS                   -> lookup(ref, persistenceLayer::getBolusById, persistenceLayer::getBolusByNSId)?.let { Stored.Bolus(it) }
        BatchAction.Remove.Kind.CARBS                   -> lookup(ref, persistenceLayer::getCarbsById, persistenceLayer::getCarbsByNSId)?.let { Stored.Carbs(it) }
        BatchAction.Remove.Kind.BOLUS_CALCULATOR_RESULT ->
            lookup(ref, persistenceLayer::getBolusCalculatorResultById, persistenceLayer::getBolusCalculatorResultByNSId)?.let { Stored.BolusCalculatorResult(it) }

        BatchAction.Remove.Kind.TEMPORARY_TARGET        ->
            lookup(ref, persistenceLayer::getTemporaryTargetById, persistenceLayer::getTemporaryTargetByNSId)?.let { Stored.TemporaryTarget(it) }

        BatchAction.Remove.Kind.TEMPORARY_BASAL         ->
            lookup(ref, persistenceLayer::getTemporaryBasalById, persistenceLayer::getTemporaryBasalByNSId)?.let { Stored.TemporaryBasal(it) }

        BatchAction.Remove.Kind.EXTENDED_BOLUS          ->
            lookup(ref, persistenceLayer::getExtendedBolusById, persistenceLayer::getExtendedBolusByNSId)?.let { Stored.ExtendedBolus(it) }

        BatchAction.Remove.Kind.PROFILE_SWITCH          ->
            lookup(ref, persistenceLayer::getProfileSwitchById, persistenceLayer::getProfileSwitchByNSId)?.let { Stored.ProfileSwitch(it) }

        BatchAction.Remove.Kind.RUNNING_MODE            -> lookup(ref, persistenceLayer::getRunningModeById, persistenceLayer::getRunningModeByNSId)?.let { Stored.RunningMode(it) }
        BatchAction.Remove.Kind.THERAPY_EVENT           -> lookup(ref, persistenceLayer::getTherapyEventById, persistenceLayer::getTherapyEventByNSId)?.let { Stored.TherapyEvent(it) }
        BatchAction.Remove.Kind.GLUCOSE_VALUE           -> lookup(ref, persistenceLayer::getBgReadingById, persistenceLayer::getBgReadingByNSId)?.let { Stored.GlucoseValue(it) }
        BatchAction.Remove.Kind.CALIBRATION             ->
            lookup(ref, persistenceLayer::getCalibrationEntryById, persistenceLayer::getCalibrationEntryByNSId)?.let { Stored.Calibration(it) }

        BatchAction.Remove.Kind.FOOD                    -> findFood(ref)?.let { Stored.Food(it) }
    }

    /** The food list is short, and only valid foods are in it. */
    private suspend fun findFood(ref: BatchAction.Remove.Ref): FD? =
        lookup(ref, { id -> persistenceLayer.getFoods().firstOrNull { it.id == id } }, { nsId -> persistenceLayer.getFoods().firstOrNull { it.ids.nightscoutId == nsId } })

    private suspend fun <R> lookup(ref: BatchAction.Remove.Ref, byLocalId: suspend (Long) -> R?, byNsId: suspend (String) -> R?): R? =
        ref.localId?.let { byLocalId(it) } ?: ref.nsId?.let { byNsId(it) }

    /** "What: value" and "Date: when" for one record. A food has no time: its carbs are shown instead. */
    private suspend fun describe(stored: Stored): List<ConfirmationLine> {
        val what = when (stored) {
            is Stored.Bolus                 -> line(CoreUiStrings.configbuilder_insulin, rh.gs(InterfacesStrings.format_insulin_units, stored.record.amount))
            is Stored.Carbs                 -> line(InterfacesStrings.carbs, rh.gs(InterfacesStrings.format_carbs, stored.record.amount.toInt()))
            is Stored.BolusCalculatorResult -> rh.gs(CoreUiStrings.boluswizard)
            is Stored.TemporaryTarget       -> line(CoreUiStrings.temporary_target, stored.record.friendlyDescription(profileUtil.units, rh, profileUtil))
            is Stored.TemporaryBasal        -> profileFunction.getProfile(stored.record.timestamp)?.let { profile ->
                line(CoreUiStrings.tempbasal_label, stored.record.toStringFull(profile, dateUtil, rh))
            } ?: rh.gs(CoreUiStrings.tempbasal_label)

            is Stored.ExtendedBolus         -> line(CoreUiStrings.extended_bolus, stored.record.toStringFull(dateUtil, rh))
            is Stored.ProfileSwitch         -> line(CoreUiStrings.careportal_profileswitch, stored.record.profileName)
            is Stored.RunningMode           -> line(CoreUiStrings.running_mode, translator.translate(stored.record.mode))
            is Stored.TherapyEvent          -> line(CoreUiStrings.event_type, translator.translate(stored.record.type))
            is Stored.GlucoseValue          -> line(CoreUiStrings.bg_label, profileUtil.fromMgdlToStringWithUnits(stored.record.value))
            is Stored.Calibration           -> line(CoreUiStrings.calibration, profileUtil.fromMgdlToStringWithUnits(stored.record.fingerstickMgdl))
            is Stored.Food                  -> return foodLines(stored.record.name, stored.record.carbs)
        }
        return listOf(
            ConfirmationLine(ConfirmationRole.PRIMARY, what),
            ConfirmationLine(ConfirmationRole.NORMAL, line(CoreUiStrings.date, dateUtil.dateAndTimeString(stored.timestamp)))
        )
    }

    private fun line(label: TextRef, value: String): String =
        rh.gs(InterfacesStrings.confirmation_line, rh.gs(label), value)

    /** Remove one record, with the same user entry the list screens wrote when they removed it themselves. */
    private suspend fun invalidate(stored: Stored, source: Sources) {
        when (stored) {
            is Stored.Bolus                 -> stored.record.let {
                persistenceLayer.invalidateBolus(
                    it.id, action = Action.BOLUS_REMOVED, source = source,
                    listValues = listOf(ValueWithUnit.Timestamp(it.timestamp), ValueWithUnit.Insulin(it.amount))
                )
            }

            is Stored.Carbs                 -> stored.record.let {
                persistenceLayer.invalidateCarbs(
                    it.id, action = Action.CARBS_REMOVED, source = source,
                    listValues = listOf(ValueWithUnit.Timestamp(it.timestamp), ValueWithUnit.Gram(it.amount.toInt()))
                )
            }

            is Stored.BolusCalculatorResult -> stored.record.let {
                persistenceLayer.invalidateBolusCalculatorResult(
                    it.id, action = Action.BOLUS_CALCULATOR_RESULT_REMOVED, source = source,
                    listValues = listOf(ValueWithUnit.Timestamp(it.timestamp))
                )
            }

            is Stored.TemporaryTarget       -> stored.record.let {
                persistenceLayer.invalidateTemporaryTarget(
                    id = it.id, action = Action.TT_REMOVED, source = source, note = null,
                    listValues = listOfNotNull(
                        ValueWithUnit.Timestamp(it.timestamp),
                        ValueWithUnit.TETTReason(it.reason),
                        ValueWithUnit.Mgdl(it.lowTarget),
                        ValueWithUnit.Mgdl(it.highTarget).takeIf { _ -> it.lowTarget != it.highTarget },
                        ValueWithUnit.Minute(it.duration.milliseconds.inWholeMinutes.toInt())
                    )
                )
            }

            is Stored.TemporaryBasal        -> stored.record.let {
                persistenceLayer.invalidateTemporaryBasal(
                    id = it.id, action = Action.TEMP_BASAL_REMOVED, source = source,
                    listValues = listOf(
                        ValueWithUnit.Timestamp(it.timestamp),
                        if (it.isAbsolute) ValueWithUnit.UnitPerHour(it.rate) else ValueWithUnit.Percent(it.rate.toInt()),
                        ValueWithUnit.Minute(T.msecs(it.duration).mins().toInt())
                    )
                )
            }

            is Stored.ExtendedBolus         -> stored.record.let {
                persistenceLayer.invalidateExtendedBolus(
                    id = it.id, action = Action.EXTENDED_BOLUS_REMOVED, source = source,
                    listValues = listOf(
                        ValueWithUnit.Timestamp(it.timestamp),
                        ValueWithUnit.Insulin(it.amount),
                        ValueWithUnit.UnitPerHour(it.rate),
                        ValueWithUnit.Minute(it.duration.milliseconds.inWholeMinutes.toInt())
                    )
                )
            }

            is Stored.ProfileSwitch         -> stored.record.let {
                persistenceLayer.invalidateProfileSwitch(
                    id = it.id, action = Action.PROFILE_SWITCH_REMOVED, source = source, note = it.profileName,
                    listValues = listOf(ValueWithUnit.Timestamp(it.timestamp))
                )
            }

            is Stored.RunningMode           -> stored.record.let {
                persistenceLayer.invalidateRunningMode(
                    id = it.id, action = Action.LOOP_REMOVED, source = source, note = null,
                    listValues = listOf(
                        ValueWithUnit.Timestamp(it.timestamp),
                        ValueWithUnit.RMMode(it.mode),
                        ValueWithUnit.Minute(it.duration.milliseconds.inWholeMinutes.toInt())
                    )
                )
            }

            is Stored.TherapyEvent          -> stored.record.let {
                persistenceLayer.invalidateTherapyEvent(
                    id = it.id, action = Action.CAREPORTAL_REMOVED, source = source, note = it.note,
                    listValues = listOf(ValueWithUnit.Timestamp(it.timestamp), ValueWithUnit.TEType(it.type))
                )
            }

            is Stored.GlucoseValue          -> stored.record.let {
                persistenceLayer.invalidateGlucoseValue(
                    id = it.id, action = Action.BG_REMOVED, source = source, note = null,
                    listValues = listOf(ValueWithUnit.Timestamp(it.timestamp))
                )
            }

            is Stored.Calibration           -> stored.record.let {
                persistenceLayer.invalidateCalibrationEntry(
                    id = it.id, action = Action.CALIBRATION_REMOVED, source = source, note = "id=${it.id}",
                    listValues = listOf(ValueWithUnit.fromGlucoseUnit(profileUtil.fromMgdlToUnits(it.fingerstickMgdl), profileUtil.units))
                )
            }

            is Stored.Food                  -> persistenceLayer.invalidateFood(stored.record.id, Action.FOOD_REMOVED, source)
        }
        aapsLogger.debug(LTag.DATABASE, "Removed ${stored::class.simpleName} at ${stored.timestamp} (source $source)")
    }

    // ----- Food -----

    /** The lines for storing [saves], or the reason they are refused: a food to change that the master does not have. */
    data class FoodSavePlan(val lines: List<ConfirmationLine>, val refusal: String?)

    suspend fun planFoodSaves(saves: List<BatchAction.FoodSave>): FoodSavePlan {
        saves.firstOrNull { save -> save.food?.let { findFood(it) == null } == true }?.let { return FoodSavePlan(emptyList(), notHaveFoodText(it)) }
        return FoodSavePlan(saves.flatMap { foodLines(it.name, it.carbs) }, null)
    }

    /**
     * Store [saves]: a new food, or new values for the master's own copy. The fields the screen does not show (the
     * glycemic index) and the Nightscout id stay. The upload then sends the change to Nightscout, and from there it
     * reaches every client. A food removed since the prepare is not stored again: [onError] tells the user.
     */
    suspend fun saveFoods(saves: List<BatchAction.FoodSave>, source: Sources, onError: (MasterActionExecutor.Failure) -> Unit) {
        saves.forEach { save ->
            val stored = save.food?.let { ref -> findFood(ref) ?: return@forEach onError(MasterActionExecutor.Failure(notHaveFoodText(save))) }
            val food = (stored ?: FD(name = save.name, portion = save.portion, carbs = save.carbs)).copy(
                isValid = true,
                name = save.name,
                category = save.category?.trim()?.ifBlank { null },
                subCategory = save.subCategory?.trim()?.ifBlank { null },
                portion = save.portion,
                unit = save.unit,
                carbs = save.carbs,
                fat = save.fat,
                protein = save.protein,
                energy = save.energy
            ).let { values ->
                if (!save.newFieldsKnown) values
                else values.copy(barcode = save.barcode, note = save.note, fiber = save.fiber, image = save.image)
            }
            persistenceLayer.insertOrUpdateFood(food)
            uel.log(action = Action.FOOD, source = source, note = save.name)
        }
    }

    private fun notHaveFoodText(save: BatchAction.FoodSave): String = rh.gs(CoreUiStrings.food_not_on_master, save.name)

    /** "Food: name" and "Carbs: amount" for one food. */
    // A food keeps its decimals (14.8 g), so the confirmation shows them too.
    private fun foodLines(name: String, carbs: Double): List<ConfirmationLine> = listOf(
        ConfirmationLine(ConfirmationRole.PRIMARY, line(CoreUiStrings.food_management, name)),
        ConfirmationLine(
            ConfirmationRole.NORMAL,
            line(
                InterfacesStrings.carbs,
                if (carbs == floor(carbs)) rh.gs(InterfacesStrings.format_carbs, carbs.toInt())
                else rh.gs(InterfacesStrings.format_carbs_decimal, decimalFormatter.to1Decimal(carbs))
            )
        )
    )

    // ----- Calibration -----

    /**
     * Why the master cannot take a calibration now, or null when it can. Checked on the master's own data, by the
     * BG source's calibration mode: a source that takes calibrations decides itself, a sensor calibrated in its own
     * app or on the pump takes none from AAPS, and otherwise the calibration plugin decides - when there is one.
     */
    suspend fun calibrationRefusal(calibration: BatchAction.Calibration): String? {
        rangeRefusal(calibration.glucoseMgdl)?.let { return it }
        val bgSource = activePlugin.activeBgSourceOrNull()
        return when (bgSource?.calibrationMode) {
            CalibrationMode.SOURCE  -> bgSource.calibrationRefusal()
            CalibrationMode.OWN_APP -> rh.gs(CoreUiStrings.cal_reject_in_cgm_app)
            CalibrationMode.PUMP    -> rh.gs(CoreUiStrings.cal_reject_on_pump)
            CalibrationMode.AAPS,
            null                    ->
                if (!activePlugin.isCalibrationPluginActive()) rh.gs(CoreUiStrings.cal_reject_no_plugin)
                else (activePlugin.activeCalibration.checkPreconditions() as? AddEntryResult.Rejected)?.let { rejectionMessage(it) }
        }
    }

    /** The confirmation lines for a calibration: the value, and the BG source's note when it takes the calibration itself. */
    fun calibrationLines(calibration: BatchAction.Calibration): List<ConfirmationLine> {
        val bgSource = activePlugin.activeBgSourceOrNull()
        val note = bgSource?.takeIf { it.calibrationMode == CalibrationMode.SOURCE }?.calibrationNote()
        return listOfNotNull(
            ConfirmationLine(ConfirmationRole.PRIMARY, line(CoreUiStrings.calibration, profileUtil.fromMgdlToStringWithUnits(calibration.glucoseMgdl))),
            note?.let { ConfirmationLine(ConfirmationRole.INFO, it) }
        )
    }

    /**
     * Store a calibration on the master, paired with its own latest sensor reading. The conditions are checked
     * again here (time has passed since the prepare); a refusal goes to [onError] so the user is told.
     */
    suspend fun addCalibration(calibration: BatchAction.Calibration, source: Sources, onError: (MasterActionExecutor.Failure) -> Unit) {
        val value = ValueWithUnit.fromGlucoseUnit(profileUtil.fromMgdlToUnits(calibration.glucoseMgdl), profileUtil.units)
        rangeRefusal(calibration.glucoseMgdl)?.let { return refuseCalibration(it, value, source, onError) }
        val bgSource = activePlugin.activeBgSourceOrNull()
        when (bgSource?.calibrationMode) {
            // The source passes it on (a CGM driver to the sensor, xDrip by broadcast); the calibration plugin is off
            CalibrationMode.SOURCE  -> {
                val refusal = bgSource.calibrate(calibration.glucoseMgdl)
                if (refusal == null) uel.log(action = Action.CALIBRATION, source = source, value = value)
                else refuseCalibration(refusal, value, source, onError)
                return
            }

            // Reached only from a client: the button on this phone opens the vendor app instead
            CalibrationMode.OWN_APP -> {
                refuseCalibration(rh.gs(CoreUiStrings.cal_reject_in_cgm_app), value, source, onError)
                return
            }

            // Reached only from a client: this phone shows no button, there is nothing AAPS can reach
            CalibrationMode.PUMP    -> {
                refuseCalibration(rh.gs(CoreUiStrings.cal_reject_on_pump), value, source, onError)
                return
            }

            // The default plugin would take it and store nothing: the calibration would look done and be lost. Reached
            // by SMS, or from a client whose synced calibration plugin is out of date.
            CalibrationMode.AAPS,
            null                    -> if (!activePlugin.isCalibrationPluginActive()) {
                refuseCalibration(rh.gs(CoreUiStrings.cal_reject_no_plugin), value, source, onError)
                return
            }
        }
        when (val result = activePlugin.activeCalibration.addEntry(calibration.glucoseMgdl, dateUtil.now())) {
            AddEntryResult.Accepted    -> uel.log(action = Action.CALIBRATION, source = source, value = value)

            is AddEntryResult.Rejected -> refuseCalibration(rejectionMessage(result), value, source, onError)
        }
    }

    /**
     * A value outside what the calibration dialog offers ([calibrationRange], in the master's units, narrowed to what a
     * self-calibrating source takes). The dialog cannot give one; an SMS can ("CAL 100" with mmol/L is 1800 mg/dL), and
     * so can a client with other units.
     */
    private fun rangeRefusal(mgdl: Double): String? {
        val units = profileUtil.units
        val range = calibrationRange(units, activePlugin.activeBgSource)
        // A small margin: the value made the trip units -> mg/dL -> units, and 2.0 must not come back as 1.9999
        if (profileUtil.fromMgdlToUnits(mgdl) in (range.start - RANGE_MARGIN)..(range.endInclusive + RANGE_MARGIN)) return null
        return rh.gs(
            CoreUiStrings.cal_reject_out_of_range,
            profileUtil.fromMgdlToStringWithUnits(mgdl),
            profileUtil.fromMgdlToStringWithUnits(profileUtil.convertToMgdl(range.start, units)),
            profileUtil.fromMgdlToStringWithUnits(profileUtil.convertToMgdl(range.endInclusive, units))
        )
    }

    // ----- Switch to the second CGM sensor -----

    /**
     * What the switch would do now: the BG source's text to confirm, or [refusal], why it cannot be done. [allowEarly] says
     * that the user is warned of a switch before the sensor is ready. With a sensor in use that is out it stays false: if
     * that sensor reads again before the user confirms, the normal rules hold.
     */
    data class SecondSensorSwitchPlan(val lines: List<ConfirmationLine>, val allowEarly: Boolean, val refusal: String?)

    /** Ask the master's BG source whether and how it can switch to its second sensor now. It changes nothing. */
    suspend fun planSecondSensorSwitch(): SecondSensorSwitchPlan {
        val bgSource = secondSensorSource() ?: return SecondSensorSwitchPlan(emptyList(), allowEarly = false, refusal = rh.gs(ImplementationStrings.second_sensor_switch_none))
        return when (val preview = bgSource.previewSwitch()) {
            is SwitchPreview.Offered -> SecondSensorSwitchPlan(preview.confirmation, allowEarly = preview.offer == CgmSecondSensor.SwitchOffer.EARLY, refusal = null)
            is SwitchPreview.Refused -> SecondSensorSwitchPlan(emptyList(), allowEarly = false, refusal = bgSource.switchResultText(PromotionResult.Rejected(preview.reason)))
        }
    }

    /**
     * The loop uses the second sensor from now on. The source checks its rules again, because time has passed since the
     * prepare; a refusal goes to [onError] so the user is told. The source stores the sensor change.
     *
     * It is not cancelled with the caller: a screen that closes meanwhile must not leave the exchange half done.
     */
    suspend fun switchToSecondSensor(allowEarly: Boolean, source: Sources, onError: (MasterActionExecutor.Failure) -> Unit) {
        val bgSource = secondSensorSource() ?: return onError(MasterActionExecutor.Failure(rh.gs(ImplementationStrings.second_sensor_switch_none)))
        val result = try {
            withContext(NonCancellable + aapsIoDispatcher) { bgSource.promoteStagingToProduction(allowEarly) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The source did not say what happened, so the user is sent to check, not told that nothing was done.
            aapsLogger.error(LTag.BGSOURCE, "The switch to the second CGM sensor threw", e)
            return onError(MasterActionExecutor.Failure(rh.gs(ImplementationStrings.second_sensor_switch_error)))
        }
        aapsLogger.info(LTag.BGSOURCE, "Switch to the second CGM sensor asked by $source early=$allowEarly: $result")
        if (result != PromotionResult.Ok)
            onError(MasterActionExecutor.Failure(bgSource.switchResultText(result), partial = result is PromotionResult.OkFollowUpFailed))
    }

    private fun secondSensorSource(): CgmSecondSensorSwitch? = activePlugin.activeBgSourceOrNull() as? CgmSecondSensorSwitch

    private fun refuseCalibration(message: String, value: ValueWithUnit, source: Sources, onError: (MasterActionExecutor.Failure) -> Unit) {
        uel.log(action = Action.CALIBRATION, source = source, note = "rejected: $message", value = value)
        onError(MasterActionExecutor.Failure(message))
    }

    private fun rejectionMessage(rejected: AddEntryResult.Rejected): String = when (rejected) {
        is AddEntryResult.Rejected.DeltaTooHigh -> rh.gs(
            CoreUiStrings.cal_reject_delta_too_high,
            formatDelta(rejected.deltaMgdlPer5Min),
            formatDelta(rejected.thresholdMgdlPer5Min),
            profileUtil.unitLabel
        )

        AddEntryResult.Rejected.NoSensorPair    -> rh.gs(CoreUiStrings.cal_reject_no_pair)
        is AddEntryResult.Rejected.InWarmUp     -> rh.gs(CoreUiStrings.cal_reject_warmup)
        AddEntryResult.Rejected.NoSession       -> rh.gs(CoreUiStrings.cal_reject_no_session)
    }

    // The delta is in mg/dL per 5 min; shown in the user's unit.
    private fun formatDelta(mgdlPer5Min: Double): String {
        val delta = profileUtil.fromMgdlToUnits(mgdlPer5Min)
        return if (profileUtil.units == GlucoseUnit.MMOL) decimalFormatter.to1Decimal(delta) else decimalFormatter.to0Decimal(delta)
    }

    private companion object {

        /** Up to this many records are listed one by one in the confirmation; more are shown as a count. */
        const val MAX_LISTED = 5

        /** In the user's units: far below one step of the dialog (0.1 mmol/L, 1 mg/dL). */
        const val RANGE_MARGIN = 0.01
    }
}
