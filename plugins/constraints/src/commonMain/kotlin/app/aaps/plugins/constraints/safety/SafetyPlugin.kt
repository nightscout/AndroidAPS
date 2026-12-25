package app.aaps.plugins.constraints.safety

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import app.aaps.core.data.model.RM
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.constraints.PluginConstraints
import app.aaps.core.interfaces.constraints.Safety
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.EnforcedState
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.HardLimits
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.withEntries
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.plugins.constraints.ConstraintsStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import dev.zacsweers.metro.IntKey as MetroIntKey

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@MetroIntKey(800)
@SingleIn(AppScope::class)
@Inject
class SafetyPlugin(
    aapsLogger: AAPSLogger,
    override val rh: TextResolver,
    private val preferences: Preferences,
    private val constraintChecker: ConstraintsChecker,
    private val activePlugin: ActivePlugin,
    private val hardLimits: HardLimits,
    private val config: Config,
    private val persistenceLayer: PersistenceLayer,
    private val dateUtil: DateUtil,
    notificationManager: NotificationManager,
    private val decimalFormatter: DecimalFormatter
) : PluginBase(
    PluginDescription()
        .mainType(PluginType.CONSTRAINTS)
        .enforce(EnforcedState.Enabled)
        .showInList { false }
        .pluginName(ConstraintsStrings.safety)
        .icon(Icons.Default.Shield),
    aapsLogger, rh, notificationManager
), PluginConstraints, Safety {

    /**
     * Constraints interface
     */
    override fun isLoopInvocationAllowed(value: Constraint<Boolean>): Constraint<Boolean> {
        if (!activePlugin.activePump.pumpDescription.isTempBasalCapable) value.set(false, rh.gs(ConstraintsStrings.pumpisnottempbasalcapable), this)
        return value
    }

    override suspend fun isClosedLoopAllowed(value: Constraint<Boolean>): Constraint<Boolean> {
        if (!config.isEngineeringModeOrRelease()) {
            if (value.value()) {
                notificationManager.post(NotificationId.TOAST_ALARM, ConstraintsStrings.closed_loop_disabled_on_dev_branch, level = NotificationLevel.NORMAL)
            }
            value.set(false, rh.gs(ConstraintsStrings.closed_loop_disabled_on_dev_branch), this)
        }
        val pump = activePlugin.activePump
        if (!pump.isFakingTempsByExtendedBoluses && persistenceLayer.getExtendedBolusActiveAt(dateUtil.now()) != null) {
            value.set(false, rh.gs(ConstraintsStrings.closed_loop_disabled_with_eb), this)
        }
        return value
    }

    /**
     * No SMB in open loop. An SMB comes together with a zero or low temp basal, and accepting a suggestion
     * sets only the temp basal: the user would get less basal and no SMB (#5817).
     *
     * The running mode is asked here and not in [isClosedLoopAllowed]. That one says if the user may choose
     * closed loop, so with the mode in it nobody could leave open loop.
     */
    override suspend fun isSMBModeEnabled(value: Constraint<Boolean>): Constraint<Boolean> {
        val closedLoop = constraintChecker.isClosedLoopAllowed()
        if (!closedLoop.value() || persistenceLayer.getRunningModeActiveAt(dateUtil.now()).mode == RM.Mode.OPEN_LOOP)
            value.set(false, rh.gs(ConstraintsStrings.smbnotallowedinopenloopmode), this)
        return value
    }

    override suspend fun isAdvancedFilteringEnabled(value: Constraint<Boolean>): Constraint<Boolean> {
        if (!persistenceLayer.isAdvancedFilteringSupported()) value.set(false, rh.gs(ConstraintsStrings.smbalwaysdisabled), this)
        return value
    }

    override fun applyBasalConstraints(absoluteRate: Constraint<Double>, profile: Profile): Constraint<Double> {
        absoluteRate.setIfGreater(0.0, rh.gs(CoreUiStrings.limitingbasalratio, 0.0, rh.gs(CoreUiStrings.itmustbepositivevalue)), this)
        absoluteRate.setIfSmaller(hardLimits.maxBasal(), rh.gs(CoreUiStrings.limitingbasalratio, hardLimits.maxBasal(), rh.gs(ConstraintsStrings.hardlimit)), this)
        val pump = activePlugin.activePump
        // check for pump max
        if (pump.pumpDescription.tempBasalStyle == PumpDescription.ABSOLUTE) {
            // Concentration-adjusted max (the wrapper scales maxTempAbsolute by concentration); the raw
            // pumpType.tbrSettings().maxDose is in pump units (cU) and would mis-cap an IU rate under U200/diluted.
            val pumpLimit = pump.pumpDescription.maxTempAbsolute
            absoluteRate.setIfSmaller(pumpLimit, rh.gs(CoreUiStrings.limitingbasalratio, pumpLimit, rh.gs(CoreUiStrings.pumplimit)), this)
        }

        // do rounding — floor, not round-to-nearest, so a max-constrained rate is never rounded
        // back UP above the limit (and we never enact more basal than allowed). Effect is bounded by
        // one pump step; for already step-aligned values it is a no-op.
        if (pump.pumpDescription.tempBasalStyle == PumpDescription.ABSOLUTE) {
            absoluteRate.set(Round.floorTo(absoluteRate.value(), pump.pumpDescription.tempAbsoluteStep))
        }
        return absoluteRate
    }

    override fun applyBasalPercentConstraints(percentRate: Constraint<Int>, profile: Profile): Constraint<Int> {
        val currentBasal = profile.getBasal()
        val absoluteRate = currentBasal * (percentRate.originalValue().toDouble() / 100)
        percentRate.addReason(
            rh.gs(CoreUiStrings.percent_rate_recalculated, percentRate.originalValue(), decimalFormatter.to2Decimal(absoluteRate), decimalFormatter.to2Decimal(currentBasal)),
            this
        )
        val absoluteConstraint = ConstraintObject(absoluteRate, aapsLogger)
        applyBasalConstraints(absoluteConstraint, profile)
        percentRate.copyReasons(absoluteConstraint)
        val pump = activePlugin.activePump
        var percentRateAfterConst = (absoluteConstraint.value() / currentBasal * 100).toInt()
        percentRateAfterConst =
            if (percentRateAfterConst < 100) Round.ceilTo(percentRateAfterConst.toDouble(), pump.pumpDescription.tempPercentStep.toDouble())
                .toInt() else Round.floorTo(percentRateAfterConst.toDouble(), pump.pumpDescription.tempPercentStep.toDouble()).toInt()
        percentRate.set(percentRateAfterConst, rh.gs(CoreUiStrings.limitingpercentrate, percentRateAfterConst, rh.gs(CoreUiStrings.pumplimit)), this)
        if (pump.pumpDescription.tempBasalStyle == PumpDescription.PERCENT) {
            val pumpLimit = pump.pumpDescription.maxTempPercent
            // Only when it really lowers the value: the line above already said "Limiting max percent rate to ..."
            // for the value it set, and a percent limit is not a U/h rate.
            if (pumpLimit < percentRate.value())
                percentRate.setIfSmaller(pumpLimit, rh.gs(CoreUiStrings.limitingpercentrate, pumpLimit, rh.gs(CoreUiStrings.pumplimit)), this)
        }
        return percentRate
    }

    override fun applyBolusConstraints(insulin: Constraint<Double>): Constraint<Double> {
        insulin.setIfGreater(0.0, rh.gs(CoreUiStrings.limitingbolus, 0.0, rh.gs(CoreUiStrings.itmustbepositivevalue)), this)
        val maxBolus = preferences.get(DoubleKey.SafetyMaxBolus)
        insulin.setIfSmaller(maxBolus, rh.gs(CoreUiStrings.limitingbolus, maxBolus, rh.gs(ConstraintsStrings.maxvalueinpreferences)), this)
        insulin.setIfSmaller(hardLimits.maxBolus(), rh.gs(CoreUiStrings.limitingbolus, hardLimits.maxBolus(), rh.gs(ConstraintsStrings.hardlimit)), this)
        // Floor (not round-to-nearest) so a max-constrained bolus is never rounded back UP past SafetyMaxBolus or
        // the hard limit, and no more is given than asked. The amount is in insulin units, so the step is asked of
        // the active pump, whose concentration wrapper converts the pump's step: the wizard and QuickWizard checks
        // compare with the same step. Priming is in pump units and has its own ConstraintsChecker.applyPrimingConstraints.
        val stepSize = activePlugin.activePump.bolusStepSize(insulin.value())
        val rounded = Round.floorTo(insulin.value(), stepSize)
        insulin.setIfDifferent(rounded, rh.gs(CoreUiStrings.pumplimit), this)
        return insulin
    }

    override fun applyExtendedBolusConstraints(insulin: Constraint<Double>): Constraint<Double> {
        insulin.setIfGreater(0.0, rh.gs(ConstraintsStrings.limitingextendedbolus, 0.0, rh.gs(CoreUiStrings.itmustbepositivevalue)), this)
        val maxBolus = preferences.get(DoubleKey.SafetyMaxBolus)
        insulin.setIfSmaller(maxBolus, rh.gs(ConstraintsStrings.limitingextendedbolus, maxBolus, rh.gs(ConstraintsStrings.maxvalueinpreferences)), this)
        insulin.setIfSmaller(hardLimits.maxBolus(), rh.gs(ConstraintsStrings.limitingextendedbolus, hardLimits.maxBolus(), rh.gs(ConstraintsStrings.hardlimit)), this)
        // The description of the active pump, not its pump type: a driver can change the values, and through
        // the concentration wrapper they are in insulin units like the amount here. The pump type was in pump units.
        val description = activePlugin.activePump.pumpDescription
        // Floor to the extended-bolus step (not round-to-nearest) so a max-constrained amount is not
        // rounded back UP above the limit.
        val rounded = Round.floorTo(insulin.value().coerceAtMost(description.extendedBolusMaxAmount), description.extendedBolusStep)
        insulin.setIfDifferent(rounded, rh.gs(CoreUiStrings.pumplimit), this)
        return insulin
    }

    override fun applyCarbsConstraints(carbs: Constraint<Int>): Constraint<Int> {
        val maxCarbs = preferences.get(IntKey.SafetyMaxCarbs)
        carbs.setIfSmaller(maxCarbs, rh.gs(ConstraintsStrings.limitingcarbs, maxCarbs, rh.gs(ConstraintsStrings.maxvalueinpreferences)), this)
        return carbs
    }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "safety_settings",
        title = ConstraintsStrings.safety,
        items = listOf(
            StringKey.SafetyAge.withEntries(
                hardLimits.ageEntryValues().zip(hardLimits.ageEntries()).associate { it.first.toString() to TextRef.Literal(it.second.toString()) }
            ),
            DoubleKey.SafetyMaxBolus,
            IntKey.SafetyMaxCarbs
        ),
        icon = pluginDescription.icon
    )
}
