package app.aaps.pump.medtrum

import android.util.Base64
import app.aaps.core.data.model.TE
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.TemporaryBasalStorage
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.MidnightTime
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.medtrum.code.ConnectionState
import app.aaps.pump.medtrum.comm.enums.AlarmSetting
import app.aaps.pump.medtrum.comm.enums.AlarmState
import app.aaps.pump.medtrum.comm.enums.BasalType
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.comm.enums.ModelType
import app.aaps.pump.medtrum.extension.toByteArray
import app.aaps.pump.medtrum.extension.toInt
import app.aaps.pump.medtrum.keys.MedtrumBooleanKey
import app.aaps.pump.medtrum.keys.MedtrumBooleanNonKey
import app.aaps.pump.medtrum.keys.MedtrumDoubleNonKey
import app.aaps.pump.medtrum.keys.MedtrumIntKey
import app.aaps.pump.medtrum.keys.MedtrumIntNonKey
import app.aaps.pump.medtrum.keys.MedtrumLongNonKey
import app.aaps.pump.medtrum.keys.MedtrumStringKey
import app.aaps.pump.medtrum.keys.MedtrumStringNonKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import java.util.EnumSet
import java.util.GregorianCalendar
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.round

@SingleIn(AppScope::class)
@Inject
class MedtrumPump(
    private val aapsLogger: AAPSLogger,
    private val rh: ResourceHelper,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val pumpSync: PumpSync,
    private val temporaryBasalStorage: TemporaryBasalStorage,
    private val bolusProgressData: BolusProgressData
) {

    companion object {

        const val FAKE_TBR_LENGTH = 4800L
        private const val MINUTES_PER_DAY = 24 * 60

        // 1 U/h for one hour is 20 steps of 0.05 U/h for 60 minutes.
        private const val STEP_MINUTES_PER_UNIT = 1200.0

        // The patch gives rates in steps of 0.05 U/h. Less than half a step is the same rate.
        private const val RATE_TOLERANCE = 0.01

        // The longest time a new connect waits for the end of a disconnect. Android usually closes the link
        // in less than 1 s. The limit is for a link that never reports its end: the connect then goes on.
        private const val DISCONNECT_WAIT_MS = 5000L
    }

    // Connection state flow
    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionStateFlow: StateFlow<ConnectionState> = _connectionState
    var connectionState: ConnectionState
        get() = _connectionState.value
        set(value) {
            _connectionState.value = value
        }

    // The time when the last disconnect started
    private var disconnectStartTime = 0L

    /** Sets the state to DISCONNECTING and keeps the time, for [disconnectInProgress]. */
    fun startDisconnect() {
        disconnectStartTime = dateUtil.now()
        connectionState = ConnectionState.DISCONNECTING
    }

    /**
     * True when a disconnect started less than 5 s ago and the link did not report its end yet.
     *
     * A connect must then wait. The end of the old link comes later and sets the state to DISCONNECTED and
     * IDLE: if a new connect already started, it loses the track of it. Also Android can give back the old
     * link that is still open, and the setup of the connection on it does not complete.
     */
    fun disconnectInProgress(): Boolean =
        connectionState == ConnectionState.DISCONNECTING && dateUtil.now() - disconnectStartTime < DISCONNECT_WAIT_MS

    // Pump state flow
    private val _pumpState = MutableStateFlow(MedtrumPumpState.NONE)
    val pumpStateFlow: StateFlow<MedtrumPumpState> = _pumpState
    var pumpState: MedtrumPumpState
        get() = _pumpState.value
        set(value) {
            // Maintain patchPrimed flag: set once we reach PRIMING, clear only on STOPPED
            when {
                value >= MedtrumPumpState.PRIMING && value < MedtrumPumpState.STOPPED -> patchPrimed = true
                value == MedtrumPumpState.STOPPED                                     -> patchPrimed = false
            }
            
            _pumpState.value = value
            preferences.put(MedtrumIntNonKey.PumpState, value.state.toInt())
        }

    // Active alarms
    private var _activeAlarms: EnumSet<AlarmState> = EnumSet.noneOf(AlarmState::class.java)
    var activeAlarms: EnumSet<AlarmState>
        get() = _activeAlarms
        set(value) {
            _activeAlarms = value
        }

    // New pump warnings
    private val _pumpWarning = MutableStateFlow(AlarmState.NONE)
    val pumpWarningFlow: StateFlow<AlarmState> = _pumpWarning
    var pumpWarning: AlarmState
        get() = _pumpWarning.value
        set(value) {
            _pumpWarning.value = value
        }

    // Prime progress as state flow
    private val _primeProgress = MutableStateFlow(0)
    val primeProgressFlow: StateFlow<Int> = _primeProgress
    var primeProgress: Int
        get() = _primeProgress.value
        set(value) {
            _primeProgress.value = value
        }

    // Tracks that the patch has started priming at least once during the current activation session.
    // Set when pumpState reaches PRIMING; cleared only by STOPPED or NONE.
    // Used to detect an unexpected patch reset and block activation in that case.
    private var _patchPrimed = false
    var patchPrimed: Boolean
        get() = _patchPrimed
        set(value) {
            _patchPrimed = value
            preferences.put(MedtrumBooleanNonKey.PatchPrimed, value)
        }

    private var _lastBasalType: MutableStateFlow<BasalType> = MutableStateFlow(BasalType.NONE)
    val lastBasalTypeFlow: StateFlow<BasalType> = _lastBasalType
    val lastBasalType: BasalType
        get() = _lastBasalType.value

    private val _lastBasalRate = MutableStateFlow(0.0)
    val lastBasalRateFlow: StateFlow<Double> = _lastBasalRate
    val lastBasalRate: Double
        get() = _lastBasalRate.value

    // Null until the patch was read, as after an app start: that is no empty reservoir (#5768)
    private val _reservoirFlow = MutableStateFlow<Double?>(null)
    val reservoirFlow: StateFlow<Double?> = _reservoirFlow.asStateFlow()
    var reservoir: Double?
        get() = reservoirFlow.value
        set(value) {
            _reservoirFlow.value = value
        }

    var batteryVoltage_A = 0.0 // Not used in UI
    private val _batteryVoltage_BFlow = MutableStateFlow(0.0)
    val batteryVoltage_BFlow: StateFlow<Double> = _batteryVoltage_BFlow.asStateFlow()
    val batteryFlow: StateFlow<Int?> = MutableStateFlow(null) // Medtrum reports voltage, not percentage
    var batteryVoltage_B: Double
        get() = batteryVoltage_BFlow.value
        set(value) {
            _batteryVoltage_BFlow.value = value
        }

    /** Stuff stored in preferences */
    private var _patchSessionToken = 0L
    var patchSessionToken: Long
        get() = _patchSessionToken
        set(value) {
            _patchSessionToken = value
            preferences.put(MedtrumLongNonKey.SessionToken, value)
        }

    // Note: This is not always incremented by the pump, so it is not a reliable indicator for activation unless we reset it on deactivation
    // see resetPatchParameters()
    private var _patchId = 0L
    var patchId: Long
        get() = _patchId
        set(value) {
            _patchId = value
            preferences.put(MedtrumLongNonKey.PatchId, value)
        }

    private var _currentSequenceNumber = 0
    var currentSequenceNumber: Int
        get() = _currentSequenceNumber
        set(value) {
            _currentSequenceNumber = value
            preferences.put(MedtrumIntNonKey.CurrentSequenceNumber, value)
        }

    private var _syncedSequenceNumber = 0
    var syncedSequenceNumber: Int
        get() = _syncedSequenceNumber
        set(value) {
            _syncedSequenceNumber = value
            preferences.put(MedtrumIntNonKey.SyncedSequenceNumber, value)
        }

    private var _actualBasalProfile = byteArrayOf(0)
    var actualBasalProfile: ByteArray
        get() = _actualBasalProfile
        set(value) {
            _actualBasalProfile = value
            val encodedString = Base64.encodeToString(value, Base64.DEFAULT)
            preferences.put(MedtrumStringNonKey.ActualBasalProfile, encodedString ?: "")
        }

    private val _lastBolusTimeFlow = MutableStateFlow<Long?>(null) // Time in ms!
    val lastBolusTimeFlow: StateFlow<Long?> = _lastBolusTimeFlow.asStateFlow()
    var lastBolusTime: Long?
        get() = lastBolusTimeFlow.value
        set(value) {
            _lastBolusTimeFlow.value = value
            preferences.put(MedtrumLongNonKey.LastBolusTime, value ?: 0L)
        }

    private val _lastBolusAmountFlow = MutableStateFlow<Double?>(null)
    val lastBolusAmountFlow: StateFlow<Double?> = _lastBolusAmountFlow.asStateFlow()
    var lastBolusAmount: Double?
        get() = lastBolusAmountFlow.value
        set(value) {
            _lastBolusAmountFlow.value = value
            preferences.put(MedtrumDoubleNonKey.LastBolusAmount, value ?: 0.0)
        }

    private val _lastConnectionFlow = MutableStateFlow(0L) // Time in ms!
    val lastConnectionFlow: StateFlow<Long> = _lastConnectionFlow.asStateFlow()
    var lastConnection: Long
        get() = lastConnectionFlow.value
        set(value) {
            _lastConnectionFlow.value = value
            preferences.put(MedtrumLongNonKey.LastConnection, value)
        }

    private var _deviceType: Int = 0 // As reported by pump
    var deviceType: Int
        get() = _deviceType
        set(value) {
            _deviceType = value
            preferences.put(MedtrumIntNonKey.DeviceType, value)
        }

    private var _swVersion: String = "" // As reported by pump
    var swVersion: String
        get() = _swVersion
        set(value) {
            _swVersion = value
            preferences.put(MedtrumStringNonKey.SwVersion, value)
        }

    private var _patchStartTime = 0L // Time in ms!
    var patchStartTime: Long
        get() = _patchStartTime
        set(value) {
            _patchStartTime = value
            preferences.put(MedtrumLongNonKey.PatchStartTime, value)
        }

    private var _pumpTimeZoneOffset = 0 // As reported by pump
    var pumpTimeZoneOffset: Int
        get() = _pumpTimeZoneOffset
        set(value) {
            _pumpTimeZoneOffset = value
            preferences.put(MedtrumIntNonKey.PumpTimezoneOffset, value)
        }

    private var _pumpSN = 0L
    val pumpSN: Long
        get() = _pumpSN

    val pumpSNFromSP: Long
        get() =
            try {
                preferences.get(MedtrumStringNonKey.SnInput).toLong(radix = 16)
            } catch (_: NumberFormatException) {
                aapsLogger.debug(LTag.PUMP, "pumpSNFromSP: Invalid input!")
                0L
            }

    var needCheckTimeUpdate = false
    var lastTimeReceivedFromPump = 0L // Time in ms!
    var suspendTime = 0L // Time in ms!
    var patchAge = 0L // Time in seconds?! // As reported by pump, not used (yet)

    // bolus status
    private var _bolusStartTime = 0L // Time in ms!
    var bolusStartTime: Long
        get() = _bolusStartTime
        set(value) {
            _bolusStartTime = value
            preferences.put(MedtrumLongNonKey.BolusStartTime, value)
        }
    private var _bolusAmountToBeDelivered = 0.0 // amount to be delivered
    var bolusAmountToBeDelivered: Double
        get() = _bolusAmountToBeDelivered
        set(value) {
            _bolusAmountToBeDelivered = value
            preferences.put(MedtrumDoubleNonKey.BolusAmountToBeDelivered, value)
        }

    var bolusProgressLastTimeStamp: Long = 0 // timestamp of last bolus progress message
    var bolusStopped = false // bolus stopped by user

    /**
     * True when the patch answered the cancel of the current bolus. False when the phone had no link and sent no
     * cancel, or when no try got an answer. Set before [bolusStopped], because the bolus thread reads both.
     */
    @Volatile var bolusStopConfirmed = false
    var bolusDone = true // Bolus completed or stopped on pump, initialize as true as to don't show bolus on init
    var bolusErrorReason: String? = null

    private val _bolusAmountDelivered = MutableStateFlow(0.0)
    val bolusAmountDeliveredFlow: StateFlow<Double> = _bolusAmountDelivered

    // Pump-tracked amount delivered for the CURRENT bolus — the source of truth for the delivery verdict
    // (MedtrumPlugin.deliverTreatment), decoupled from the shared BolusProgressData UI/wear channel which a
    // concurrent SMB/clear can null out mid-bolus (→ false "bolus not delivered"). Reset to 0 at each bolus start.
    var bolusAmountDelivered: Double
        get() = _bolusAmountDelivered.value
        set(value) {
            _bolusAmountDelivered.value = value
        }

    // Last basal status update (from pump)
    private var _lastBasalSequence = 0
    val lastBasalSequence: Int
        get() = _lastBasalSequence

    private var _lastBasalPatchId = 0L
    val lastBasalPatchId: Long
        get() = _lastBasalPatchId

    private var _lastBasalStartTime = 0L
    val lastBasalStartTime: Long
        get() = _lastBasalStartTime

    private var _lastBasalDuration = 0
    val lastBasalDuration: Int
        get() = _lastBasalDuration

    val baseBasalRate: Double
        get() = getHourlyBasalFromMedtrumProfileArray(actualBasalProfile, dateUtil.now())

    // TBR status
    val tempBasalInProgress: Boolean
        get() = lastBasalType == BasalType.ABSOLUTE_TEMP || lastBasalType == BasalType.RELATIVE_TEMP
    val tempBasalAbsoluteRate: Double
        get() = if (tempBasalInProgress) lastBasalRate else 0.0

    // Last stop status update
    var lastStopSequence = 0
    var lastStopPatchId = 0L

    // User settings (desired values, to be set on pump)
    var desiredPatchExpiration = false
    var desiredAlarmSetting = AlarmSetting.LIGHT_VIBRATE_AND_BEEP
    var desiredHourlyMaxInsulin: Int = 40
    var desiredDailyMaxInsulin: Int = 180

    /** The highest hourly maximum that the patch takes, in patch units. */
    fun patchHourlyMaxLimit(): Int = if (pumpType() == MedtrumPumpModel.MEDTRUM_300U) 60 else 40

    /** The highest daily maximum that the patch takes, in patch units. */
    fun patchDailyMaxLimit(): Int = if (pumpType() == MedtrumPumpModel.MEDTRUM_300U) 270 else 180

    /**
     * A maximum as the patch takes it: in steps of 0.05 patch unit.
     *
     * The setting is in U. The patch counts in its own units: one patch unit is [concentration] × U.
     * Before, the setting was sent as it is, so with U200 the patch allowed twice the insulin of the setting.
     * A value above [patchLimit] (in patch units) is sent as [patchLimit], so the maximum can only go down.
     */
    fun maxInsulinSteps(units: Int, concentration: Double, patchLimit: Int): Int =
        round(min(units / concentration, patchLimit.toDouble()) / 0.05).toInt()
    var desiredPumpWarning = true
    var desiredPumpWarningExpiryThresholdHours = 72

    fun pumpType(): MedtrumPumpModel = pumpType(ModelType.fromValue(deviceType))

    fun pumpType(type: ModelType): MedtrumPumpModel =
        when (type) {
            ModelType.MD0201, ModelType.MD8201 -> MedtrumPumpModel.MEDTRUM_NANO
            ModelType.MD8301                   -> MedtrumPumpModel.MEDTRUM_300U
            else                               -> MedtrumPumpModel.MEDTRUM_UNTESTED
        }

    fun loadVarsFromSP() {
        // Load stuff from preferences
        _patchSessionToken = preferences.get(MedtrumLongNonKey.SessionToken)
        _lastConnectionFlow.value = preferences.get(MedtrumLongNonKey.LastConnection)
        _lastBolusTimeFlow.value = preferences.get(MedtrumLongNonKey.LastBolusTime).takeIf { it != 0L }
        _lastBolusAmountFlow.value = preferences.get(MedtrumDoubleNonKey.LastBolusAmount).takeIf { it != 0.0 }
        _currentSequenceNumber = preferences.get(MedtrumIntNonKey.CurrentSequenceNumber)
        _patchId = preferences.get(MedtrumLongNonKey.PatchId)
        _syncedSequenceNumber = preferences.get(MedtrumIntNonKey.SyncedSequenceNumber)
        _pumpState.value = MedtrumPumpState.fromByte(preferences.get(MedtrumIntNonKey.PumpState).toByte())
        _deviceType = preferences.get(MedtrumIntNonKey.DeviceType)
        _swVersion = preferences.get(MedtrumStringNonKey.SwVersion)
        _patchStartTime = preferences.get(MedtrumLongNonKey.PatchStartTime)
        _pumpTimeZoneOffset = preferences.get(MedtrumIntNonKey.PumpTimezoneOffset)
        _bolusStartTime = preferences.get(MedtrumLongNonKey.BolusStartTime)
        _bolusAmountToBeDelivered = preferences.get(MedtrumDoubleNonKey.BolusAmountToBeDelivered)
        _patchPrimed = preferences.get(MedtrumBooleanNonKey.PatchPrimed)

        loadActiveAlarms()

        val encodedString = preferences.get(MedtrumStringNonKey.ActualBasalProfile)
        try {
            _actualBasalProfile = Base64.decode(encodedString, Base64.DEFAULT)
        } catch (_: Exception) {
            aapsLogger.warn(LTag.PUMP, "Error decoding basal profile from preferences: $encodedString")
        }

        loadUserSettingsFromSP()
    }

    fun loadUserSettingsFromSP() {
        desiredPatchExpiration = preferences.get(MedtrumBooleanKey.MedtrumPatchExpiration)
        val alarmSettingCode = preferences.get(MedtrumStringKey.MedtrumAlarmSettings).toByte()
        desiredAlarmSetting = AlarmSetting.entries.firstOrNull { it.code == alarmSettingCode } ?: AlarmSetting.LIGHT_VIBRATE_AND_BEEP
        desiredHourlyMaxInsulin = preferences.get(MedtrumIntKey.MedtrumHourlyMaxInsulin)
        desiredDailyMaxInsulin = preferences.get(MedtrumIntKey.MedtrumDailyMaxInsulin)
        desiredPumpWarning = preferences.get(MedtrumBooleanKey.MedtrumWarningNotification)
        desiredPumpWarningExpiryThresholdHours = preferences.get(MedtrumIntKey.MedtrumPumpExpiryWarningHours)
        _pumpSN = pumpSNFromSP

    }

    fun buildMedtrumProfileArray(nsProfile: Profile): ByteArray? {
        val list = nsProfile.getBasalValues()
        var basals = byteArrayOf()
        for (item in list) {
            val rate = round(item.value / 0.05).toInt()
            val time = item.timeAsSeconds / 60
            if (rate > 0xFFF || time > 0xFFF) {
                aapsLogger.error(LTag.PUMP, "buildMedtrumProfileArray: rate or time too large: $rate, $time")
                return null
            }
            basals += ((rate shl 12) + time).toByteArray(3)
            aapsLogger.debug(LTag.PUMP, "buildMedtrumProfileArray: value: ${item.value} time: ${item.timeAsSeconds}, converted: $rate, $time")
        }
        return (list.size).toByteArray(1) + basals
    }

    fun getHourlyBasalFromMedtrumProfileArray(basalProfile: ByteArray, timestamp: Long): Double {
        val basalCount = basalProfile[0].toInt()
        var basal = 0.0
        if (basalProfile.size < 4 || (basalProfile.size - 1) % 3 != 0 || basalCount > 24) {
            aapsLogger.debug(LTag.PUMP, "getHourlyBasalFromMedtrumProfileArray: No valid basal profile set")
            return basal
        }

        val date = GregorianCalendar()
        date.timeInMillis = timestamp
        val hourOfDayMinutes = date[GregorianCalendar.HOUR_OF_DAY] * 60 + date[GregorianCalendar.MINUTE]

        for (index in 0 until basalCount) {
            val currentIndex = 1 + (index * 3)
            val nextIndex = currentIndex + 3
            val rateAndTime = basalProfile.copyOfRange(currentIndex, nextIndex).toInt()
            val rate = (rateAndTime shr 12) * 0.05
            val startMinutes = rateAndTime and 0xFFF

            val endMinutes = if (nextIndex < basalProfile.size) {
                val nextRateAndTime = basalProfile.copyOfRange(nextIndex, nextIndex + 3).toInt()
                nextRateAndTime and 0xFFF
            } else {
                24 * 60
            }

            if (hourOfDayMinutes in startMinutes until endMinutes) {
                basal = rate
                aapsLogger.debug(LTag.PUMP, "getHourlyBasalFromMedtrumProfileArray: basal: $basal")
                break
            }
        }
        return basal
    }

    /**
     * The insulin of each hour of the day from midnight, in U/h, from a profile as the patch keeps it (#2454). Each
     * rate is a number of 0.05 U/h steps; an hour with two rates counts each one for its minutes. null when the
     * array holds no valid profile from midnight.
     */
    fun hourlyBasalFromMedtrumProfileArray(basalProfile: ByteArray): List<Double>? {
        if (basalProfile.size < 4 || (basalProfile.size - 1) % 3 != 0) return null
        val basalCount = basalProfile[0].toInt()
        if (basalCount > 24 || basalCount != (basalProfile.size - 1) / 3) return null
        // (steps of 0.05 U/h, start minute)
        val entries = (0 until basalCount).map { index ->
            val rateAndTime = basalProfile.copyOfRange(1 + index * 3, 4 + index * 3).toInt()
            Pair(rateAndTime shr 12, rateAndTime and 0xFFF)
        }
        if (entries.first().second != 0) return null
        return (0 until 24).map { hour ->
            var stepMinutes = 0
            entries.forEachIndexed { index, (steps, start) ->
                val end = entries.getOrNull(index + 1)?.second ?: MINUTES_PER_DAY
                val overlap = minOf(end, (hour + 1) * 60) - maxOf(start, hour * 60)
                if (overlap > 0) stepMinutes += steps * overlap
            }
            stepMinutes / STEP_MINUTES_PER_UNIT
        }
    }

    /**
     * True when the current bolus was stopped before the patch gave any insulin of it: the record of the bolus can
     * then be set to 0 U. The patch must have confirmed the cancel, and must have reported nothing given for this
     * bolus ([bolusAmountDelivered] is set to 0 before the bolus is sent).
     *
     * The shared bolus progress is not used for this. For an SMB the queue clears it before the stop, so a stopped
     * SMB was always set to 0 U. Without a link no cancel is sent, and the patch gives the full dose.
     * In all other cases the record keeps the full dose until the history read writes the amount the patch gave.
     */
    fun stoppedBolusGaveNothing(): Boolean = bolusStopped && bolusStopConfirmed && bolusAmountDelivered == 0.0

    fun handleBolusStatusUpdate(bolusType: Int, bolusCompleted: Boolean, amountDelivered: Double) {
        aapsLogger.debug(LTag.PUMP, "handleBolusStatusUpdate: bolusType: $bolusType bolusCompleted: $bolusCompleted amountDelivered: $amountDelivered")
        bolusProgressLastTimeStamp = dateUtil.now()
        _bolusAmountDelivered.value = amountDelivered
        // The pump sends the state of its last bolus on every connection. When that bolus is already done, this is
        // an old bolus: the queue may already show the progress of a new bolus, which must not get the old amount.
        if (!bolusDone) bolusProgressData.updateProgress(PumpInsulin(amountDelivered))
        bolusDone = bolusCompleted
    }

    fun handleBasalStatusUpdate(basalType: BasalType, basalValue: Double, basalSequence: Int, basalPatchId: Long, basalStartTime: Long) {
        handleBasalStatusUpdate(basalType, basalValue, basalSequence, basalPatchId, basalStartTime, dateUtil.now())
    }

    fun handleBasalStatusUpdate(basalType: BasalType, basalRate: Double, basalSequence: Int, basalPatchId: Long, basalStartTime: Long, receivedTime: Long) {
        aapsLogger.debug(
            LTag.PUMP,
            "handleBasalStatusUpdate: basalType: $basalType basalValue: $basalRate basalSequence: $basalSequence basalPatchId: $basalPatchId basalStartTime: $basalStartTime receivedTime: $receivedTime"
        )
        @Suppress("UNNECESSARY_SAFE_CALL") // Safe call to allow mocks to return null
        val expectedTemporaryBasal = runBlocking { pumpSync.expectedPumpState() }?.temporaryBasal
        var durationInMin = 0
        when {
            basalType.isTempBasal() && expectedTemporaryBasal?.pumpId != basalStartTime                                                                     -> {
                // Note: temporaryBasalInfo will be removed from temporaryBasalStorage after this call
                val temporaryBasalInfo = temporaryBasalStorage.findTemporaryBasal(basalStartTime, basalRate)
                val continued = if (temporaryBasalInfo == null) continuedAfterMidnight(basalType, basalRate, basalPatchId, basalStartTime, expectedTemporaryBasal) else null

                // If duration is unknown, no way to get it now, set patch lifetime as duration
                val duration = temporaryBasalInfo?.duration ?: continued?.let { it.end - basalStartTime } ?: T.mins(FAKE_TBR_LENGTH).msecs()
                durationInMin = T.msecs(duration).mins().toInt()
                val adjustedBasalRate = if (basalType == BasalType.ABSOLUTE_TEMP) {
                    basalRate
                } else {
                    (basalRate / baseBasalRate) * 100 // calculate the percentage of the original basal rate
                }
                val newRecord = runBlocking {
                    pumpSync.syncTemporaryBasalWithPumpId(
                        timestamp = basalStartTime,
                        rate = PumpRate(adjustedBasalRate),
                        duration = duration,
                        isAbsolute = (basalType == BasalType.ABSOLUTE_TEMP),
                        type = temporaryBasalInfo?.type ?: continued?.type,
                        pumpId = basalStartTime,
                        pumpType = pumpType(),
                        pumpSerial = pumpSN.toString(radix = 16)
                    )
                }
                aapsLogger.debug(
                    LTag.PUMPCOMM,
                    "handleBasalStatusUpdate: ${newRecordInfo(newRecord)}EVENT TEMP_START ($basalType) ${dateUtil.dateAndTimeString(basalStartTime)} ($basalStartTime) " + "Rate: $basalRate Duration: $duration temporaryBasalInfo: $temporaryBasalInfo, expectedTemporaryBasal: $expectedTemporaryBasal, continuedAfterMidnight: ${continued != null}"
                )
            }

            basalType.isSuspendedByPump() && expectedTemporaryBasal?.pumpId != basalStartTime                                                               -> {
                if (expectedTemporaryBasal != null && expectedTemporaryBasal.timestamp > basalStartTime && expectedTemporaryBasal.duration == T.mins(FAKE_TBR_LENGTH).msecs()) {
                    aapsLogger.debug(LTag.PUMPCOMM, "handleBasalStatusUpdate: invalidateTemporaryBasal: ${expectedTemporaryBasal.timestamp}")
                    runBlocking { pumpSync.invalidateTemporaryBasalWithPumpId(expectedTemporaryBasal.pumpId ?: 0L, expectedTemporaryBasal.pumpType, expectedTemporaryBasal.pumpSerial) }
                }
                val newRecord = runBlocking {
                    pumpSync.syncTemporaryBasalWithPumpId(
                        timestamp = basalStartTime,
                        rate = PumpRate(0.0),
                        duration = T.mins(FAKE_TBR_LENGTH).msecs(),
                        isAbsolute = true,
                        type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
                        pumpId = basalStartTime,
                        pumpType = pumpType(),
                        pumpSerial = pumpSN.toString(radix = 16)
                    )
                }
                aapsLogger.debug(
                    LTag.PUMPCOMM,
                    "handleBasalStatusUpdate: ${newRecordInfo(newRecord)}EVENT TEMP_START ($basalType) ${dateUtil.dateAndTimeString(basalStartTime)} ($basalStartTime) " +
                        "expectedTemporaryBas$expectedTemporaryBasal"
                )
            }

            basalType == BasalType.NONE && expectedTemporaryBasal?.rate != basalRate && expectedTemporaryBasal?.duration != T.mins(FAKE_TBR_LENGTH).msecs() -> {
                // Pump suspended, set fake TBR
                setFakeTBR()
            }

            basalType == BasalType.STANDARD                                                                                                                 -> {
                if (expectedTemporaryBasal != null) {
                    // Pump resumed, sync end
                    val success = runBlocking {
                        pumpSync.syncStopTemporaryBasalWithPumpId(
                            timestamp = basalStartTime + 250, // Time of normal basal start = time of tbr end
                            endPumpId = basalStartTime + 250, // +250ms Make sure there is time between start and stop of TBR
                            pumpType = pumpType(),
                            pumpSerial = pumpSN.toString(radix = 16)
                        )
                    }
                    aapsLogger.debug(LTag.PUMPCOMM, "handleBasalStatusUpdate: EVENT TEMP_END ${dateUtil.dateAndTimeString(basalStartTime)} ($basalStartTime) success: $success")
                }
            }
        }

        // Update medtrum pump state
        _lastBasalType.value = basalType
        _lastBasalRate.value = basalRate
        _lastBasalSequence = basalSequence
        if (basalSequence > currentSequenceNumber) {
            currentSequenceNumber = basalSequence
        }
        _lastBasalPatchId = basalPatchId
        if (basalPatchId != patchId) {
            aapsLogger.error(LTag.PUMP, "handleBasalStatusUpdate: WTF? PatchId in status update does not match current patchId!")
        }
        _lastBasalStartTime = basalStartTime
        _lastBasalDuration = durationInMin
    }

    /**
     * The running temporary basal when the patch reports it again as a new record at local midnight.
     *
     * At midnight the patch ends its running basal record and starts a new one. The new record has
     * the same rate and the start time 00:00:00. The patch keeps the end of the temporary basal that
     * AAPS sent. The status gives no duration, and AAPS found the request of this temporary basal at
     * the first report, so no request matches the new record. Without this function the new record
     * gets [FAKE_TBR_LENGTH] as duration. The loop then does not send a temporary basal again, and the
     * patch goes back to the profile basal at the real end with no record of that in AAPS, until the
     * next connection.
     *
     * All of these must be true:
     * - the new record starts at local midnight, before the end of the running temporary basal
     * - the previous report of the patch was the running temporary basal: same patch, same start time
     * - the previous report and the new record are absolute temporary basals with the same rate, in
     *   pump units, so the insulin concentration has no effect
     * - the running temporary basal is not the fake one of a stopped patch
     *
     * @return the running temporary basal, or null when the new record is not its continuation
     */
    private fun continuedAfterMidnight(
        basalType: BasalType,
        basalRate: Double,
        basalPatchId: Long,
        basalStartTime: Long,
        expectedTemporaryBasal: PumpSync.PumpState.TemporaryBasal?
    ): PumpSync.PumpState.TemporaryBasal? {
        val running = expectedTemporaryBasal ?: return null
        val isContinuation = basalType == BasalType.ABSOLUTE_TEMP &&
            MidnightTime.millisFromMidnight(basalStartTime, SystemTimeZone.current()) == 0L &&
            basalStartTime > running.timestamp && basalStartTime < running.end &&
            running.isAbsolute && running.duration != T.mins(FAKE_TBR_LENGTH).msecs() &&
            running.pumpId == _lastBasalStartTime &&
            _lastBasalType.value == BasalType.ABSOLUTE_TEMP &&
            _lastBasalPatchId == basalPatchId &&
            abs(_lastBasalRate.value - basalRate) < RATE_TOLERANCE
        return if (isContinuation) running else null
    }

    fun handleStopStatusUpdate(stopSequence: Int, stopPatchId: Long) {
        aapsLogger.debug(LTag.PUMP, "handleStopStatusUpdate: stopSequence: $stopSequence stopPatchId: $stopPatchId")
        lastStopSequence = stopSequence
        if (stopSequence > currentSequenceNumber) {
            currentSequenceNumber = stopSequence
        }
        lastStopPatchId = stopPatchId
        if (stopPatchId != patchId) {
            aapsLogger.error(LTag.PUMP, "handleStopStatusUpdate: WTF? PatchId in status update does not match current patchId!")
        }
    }

    fun setFakeTBRIfNotSet() {
        val expectedTemporaryBasal = runBlocking { pumpSync.expectedPumpState() }.temporaryBasal
        if (expectedTemporaryBasal?.duration != T.mins(FAKE_TBR_LENGTH).msecs()) {
            setFakeTBR()
            _lastBasalType.value = BasalType.NONE
            _lastBasalRate.value = 0.0
            _lastBasalDuration = FAKE_TBR_LENGTH.toInt()
        }
    }

    private fun setFakeTBR() {
        val newRecord = runBlocking {
            pumpSync.syncTemporaryBasalWithPumpId(
                timestamp = dateUtil.now(),
                rate = PumpRate(0.0),
                duration = T.mins(FAKE_TBR_LENGTH).msecs(),
                isAbsolute = true,
                type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
                pumpId = dateUtil.now(),
                pumpType = pumpType(),
                pumpSerial = pumpSN.toString(radix = 16)
            )
        }
        aapsLogger.debug(
            LTag.PUMPCOMM,
            "handleBasalStatusUpdate: ${newRecordInfo(newRecord)}EVENT TEMP_START (FAKE)"
        )
    }

    fun addAlarm(alarm: AlarmState) {
        activeAlarms.add(alarm)
        saveActiveAlarms()
    }

    fun removeAlarm(alarm: AlarmState) {
        activeAlarms.remove(alarm)
        saveActiveAlarms()
    }

    fun clearAlarmState() {
        activeAlarms.clear()
        saveActiveAlarms()
    }

    fun alarmStateToString(alarmState: AlarmState): String {
        val stringId = when (alarmState) {
            AlarmState.NONE                 -> R.string.alarm_none
            AlarmState.PUMP_LOW_BATTERY     -> R.string.alarm_pump_low_battery
            AlarmState.PUMP_LOW_RESERVOIR   -> R.string.alarm_pump_low_reservoir
            AlarmState.PUMP_EXPIRES_SOON    -> R.string.alarm_pump_expires_soon
            AlarmState.LOW_BG_SUSPENDED     -> R.string.alarm_low_bg_suspended
            AlarmState.LOW_BG_SUSPENDED2    -> R.string.alarm_low_bg_suspended2
            AlarmState.AUTO_SUSPENDED       -> R.string.alarm_auto_suspended
            AlarmState.HOURLY_MAX_SUSPENDED -> R.string.alarm_hourly_max_suspended
            AlarmState.DAILY_MAX_SUSPENDED  -> R.string.alarm_daily_max_suspended
            AlarmState.SUSPENDED            -> R.string.alarm_suspended
            AlarmState.PAUSED               -> R.string.alarm_paused
            AlarmState.OCCLUSION            -> R.string.alarm_occlusion
            AlarmState.EXPIRED              -> R.string.alarm_expired
            AlarmState.RESERVOIR_EMPTY      -> R.string.alarm_reservoir_empty
            AlarmState.PATCH_FAULT          -> R.string.alarm_patch_fault
            AlarmState.PATCH_FAULT2         -> R.string.alarm_patch_fault // To avoid confusion, medtrum app also doesn't show patch fault 2
            AlarmState.BASE_FAULT           -> R.string.alarm_base_fault
            AlarmState.BATTERY_OUT          -> R.string.alarm_battery_out
            AlarmState.NO_CALIBRATION       -> R.string.alarm_no_calibration
        }
        return rh.gs(stringId)
    }

    fun resetPatchParameters() {
        patchId = 0
        syncedSequenceNumber = 1
        currentSequenceNumber = 1
        reservoir = null
        batteryVoltage_B = 0.0
        patchStartTime = 0L
    }

    fun handleNewPatch(newPatchId: Long, sequenceNumber: Int, newStartTime: Long) {
        patchId = newPatchId
        patchStartTime = newStartTime
        currentSequenceNumber = sequenceNumber // We are activated, set the new seq nr
        syncedSequenceNumber = 1 // Always start with 1
        // Sync cannula change
        runBlocking {
            pumpSync.insertTherapyEventIfNewWithTimestamp(
                timestamp = newStartTime,
                type = TE.Type.CANNULA_CHANGE,
                pumpType = pumpType(),
                pumpSerial = pumpSN.toString(radix = 16)
            )
            pumpSync.insertTherapyEventIfNewWithTimestamp(
                timestamp = newStartTime,
                type = TE.Type.INSULIN_CHANGE,
                pumpType = pumpType(),
                pumpSerial = pumpSN.toString(radix = 16)
            )
        }
    }

    private fun saveActiveAlarms() {
        val alarmsStr = activeAlarms.joinToString(separator = ",") { it.name }
        preferences.put(MedtrumStringNonKey.ActiveAlarms, alarmsStr)
    }

    private fun loadActiveAlarms() {
        val alarmsStr = preferences.get(MedtrumStringNonKey.ActiveAlarms)
        activeAlarms = if (alarmsStr.isEmpty()) {
            EnumSet.noneOf(AlarmState::class.java)
        } else {
            alarmsStr.split(",")
                .mapNotNull { AlarmState.entries.find { alarm -> alarm.name == it } }
                .let { EnumSet.copyOf(it) }
        }
    }

    private fun newRecordInfo(newRecord: Boolean): String {
        return if (newRecord) "**NEW** " else ""
    }
}
