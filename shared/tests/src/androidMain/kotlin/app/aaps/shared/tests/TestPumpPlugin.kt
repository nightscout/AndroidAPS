package app.aaps.shared.tests

import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.profile.Profile.ProfileValue
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.implementation.pump.PumpEnactResultObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

@Suppress("MemberVisibilityCanBePrivate")
class TestPumpPlugin(val rh: ResourceHelper) : PumpWithConcentration {

    var connected = false
    var isProfileSet = true
    var pumpSuspended = false

    override fun isConnected() = connected
    override fun isConnecting() = false
    override fun isHandshakeInProgress() = false
    private val _lastDataTime = MutableStateFlow(0L)
    var lastData: Long
        get() = _lastDataTime.value
        set(value) {
            _lastDataTime.value = value
        }

    val baseBasal = 0.0
    // Filled for its own pump type, so a test reads the values of a pump that exists.
    override var pumpDescription = PumpDescription().fillFor(PumpType.GENERIC_AAPS)

    /** Whether the pump is set up (paired). An unpair makes it false. */
    var configured = true
    override fun isConfigured(): Boolean = configured
    override fun isInitialized(): Boolean = true
    override fun isSuspended(): Boolean = pumpSuspended
    override fun isBusy(): Boolean = false
    /** How often the queue asked to connect. */
    var connectCalls = 0

    /** How long the queue keeps the link after its last command, see [waitForDisconnectionInSeconds]. */
    var lingerSeconds = 0

    /** The pump cannot be reached, as when it is out of range: [connect] is counted but does not connect. */
    var refusesConnect = false

    override fun connect(reason: String) {
        connectCalls++
        if (!refusesConnect) connected = true
    }

    /** How often the queue asked to disconnect. */
    var disconnectCalls = 0

    override fun disconnect(reason: String) {
        disconnectCalls++
        connected = false
    }

    override fun stopConnecting() {
        connected = false
    }

    override fun waitForDisconnectionInSeconds(): Int = lingerSeconds
    override suspend fun getPumpStatus(reason: String) { /* not needed */
    }

    override suspend fun setNewBasalProfile(profile: EffectiveProfile): PumpEnactResult = PumpEnactResultObject(rh)
    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult = PumpEnactResultObject(rh)
    override fun isThisProfileSet(profile: EffectiveProfile): Boolean = isProfileSet
    override fun isThisProfileSet(profile: PumpProfile): Boolean = isProfileSet

    /** What the pump reports it really gives after a profile set. null: the profile exactly. */
    var delivered: List<ProfileValue>? = null
    override fun deliveredBasal(): List<ProfileValue>? = delivered
    private val _lastBolusTime = MutableStateFlow<Long?>(null)
    override val lastBolusTime: StateFlow<Long?> = _lastBolusTime
    private val _lastBolusAmount = MutableStateFlow<PumpInsulin?>(null)
    override val lastBolusAmount: StateFlow<PumpInsulin?> = _lastBolusAmount
    override val lastDataTime: StateFlow<Long> = _lastDataTime
    override val baseBasalRate: PumpRate get() = PumpRate(baseBasal)
    private val _reservoirLevel = MutableStateFlow<PumpInsulin?>(PumpInsulin(0.0))
    override val reservoirLevel: StateFlow<PumpInsulin?> = _reservoirLevel

    /** What the pump reports in its reservoir. null: not known yet. */
    var reservoir: PumpInsulin?
        get() = _reservoirLevel.value
        set(value) {
            _reservoirLevel.value = value
        }
    private val _batteryLevel = MutableStateFlow<Int?>(null)
    override val batteryLevel: StateFlow<Int?> = _batteryLevel
    /** Runs while a bolus is given, for a test that needs a bolus to take some time or to lose the link. */
    var duringBolus: suspend () -> Unit = {}
    override suspend fun deliverTreatment(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        duringBolus()
        return PumpEnactResultObject(rh).success(true)
    }
    override fun stopBolusDelivering() { /* not needed */
    }

    override suspend fun setTempBasalAbsolute(absoluteRate: Double, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult =
        PumpEnactResultObject(rh).success(true)

    override suspend fun setTempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult =
        PumpEnactResultObject(rh).success(true)

    override suspend fun setExtendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult = PumpEnactResultObject(rh).success(true)
    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult = PumpEnactResultObject(rh).success(true)
    override suspend fun cancelExtendedBolus(): PumpEnactResult = PumpEnactResultObject(rh).success(true)
    override fun manufacturer(): ManufacturerType = ManufacturerType.AAPS
    override fun model(): PumpType = PumpType.GENERIC_AAPS
    override fun serialNumber(): String = "1"
    override val logSources: List<LogSource> = emptyList()
    override fun pumpSpecificShortStatus(veryShort: Boolean): String = "Virtual Pump"
    override val isFakingTempsByExtendedBoluses: Boolean = false
    override suspend fun loadTDDs(): PumpEnactResult = PumpEnactResultObject(rh).success(true)
    override fun canHandleDST(): Boolean = true
    override suspend fun timezoneOrDSTChanged(timeChangeType: TimeChangeType) { /* not needed */
    }

    /** Entries this fake pump contributes to the Nightscout "extended" section. */
    var extendedStatusExtras: JsonObject = JsonObject(emptyMap())

    override fun extendedStatus(): JsonObject = extendedStatusExtras

    override fun selectedActivePump(): Pump = this
}