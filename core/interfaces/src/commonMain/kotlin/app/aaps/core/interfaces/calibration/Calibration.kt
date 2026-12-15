package app.aaps.core.interfaces.calibration

import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.iob.InMemoryGlucoseValue
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.CalibrationMode
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import kotlin.math.roundToInt

interface Calibration {

    /**
     * Apply calibration override to in-memory glucose values.
     *
     * Implementations populate [InMemoryGlucoseValue.calibrated] for each entry
     * where the override should take effect. Consumers read the corrected value
     * via [InMemoryGlucoseValue.recalculated], which falls back through
     * smoothed -> calibrated -> value.
     *
     * The default plugin (no calibration) returns the input list unchanged.
     *
     * @param data    input list ([0] is the most recent reading)
     * @param context optional hints such as sensor session boundary
     * @return the same list with [InMemoryGlucoseValue.calibrated] populated where applicable
     */
    suspend fun calibrate(
        data: MutableList<InMemoryGlucoseValue>,
        context: CalibrationContext = CalibrationContext.NONE
    ): MutableList<InMemoryGlucoseValue>

    /**
     * Persist a new fingerstick entry as a calibration input.
     * The default plugin treats this as a no-op and returns [AddEntryResult.Accepted].
     *
     * @param bgMgdl    fingerstick value in mg/dL
     * @param timestamp the submission moment in epoch ms — typically `dateUtil.now()`.
     *                  Pre-conditions like warm-up and pair lookback are evaluated relative
     *                  to this timestamp, so it MUST be close to the current time.
     *                  Historical re-entry (e.g. from a backup import) is not supported here.
     * @return [AddEntryResult.Accepted] if the entry was persisted, or a
     *         [AddEntryResult.Rejected] variant describing why it was not
     */
    suspend fun addEntry(bgMgdl: Double, timestamp: Long): AddEntryResult

    /**
     * Check whether [addEntry] would currently be accepted. Lets callers (e.g. the
     * calibration dialog) gate UI affordances before the user picks a BG value,
     * instead of letting them confirm and then silently rejecting. The default
     * plugin always returns [AddEntryResult.Accepted].
     *
     * Conditions can change between this call and [addEntry], so [addEntry] still
     * re-evaluates everything. This is a UX hint, not a contract.
     */
    suspend fun checkPreconditions(): AddEntryResult
}

/**
 * True when a real calibration plugin is active, not the default one that does nothing. Only then does a calibration
 * stored by AAPS change any reading. The default plugin accepts every entry without storing it, so a caller that
 * hands it one must check this first, or the calibration is lost while it looks done.
 */
fun ActivePlugin.isCalibrationPluginActive(): Boolean = (activeCalibration as? PluginBase)?.pluginDescription?.defaultPlugin == false

/**
 * On a client: how the master's BG source takes calibrations, as the master sends it in its running configuration.
 * Null from an older master, which does not send it.
 */
fun Preferences.masterCalibrationMode(): CalibrationMode? =
    get(StringNonKey.MasterCalibrationMode).let { name -> CalibrationMode.entries.firstOrNull { it.name == name } }

/**
 * True on a client whose master's BG source takes calibrations itself. The client then shows the calibration button,
 * and the master asks its source, not the calibration plugin of the client. One rule for the button and the dialog.
 */
fun Preferences.masterSourceCalibrates(config: Config): Boolean = config.AAPSCLIENT && masterCalibrationMode() == CalibrationMode.SOURCE

/**
 * The finger-stick values a calibration may have, in these [units]: what the calibration dialog offers, and all the
 * master takes from an SMS or a client. A value outside is a typo, and a pair made from it would bend the fit.
 */
fun calibrationRange(units: GlucoseUnit): ClosedFloatingPointRange<Double> = if (units == GlucoseUnit.MMOL) 2.0..30.0 else 36.0..500.0

/**
 * [calibrationRange] narrowed to what [source] takes ([BgSource.calibrationRangeMgdl]) when it calibrates itself. In
 * mmol/L the ends are rounded to the dialog's step of 0.1: the source rounds the mg/dL value it gets, so 2.2 mmol/L
 * (39.6 mg/dL) reaches a source that takes 40 mg/dL as 40.
 */
fun calibrationRange(units: GlucoseUnit, source: BgSource): ClosedFloatingPointRange<Double> {
    val all = calibrationRange(units)
    val own = source.calibrationRangeMgdl?.takeIf { source.calibrationMode == CalibrationMode.SOURCE } ?: return all
    fun inUnits(mgdl: Double) = if (units == GlucoseUnit.MMOL) (mgdl * Constants.MGDL_TO_MMOLL * 10).roundToInt() / 10.0 else mgdl
    return maxOf(all.start, inUnits(own.start))..minOf(all.endInclusive, inUnits(own.endInclusive))
}
