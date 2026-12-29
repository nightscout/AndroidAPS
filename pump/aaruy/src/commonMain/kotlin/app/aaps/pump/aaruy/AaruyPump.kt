package app.aaps.pump.aaruy

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.TemporaryBasalStorage
import app.aaps.core.interfaces.pump.defs.determineCorrectBasalSize
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.HardLimits
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.pump.aaruy.comm.BasalInfo
import app.aaps.pump.aaruy.comm.BasalItem
import app.aaps.pump.aaruy.comm.BasalItems
import app.aaps.pump.aaruy.comm.BasicParam
import app.aaps.pump.aaruy.code.ConnectionState
import app.aaps.pump.aaruy.common.util.AaruyPumpSchedule
import app.aaps.pump.aaruy.common.enums.AaruyPumpState
import app.aaps.pump.aaruy.common.enums.AaruyType
import app.aaps.pump.aaruy.common.enums.AlarmState
import app.aaps.pump.aaruy.keys.AaruyBooleanKey
import app.aaps.pump.aaruy.keys.AaruyDoubleKey
import app.aaps.pump.aaruy.keys.AaruyDoublePreferenceKey
import app.aaps.pump.aaruy.keys.AaruyIntKey
import app.aaps.pump.aaruy.keys.AaruyIntPreferenceKey
import app.aaps.pump.aaruy.keys.AaruyLongKey
import app.aaps.pump.aaruy.keys.AaruyStringKey
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import kotlin.concurrent.Volatile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@SingleIn(AppScope::class)
@Inject
class AaruyPump(
    private val aapsLogger: AAPSLogger,
    private val rh: TextResolver,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val pumpSync: PumpSync,
    private val temporaryBasalStorage: TemporaryBasalStorage,
    private val bolusProgressData: BolusProgressData,
    private val hardLimits: HardLimits
)  {

    companion object {

        const val FAKE_TBR_LENGTH = 1440L
        private const val BASAL_STEP = 0.025
        private const val BOLUS_PRECISION_UNITS = 0.025

        /** After this long stopped the pump raises "stopped too long". From the name of the alarm; UNVERIFIED to the minute. */
        private const val STOP_TOO_LONG_MS = 15 * 60 * 1000L

        /** Measured on a real pump: one bolus step every 2 seconds. */
        private const val BOLUS_MS_PER_STEP = 2000.0
        private const val SECONDS_PER_HALF_HOUR = 1800

        /** As the protocol rounds: 0.1 * 1000 is 99.99999 in floating point. */
        private const val ROUNDING = 0.000001

        /** The range the max bolus setting of the driver had. UNVERIFIED that the pump takes a value outside it. */
        private const val PUMP_MAX_BOLUS_LOWEST = 1.0
        private const val PUMP_MAX_BOLUS_HIGHEST = 25.0
    }

    // Connection state flow
    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionStateFlow: StateFlow<ConnectionState> = _connectionState
    var connectionState: ConnectionState
        get() = _connectionState.value
        set(value) {
            _connectionState.value = value
        }

    // Pump error code
    // Not a state: the pump sends the same message for each prime.
    val errCode = MutableSharedFlow<Int>(extraBufferCapacity = 16)

    /**
     * Every state a status showed since [forgetSeenStates]. Seen on a real pump: rewind and cannula fill show their
     * state for only about 150 ms, so a look at [pumpState] can miss it.
     */
    private val seenStates = mutableSetOf<AaruyPumpState>()
    private val seenLock = AapsLock()

    /** Not kept over an app restart: the first status tells it again, and until then the plugin is not initialized. */
    private val _pumpState = MutableStateFlow(AaruyPumpState.FIRST_INIT)
    val pumpStateFlow: StateFlow<AaruyPumpState> = _pumpState
    var pumpState: AaruyPumpState
        get() = _pumpState.value
        set(value) {
            // In this order: a state that is seen is the state now or an older one, never the one before it.
            _pumpState.value = value
            seenLock.withLock { seenStates.add(value) }
        }
    fun forgetSeenStates() = seenLock.withLock { seenStates.clear() }
    fun hasSeen(state: AaruyPumpState): Boolean = seenLock.withLock { state in seenStates }

    var pumpLastState: AaruyPumpState = AaruyPumpState.FIRST_INIT

    /**
     * What the pump holds now, with the time AAPS first saw each one. Stored, because a real pump may not send an active
     * alarm again at connect (not known yet), and the time must stay the same over an app restart: a silence the user
     * gave belongs to that time (acceptance A4). `AaruyAlerts` shows this map as pump alerts.
     */
    private val _activeAlarmsFlow = MutableStateFlow<Map<AlarmState, Long>>(emptyMap())
    private val alarmLock = AapsLock()
    val activeAlarmsFlow: StateFlow<Map<AlarmState, Long>> = _activeAlarmsFlow
    val activeAlarms: Map<AlarmState, Long> get() = _activeAlarmsFlow.value

    /** One event for each refused command. A state would drop the same refusal when it comes a second time. */
    private val _pumpWarnings = MutableSharedFlow<AlarmState>(extraBufferCapacity = 16)
    val pumpWarnings: SharedFlow<AlarmState> = _pumpWarnings

    /** A command the pump refused. It is over when the user saw it, the pump does not hold it. */
    fun warn(alarm: AlarmState) {
        _pumpWarnings.tryEmit(alarm)
    }

    private val _lastBasalRate = MutableStateFlow(0.0)
    val lastBasalRateFlow: StateFlow<Double> = _lastBasalRate
    val lastBasalRate: Double
        get() = _lastBasalRate.value

    /** Null until the first status after an app start or a new pump: not known is no empty reservoir. */
    private val _reservoir = MutableStateFlow<Double?>(null)
    val reservoirFlow: StateFlow<Double?> = _reservoir
    var reservoir: Double?
        get() = _reservoir.value
        set(value) {
            _reservoir.value = value
        }

    /** Null until the pump told it, as the reservoir. */
    private val _remainBattery = MutableStateFlow<Double?>(null)
    val remainBatteryFlow: StateFlow<Double?> = _remainBattery
    var remainBattery: Double?
        get() = _remainBattery.value
        set(value) {
            _remainBattery.value = value
        }

    /** The profile the pump holds, read at each connection. Null until then. */
    var actualBasalProfile: BasalInfo? = null

    /** After an app restart it comes from the stored pump log, see `AaruyPlugin.onStart`. */
    private val _lastBolusTime = MutableStateFlow(0L) // Time in ms!
    val lastBolusTimeFlow: StateFlow<Long> = _lastBolusTime
    var lastBolusTime: Long
        get() = _lastBolusTime.value
        set(value) {
            _lastBolusTime.value = value
        }

    private val _lastBolusAmount = MutableStateFlow(0.0)
    val lastBolusAmountFlow: StateFlow<Double> = _lastBolusAmount
    var lastBolusAmount: Double
        get() = _lastBolusAmount.value
        set(value) {
            _lastBolusAmount.value = value
        }

    private val _lastConnection = MutableStateFlow(0L) // Time in ms!
    val lastConnectionFlow: StateFlow<Long> = _lastConnection
    var lastConnection: Long
        get() = _lastConnection.value
        set(value) {
            _lastConnection.value = value
            preferences.put(AaruyLongKey.PumpLastConnect, value)
        }

    /** As the pump reports it at each status read. */
    var swVersion: String = ""

    private var _pumpSN = ""
    var pumpSN: String      // With the "aaruy_" prefix
        get() = _pumpSN
        set(value) {
            _pumpSN = value
            preferences.put(AaruyStringKey.PumpName, value)
        }

    // bolus status
    private var _bolusStartTime = 0L // Time in ms!
    var bolusStartTime: Long
        get() = _bolusStartTime
        set(value) {
            _bolusStartTime = value
            preferences.put(AaruyLongKey.PumpBolusStartTime, value)
        }
    private var _bolusAmountToBeDelivered = 0.0 // amount to be delivered
    var bolusAmountToBeDelivered: Double
        get() = _bolusAmountToBeDelivered
        set(value) {
            _bolusAmountToBeDelivered = value
            preferences.put(AaruyDoubleKey.PumpBolusAmount, value)
        }
    var bolusProgressLastTimeStamp: Long = 0 // timestamp of last bolus progress message
    var bolusStopped = false // bolus stopped
    var bolusDone = true // Bolus completed or stopped on pump, initialize as true as to don't show bolus on init
    @Volatile var bolusEndNotSeen = false // The bolus ended while the link was lost, see handleBolusEndNotSeen
    @Volatile var bolusLinkLost = false // The link was lost while this bolus ran. The first status of the new link is no answer to anything.
    var bolusStopRequested = false // A stop was sent on this link, so the pump leaving the bolus state is the answer to it
    var bolusDelivered = 0.0 // What the pump reported for the running bolus. Not from BolusProgressData: its state can be cleared by the queue.
    @Volatile var bolusCommandRunning = false // A bolus command of this app run is in the driver: it shows its own progress

    /**
     * A bolus start that no status answered, so the pump may never have had it. Its record counts the whole amount until the
     * pump log tells, see `AaruyBLE.decideUnconfirmedBolus`. Only in memory: after an app restart the whole amount stays,
     * which is the safe side.
     */
    @Volatile var unconfirmedBolus: UnconfirmedBolus? = null

    /**
     * @param decideAfter a bolus that started at [start] has ended by then, and the pump has logged it
     * @param logIdBefore the highest id in the stored pump log when the start was sent. A row up to it is an earlier bolus.
     */
    class UnconfirmedBolus(val start: Long, val amount: Double, val decideAfter: Long, val logIdBefore: Int)

    /** When a bolus that starts at [start] ends, with the bolus step the pump runs. */
    fun estimatedBolusEnd(start: Long, amount: Double): Long =
        start + (amount / (BOLUS_PRECISION_UNITS * bolusStep.coerceAtLeast(1)) * BOLUS_MS_PER_STEP).toLong()

    /** The progress of a bolus no command of this app run started, as after an app restart. Closed when the pump ends it. */
    @Volatile private var foundBolusGeneration: Long? = null

    /**
     * A status shows a bolus that no bolus command of this app run started. Without this there is no progress and no
     * Stop button for it, and this pump has no screen of its own: AAPS is the only way to stop it.
     *
     * The status has no total. It is what was given plus what is left: one step every [BOLUS_MS_PER_STEP] ms. That
     * needs the step the pump uses, so nothing is shown until the pump has reported it; the next status, a moment later,
     * shows the bolus. Seen on a real pump (2026-11-21): after an app restart the status came before the settings, and
     * the default step showed a bolus of 1.0 U as 1.5 U.
     *
     * @param given U the pump has given of this bolus
     * @param secondsLeft how long the pump says the bolus still runs
     */
    fun showFoundBolus(given: Double, secondsLeft: Long, isSmb: Boolean) {
        if (bolusCommandRunning || foundBolusGeneration != null) return
        val step = reportedBolusStep ?: return
        // Seen on a real pump: 0.05 U given and 18 s left was a bolus of 0.5 U.
        val total = given + secondsLeft * 1000 / BOLUS_MS_PER_STEP * step * BOLUS_PRECISION_UNITS
        foundBolusGeneration = bolusProgressData.startIfIdle(total, isSmb)?.also {
            aapsLogger.debug(LTag.PUMP, "A running bolus of $total U is shown, it was not started in this app run")
        }
    }

    private val _bolusAmountDelivered = MutableStateFlow(0.0)

    // temp basal
    var tempBasalStart: Long = 0
    var tempBasalDuration: Long = 0 // in milliseconds
    var tempBasalAbsoluteRate: Double = 0.0

    var isTempBasalInProgress: Boolean
        get() = tempBasalStart != 0L && dateUtil.now() in tempBasalStart..tempBasalStart + tempBasalDuration
        set(isRunning) {
            if (!isRunning) {
                tempBasalStart = 0L
                tempBasalDuration = 0L
            }
        }

    fun fromTemporaryBasal(tbr: PumpSync.PumpState.TemporaryBasal?) {
        if (tbr == null) {
            tempBasalStart = 0
            tempBasalDuration = 0
            tempBasalAbsoluteRate = 0.0
        } else {
            tempBasalStart = tbr.timestamp
            tempBasalDuration = tbr.duration
            tempBasalAbsoluteRate = tbr.rate
        }
    }

    // Settings of the pump. Not kept over an app restart: they start from the user settings, which `syncPrefParam` writes to
    // the pump, and the pump reports them at each connection.
    /** U/h, 0.1 to 35. */
    var maxBasal: Double = 1.5
    /** U, 1 to 25. */
    var maxBolus: Double = 10.0
    /** The bolus step as a count of 0.025 U, from 1. */
    var bolusStep: Int = 2

    /** The bolus step the pump reported in this app run, as [bolusStep]. Null until it reports. */
    @Volatile
    private var reportedBolusStep: Int? = null
    /** The low reservoir alarm, in U. */
    var lowAlert: Double = 20.0
    /** 0 beeps and alarm sounds, 1 alarm sounds only, 2 beeps only, 3 neither. */
    var closeInjectSound: Int = 0
    /** The cannula: 0 is 6 mm, 1 is 9 mm. */
    private var _softNeedleType: Int = 0
    var softNeedleType: Int
        get() = _softNeedleType
        set(value) {
            _softNeedleType = value
            preferences.put(AaruyIntKey.PumpNeedleType, value)
        }
    private var _pumpType: Int = 3//0:AR-B200D 1:AR-B200C 2:AR-B200B 3:AR-B200A
    var pumpType: Int
        get() = _pumpType
        set(value) {
            _pumpType = value
            preferences.put(AaruyIntKey.PumpType, value)
        }

    /** False after pairing until the old history of the pump has been skipped. */
    private var _canSaveHistory: Boolean = false
    var canSaveHistory: Boolean
        get() = _canSaveHistory
        set(value) {
            _canSaveHistory = value
            preferences.put(AaruyBooleanKey.PumpSaveHistory, value)
        }

    private var _lastHistoryTime: Long = 0
    var lastHistoryTime: Long           // ms
        get() = _lastHistoryTime
        set(value) {
            _lastHistoryTime = value
            preferences.put(AaruyLongKey.PumpLastHistoryTime, value)
        }

    private var _lastHistoryDailyTime: Long = 0
    var lastHistoryDailyTime: Long      // ms
        get() = _lastHistoryDailyTime
        set(value) {
            _lastHistoryDailyTime = value
            preferences.put(AaruyLongKey.PumpLastHistoryDailyTime, value)
        }

    fun pumpType(): PumpType = pumpType(AaruyType.fromValue(pumpType))

    fun pumpType(type: AaruyType): PumpType =
        if (type == AaruyType.B200A || type == AaruyType.B200C) {
            PumpType.AARUY_FULL
        }
        else {
            PumpType.AARUY_BASE
        }

    /** The pump holds [alarm]. Seen again while it is held, it keeps the time it was first seen. */
    fun addAlarm(alarm: AlarmState, raisedAt: Long = dateUtil.now()) = changeAlarms { if (alarm in it) it else it + (alarm to raisedAt) }

    /**
     * The code the pump sent for [AlarmState.PUMP_UNKNOWN_ALARM], for its text. Kept like the held alarms, so the alert
     * has it after an app restart too. One at a time: a second unknown alarm shows its own code. UNVERIFIED that a pump
     * holds two.
     */
    var unknownAlarmCode: Int
        get() = preferences.get(AaruyIntKey.PumpUnknownAlarmCode)
        set(value) = preferences.put(AaruyIntKey.PumpUnknownAlarmCode, value)

    /**
     * A status says the pump is stopped since [since]. The pump says "stopped too long" only in a message while a link is
     * up, so it is raised from the status too. Seen on a real pump (firmware 1.1.0.01, 2026-11-21): stopped by a rewind,
     * it beeped once 12 to 21 minutes later, and the next connection brought no message and no record in its log. The
     * alarm has the time the pump raised it, also when the status comes later.
     */
    fun onStopped(since: Long) {
        val tooLongAt = since + STOP_TOO_LONG_MS
        if (dateUtil.now() >= tooLongAt) addAlarm(AlarmState.PUMP_STOP_TOO_LONG, raisedAt = tooLongAt)
    }

    /** The pump no longer holds [alarm]. */
    fun removeAlarm(alarm: AlarmState) = changeAlarms { it - alarm }

    /** Another pump, or none: nothing of the old one is held any more. */
    fun clearAllAlarms() = changeAlarms { emptyMap() }

    private fun changeAlarms(change: (Map<AlarmState, Long>) -> Map<AlarmState, Long>) {
        // The pump thread and the queue both change it.
        alarmLock.withLock {
            val old = _activeAlarmsFlow.value
            val new = change(old)
            if (new == old) return
            _activeAlarmsFlow.value = new
            preferences.put(AaruyStringKey.PumpActiveAlarm, new.entries.joinToString(separator = ",") { "${it.key.name}@${it.value}" })
        }
    }

    fun alarmStateToString(alarmState: AlarmState, code: Int = unknownAlarmCode): String = rh.gs(alarmText(alarmState, code))

    /** [code] is the pump's own code. Only the text of [AlarmState.PUMP_UNKNOWN_ALARM] shows it. */
    fun alarmText(alarmState: AlarmState, code: Int = unknownAlarmCode): TextRef =
        when (alarmState) {
            AlarmState.NONE                             -> AaruyStrings.alarm_none
            AlarmState.PUMP_ZERO_RESERVOIR              -> AaruyStrings.alarm_zero_dose
            AlarmState.PUMP_LOW_POWER                   -> AaruyStrings.alarm_low_power
            AlarmState.PUMP_NO_POWER                    -> AaruyStrings.alarm_no_power
            AlarmState.PUMP_LOW_RESERVOIR               -> AaruyStrings.alarm_low_dose
            AlarmState.PUMP_NO_RESERVOIR                -> AaruyStrings.alarm_no_dose
            AlarmState.PUMP_MOTOR_BLOCK                 -> AaruyStrings.alarm_block
            AlarmState.PUMP_MOTOR_FAILED                -> AaruyStrings.alarm_error3
            AlarmState.PUMP_MOTOR_BUSY                  -> AaruyStrings.alarm_motor_busy
            AlarmState.PUMP_MOTOR_REPEAT                -> AaruyStrings.alarm_motor_repeat
            AlarmState.PUMP_MOTOR_MCU_BLOCK             -> AaruyStrings.alarm_block2
            AlarmState.PUMP_MOTOR_MCU_ILLEGAL           -> AaruyStrings.alarm_error1
            AlarmState.PUMP_MOTOR_MCU_PLUSES_EXTRA      -> AaruyStrings.alarm_error2
            AlarmState.PUMP_MOTOR_DESTRUCTIVE_ANOMALY   -> AaruyStrings.alarm_error4
            AlarmState.PUMP_MOTOR_FAILED_PLUS           -> AaruyStrings.alarm_error3_plus
            AlarmState.PUMP_MOTOR_FAILED_ERROR          -> AaruyStrings.alarm_error_810e
            AlarmState.PUMP_MOTOR_FAILED_ENCODER        -> AaruyStrings.alarm_error_810f
            AlarmState.PUMP_MOTOR_AUTO_POWEROFF         -> AaruyStrings.alarm_auto_poweroff
            // Before the code is known, as after an update from a version that did not keep it: the code it stands for.
            AlarmState.PUMP_UNKNOWN_ALARM               -> AaruyStrings.alarm_unknown.withArgs((if (code == 0) alarmState.state else code).toString(16).uppercase())

            AlarmState.PUMP_RUN_BASAL                   -> AaruyStrings.alarm_basal_run_fail
            AlarmState.PUMP_RUN_TMP_BASAL               -> AaruyStrings.alarm_temp_basal_run_fail
            AlarmState.PUMP_RUN_BOLUS                   -> AaruyStrings.alarm_bolus_run_fail
            AlarmState.PUMP_DISCHARGE_LIQUID            -> AaruyStrings.alarm_discharge_liquid_fail
            AlarmState.PUMP_PUSH_BACK                   -> AaruyStrings.alarm_rewinding_fail
            AlarmState.PUMP_PLEASE_RUN_BASAL            -> AaruyStrings.alarm_please_run_basal_first
            AlarmState.PUMP_LOW_BATTERY_RESET           -> AaruyStrings.low_battery_not_allow_back
            AlarmState.PUMP_LOW_BATTERY_DISCHARGE       -> AaruyStrings.low_battery_not_allow_remove_air
            AlarmState.PUMP_STOP_15M_LATER              -> AaruyStrings.alarm_stop_15m_later
            AlarmState.PUMP_STOP_TOO_LONG               -> AaruyStrings.alarm_stop_too_long
        }

    /** "NAME@time,...". An entry stored before the time was kept gets the time of this load, once: it is stored with it at once. */
    private fun loadActiveAlarms() {
        val now = dateUtil.now()
        var withoutTime = false
        val loaded = preferences.get(AaruyStringKey.PumpActiveAlarm).split(",").filter { it.isNotEmpty() }.mapNotNull { entry ->
            val name = entry.substringBefore("@")
            val time = entry.substringAfter("@", "").toLongOrNull()
            if (time == null) withoutTime = true
            AlarmState.entries.find { it.name == name }?.let { it to (time ?: now) }
        }.toMap()
        _activeAlarmsFlow.value = emptyMap()
        changeAlarms { loaded }
        if (withoutTime) aapsLogger.debug(LTag.PUMP, "Active alarms stored without their time got $now")
    }

    private fun newRecordInfo(newRecord: Boolean): String {
        return "${if (newRecord) "**NEW** " else ""}"
    }

    fun buildAaruyProfileRecord(nsProfile: Profile): BasalInfo {
        // val record = Array(24) { BasalItem(0,0.0) }
        // for (hour in 0..23) {
        //     val value = (100.0 * nsProfile.getBasalTimeFromMidnight((hour * 60 * 60))).roundToInt() / 100.0 + 0.00001
        //     val basalItemSet = BasalItem(hour*2,value)
        //     aapsLogger.debug(LTag.PUMP, "NS basal value for $hour:00 is $value")
        //     record[hour] = basalItemSet
        // }

        val local = nsProfile.getBasalValues().map {
            // Rounding must not turn a rate above zero into zero: the pump would give nothing for that time.
            BasalItem(it.timeAsSeconds / SECONDS_PER_HALF_HOUR, pumpType().determineCorrectBasalSize(it.value).let { rate -> if (rate <= 0.0 && it.value > 0.0) BASAL_STEP else rate })
        }
        val record = AaruyPumpSchedule.toPump(local, AaruyPumpSchedule.shift(dateUtil.now()))
        val totalArea = record.size
        // From the rate the pump really gets. UNVERIFIED if the pump uses this total for anything.
        val injectPerDay = (AaruyPumpSchedule.dailyTotal(record) * 1000.0).roundToInt() / 1000.0
        val basalItems = BasalItems(
            injectPerDay,
            totalArea,
            record
        )

        val basalInfo = BasalInfo(
            basalItems
        )

        aapsLogger.debug(LTag.PUMP, "buildAaruyProfileRecord: injectPerDay: $injectPerDay totalArea: $totalArea")
        return basalInfo
    }

    /**
     * Compares the rates only. The daily total goes to the pump cut to one decimal, so 3.84 comes back as 3.8,
     * and comparing it would send the same profile again at every status check.
     */
    fun isBasalInPump(profile: Profile): Boolean {
        return actualBasalProfile?.basalItems?.basalItemList?.comparable() == buildAaruyProfileRecord(profile).basalItems?.basalItemList?.comparable()
    }

    /**
     * The rates the pump holds, in local time, for the running profile (#2454). The pump keeps a start in half hours.
     * This is true also right after a time zone change, when the pump still holds the old schedule. null before a profile is known.
     */
    fun deliveredBasal(): List<Profile.ProfileValue>? =
        actualBasalProfile?.basalItems?.basalItemList?.let { AaruyPumpSchedule.toLocal(it, AaruyPumpSchedule.shift(dateUtil.now())) }
            ?.map { Profile.ProfileValue(it.startTime * SECONDS_PER_HALF_HOUR, it.basalSpeed) }

    /** The rate the pump holds for this time of day, as the running profile says. A temp basal or a bolus does not change it. 0 when no profile is known. */
    fun baseBasalRateAt(secondsOfDay: Int): Double = deliveredBasal()?.lastOrNull { it.timeAsSeconds <= secondsOfDay }?.value ?: 0.0

    fun sameRates(first: BasalInfo, second: BasalInfo): Boolean = first.basalItems?.basalItemList?.comparable() == second.basalItems?.basalItemList?.comparable()

    private fun List<BasalItem>.comparable() = map { it.startTime to (it.basalSpeed * 1000).roundToInt() }

    fun handleBolusStatusUpdate(bolusCompleted: Boolean, amountDelivered: Double = 35.0) {
        aapsLogger.debug(LTag.PUMP, "handleBolusStatusUpdate: bolusCompleted: $bolusCompleted amountDelivered: $amountDelivered")
        bolusProgressLastTimeStamp = dateUtil.now()
        // The default of 35.0 is above the pump limit and means "no new amount": keep the last amount the pump reported.
        if (amountDelivered <= 25.0) {
            _bolusAmountDelivered.value = amountDelivered
            bolusDelivered = amountDelivered
            bolusProgressData.updateProgress(PumpInsulin(amountDelivered))
        }
        bolusDone = bolusCompleted
        if (bolusDone) {
            foundBolusGeneration?.let { bolusProgressData.completeAndAutoClear(it) }
            foundBolusGeneration = null
            lastBolusAmount = if (amountDelivered <= 25.0) {
                amountDelivered
            } else {
                _bolusAmountDelivered.value
            }
            // Kept over an app restart, so a bolus that ends after one still gets its time. The pump log corrects it to the pump's start.
            lastBolusTime = bolusStartTime
        }
    }

    /**
     * The pump left the bolus state and the message that says "done" was not seen, because the link was lost.
     * The amount is not known until the history is read.
     */
    fun handleBolusEndNotSeen() {
        bolusEndNotSeen = true
        handleBolusStatusUpdate(true)
    }

    fun handleBasalStatusUpdate(basalValue: Double) {
        // Update aaruy pump state
        _lastBasalRate.value = basalValue
    }

    /**
     * Seen on a real pump: set to 0.05 U it refuses 0.125 U and accepts 0.10 U. The setting reaches the pump only at the
     * next status read, and the pump takes a new step only while it is stopped, as in a reservoir change. Until then the
     * coarser one is used. A coarser amount is valid on both.
     */
    val bolusStepUnits: Double
        get() = max(bolusStep, if (preferences.get(AaruyIntPreferenceKey.BolusStep) == 1) 2 else 1) * BOLUS_PRECISION_UNITS

    /** What the pump holds. It can differ from the user settings: a real pump takes a new bolus step only while it is stopped. */
    fun handleLoadBasicParam(basicParam: BasicParam) {
        pumpType = (basicParam.pumpType and 0x7f)
        maxBasal = basicParam.maxBasal
        maxBolus = basicParam.maxBolus
        bolusStep = basicParam.bolusStep
        reportedBolusStep = basicParam.bolusStep
        lowAlert = basicParam.lowAlert
        closeInjectSound = basicParam.closeInjectSound

        if (!pumpHasTheSettings()) aapsLogger.info(LTag.PUMP, "The pump does not hold the user settings")
    }

    /** @return false when AAPS has no request that fits this temp basal. */
    suspend fun syncTBRWithPumpId(startTime: Long, rate: Double, duration: Long): Boolean {
        val temporaryBasalInfo = temporaryBasalStorage.findTemporaryBasal(startTime, rate)
        val newRecord = pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = startTime,
            rate = PumpRate(rate),
            duration = duration,
            isAbsolute = true,
            type = temporaryBasalInfo?.type,
            pumpId = startTime,
            pumpType = pumpType(),
            pumpSerial = pumpSN
        )
        aapsLogger.debug(LTag.PUMPCOMM, "syncTBRWithPumpId: ${newRecordInfo(newRecord)}")
        return temporaryBasalInfo != null
    }

    /** Same record, an earlier start: the same pump ID updates it. */
    suspend fun correctTBRStart(pumpId: Long, startTime: Long, rate: Double, duration: Long, type: PumpSync.TemporaryBasalType) {
        pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = startTime,
            rate = PumpRate(rate),
            duration = duration,
            isAbsolute = true,
            type = type,
            pumpId = pumpId,
            pumpType = pumpType(),
            pumpSerial = pumpSN
        )
    }

    /** No insulin while the pump is stopped: a zero temp basal, as the Medtrum driver does. */
    suspend fun syncSuspendWithPumpId(startTime: Long, duration: Long) {
        pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = startTime,
            rate = PumpRate(0.0),
            duration = duration,
            isAbsolute = true,
            type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
            pumpId = startTime,
            pumpType = pumpType(),
            pumpSerial = pumpSN
        )
    }

    suspend fun announceTempBasalNotFromAaps(rate: String) {
        pumpSync.insertAnnouncement(rh.gs(AaruyStrings.aaruy_temp_basal_not_from_aaps, rate), dateUtil.now(), pumpType(), pumpSN)
    }

suspend fun syncStopTBRWithPumpId(endTime: Long) {
        val newRecord = pumpSync.syncStopTemporaryBasalWithPumpId(
            timestamp = endTime,
            endPumpId = endTime,
            pumpType = pumpType(),
            pumpSerial = pumpSN
        )
        aapsLogger.debug(
            LTag.PUMPCOMM,
            "syncStopTBRWithPumpId: ${newRecordInfo(newRecord)}"
        )
    }

    suspend fun announceExtendedNotFromAaps() {
        pumpSync.insertAnnouncement(rh.gs(AaruyStrings.aaruy_extended_not_from_aaps), dateUtil.now(), pumpType(), pumpSN)
    }

    /**
     * @param newPump another pump than before. Only then is the last contact gone: at an app start it is the time AAPS
     * last heard of this pump, which the pump-unreachable alarm counts from.
     */
    fun reset(newPump: Boolean) {
        aapsLogger.debug(LTag.PUMP, "Aaruy Pump reset, new pump: $newPump")
        if (newPump) {
            lastConnection = 0
            // The next status read asks the new pump.
            swVersion = ""
            actualBasalProfile = null
            reportedBolusStep = null
            // Paired or unpaired: the alarms of the old pump end with it (acceptance A6).
            clearAllAlarms()
        }
        reservoir = null
        remainBattery = null
        pumpState = AaruyPumpState.FIRST_INIT
        pumpLastState = AaruyPumpState.FIRST_INIT
    }

    var lastDeliveryEnd: Long
        get() = preferences.get(AaruyLongKey.PumpLastDeliveryEnd)
        set(value) = preferences.put(AaruyLongKey.PumpLastDeliveryEnd, value)

    /** Only what the pump cannot tell again. The rest comes with the first status, the last bolus from the stored pump log. */
    fun loadVarsFromSP() {
        _lastConnection.value = preferences.get(AaruyLongKey.PumpLastConnect)
        _pumpSN = preferences.get(AaruyStringKey.PumpName)
        _bolusStartTime = preferences.get(AaruyLongKey.PumpBolusStartTime)
        _bolusAmountToBeDelivered = preferences.get(AaruyDoubleKey.PumpBolusAmount)
        _softNeedleType = preferences.get(AaruyIntKey.PumpNeedleType)
        _pumpType = preferences.get(AaruyIntKey.PumpType)
        _canSaveHistory = preferences.get(AaruyBooleanKey.PumpSaveHistory)
        _lastHistoryTime = preferences.get(AaruyLongKey.PumpLastHistoryTime)
        _lastHistoryDailyTime = preferences.get(AaruyLongKey.PumpLastHistoryDailyTime)
        loadActiveAlarms()
        // Taken as written until the pump reports what it holds, which it does at every connect. Not the bolus step: the
        // coarser step stays until the pump reports its own, see bolusStepUnits.
        settingsForPump().let {
            maxBasal = it.maxBasal
            maxBolus = it.maxBolus
            lowAlert = it.lowAlert
            closeInjectSound = it.closeInjectSound
        }
    }

    /**
     * The max basal the pump gets: the hard limit of AAPS for the age of the user, in the thousandths the pump keeps.
     * AAPS sets no profile basal and no temp basal above it, so the pump never refuses one. A rate above it, after a bug
     * in AAPS, the pump itself still refuses. Not a setting: the pump refuses a whole profile with a basal above its max
     * basal (vendor, PR 5589, 2026-11-25), and AAPS would only see that the profile failed.
     */
    fun maxBasalForPump(): Double = floor(hardLimits.maxBasal() * 1000 + ROUNDING) / 1000

    /**
     * The max bolus the pump gets: the max bolus of AAPS, its setting or the hard limit for the age when that is lower, in
     * the thousandths the pump keeps. Not a setting of the driver, so the two cannot differ. Kept within 1 to 25 U: below
     * 1 U the pump allows more than AAPS, which still allows no more than its own.
     */
    fun maxBolusForPump(): Double {
        val aaps = min(preferences.get(DoubleKey.SafetyMaxBolus), hardLimits.maxBolus())
        return floor(aaps.coerceIn(PUMP_MAX_BOLUS_LOWEST, PUMP_MAX_BOLUS_HIGHEST) * 1000 + ROUNDING) / 1000
    }

    /**
     * The settings as the pump holds them: it keeps the limits in thousandths and the low reservoir alarm in whole
     * units. Otherwise a value like 15.5 U never matches what the pump answers, and the settings are written again and again.
     * This is what is written to the pump. What the pump holds changes only when the pump reports it (review #73).
     */
    fun settingsForPump(): BasicParam {
        val soundRemind = if (preferences.get(AaruyIntPreferenceKey.SoundPrompt) == 1) 1 else 0
        val soundAlarm = if (preferences.get(AaruyIntPreferenceKey.SoundAlarm) == 1) 1 else 0
        return BasicParam(
            maxBasal = maxBasalForPump(),
            maxBolus = maxBolusForPump(),
            bolusStep = if (preferences.get(AaruyIntPreferenceKey.BolusStep) == 1) 2 else 1,
            lowAlert = floor(preferences.get(AaruyDoublePreferenceKey.LowReservoir) + ROUNDING),
            // Only the two low bits are settings. The other bits stay as the pump has them.
            closeInjectSound = (closeInjectSound and 0x03.inv()) or soundRemind or (soundAlarm shl 1),
            pumpType = pumpType
        )
    }

    /** @return whether the pump holds the user settings, as it reported them last */
    fun pumpHasTheSettings(): Boolean {
        val wanted = settingsForPump()
        aapsLogger.debug(LTag.PUMP, "Pump settings: max basal $maxBasal (wanted ${wanted.maxBasal}), max bolus $maxBolus (${wanted.maxBolus}), " +
            "bolus step $bolusStep (${wanted.bolusStep}), low alert $lowAlert (${wanted.lowAlert}), sound $closeInjectSound (${wanted.closeInjectSound})")
        return settingsGap() == SettingsGap.NONE
    }

    /** What of the user settings the pump does not hold. NONE, only the bolus step, or others too. */
    enum class SettingsGap { NONE, STEP_ONLY, OTHERS }

    fun settingsGap(): SettingsGap {
        val wanted = settingsForPump()
        return when {
            maxBasal != wanted.maxBasal || maxBolus != wanted.maxBolus || lowAlert != wanted.lowAlert || closeInjectSound != wanted.closeInjectSound -> SettingsGap.OTHERS
            bolusStep != wanted.bolusStep                                                                                                            -> SettingsGap.STEP_ONLY
            else                                                                                                                                     -> SettingsGap.NONE
        }
    }

    /**
     * Whether the user settings should be written to a pump in [state]. Seen on a real pump (2026-11-09): it takes them on
     * plain basal and while stopped, and refuses them (0x8001) while a temp basal runs, also when nothing changed. A new
     * bolus step it takes only while stopped, so on plain basal a step alone is no reason to write.
     */
    fun settingsToWrite(state: AaruyPumpState): Boolean = when (settingsGap()) {
        SettingsGap.NONE      -> false
        SettingsGap.STEP_ONLY -> state == AaruyPumpState.STOP_RUNNING
        SettingsGap.OTHERS    -> state == AaruyPumpState.BASALRATE_RUNNING || state == AaruyPumpState.STOP_RUNNING
    }

}