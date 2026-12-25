package app.aaps.implementation.queue

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import app.aaps.annotations.OpenForTesting
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.PS
import app.aaps.core.data.model.data.Block
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.interfaces.alerts.LocalAlertUtils
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.Command
import app.aaps.core.interfaces.queue.Command.CommandType
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.queue.SmbPause
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventMobileToWear
import app.aaps.core.interfaces.rx.events.EventProfileChangeRequested
import app.aaps.core.interfaces.rx.events.EventQueueChanged
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.smsCommunicator.SmsCommunicator
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.core.objects.extensions.getCustomizedName
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.objects.runningMode.PumpCommandGate
import app.aaps.core.ui.CoreUiStrings
import app.aaps.implementation.ImplementationStrings
import app.aaps.implementation.profile.ProfileSwitchSilentGate
import app.aaps.implementation.queue.commands.CommandBolus
import app.aaps.implementation.queue.commands.CommandCancelExtendedBolus
import app.aaps.implementation.queue.commands.CommandCancelTempBasal
import app.aaps.implementation.queue.commands.CommandClearAlarms
import app.aaps.implementation.queue.commands.CommandCustomCommand
import app.aaps.implementation.queue.commands.CommandDeactivate
import app.aaps.implementation.queue.commands.CommandExtendedBolus
import app.aaps.implementation.queue.commands.CommandInsightSetTBROverNotification
import app.aaps.implementation.queue.commands.CommandLoadEvents
import app.aaps.implementation.queue.commands.CommandLoadHistory
import app.aaps.implementation.queue.commands.CommandLoadTDDs
import app.aaps.implementation.queue.commands.CommandReadStatus
import app.aaps.implementation.queue.commands.CommandSMBBolus
import app.aaps.implementation.queue.commands.CommandSetProfile
import app.aaps.implementation.queue.commands.CommandSetUserSettings
import app.aaps.implementation.queue.commands.CommandStartPump
import app.aaps.implementation.queue.commands.CommandStopPump
import app.aaps.implementation.queue.commands.CommandTempBasalAbsolute
import app.aaps.implementation.queue.commands.CommandTempBasalPercent
import app.aaps.implementation.queue.commands.CommandUpdateTime
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.reflect.KClass
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

@OpenForTesting
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class CommandQueueImplementation(
    private val aapsLogger: AAPSLogger,
    private val rxBus: RxBus,
    private val rh: TextResolver,
    private val constraintChecker: ConstraintsChecker,
    private val profileFunction: ProfileFunction,
    private val activePlugin: ActivePlugin,
    private val config: Config,
    private val dateUtil: DateUtil,
    private val fabricPrivacy: FabricPrivacy,
    private val notificationManager: NotificationManager,
    private val persistenceLayer: PersistenceLayer,
    private val decimalFormatter: DecimalFormatter,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val pumpSync: PumpSync,
    private val preferences: Preferences,
    private val profileSwitchSilentGate: ProfileSwitchSilentGate,
    private val localAlertUtils: () -> LocalAlertUtils,
    private val smsCommunicator: () -> SmsCommunicator,
    private val commandExecutor: () -> CommandExecutor,
    // Plain CoroutineScope, the same object as @ApplicationScope:
    // AppCoroutineBindings.unqualifiedAppScope binds the very same scope without it.
    private val appScope: CoroutineScope,
    private val bolusProgressData: BolusProgressData,
    private val smbPause: SmbPause,
    private val uiInteraction: () -> UiInteraction,
    // A provider, as UiInteraction: the alert core reaches the active pump
    private val alerts: () -> Alerts
) : CommandQueue {

    private val queue = ArrayDeque<Command>()

    // Guards the queue itself. Was `synchronized(queue)`, which locks the collection object - JVM only.
    private val queueLock = AapsLock()

    // Replaces `@Synchronized` on the ten queue methods, which locked `this`. Kept as its own lock so
    // the nesting order stays exactly as it was: instance lock first, then the queue lock inside it.
    private val instanceLock = AapsLock()

    // Serializes every check-then-enqueue sequence (bolus, TBR, extended bolus, cancel*) and
    // cancelAllBoluses. The pre-suspend queue methods were @Synchronized; without this lock two
    // concurrent bolus() calls can both pass isRunning()/removeAll() and enqueue two boluses.
    // Critical sections must not contain suspension points.
    private val enqueueLock = AapsLock()
    override var waitingForDisconnect = false

    private val _smbBeingDelivered = MutableStateFlow(false)
    override val smbBeingDelivered: StateFlow<Boolean> = _smbBeingDelivered.asStateFlow()

    @Volatile var performing: Command? = null
        set(value) {
            field = value
            _smbBeingDelivered.value = value?.commandType == CommandType.SMB_BOLUS
        }

    // Upper bound for a single pump profile push. A normal connection failure resolves the command
    // (and the awaited completion) on its own; this only guards the pathological lost-completion case so a
    // hung set can't block the sequential profile-change collector forever. Tune if pumps legitimately
    // need longer.
    @Suppress("PrivatePropertyName")
    private val PROFILE_SET_TIMEOUT_MS = 10 * 60 * 1000

    @Suppress("PrivatePropertyName")
    private val HOUR_SECONDS = 60 * 60

    @Suppress("PrivatePropertyName")
    private val DAY_SECONDS = 24 * HOUR_SECONDS

    // The most a pump may change a rate by rounding, in U/h, unless its own step is coarser (see deliveredBasalBlocks).
    @Suppress("PrivatePropertyName")
    private val MAX_BASAL_ROUNDING = 0.1

    // How long one command may run before the user is alarmed. Longer than the slowest legitimate
    // command: a 25 U bolus at the slowest pump speed (60 s/U) takes about 25 minutes.
    @Suppress("PrivatePropertyName")
    private val STUCK_COMMAND_ALARM = 30.minutes

    init {
        // collectResilient guarantees a single failed onProfileChanged() can never permanently wedge
        // profile switching (an unguarded collector would be canceled for the whole process lifetime,
        // after which every later ProfileSwitch is silently dropped: no pump push, no
        // EffectiveProfileSwitch, isProfileChangePending() stuck true). The hang vector is handled
        // separately by the withTimeoutOrNull() inside onProfileChanged().
        // Each branch carries whether the resulting write should be silent (no PROFILE_SET_OK notification):
        // the event carries it directly (scene revert), while a bare PS DB change (scene start / anyone else)
        // consumes the one-shot ProfileSwitchSilentGate flag the scene set just before inserting its PS.
        merge(
            rxBus.toFlow(EventProfileChangeRequested::class).map { it.silent },
            persistenceLayer.observeChanges(PS::class).map { profileSwitchSilentGate.consumeSilent() }
        ).collectResilient(appScope, aapsLogger, LTag.PROFILE) { silent -> onProfileChanged(silent) }
    }

    private suspend fun onProfileChanged(silent: Boolean = false) {
        if (config.AAPSCLIENT) return // Effective profileswitch should be synced over NS, do not create EffectiveProfileSwitch here
        aapsLogger.debug(LTag.PROFILE, "onProfileChanged (silent=$silent)")
        // Exceptions are handled by collectResilient at the call site; here we only guard the hang vector.
        profileFunction.getRequestedProfile()?.let {
            // The active EPS was already made from this PS, e.g. NSClient updating the PS with its nsId
            // retriggers observeChanges(PS). Then there is nothing to do - unless the pump has another basal.
            // KeepAliveWorker sends EventProfileChangeRequested exactly for that: a new or replaced pump, or a
            // basal changed on the pump itself. Skipping it then left the pump on its own basal for good.
            val active = persistenceLayer.getEffectiveProfileSwitchActiveAt(dateUtil.now())
            val alreadyEffective = active != null && active.originalPsId != null && active.originalPsId == it.id
            if (alreadyEffective && activePlugin.activePump.isThisProfileSet(ProfileSealed.PS(it, activePlugin))) {
                aapsLogger.debug(LTag.PROFILE, "Skipping onProfileChanged: active EPS id=${active.id} already represents PS id=${it.id} and the pump has it")
                return@let
            }
            if (alreadyEffective)
                aapsLogger.debug(LTag.PROFILE, "onProfileChanged: active EPS id=${active.id} represents PS id=${it.id}, but the pump has another basal. Setting it again")
            // Bound the pump round-trip. setProfile() awaits the completion of a CommandSetProfile; if
            // that is never completed the await never returns, and because the collector processes
            // emissions sequentially that single hang would block every future ProfileSwitch. On
            // timeout, we treat it as a failed update so the collector stays alive.
            val result = withTimeoutOrNull(PROFILE_SET_TIMEOUT_MS.milliseconds) {
                setProfile(ProfileSealed.PS(it, activePlugin), it.ids.nightscoutId != null)
            }
            if (result == null)
                aapsLogger.error(LTag.PROFILE, "setProfile timed out after $PROFILE_SET_TIMEOUT_MS ms for PS id=${it.id}")
            // Central profile-set notification lifecycle (unified across all pump drivers). Returns true on a
            // successful write, in which case we persist the EffectiveProfileSwitch below.
            if (postProfileWriteResult(result)) {
                // The switches can have changed while the pump was busy, which took 40 s on a Medtronic: a scene
                // ended and cut this one, or an insulin change wrote a newer one. The event for that change waits
                // behind this one and sets the switch then in force. An EPS for this one now put the old profile in
                // force until that next pump write: the percentage of the scene that had ended, or the insulin from
                // before the change. So it gets no EPS and no notice.
                if (profileFunction.getRequestedProfile()?.id != it.id) {
                    aapsLogger.debug(LTag.PROFILE, "PS id=${it.id} is no longer the requested switch after the pump set it, no EPS for it")
                    return@let
                }
                val requested = ProfileSealed.PS(it, activePlugin)
                // Pump may return enacted == false if basal profile is the same, but IC/ISF can be different
                val nonCustomized = requested.convertToNonCustomizedProfile(dateUtil)
                // The basal the pump really gives: it can round the rates to its own step (#2454).
                val report = deliveredBasalBlocks(requested.insulinConcentration(), asked = nonCustomized.basalBlocks)
                // A write the pump reports as close to the profile ends an earlier "far from the profile"
                if (report != BasalReport.Rejected) CoreAlert.BASAL_FAR_FROM_PROFILE.resolve(alerts())
                val basalBlocks = (report as? BasalReport.Given)?.blocks ?: nonCustomized.basalBlocks
                // One notice for a real write that is not internal (a Scene reverting its own ProfileSwitch, #4959).
                // A write the pump did not need (enacted == false) stays silent, and a rejected report has its alarm.
                // Internal also when a scene marked this switch: while the pump was busy the events queued up, and
                // the one that led here can be an unrelated one, a Nightscout id arriving, with no silent flag.
                val silentWrite = silent || profileSwitchSilentGate.isSilent(it.id, dateUtil.now())
                if (result?.enacted == true && !silentWrite && report != BasalReport.Rejected)
                    notifyProfileSet(asked = nonCustomized.basalBlocks, given = basalBlocks)
                // A PS that is already effective only had to be set in the pump again. It gets no second EPS,
                // unless this pump gives another basal than the EPS holds, e.g. a new pump with another step.
                if (alreadyEffective && active.basalBlocks == basalBlocks) return@let
                val eps = EPS(
                    timestamp = dateUtil.now(),
                    basalBlocks = basalBlocks,
                    isfBlocks = nonCustomized.isfBlocks,
                    icBlocks = nonCustomized.icBlocks,
                    targetBlocks = nonCustomized.targetBlocks,
                    glucoseUnit = it.glucoseUnit,
                    originalProfileName = it.profileName,
                    originalCustomizedName = it.getCustomizedName(decimalFormatter),
                    originalTimeshift = it.timeshift,
                    originalPercentage = it.percentage,
                    originalPsId = it.id,
                    iCfg = it.iCfg
                )
                persistenceLayer.insertOrUpdateEffectiveProfileSwitch(eps)
            } else if (result?.cancelled != true && profileFunction.isConcentrationChangePending())
                // A failed write is normally only a card (see postProfileWriteResult), but here the new insulin
                // is in the pump and the old program runs: the basal is wrong, and only the user can stop it. KeepAlive
                // tries the write again about every 5 minutes, so this comes back until the write succeeds.
                uiInteraction().runAlarm(
                    UiInteraction.KEY_INSULIN_CHANGE_FAILED,
                    rh.gs(ImplementationStrings.concentration_change_failed),
                    rh.gs(ImplementationStrings.concentration_change_failed_title),
                    AlarmSound.BOLUS_ERROR
                )
        }
    }

    /**
     * Central profile-set alert, the same for every pump driver (drivers only return a [PumpEnactResult]; none raise
     * profile-set alerts themselves). `internal` so it can be unit-tested.
     *
     *  - failure (timeout `result == null`, or `!success`): raise [CoreAlert.PROFILE_UPDATE_FAILED], CRITICAL with
     *    the bolus-error sound, until a write works; the driver's `comment` gives the reason (a timeout has none). A
     *    wrong basal is serious and lasts, so it rings until it is answered and again after its silence (a failed
     *    TBR is quieter, shown only in the loop status).
     *  - success: it ends. The "Basal profile in pump updated" confirmation follows from [notifyProfileSet], once the
     *    basal the pump gives is known, so it is one notice.
     *
     * @return true when write succeeded (the caller then persists the EffectiveProfileSwitch).
     */
    internal fun postProfileWriteResult(result: PumpEnactResult?): Boolean {
        // Dropped on purpose (an import, a cleared queue): the write did not happen, so return false
        // and let the caller skip the EffectiveProfileSwitch - but say nothing about it. It is not a
        // failed update. With the old success = true drain this was worse: it took the success branch
        // and raised "Basal profile in pump updated" for a profile the pump never received.
        if (result?.cancelled == true) return false
        if (result == null || !result.success) {
            val reason = result?.comment?.takeIf { it.isNotBlank() }?.let { TextRef.Literal(it) } ?: CoreUiStrings.failed_update_basal_profile
            CoreAlert.PROFILE_UPDATE_FAILED.raiseCondition(alerts(), reason, dateUtil.now(), AlarmSound.BOLUS_ERROR)
            return false
        }
        CoreAlert.PROFILE_UPDATE_FAILED.resolve(alerts())
        return true
    }

    /** What the pump reported about the basal it gives after a profile was set. */
    internal sealed interface BasalReport {

        /** Nothing usable: the pump gives the profile as it was sent, or the report did not cover the day. */
        data object None : BasalReport

        /** The basal the pump gives, as blocks in insulin units. */
        data class Given(val blocks: List<Block>) : BasalReport

        /** Far from the profile: not used, and the user was told to check the pump. */
        data object Rejected : BasalReport
    }

    /**
     * The basal the pump reports it really gives. [concentration] is the one of the profile that was just set. Hours
     * with the same rate are merged, as `shiftBlock` merges the profile. A report that does not cover the day from
     * midnight in full hours is not used: the requested basal is kept, and the error is logged.
     *
     * A pump rounds a rate by about one step. A report with an hour much further from [asked] is not a rounding: the
     * pump or its driver is wrong, and the pump does not give what it was asked. It is not used either, and the user
     * is told to check the basal in the pump, as for a failed profile update.
     */
    internal fun deliveredBasalBlocks(concentration: Double, asked: List<Block>): BasalReport {
        val values = activePlugin.activePump.deliveredBasal() ?: return BasalReport.None
        val valid = values.isNotEmpty() && values.first().timeAsSeconds == 0 && values.last().timeAsSeconds < DAY_SECONDS &&
            values.all { it.timeAsSeconds % HOUR_SECONDS == 0 && it.value >= 0.0 } &&
            values.zipWithNext().all { (a, b) -> a.timeAsSeconds < b.timeAsSeconds }
        if (!valid) {
            aapsLogger.error(LTag.PROFILE, "The pump reported a basal that does not cover the day in full hours, the profile is kept: ${values.map { "${it.timeAsSeconds}=${it.value}" }}")
            return BasalReport.None
        }
        val blocks = ArrayList<Block>(values.size)
        values.forEachIndexed { index, value ->
            val end = values.getOrNull(index + 1)?.timeAsSeconds ?: DAY_SECONDS
            val duration = T.secs((end - value.timeAsSeconds).toLong()).msecs()
            // Without the float tail: 0.05 * 0.2 is 0.010000000000000002.
            val amount = Round.roundTo(PumpRate(value.value).iU(concentration, true), 1e-9)
            val last = blocks.lastOrNull()
            if (last != null && last.amount == amount) blocks[blocks.size - 1] = last.copy(duration = last.duration + duration)
            else blocks.add(Block(duration, amount))
        }
        val tolerance = max(MAX_BASAL_ROUNDING, 2 * activePlugin.activePump.pumpDescription.basalStep)
        val farHour = (0 until 24).firstOrNull { hour -> abs(blocks.rateInHour(hour) - asked.rateInHour(hour)) > tolerance }
        if (farHour != null) {
            aapsLogger.error(
                LTag.PROFILE,
                "The pump reported a basal far from the profile at $farHour:00 (${blocks.rateInHour(farHour)} instead of ${asked.rateInHour(farHour)} U/h), the profile is kept"
            )
            CoreAlert.BASAL_FAR_FROM_PROFILE.raiseCondition(
                alerts(), ImplementationStrings.basal_reported_far_from_profile, dateUtil.now(), AlarmSound.BOLUS_ERROR
            )
            return BasalReport.Rejected
        }
        return BasalReport.Given(blocks)
    }

    /** The mean rate of the blocks in this hour of the day, in U/h. */
    private fun List<Block>.rateInHour(hour: Int): Double {
        val from = T.hours(hour.toLong()).msecs()
        val to = from + T.hours(1).msecs()
        var start = 0L
        var insulin = 0.0
        for (block in this) {
            val end = start + block.duration
            val overlap = min(end, to) - max(start, from)
            if (overlap > 0) insulin += block.amount * overlap
            start = end
        }
        return insulin / T.hours(1).msecs()
    }

    /**
     * "Basal profile in pump updated", shown for an hour. When the pump gives a little more or less per day than the
     * profile asks, because it rounds the rates to its own step (#2454), the same notice says how much: one notice
     * for one profile switch.
     */
    internal fun notifyProfileSet(asked: List<Block>, given: List<Block>) {
        val askedPerDay = asked.insulinPerDay()
        val givenPerDay = given.insulinPerDay()
        if (abs(givenPerDay - askedPerDay) < 0.005) {
            notificationManager.post(NotificationId.PROFILE_SET_OK, CoreUiStrings.profile_set_ok, validMinutes = 60)
            return
        }
        aapsLogger.debug(LTag.PROFILE, "The pump rounds the basal: $givenPerDay U per day instead of $askedPerDay U")
        notificationManager.post(
            NotificationId.PROFILE_SET_OK,
            rh.gs(ImplementationStrings.profile_set_ok_rounded, rh.gs(InterfacesStrings.format_insulin_units, givenPerDay), rh.gs(InterfacesStrings.format_insulin_units, askedPerDay)),
            validMinutes = 60
        )
    }

    private fun List<Block>.insulinPerDay(): Double = sumOf { it.amount * it.duration } / T.hours(1).msecs()

    private fun executingNowError(): PumpEnactResult =
        pumpEnactResultProvider().success(false).enacted(false).comment(ImplementationStrings.executing_right_now)

    /**
     * Running-mode gate: reject commands that contradict the currently active running mode.
     * Returns the rejection result if the gate rejects, or null if the command is allowed.
     * Fails open on read errors — the gate is a belt, not the only line; upstream checks already
     * handle most suspended-mode paths in [app.aaps.core.interfaces.aps.Loop.invoke] and `LoopPlugin.applySMBRequest`.
     */
    private suspend fun rejectedByRunningModeGate(kind: PumpCommandGate.CommandKind): PumpEnactResult? {
        val mode = try {
            persistenceLayer.getRunningModeActiveAt(dateUtil.now()).mode
        } catch (e: Throwable) {
            aapsLogger.warn(LTag.PUMPQUEUE, "Running-mode gate: failed to read active mode, allowing command: ${e.message}")
            return null
        }
        val decision = PumpCommandGate.check(mode, kind)
        if (decision is PumpCommandGate.Decision.Reject) {
            val commentRes = when (decision.reason) {
                PumpCommandGate.Reason.PUMP_DISCONNECTED       -> InterfacesStrings.pump_disconnected
                PumpCommandGate.Reason.LOOP_SUSPENDED_DST,
                PumpCommandGate.Reason.SUPER_BOLUS_ACTIVE      -> InterfacesStrings.loopsuspended

                PumpCommandGate.Reason.PUMP_REPORTED_SUSPENDED -> InterfacesStrings.pumpsuspended
            }
            aapsLogger.debug(
                LTag.PUMPQUEUE,
                "Command rejected by running-mode gate: mode=$mode, kind=$kind, reason=${decision.reason}"
            )
            return pumpEnactResultProvider().success(false).enacted(false).comment(commentRes)
        }
        return null
    }

    override fun isRunning(type: CommandType): Boolean = performing?.commandType == type

    /**
     * Drops every queued command of [type]. The default reports success, because a newer command of
     * the same type replaces it. A bolus must pass success = false, whether it is stopped or replaced:
     * the caller of a dropped bolus saves its carbs on success, and the insulin never reached the
     * pump (#5193).
     */
    private fun removeAll(type: CommandType, comment: TextRef = CoreUiStrings.command_replaced, success: Boolean = true, cancelled: Boolean = false) {
        instanceLock.withLock {
            queueLock.withLock {
                for (i in queue.indices.reversed()) {
                    if (queue[i].commandType == type) {
                        queue[i].cancel(comment, success, cancelled)
                        queue.removeAt(i)
                    }
                }
            }
        }
    }

    /**
     * READSTATUS dedup + stall telemetry. If the same READSTATUS sits at the tail of the queue for more
     * than 15 min, the executor is stalled. Telemetry only here. The user is alarmed by [watchForStuck].
     *
     * The time is when this READSTATUS was first seen at the tail (#5801). It was the time of the last
     * call before: every `readStatus()` moved it on, and KeepAlive asks every 5 min, so a stuck queue
     * never reached 15 min. And a READSTATUS that had already run was reported after a long gap.
     */
    private var waitingReadStatus: Command? = null
    private var waitingReadStatusSince = 0L
    private var waitingReadStatusReported = false

    fun isReadStatusScheduled(): Boolean {
        instanceLock.withLock {
            val tail = queueLock.withLock { queue.lastOrNull()?.takeIf { it.commandType == CommandType.READSTATUS } }
            if (tail == null) {
                waitingReadStatus = null
                return false
            }
            if (tail !== waitingReadStatus) {
                waitingReadStatus = tail
                waitingReadStatusSince = dateUtil.now()
                waitingReadStatusReported = false
            } else if (!waitingReadStatusReported && dateUtil.isOlderThan(waitingReadStatusSince, minutes = 15)) {
                waitingReadStatusReported = true
                // The executor does not move: a driver's execute() blocks, or the next command is never
                // started. Nothing here can fix that, so only report it, once for each READSTATUS. Do NOT
                // cancel: that would risk the exact mid-command teardown this migration removed.
                fabricPrivacy.logCustom("CommandExecutorStuck")
            }
            return true
        }
    }

    private fun add(command: Command) {
        instanceLock.withLock {
            aapsLogger.debug(LTag.PUMPQUEUE, "Adding: " + command::class.simpleName + " - " + command.log())
            queueLock.withLock { queue.add(command) }
        }
    }

    override fun pickup() {
        val picked = instanceLock.withLock {
            queueLock.withLock { queue.removeFirstOrNull().also { performing = it } }
        }
        picked?.let { watchForStuck(it) }
    }

    /**
     * Raises an alarm if [command] is still running after [STUCK_COMMAND_ALARM].
     *
     * The queue runs one command at a time, so a driver that never returns from `execute()` blocks
     * every later bolus, temp basal and status read until the app is restarted (#5209). The executor
     * cannot safely give up on it: the driver may still be talking to the pump, maybe in the middle of
     * a bolus, and starting the next command on top of it, or telling the caller "failed", could lead
     * to a double dose. So this only makes the problem visible.
     *
     * Keyed on [Command.completion], not on [performing]: a drain clears [performing] while the command
     * is still running, but only the end of `execute()` completes it. Runs on [appScope], never on the
     * executor's own one-thread dispatcher, which the blocked driver is holding.
     */
    private fun watchForStuck(command: Command) {
        appScope.launch {
            if (withTimeoutOrNull(STUCK_COMMAND_ALARM) { command.completion.await() } != null) return@launch
            aapsLogger.error(LTag.PUMPQUEUE, "Command still running after $STUCK_COMMAND_ALARM: ${command.log()}")
            fabricPrivacy.logCustom("CommandStuckAlarm")
            CoreAlert.PUMP_DRIVER_NOT_RESPONDING.raiseCondition(
                alerts(),
                CoreUiStrings.pump_driver_not_responding.withArgs(command.status(), STUCK_COMMAND_ALARM.inWholeMinutes.toInt()),
                dateUtil.now()
            )
            command.completion.await()
            aapsLogger.debug(LTag.PUMPQUEUE, "Stuck command finished: ${command.log()}")
            CoreAlert.PUMP_DRIVER_NOT_RESPONDING.resolve(alerts())
        }
    }

    // Read by the executor loop on its own thread, written by whoever is holding, so @Volatile. Not
    // one of the AapsLocks: the executor must be able to ask this without ever waiting on the holder,
    // which by definition is busy for as long as the hold lasts.
    @Volatile private var held = false

    // One holder at a time. A second caller waits rather than releasing the first one's hold early.
    private val holdMutex = Mutex()

    /** How often [withHold] re-checks whether the command in flight has finished. */
    @Suppress("PrivatePropertyName")
    private val HOLD_POLL = 100.milliseconds

    override fun isHeld(): Boolean = held

    override suspend fun withHold(reason: String, timeout: Duration, block: suspend () -> Unit): Boolean =
        holdMutex.withLock {
            aapsLogger.debug(LTag.PUMPQUEUE, "Holding queue: $reason")
            held = true
            try {
                // The flag goes up BEFORE the wait, which is the whole point: from here nothing new
                // starts, so waiting for `performing` to clear actually reaches an idle pump instead of
                // racing the next command onto it. Only the command in flight is waited for - the ones
                // behind it stay queued and run after the hold, so no user command is lost.
                val idle = withTimeoutOrNull(timeout) {
                    while (performing != null) delay(HOLD_POLL)
                }
                if (idle == null) {
                    aapsLogger.warn(LTag.PUMPQUEUE, "Queue busy after $timeout, not holding: $reason")
                    return@withLock false
                }
                block()
                true
            } finally {
                held = false
                aapsLogger.debug(LTag.PUMPQUEUE, "Released queue: $reason")
                // Wake the executor: it may have gone to sleep while the hold was up, and anything that
                // was enqueued during the hold still needs draining.
                notifyAboutNewCommand()
            }
        }

    // Connection-timeout drop: the pump was never reached, so the command was not executed. Report
    // failure (success = false) so a waiting bolus caller is not told a dose was delivered, and
    // cancelled = false because this IS a delivery failure and must still raise its alarm.
    // (Supersession via removeAll keeps the default success = true, except for a bolus.)
    override fun clear() = clear(CoreUiStrings.connectiontimedout)

    override fun clear(comment: TextRef) = drain(comment, success = false, cancelled = false)

    // Dropped on purpose, so cancelled = true: the caller is told it did not happen, and nothing
    // alarms about it.
    override fun cancelAll(comment: TextRef, success: Boolean) = drain(comment, success, cancelled = true)

    private fun drain(comment: TextRef, success: Boolean, cancelled: Boolean) {
        instanceLock.withLock {
            performing = null
            queueLock.withLock {
                // Through Command.cancel, never Command.completion directly. CommandBolus and CommandSMBBolus
                // override cancel to clear BolusProgressData, and going behind them left a dropped bolus
                // showing progress with nothing left to finish it.
                for (i in queue.indices) queue[i].cancel(comment, success, cancelled)
                queue.clear()
            }
        }
        // The pump screens update the queue text only on this event. Without it, a queue dropped because no connection
        // was possible kept showing its last command ("DEACTIVATE POD" on the Pod screen after a discarded pod).
        rxBus.send(EventQueueChanged())
    }

    override fun size(): Int = queue.size

    override fun performing(): Command? = performing

    override fun resetPerforming() {
        performing = null
    }

    // After a new command is added to the queue, wake the single app-owned executor loop. The loop is
    // started on demand (idempotent) and drains the queue to completion; a signal while it is busy is a
    // conflated no-op. Returns Boolean so CommandQueueMocked can override this to a no-op in tests.
    fun notifyAboutNewCommand(): Boolean {
        commandExecutor().signal()
        return true
    }

    /**
     * Adds [command] to the queue and wakes the executor. Returns the command, so the caller can
     * await [Command.completion]. Not suspend, so it can run inside `enqueueLock`; await after the lock.
     */
    private fun enqueue(command: Command): Command {
        add(command)
        notifyAboutNewCommand()
        return command
    }

    override fun bolusInQueue(): Boolean {
        instanceLock.withLock {
            if (isRunning(CommandType.BOLUS)) return true
            if (isRunning(CommandType.SMB_BOLUS)) return true
            queueLock.withLock {
                for (i in queue.indices) {
                    if (queue[i].commandType == CommandType.BOLUS) return true
                    if (queue[i].commandType == CommandType.SMB_BOLUS) return true
                }
            }
            return false
        }
    }

    // Under enqueueLock, like the SMB checks in bolus(): an SMB that passed them before an SmbPause began is in the
    // queue by now and is dropped here, and one that comes later sees the pause and is refused.
    override fun dropWaitingSmb() {
        enqueueLock.withLock { removeAll(CommandType.SMB_BOLUS, success = false, cancelled = true) }
    }

    override suspend fun bolus(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        val originalCarbs = detailedBolusInfo.carbs
        // The eCarbs of the same meal follow the carbs in both paths below, so they are never stored
        // without the carbs they belong to (#5491).
        val originalECarbs = detailedBolusInfo.eCarbs
        val hasCarbs = originalCarbs != 0.0 || originalECarbs != null
        // Carbs-only path: store and return without queuing a pump command.
        if (hasCarbs && detailedBolusInfo.insulin == 0.0) {
            aapsLogger.debug(LTag.PUMPQUEUE, "Going to store carbs")
            return try {
                storeCarbs(detailedBolusInfo)
                pumpEnactResultProvider().enacted(false).success(true)
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMPQUEUE, "Failed to store carbs", e)
                pumpEnactResultProvider().enacted(false).success(false)
            }
        }
        // Bolus + carbs path: drop carbs from the queued command and persist them after the bolus succeeds.
        if (hasCarbs) {
            detailedBolusInfo.carbs = 0.0
            detailedBolusInfo.eCarbs = null
        }

        // Running-mode gate: reject bolus if current mode forbids new delivery. A prime is allowed while
        // the pump is disconnected (#5469).
        rejectedByRunningModeGate(PumpCommandGate.bolusKind(detailedBolusInfo.bolusType))?.let { return it }

        val type = if (detailedBolusInfo.bolusType == BS.Type.SMB) CommandType.SMB_BOLUS else CommandType.BOLUS
        // Suspend DB read must stay outside enqueueLock; CommandSMBBolus.execute() re-checks freshness at execution time.
        val lastBolusTime = if (type == CommandType.SMB_BOLUS) persistenceLayer.getNewestBolus()?.timestamp ?: 0L else 0L
        val command = enqueueLock.withLock {
            if (type == CommandType.SMB_BOLUS) {
                if (bolusInQueue()) {
                    aapsLogger.debug(LTag.PUMPQUEUE, "Rejecting SMB since a bolus is queue/running")
                    return pumpEnactResultProvider().enacted(false).success(false)
                }
                // The user is confirming a bolus that was calculated without this SMB. LoopPlugin checks this too,
                // but a pause can begin between its check and this one. See dropWaitingSmb for the other order.
                if (smbPause.isActive()) {
                    aapsLogger.debug(LTag.PUMPQUEUE, "Rejecting SMB since a bolus is waiting for confirmation")
                    return pumpEnactResultProvider().enacted(false).success(false).comment(CoreUiStrings.smb_paused_for_bolus)
                }
                if (detailedBolusInfo.lastKnownBolusTime < lastBolusTime) {
                    aapsLogger.debug(LTag.PUMPQUEUE, "Rejecting bolus, another bolus was issued since request time")
                    return pumpEnactResultProvider().enacted(false).success(false)
                }
                removeAll(CommandType.SMB_BOLUS, success = false, cancelled = true)
            }
            if (isRunning(type)) return executingNowError()
            if (type == CommandType.BOLUS) {
                // A waiting SMB was calculated without this bolus, and this bolus without the SMB, so giving
                // both would treat the same BG twice. Drop the SMB: after a failed SMB the loop runs again
                // with temp basal only.
                removeAll(CommandType.SMB_BOLUS, success = false, cancelled = true)
                // An SMB that is already being delivered cannot be dropped. Refuse this bolus instead of
                // queueing it behind the SMB: both would use the one progress state, and the SMB would write
                // into this bolus's dialog (#4546). Checked after the drop, so an SMB is either dropped above
                // or running here. Cancelled, because no insulin was given: the user is told, without the
                // delivery error alarm.
                if (isRunning(CommandType.SMB_BOLUS))
                    return pumpEnactResultProvider().success(false).enacted(false).cancelled(true).comment(ImplementationStrings.smb_being_delivered)
            }
            // A replaced bolus was not delivered either. Its caller must hear that, or it saves its
            // carbs next to the carbs of the bolus that replaces it.
            removeAll(type, success = false, cancelled = true)
            // apply constraints. A prime is in pump units, every other bolus in insulin units.
            detailedBolusInfo.insulin =
                if (detailedBolusInfo.bolusType == BS.Type.PRIMING) constraintChecker.applyPrimingConstraints(PumpInsulin(detailedBolusInfo.insulin)).cU
                else constraintChecker.applyBolusConstraints(ConstraintObject(detailedBolusInfo.insulin, aapsLogger)).value()
            val bolusGeneration = bolusProgressData.start(detailedBolusInfo.insulin, isSMB = detailedBolusInfo.bolusType === BS.Type.SMB, isPriming = detailedBolusInfo.bolusType == BS.Type.PRIMING)
            val command =
                if (detailedBolusInfo.bolusType == BS.Type.SMB)
                    CommandSMBBolus(aapsLogger, rh, dateUtil, activePlugin, persistenceLayer, preferences, bolusProgressData, pumpEnactResultProvider, detailedBolusInfo, bolusGeneration)
                else
                    CommandBolus(aapsLogger, rh, activePlugin, pumpEnactResultProvider, bolusProgressData, detailedBolusInfo, type, bolusGeneration)
            add(command)
            if (type == CommandType.BOLUS) { // Notify Wear about upcoming bolus
                rxBus.send(EventMobileToWear(EventData.BolusProgress(percent = 0, status = rh.gs(CoreUiStrings.goingtodeliver, detailedBolusInfo.insulin))))
            }
            notifyAboutNewCommand()
            command
        }
        val result = command.completion.await()
        // Persist carbs only when the bolus actually succeeded.
        if (hasCarbs && result.success) {
            aapsLogger.debug(LTag.PUMPQUEUE, "Going to store carbs")
            detailedBolusInfo.carbs = originalCarbs
            detailedBolusInfo.eCarbs = originalECarbs
            try {
                storeCarbs(detailedBolusInfo)
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMPQUEUE, "Failed to store carbs after bolus", e)
                // The bolus succeeded but the carbs weren't persisted, so COB/IOB would be wrong and the
                // loss was previously silent (log-only). Alert the user so they can re-enter the carbs.
                CoreAlert.CARBS_NOT_SAVED.raiseEvent(alerts(), CoreUiStrings.carbs_not_saved_after_bolus, dateUtil.now())
            }
        }
        return result
    }

    /** The carbs of [detailedBolusInfo] and the eCarbs of the same meal, whichever it has. */
    private suspend fun storeCarbs(detailedBolusInfo: DetailedBolusInfo) {
        if (detailedBolusInfo.carbs != 0.0)
            persistenceLayer.insertOrUpdateCarbs(carbs = detailedBolusInfo.createCarbs(), action = Action.CARBS, source = Sources.Database)
        if (detailedBolusInfo.eCarbs != null)
            persistenceLayer.insertOrUpdateCarbs(carbs = detailedBolusInfo.createECarbs(), action = Action.CARBS, source = Sources.Database)
    }

    override suspend fun stopPump(): PumpEnactResult =
        enqueue(CommandStopPump(aapsLogger, rh, activePlugin, pumpEnactResultProvider)).completion.await()

    override suspend fun startPump(): PumpEnactResult =
        enqueue(CommandStartPump(aapsLogger, rh, activePlugin, pumpEnactResultProvider)).completion.await()

    override suspend fun setTBROverNotification(enable: Boolean): PumpEnactResult =
        enqueue(CommandInsightSetTBROverNotification(aapsLogger, rh, activePlugin, pumpEnactResultProvider, enable)).completion.await()

    override fun cancelAllBoluses(id: Long?) {
        enqueueLock.withLock {
            if (isRunning(CommandType.BOLUS)) {
                bolusProgressData.stopPressed()
            } else {
                bolusProgressData.clear()
            }
            // The user stopped it, nothing replaces it: the waiting caller must hear "not delivered"
            // (no carbs saved), and cancelled = true, because a stop is not a delivery failure.
            removeAll(CommandType.BOLUS, CoreUiStrings.stop_pressed, success = false, cancelled = true)
            removeAll(CommandType.SMB_BOLUS, CoreUiStrings.stop_pressed, success = false, cancelled = true)
        }
        // Was `Thread { ... }.start()`: a fire and forget hop off the caller so a blocking driver call
        // cannot stall the queue. Same intent, on the shared IO dispatcher instead of a raw thread.
        appScope.launch(aapsIoDispatcher) { activePlugin.activePump.stopBolusDelivering() }
    }

    override suspend fun tempBasalAbsolute(absoluteRate: Double, durationInMinutes: Int, enforceNew: Boolean, profile: Profile, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult {
        val gateKind = if (absoluteRate == 0.0) PumpCommandGate.CommandKind.TEMP_BASAL_ZERO else PumpCommandGate.CommandKind.TEMP_BASAL_NONZERO
        rejectedByRunningModeGate(gateKind)?.let { return it }
        val command = enqueueLock.withLock {
            if (!enforceNew && isRunning(CommandType.TEMPBASAL)) return executingNowError()
            removeAll(CommandType.TEMPBASAL)
            val rateAfterConstraints = constraintChecker.applyBasalConstraints(ConstraintObject(absoluteRate, aapsLogger), profile).value()
            enqueue(CommandTempBasalAbsolute(aapsLogger, rh, activePlugin, pumpEnactResultProvider, rateAfterConstraints, durationInMinutes, enforceNew, tbrType))
        }
        return command.completion.await()
    }

    override suspend fun tempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, profile: Profile, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult {
        val gateKind = if (percent == 0) PumpCommandGate.CommandKind.TEMP_BASAL_ZERO else PumpCommandGate.CommandKind.TEMP_BASAL_NONZERO
        rejectedByRunningModeGate(gateKind)?.let { return it }
        val command = enqueueLock.withLock {
            if (!enforceNew && isRunning(CommandType.TEMPBASAL)) return executingNowError()
            removeAll(CommandType.TEMPBASAL)
            val percentAfterConstraints = constraintChecker.applyBasalPercentConstraints(ConstraintObject(percent, aapsLogger), profile).value()
            enqueue(CommandTempBasalPercent(aapsLogger, rh, activePlugin, pumpEnactResultProvider, percentAfterConstraints, durationInMinutes, enforceNew, tbrType))
        }
        return command.completion.await()
    }

    override suspend fun extendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult {
        rejectedByRunningModeGate(PumpCommandGate.CommandKind.EXTENDED_BOLUS)?.let { return it }
        val command = enqueueLock.withLock {
            if (isRunning(CommandType.EXTENDEDBOLUS)) return executingNowError()
            val rateAfterConstraints = constraintChecker.applyExtendedBolusConstraints(ConstraintObject(insulin, aapsLogger)).value()
            removeAll(CommandType.EXTENDEDBOLUS)
            enqueue(CommandExtendedBolus(aapsLogger, rh, activePlugin, pumpEnactResultProvider, rateAfterConstraints, durationInMinutes))
        }
        return command.completion.await()
    }

    override suspend fun cancelTempBasal(enforceNew: Boolean, autoForced: Boolean): PumpEnactResult {
        val command = enqueueLock.withLock {
            if (!enforceNew && isRunning(CommandType.TEMPBASAL)) return executingNowError()
            removeAll(CommandType.TEMPBASAL)
            enqueue(CommandCancelTempBasal(aapsLogger, rh, activePlugin, pumpSync, dateUtil, pumpEnactResultProvider, enforceNew, autoForced))
        }
        return command.completion.await()
    }

    override suspend fun cancelExtended(): PumpEnactResult {
        val command = enqueueLock.withLock {
            if (isRunning(CommandType.EXTENDEDBOLUS)) return executingNowError()
            removeAll(CommandType.EXTENDEDBOLUS)
            enqueue(CommandCancelExtendedBolus(aapsLogger, rh, activePlugin, pumpEnactResultProvider))
        }
        return command.completion.await()
    }

    suspend fun setProfile(profile: EffectiveProfile, hasNsId: Boolean): PumpEnactResult {
        // Another profile write is still running. onProfileChanged waits for each write, so this happens only when
        // the one before took longer than PROFILE_SET_TIMEOUT_MS. This profile is not written, so it must not be
        // reported as done: success=true saved an EffectiveProfileSwitch for a program the pump does not run (#5487).
        if (isRunning(CommandType.BASAL_PROFILE)) {
            aapsLogger.debug(LTag.PUMPQUEUE, "Another profile write is running, this one is not written")
            return executingNowError()
        }
        if (isThisProfileSet(profile) && persistenceLayer.getEffectiveProfileSwitchActiveAt(dateUtil.now()) != null) {
            aapsLogger.debug(LTag.PUMPQUEUE, "Correct profile already set")
            return pumpEnactResultProvider().success(true).enacted(false)
        }
        // Compare with pump limits
        val basalValues = profile.getBasalValues()
        for (basalValue in basalValues) {
            if (basalValue.value < activePlugin.activePump.pumpDescription.basalMinimumRate) {
                notificationManager.post(NotificationId.BASAL_VALUE_BELOW_MINIMUM, ImplementationStrings.basal_value_below_minimum)
                return pumpEnactResultProvider().success(false).enacted(false).comment(ImplementationStrings.basal_value_below_minimum)
            }
        }
        notificationManager.dismiss(NotificationId.BASAL_VALUE_BELOW_MINIMUM)
        removeAll(CommandType.BASAL_PROFILE)
        return enqueue(
            CommandSetProfile(
                aapsLogger, rh, smsCommunicator(), activePlugin, dateUtil, this, config, persistenceLayer, pumpEnactResultProvider,
                profile, hasNsId
            )
        ).completion.await()
    }

    override suspend fun readStatus(reason: String): PumpEnactResult {
        if (isReadStatusScheduled()) {
            aapsLogger.debug(LTag.PUMPQUEUE, "READSTATUS $reason ignored as duplicated")
            return executingNowError()
        }
        return enqueue(CommandReadStatus(aapsLogger, rh, activePlugin, localAlertUtils(), pumpEnactResultProvider, reason)).completion.await()
    }

    override fun statusInQueue(): Boolean {
        instanceLock.withLock {
            if (isRunning(CommandType.READSTATUS)) return true
            queueLock.withLock {
                for (i in queue.indices) {
                    if (queue[i].commandType == CommandType.READSTATUS) {
                        return true
                    }
                }
            }
            return false
        }
    }

    override suspend fun loadHistory(type: Byte): PumpEnactResult {
        if (isRunning(CommandType.LOAD_HISTORY)) return executingNowError()
        removeAll(CommandType.LOAD_HISTORY)
        return enqueue(CommandLoadHistory(aapsLogger, rh, activePlugin, pumpEnactResultProvider, type)).completion.await()
    }

    override suspend fun setUserOptions(): PumpEnactResult {
        if (isRunning(CommandType.SET_USER_SETTINGS)) return executingNowError()
        removeAll(CommandType.SET_USER_SETTINGS)
        return enqueue(CommandSetUserSettings(aapsLogger, rh, activePlugin, pumpEnactResultProvider)).completion.await()
    }

    override suspend fun loadTDDs(): PumpEnactResult {
        if (isRunning(CommandType.LOAD_TDD)) return executingNowError()
        removeAll(CommandType.LOAD_TDD)
        return enqueue(CommandLoadTDDs(aapsLogger, rh, activePlugin, pumpEnactResultProvider)).completion.await()
    }

    override suspend fun loadEvents(): PumpEnactResult {
        if (isRunning(CommandType.LOAD_EVENTS)) return executingNowError()
        removeAll(CommandType.LOAD_EVENTS)
        return enqueue(CommandLoadEvents(aapsLogger, rh, activePlugin, pumpEnactResultProvider)).completion.await()
    }

    override suspend fun clearAlarms(): PumpEnactResult {
        if (isRunning(CommandType.CLEAR_ALARMS)) return executingNowError()
        removeAll(CommandType.CLEAR_ALARMS)
        return enqueue(CommandClearAlarms(aapsLogger, rh, activePlugin, pumpEnactResultProvider)).completion.await()
    }

    override suspend fun deactivate(): PumpEnactResult {
        if (isRunning(CommandType.DEACTIVATE)) return executingNowError()
        removeAll(CommandType.DEACTIVATE)
        return enqueue(CommandDeactivate(aapsLogger, rh, activePlugin, pumpEnactResultProvider)).completion.await()
    }

    override suspend fun updateTime(): PumpEnactResult {
        if (isRunning(CommandType.UPDATE_TIME)) return executingNowError()
        removeAll(CommandType.UPDATE_TIME)
        return enqueue(CommandUpdateTime(aapsLogger, rh, activePlugin, pumpEnactResultProvider)).completion.await()
    }

    override suspend fun customCommand(customCommand: CustomCommand): PumpEnactResult {
        if (isCustomCommandInQueue(customCommand::class)) return executingNowError()
        return enqueue(CommandCustomCommand(aapsLogger, activePlugin, pumpEnactResultProvider, customCommand)).completion.await()
    }

    override fun isCustomCommandInQueue(customCommandType: KClass<out CustomCommand>): Boolean {
        instanceLock.withLock {
            if (isCustomCommandRunning(customCommandType)) {
                return true
            }
            queueLock.withLock {
                for (i in queue.indices) {
                    val command = queue[i]
                    if (command is CommandCustomCommand && customCommandType.isInstance(command.customCommand)) {
                        return true
                    }
                }
            }
            return false
        }
    }

    override fun isCustomCommandRunning(customCommandType: KClass<out CustomCommand>): Boolean {
        val performing = this.performing
        return performing is CommandCustomCommand && customCommandType.isInstance(performing.customCommand)
    }

    /**
     * The running command in bold, then one queued command per line.
     *
     * This used to build an HTML string and hand it to `Html.fromHtml`, but the only caller flattened
     * the result with `toString()` - which keeps the line breaks and silently drops the bold, because
     * a String cannot carry spans. Building the styling directly means the emphasis on the command
     * actually executing now survives all the way to the screen.
     */
    override fun statusAsAnnotated(): AnnotatedString = buildAnnotatedString {
        val perf = performing
        if (perf != null) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(perf.status()) }
        }
        queueLock.withLock {
            for (command in queue) {
                if (length != 0) append('\n')
                append(command.status())
            }
        }
    }

    override suspend fun isThisProfileSet(requestedProfile: EffectiveProfile): Boolean {
        val runningProfile = profileFunction.getProfile() ?: return false
        val result = activePlugin.activePump.isThisProfileSet(requestedProfile) && requestedProfile.isAppliedAs(runningProfile)
        if (!result) {
            aapsLogger.debug(LTag.PUMPQUEUE, "Current profile: ${profileFunction.getProfile()}")
            aapsLogger.debug(LTag.PUMPQUEUE, "New profile: $requestedProfile")
        }
        return result
    }

}