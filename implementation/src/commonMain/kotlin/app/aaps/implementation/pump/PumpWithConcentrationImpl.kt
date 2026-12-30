package app.aaps.implementation.pump

import app.aaps.core.data.model.BS
import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.profile.Profile.ProfileValue
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.pump.actions.CustomAction
import app.aaps.core.interfaces.pump.actions.CustomActionType
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.implementation.ImplementationStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

// Deliberately NOT @SingleIn: the @Binds this replaces had no scope, so every injection site got its
// own. Scoping it now would be a silent behaviour change in a class that talks to the pump.
@ContributesBinding(AppScope::class)
@Inject
class PumpWithConcentrationImpl(
    private val aapsLogger: AAPSLogger,
    private val activePlugin: ActivePlugin,
    private val profileFunction: ProfileFunction,
    private val constraintsChecker: ConstraintsChecker,
    private val pumpEnactResultProvider: () -> PumpEnactResult
) : PumpWithConcentration {

    val activePumpInternal
        get() = activePlugin.activePumpInternal

    override fun selectedActivePump(): Pump = activePumpInternal
    // Same rule as ConcentrationHelperImpl: the running profile's insulin, read synchronously because none of
    // these conversions can suspend, and 1.0 (the conversion identity) when nothing is in force.
    private val concentration: Double get() = profileFunction.runningICfg.value?.concentration ?: 1.0

    override fun isConfigured(): Boolean = activePumpInternal.isConfigured()
    /**
     * A driver whose `onStart` threw is not initialized, whatever it says about itself.
     *
     * The drivers answer this from DEVICE state - DanaRS reads `lastConnection > 0`, Dash reads
     * `podStateManager.isPodRunning` - and none of that is reset by `onStop`. So after a stop and a
     * failed start the driver still reports true while its service is not even bound, and every dosing
     * gate that asks here (the loop, the bolus wizard, the scenes) would be told it is ready.
     * The plugin is deliberately left ENABLED, so this is where the half-built state has to show up.
     */
    override fun isInitialized(): Boolean =
        (activePumpInternal as? PluginBase)?.lastStartFailed != true && activePumpInternal.isInitialized()
    override fun isSuspended(): Boolean = activePumpInternal.isSuspended()
    override fun isBusy(): Boolean = activePumpInternal.isBusy()
    override fun isConnected(): Boolean = activePumpInternal.isConnected()
    override fun isConnecting(): Boolean = activePumpInternal.isConnecting()
    override fun isHandshakeInProgress(): Boolean = activePumpInternal.isHandshakeInProgress()
    override fun waitForDisconnectionInSeconds(): Int = activePumpInternal.waitForDisconnectionInSeconds()
    override suspend fun getPumpStatus(reason: String) = activePumpInternal.getPumpStatus(reason)
    override val lastDataTime: StateFlow<Long> get() = activePumpInternal.lastDataTime
    override val lastBolusTime: StateFlow<Long?> get() = activePumpInternal.lastBolusTime
    override val lastBolusAmount: StateFlow<PumpInsulin?> get() = activePumpInternal.lastBolusAmount
    override val reservoirLevel: StateFlow<PumpInsulin?> get() = activePumpInternal.reservoirLevel
    override val batteryLevel: StateFlow<Int?> get() = activePumpInternal.batteryLevel
    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult = activePumpInternal.cancelTempBasal(enforceNew)
    override suspend fun cancelExtendedBolus(): PumpEnactResult = activePumpInternal.cancelExtendedBolus()
    override fun extendedStatus(): JsonObject = activePumpInternal.extendedStatus()
    override fun manufacturer(): ManufacturerType = activePumpInternal.manufacturer()
    override fun model(): PumpType = activePumpInternal.model()
    override fun serialNumber(): String = activePumpInternal.serialNumber()
    override val logSources: List<LogSource> get() = activePumpInternal.logSources
    override fun pumpSpecificShortStatus(veryShort: Boolean): String = activePumpInternal.pumpSpecificShortStatus(veryShort)
    override val isFakingTempsByExtendedBoluses: Boolean get() = activePumpInternal.isFakingTempsByExtendedBoluses
    override suspend fun loadTDDs(): PumpEnactResult = activePumpInternal.loadTDDs()
    override fun canHandleDST(): Boolean = activePumpInternal.canHandleDST()
    override fun getCustomActions(): List<CustomAction>? = activePumpInternal.getCustomActions()
    override fun executeCustomCommand(customCommand: CustomCommand): PumpEnactResult? = activePumpInternal.executeCustomCommand(customCommand)
    override suspend fun timezoneOrDSTChanged(timeChangeType: TimeChangeType) = activePumpInternal.timezoneOrDSTChanged(timeChangeType)
    override fun isUnreachableAlertTimeoutExceeded(unreachableTimeoutMilliseconds: Long): Boolean = activePumpInternal.isUnreachableAlertTimeoutExceeded(unreachableTimeoutMilliseconds)
    override fun setNeutralTempAtFullHour(): Boolean = activePumpInternal.setNeutralTempAtFullHour()
    override fun isBatteryChangeLoggingEnabled(): Boolean = activePumpInternal.isBatteryChangeLoggingEnabled()
    override fun reportsBatteryLevel(): Boolean = activePumpInternal.reportsBatteryLevel()
    override fun finishHandshaking() {
        activePumpInternal.finishHandshaking()
    }

    override fun connect(reason: String) {
        activePumpInternal.connect(reason)
    }

    override fun disconnect(reason: String) {
        activePumpInternal.disconnect(reason)
    }

    override fun stopConnecting() {
        activePumpInternal.stopConnecting()
    }

    override fun stopBolusDelivering() {
        activePumpInternal.stopBolusDelivering()
    }

    override fun executeCustomAction(customActionType: CustomActionType) {
        activePumpInternal.executeCustomAction(customActionType)
    }

    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult = error("Must no be called directly. Use: setNewBasalProfile(profile: EffectiveProfile)")
    override suspend fun setNewBasalProfile(profile: EffectiveProfile): PumpEnactResult = activePumpInternal.setNewBasalProfile(profile.toPump())

    override fun isThisProfileSet(profile: PumpProfile): Boolean = error("Must no be called directly. Use: isThisProfileSet(profile: EffectiveProfile)")
    override fun isThisProfileSet(profile: EffectiveProfile): Boolean = activePumpInternal.isThisProfileSet(profile.toPump())

    /**
     * Still in pump units. The caller converts it with the concentration of the profile it set: the running one,
     * used everywhere else in this class, is still the old profile at that moment.
     */
    override fun deliveredBasal(): List<ProfileValue>? = activePumpInternal.deliveredBasal()

    override val baseBasalRate: PumpRate get() = activePumpInternal.baseBasalRate

    /**
     * The answer to a dose while the pump has not written the profile of a new insulin concentration
     * ([ProfileFunction.isConcentrationChangePending]). Stopping a running TBR or extended bolus stays possible.
     */
    private fun refusedConcentrationChangePending(): PumpEnactResult {
        aapsLogger.error(LTag.PUMP, "Dose refused: the profile with the new insulin concentration is not written to the pump yet")
        return pumpEnactResultProvider().success(false).enacted(false).comment(ImplementationStrings.concentration_change_pending)
    }

    override suspend fun deliverTreatment(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        // Priming is in pump units already: it goes to the pump as it is, and its result comes back as it is.
        if (detailedBolusInfo.bolusType == BS.Type.PRIMING) return activePumpInternal.deliverTreatment(detailedBolusInfo)
        if (detailedBolusInfo.insulin > 0.0 && profileFunction.isConcentrationChangePending()) return refusedConcentrationChangePending()
        // Read once, so the way back uses the same factor as the way in.
        val concentration = concentration
        // IU -> cU. The max limit is applied in IU by ConstraintsChecker (it folds the pump's own cU cap
        // into the scan); here we (1) last-resort guard against the overall cU max [defense-in-depth, the
        // queue already applied it] and (2) floor to the pump's native pulse step so a concentration-unaware
        // driver never gets an off-grid amount (e.g. U200 0.25 IU -> 0.125 cU -> 0.10 cU). Reasons are logged.
        val requestedIu = detailedBolusInfo.insulin
        val converted = requestedIu / concentration
        val guarded = converted.coerceAtMost(constraintsChecker.getMaxBolusAllowed().value() / concentration)
        val result = Round.floorTo(guarded, activePumpInternal.bolusStepSize(guarded))
        if (result != converted)
            aapsLogger.warn(LTag.PUMP, "Concentration boundary adjusted bolus: requested $requestedIu IU -> $converted cU -> $result cU (concentration $concentration)")
        detailedBolusInfo.insulin = result
        // A bolus below the pump's native pulse step floors to 0.0 cU (e.g. U200 sub-0.10 IU SMB -> < 0.05 cU).
        // Sending 0.0 to a driver that requires insulin > 0 (Medtrum) crashes with IllegalArgumentException.
        // Short-circuit to a clean "processed, nothing delivered" result instead of calling the pump.
        if (result <= 0.0) {
            aapsLogger.warn(LTag.PUMP, "Bolus rounds to 0 under concentration $concentration (requested $requestedIu IU, below pump step) → not delivered")
            return pumpEnactResultProvider().success(true).enacted(false).bolusDelivered(0.0)
        }
        // cU -> IU. The driver answers in the units it was given, but every reader of bolusDelivered (SMS
        // reply, Nightscout device status, loop screen) expects IU. Under U200 it showed half the dose (#5191).
        return activePumpInternal.deliverTreatment(detailedBolusInfo).also {
            it.bolusDelivered = PumpInsulin(it.bolusDelivered).iU(concentration)
        }
    }

    override suspend fun setTempBasalAbsolute(absoluteRate: Double, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult =
        if (profileFunction.isConcentrationChangePending()) refusedConcentrationChangePending()
        else profileFunction.getProfile()?.let { profile ->
            // applyBasalConstraints folds the pump's own cU rate cap (ConstraintsChecker, in IU). Then convert
            // IU/h -> cU/h and floor to the pump's native absolute-temp-basal step. Reasons are logged.
            constraintsChecker.applyBasalConstraints(ConstraintObject(absoluteRate, aapsLogger), profile).value().let { absoluteAfterConstrains ->
                val converted = absoluteAfterConstrains / concentration
                val step = activePumpInternal.pumpDescription.tempAbsoluteStep
                val result = if (step > 0.0) Round.floorTo(converted, step) else converted
                if (result != converted)
                    aapsLogger.warn(LTag.PUMP, "Concentration boundary adjusted temp basal: $converted cU/h -> $result cU/h (concentration $concentration)")
                activePumpInternal.setTempBasalAbsolute(result, durationInMinutes, enforceNew, tbrType)
            }
        } ?: error("No profile running")

    override suspend fun setTempBasalPercent(
        percent: Int,
        durationInMinutes: Int,
        enforceNew: Boolean,
        tbrType: PumpSync.TemporaryBasalType
    ): PumpEnactResult =
        // A percent of the old basal program in the pump is just as wrong as an absolute rate.
        if (profileFunction.isConcentrationChangePending()) refusedConcentrationChangePending()
        else profileFunction.getProfile()?.let { profile ->
            constraintsChecker.applyBasalPercentConstraints(ConstraintObject(percent, aapsLogger), profile).value().let { percentAfterConstraint ->
                activePumpInternal.setTempBasalPercent(percentAfterConstraint, durationInMinutes, enforceNew, tbrType)
            }
        } ?: error("No profile running")

    override suspend fun setExtendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult {
        if (profileFunction.isConcentrationChangePending()) return refusedConcentrationChangePending()
        // Same boundary as deliverTreatment: last-resort guard against the overall cU max, then floor to the
        // pump's native extended-bolus step.
        val concentration = concentration
        val converted = insulin / concentration
        val guarded = converted.coerceAtMost(constraintsChecker.getMaxExtendedBolusAllowed().value() / concentration)
        val step = activePumpInternal.pumpDescription.extendedBolusStep
        val result = if (step > 0.0) Round.floorTo(guarded, step) else guarded
        if (result != converted)
            aapsLogger.warn(LTag.PUMP, "Concentration boundary adjusted extended bolus: requested $insulin IU -> $converted cU -> $result cU (concentration $concentration)")
        // cU -> IU, as in deliverTreatment.
        return activePumpInternal.setExtendedBolus(result, durationInMinutes).also {
            it.bolusDelivered = PumpInsulin(it.bolusDelivered).iU(concentration)
        }
    }

    /** In insulin units: the driver's step for the same amount in pump units, converted back. */
    override fun bolusStepSize(amount: Double): Double {
        val conc = concentration
        return toInsulinUnits(activePumpInternal.bolusStepSize(amount / conc), conc)
    }

    /** PumpWithConcentration.pumpDescription should be used instead of Pump.pumpDescription outside Pump Driver to have corrected values */
    override val pumpDescription: PumpDescription
        get() {
            val conc = concentration
            return if (conc != 1.0) {
                activePumpInternal.pumpDescription.clone().also {
                    it.bolusStep = toInsulinUnits(it.bolusStep, conc)
                    it.extendedBolusStep = toInsulinUnits(it.extendedBolusStep, conc)
                    it.extendedBolusMinAmount = toInsulinUnits(it.extendedBolusMinAmount, conc)
                    // No limit stays no limit (Double.MAX_VALUE times 2 would be infinity).
                    if (it.extendedBolusMaxAmount < Double.MAX_VALUE) it.extendedBolusMaxAmount = toInsulinUnits(it.extendedBolusMaxAmount, conc)
                    it.maxTempAbsolute = toInsulinUnits(it.maxTempAbsolute, conc)
                    it.tempAbsoluteStep = toInsulinUnits(it.tempAbsoluteStep, conc)
                    it.basalStep = toInsulinUnits(it.basalStep, conc)
                    it.basalMinimumRate = toInsulinUnits(it.basalMinimumRate, conc)
                    it.basalMaximumRate = toInsulinUnits(it.basalMaximumRate, conc)
                    it.maxReservoirReading = (it.maxReservoirReading * conc).toInt()
                }
            } else activePumpInternal.pumpDescription
        }

    /**
     * A value in pump units times the concentration, without the float tail: 0.05 * 0.2 is 0.010000000000000002,
     * and a step like that made Round overflow. 9 decimal places are far below any step or limit of a pump.
     */
    private fun toInsulinUnits(value: Double, conc: Double): Double = Round.roundTo(value * conc, 1e-9)
}