package app.aaps.plugins.sync.wear.wearintegration

import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.graphics.toArgb
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.iob.InMemoryGlucoseValue
import app.aaps.core.data.model.ActiveSceneState
import app.aaps.core.data.ui.MarkerSizeClasses
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.HR
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.SC
import app.aaps.core.data.model.Scene
import app.aaps.core.data.model.SceneLifecycle
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TB
import app.aaps.core.data.model.TDD
import app.aaps.core.data.model.TT
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ui.ConfirmationLine
import app.aaps.core.data.ui.ConfirmationRole
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.aps.GlucoseStatus
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.core.interfaces.automation.Automation
import app.aaps.core.interfaces.automation.AutomationEvent
import app.aaps.core.interfaces.bolus.BatchAction
import app.aaps.core.interfaces.bolus.BatchExecutor
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.bolus.WizardExecutor
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.ProcessedTbrEbData
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.maintenance.ImportExportPrefs
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.overview.InsulinNowProvider
import app.aaps.core.interfaces.overview.SensitivityOverview
import app.aaps.core.interfaces.overview.wasGivenForRun
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpStatusProvider
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.receivers.ReceiverStatusStore
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.chunkedOnQuietPeriod
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventMobileToWear
import app.aaps.core.interfaces.rx.events.EventShowSnackbar
import app.aaps.core.interfaces.rx.events.EventWearUpdateGui
import app.aaps.core.interfaces.rx.weardata.ActiveSceneInfo
import app.aaps.core.interfaces.rx.weardata.CwfMetadataKey
import app.aaps.core.interfaces.overview.graph.OverviewDataCache
import app.aaps.core.interfaces.overview.graph.buildTargetLine
import app.aaps.core.interfaces.overview.graph.targetMiddleMgdl
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.RunningModeList.AvailableRunningMode
import app.aaps.core.interfaces.rx.weardata.LoopStatusData
import app.aaps.core.interfaces.rx.weardata.OapsResultInfo
import app.aaps.core.interfaces.rx.weardata.ProfileInfo
import app.aaps.core.interfaces.rx.weardata.TargetRange
import app.aaps.core.interfaces.rx.weardata.TempTargetInfo
import app.aaps.core.interfaces.rx.weardata.basalsAfter
import app.aaps.core.interfaces.rx.weardata.basalsBefore
import app.aaps.core.interfaces.rx.weardata.tempsAfter
import app.aaps.core.interfaces.rx.weardata.tempsBefore
import app.aaps.core.interfaces.scenes.ActiveSceneSync
import app.aaps.core.interfaces.alerts.EatReminder
import app.aaps.core.interfaces.alerts.EatReminderAction
import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.clientcontrol.ClientControlActionDispatcher
import app.aaps.core.interfaces.scenes.SceneActions
import app.aaps.core.interfaces.scenes.SceneAutomationApi
import app.aaps.core.interfaces.scenes.SceneAutomationResult
import app.aaps.core.interfaces.scenes.SceneCardSource
import app.aaps.core.interfaces.scenes.SceneCardState
import app.aaps.core.interfaces.scenes.SceneChainResolver
import app.aaps.core.interfaces.scenes.SceneChange
import app.aaps.core.interfaces.tempTargets.ttDurationMinutes
import app.aaps.core.interfaces.tempTargets.ttPresets
import app.aaps.core.interfaces.tempTargets.ttTargetMgdl
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.HardLimits
import app.aaps.core.interfaces.utils.TrendCalculator
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.extensions.apsAdjustedTargetMgdl
import app.aaps.core.objects.extensions.convertedToAbsolute
import app.aaps.core.objects.extensions.round
import app.aaps.core.objects.extensions.valueToUnits
import app.aaps.core.objects.runningMode.PumpCommandGate
import app.aaps.core.objects.runningMode.RunningModeGuard
import app.aaps.core.objects.wizard.QuickWizard
import app.aaps.core.objects.wizard.QuickWizardEntry
import app.aaps.core.objects.wizard.QuickWizardMode
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.clientcontrol.failText
import app.aaps.core.ui.compose.DarkGeneralColors
import app.aaps.core.ui.compose.LightGeneralColors
import app.aaps.core.ui.extensions.generateCOBString
import app.aaps.core.ui.extensions.toStringShort
import app.aaps.plugins.sync.SyncStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.LinkedList
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Quiet-period that closes a Wear-event batch. Long enough to absorb a Data Layer reconnect-flush,
// short enough that live data stays effectively real-time.
private const val HEALTH_EVENT_QUIET_PERIOD_MS = 500L

/**
 * How much BG history the watch gets in `GraphData`. The largest window any watch surface draws: the
 * BG graph complication, tile and activity offer 1, 3 or 6 h, the code-based faces 1 to 5 h. Raise it
 * together with those settings, never on its own.
 */
private const val WEAR_GRAPH_HOURS = 6L

/**
 * How long the profile picker of the watch counts as open after it asked for its data again. In this time the
 * phone sends the data by itself when the profile in force changes. The pump takes a profile switch in some
 * seconds, and a pump that is hard to reach in some minutes.
 */
private const val PROFILE_PICKER_OPEN_MS = 5 * 60_000L

/**
 * How far past now the basal goes out in `TreatmentData`: the prediction span of the watch's BG graph
 * complication, tile and activity, so the basal band reaches the end of the plot. Raise it with that span.
 */
private const val WEAR_BASAL_FUTURE_MINUTES = 90L

@SingleIn(AppScope::class)
@Inject
class DataHandlerMobile(
    private val context: Context,
    private val rxBus: RxBus,
    private val aapsLogger: AAPSLogger,
    private val rh: TextResolver,
    private val preferences: Preferences,
    private val config: Config,
    private val iobCobCalculator: IobCobCalculator,
    private val processedTbrEbData: ProcessedTbrEbData,
    private val glucoseStatusProvider: GlucoseStatusProvider,
    private val profileFunction: ProfileFunction,
    private val profileUtil: ProfileUtil,
    private val loop: Loop,
    private val processedDeviceStatusData: ProcessedDeviceStatusData,
    private val receiverStatusStore: ReceiverStatusStore,
    private val quickWizard: QuickWizard,
    private val trendCalculator: TrendCalculator,
    private val dateUtil: DateUtil,
    private val constraintChecker: ConstraintsChecker,
    private val activePlugin: ActivePlugin,
    private val commandQueue: CommandQueue,
    private val fabricPrivacy: FabricPrivacy,
    private val uiInteraction: UiInteraction,
    private val persistenceLayer: PersistenceLayer,
    private val importExportPrefs: ImportExportPrefs,
    private val decimalFormatter: DecimalFormatter,
    private val pumpStatusProvider: PumpStatusProvider,
    private val ch: ConcentrationHelper,
    private val runningModeGuard: RunningModeGuard,
    private val masterActionExecutor: MasterActionExecutor,
    // Role-transparent relays: on a MASTER they run locally (via masterActionExecutor); on a CLIENT they route the
    // action to the master over the signed round-trip (gated on masterReachable). EVERY wear therapy action goes
    // through these — bolus/eCarbs/TT/PS/RM via batchExecutor, quick-wizard/wizard via wizardExecutor. The local
    // masterActionExecutor stays on the wear path for Fill ONLY (no relay command for Fill).
    private val batchExecutor: BatchExecutor,
    private val wizardExecutor: WizardExecutor,
    private val automation: Automation,
    private val scenes: SceneAutomationApi,
    private val sceneActions: SceneActions,
    private val sceneCardSource: SceneCardSource,
    private val activeSceneSync: ActiveSceneSync,
    private val sceneChainResolver: SceneChainResolver,
    private val sensitivityOverview: SensitivityOverview,
    private val eatReminder: EatReminder,
    private val clientControlDispatcher: ClientControlActionDispatcher,
    private val insulinNowProvider: InsulinNowProvider,
    private val overviewDataCache: OverviewDataCache,
    private val smbSwitch: SmbSwitch,
    private val profileRepository: ProfileRepository
) {

    // App lifetime: this is a @Singleton that subscribes in init and
    // never tears down. Dispatchers.IO because that is what the io scheduler gave these handlers, and
    // they do database and broadcast work - the Default pool would be the wrong one.
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /**
     * Registers a serialized suspend [handler] for one [EventData] subtype arriving from Wear.
     *
     * One subscription per type preserves the prior concurrency model: same-type events are
     * serialized via concatMapCompletable, different types run on independent pipelines. Errors
     * are logged and swallowed so a single failing event can't tear the subscription down.
     */
    private inline fun <reified T : EventData> onEvent(crossinline handler: suspend (T) -> Unit) {
        // concatMapCompletable serialized same-type events; a Flow collector is sequential by
        // construction, so that ordering survives without an operator, and one collector per type keeps
        // different types independent as before. collectResilient logs and continues, which is what
        // doOnError + onErrorComplete did.
        //
        // UNDISPATCHED is required, not cosmetic: these subscribe from init on a replay-0 bus, so a
        // scheduled collector would drop anything sent before it started.
        rxBus.toFlow(T::class)
            .collectResilient(scope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) { event ->
                aapsLogger.debug(LTag.WEAR, "${T::class.java.simpleName} received from ${event.sourceNodeId}")
                handler(event)
            }
    }

    /**
     * [onEvent] for a command that changes therapy. The handler only runs while the phone's
     * "Wear control" switch is on; otherwise the watch gets an error reply (see [rejectIfWearControlOff]).
     * Register every bolus, carbs, target, profile, running mode, scene and user-action command through
     * this, so a new one cannot forget the gate.
     */
    private inline fun <reified T : EventData> onControlEvent(crossinline handler: suspend (T) -> Unit) {
        onEvent<T> { event ->
            if (rejectIfWearControlOff()) return@onEvent
            handler(event)
        }
    }

    /**
     * Fire-immediately sibling of [onEvent] for non-suspend handlers (no concatMap serialization).
     * Emits the same uniform "<Type> received from <node>" debug line; extra diagnostics go through
     * [detail]. Errors are routed to [FabricPrivacy.logException], matching the prior subscriptions.
     */
    private inline fun <reified T : EventData> onEventSync(
        crossinline detail: (T) -> String = { "" },
        crossinline handler: (T) -> Unit
    ) {
        rxBus.toFlow(T::class)
            .collectResilient(scope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) {
                aapsLogger.debug(LTag.WEAR, "${T::class.java.simpleName} received from ${it.sourceNodeId}${detail(it)}")
                handler(it)
            }
    }

    init {
        // From Wear
        onEventSync<EventData.ActionPong> { fabricPrivacy.logCustom("WearOS_${it.apiLevel}") }
        onEventSync<EventData.CancelBolus> {
            if (rejectIfNotReady()) return@onEventSync
            activePlugin.activePump.stopBolusDelivering()
        }
        onControlEvent<EventData.OpenLoopRequestConfirmed> {
            if (rejectIfNotReady()) return@onControlEvent
            // A refused accept (loop paused, suggestion too old) must say so, or the watch shows it as done.
            loop.acceptChangeRequest()?.let { sendError(it) }
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(Constants.NOTIFICATION_ID)
        }
        onEvent<EventData.ActionResendData> { resendData(it.from) }
        // The watch's word on Watch Face Push, kept by WearPlugin for the wear screen
        onEvent<EventData.WatchFacePushStatus> { rxBus.send(EventWearUpdateGui(watchFacePushStatus = it)) }
        onEvent<EventData.ActionPumpStatus> {
            sendToWear(
                EventData.ConfirmAction(
                    rh.gs(SyncStrings.pump_status).uppercase(),
                    pumpStatusProvider.shortStatus(false),
                    returnCommand = null
                )
            )
        }
        onEvent<EventData.ActionLoopStatus> {
            sendToWear(
                EventData.ConfirmAction(
                    // title is the watch's curved header for the (read-only) lines screen.
                    rh.gs(SyncStrings.loop_status), message = "",
                    lines = (targetsStatus() + loopStatus() + oAPSResultStatus()).map { l -> EventData.ConfirmActionLine(l.role.name, l.text) },
                    returnCommand = null
                )
            )
        }
        onEvent<EventData.ActionLoopStatusDetailed> {
            val statusData = buildLoopStatusData()
            sendToWear(
                EventData.LoopStatusResponse(
                    timeStamp = System.currentTimeMillis(),
                    data = statusData
                )
            )
        }
        onEvent<EventData.RunningModeRequest> { handleAvailableRunningModes() }
        onEvent<EventData.TempTargetPresetRequest> {
            sendTempTargetPresets()
            sendStatus("TempTargetPresetRequest")
        }
        onControlEvent<EventData.RunningModeSelected> { handleRunningModeSelected(it) }
        onControlEvent<EventData.RunningModeConfirmed> { handleRunningModeConfirmed(it) }
        onEvent<EventData.ActionTddStatus> { handleTddStatus() }
        onEvent<EventData.ActionProfileSwitchSendInitialData> { handleProfileSwitchSendInitialData(it.use) }
        onControlEvent<EventData.ActionProfileSwitchPreCheck> { handleProfileSwitchPreCheck(it) }
        onControlEvent<EventData.ActionProfileSwitchConfirmed> {
            // Commit the parked profile switch through the role-transparent relay (MASTER → local applyProfileSwitch;
            // CLIENT → signed BolusCommit so the MASTER applies it, not the follower locally).
            contacting() // CLIENT: show the spinner during the commit round-trip too (no-op on master).
            onCommitResult(batchExecutor.commit(it.bolusId, Sources.Wear, rh.gs(CoreUiStrings.careportal_profileswitch)))
        }
        onControlEvent<EventData.ActionTempTargetPreCheck> { handleTempTargetPreCheck(it) }
        onControlEvent<EventData.ActionTempTargetConfirmed> {
            // Commit the parked TT through the relay (MASTER → local applyTempTarget set/cancel; CLIENT → master applies).
            contacting() // CLIENT: show the spinner during the commit round-trip too (no-op on master).
            onCommitResult(batchExecutor.commit(it.bolusId, Sources.Wear, rh.gs(CoreUiStrings.temporary_target)))
        }
        onControlEvent<EventData.ActionBolusPreCheck> { handleBolusPreCheck(it) }
        onControlEvent<EventData.ActionBolusConfirmed> {
            // Commit the parked dose by id through the role-transparent relay (MASTER → local deliver; CLIENT →
            // signed BolusCommit). Consume-once = no double bolus; a failure surfaces to the watch.
            contacting() // CLIENT: show the spinner during the commit round-trip too (no-op on master).
            // markAsUsed is done by the MASTER inside the executor's confirm() (a fixed QuickWizard batch carries its
            // quickWizardGuid) — this device must NOT write the synced QuickWizard pref itself (on a client that pushes
            // it back over the round-trip → "Update settings … Another action is already in progress"). On a delivered
            // bolus refresh the tile's lastUsed: immediate on a master; on a client it reflects after the master's mark
            // syncs back via the cold-doc.
            onCommitResult(batchExecutor.commit(it.bolusId, Sources.Wear, rh.gs(CoreUiStrings.overview_treatment_label))) {
                sendQuickWizardListToWear()
            }
        }
        onControlEvent<EventData.ActionECarbsPreCheck> { handleECarbsPreCheck(it) }
        onControlEvent<EventData.ActionECarbsConfirmed> {
            // Commit the parked eCarbs through the relay (MASTER → local deliverECarbs; CLIENT → master records them).
            contacting() // CLIENT: show the spinner during the commit round-trip too (no-op on master).
            onCommitResult(batchExecutor.commit(it.bolusId, Sources.Wear, rh.gs(CoreUiStrings.overview_treatment_label)))
        }
        // Same pre-init gate as every other handler here. These reach the wizard/batch path, and before
        // ConfigBuilder.initialize() has run verifySelectionInCategories() the active APS is still null, so a
        // dose recompute would hit ProfileSealed's "APS not defined" guard.
        onControlEvent<EventData.ActionFillPresetPreCheck> {
            if (rejectIfNotReady()) return@onControlEvent
            handleFillPresetPreCheck(it)
        }
        onControlEvent<EventData.ActionFillPreCheck> {
            if (rejectIfNotReady()) return@onControlEvent
            handleFillPreCheck(it)
        }
        onControlEvent<EventData.ActionFillConfirmed> {
            if (rejectIfNotReady()) return@onControlEvent
            // Defense-in-depth: Fill is off-relay and delivered locally only — a client must never reach here.
            if (rejectIfAapsClient()) return@onControlEvent
            if (constraintChecker.applyPrimingConstraints(PumpInsulin(it.insulin)).cU - it.insulin != 0.0) {
                rxBus.send(EventShowSnackbar("aborting: previously applied constraint changed", EventShowSnackbar.Type.Warning))
                sendError("aborting: previously applied constraint changed")
            } else
                // The executor already wrote the right sentence for both cases (a failure and a cancel), so the
                // watch shows its comment as-is. The watch has no neutral terminal screen — a cancel still lands
                // under the red "Error" heading — but the words are correct.
                masterActionExecutor.deliverFillBolus(it.insulin, null, Sources.Wear, onError = { failure -> sendError(failure.comment) })
        }
        // These two are the ones that actually recompute a dose. The executor they delegate to already
        // refuses before init, so this is defence in depth - but it keeps the refusal in one place with the
        // rest, so a later direct call here cannot bring back the "APS not defined" crash.
        onControlEvent<EventData.ActionQuickWizardPreCheck> {
            if (rejectIfNotReady()) return@onControlEvent
            handleQuickWizardPreCheck(it)
        }
        onControlEvent<EventData.ActionWizardPreCheck> {
            if (rejectIfNotReady()) return@onControlEvent
            handleWizardPreCheck(it)
        }
        onControlEvent<EventData.ActionWizardConfirmed> {
            // Commit the parked wizard/quick-wizard dose by id through the role-transparent relay (MASTER → local
            // deliver; CLIENT → signed BolusCommit; wear has no advisor fork → asAdvisor=false). Refresh the watch's
            // quick-wizard list (lastUsed) only when something was actually delivered; a failure surfaces to the watch.
            // NOTE: `it.timeStamp` is NOT a timestamp here — the legacy field name carries the master-assigned
            // consume-once bolusId of the parked prepare. Do not rename the field (wire-compat with older watches).
            contacting() // CLIENT: show the spinner during the commit round-trip too (no-op on master).
            onCommitResult(wizardExecutor.commit(it.timeStamp, asAdvisor = false, Sources.Wear, rh.gs(CoreUiStrings.boluswizard), correctionU = it.correctionU)) {
                sendQuickWizardListToWear()
            }
        }
        onControlEvent<EventData.ActionUserActionPreCheck> {
            if (rejectIfNotReady()) return@onControlEvent
            handleUserActionPreCheck(it)
        }
        onControlEvent<EventData.ActionUserActionConfirmed> {
            if (rejectIfNotReady()) return@onControlEvent
            handleUserActionConfirmed(it)
        }
        onControlEvent<EventData.ActionScenePreCheck> {
            if (rejectIfNotReady()) return@onControlEvent
            handleScenePreCheck(it)
        }
        onControlEvent<EventData.ActionSceneConfirmed> {
            if (rejectIfNotReady()) return@onControlEvent
            handleSceneConfirmed(it)
        }
        onControlEvent<EventData.ActionSceneStop> {
            if (rejectIfNotReady()) return@onControlEvent
            scenes.stopActiveScene()
        }
        onControlEvent<EventData.ActionSceneStopPreCheck> {
            if (rejectIfNotReady()) return@onControlEvent
            handleSceneStopPreCheck(it)
        }
        onControlEvent<EventData.ActionSceneStopConfirmed> {
            if (rejectIfNotReady()) return@onControlEvent
            // The master re-derives the follow-up itself and falls back to a plain stop if it is gone
            onCommitResult(sceneActions.stop(triggerChain = it.triggerChain))
        }
        onControlEvent<EventData.ActionSceneChangePreCheck> {
            if (rejectIfNotReady()) return@onControlEvent
            handleSceneChangePreCheck(it)
        }
        onControlEvent<EventData.ActionSceneChangeConfirmed> {
            if (rejectIfNotReady()) return@onControlEvent
            handleSceneChangeConfirmed(it)
        }
        // A scene screen of the watch opened: it shows the scenes and the values as they are now
        onEvent<EventData.SceneStateRequest> {
            sendScenes()
            sendActiveSceneState(scenes.hasSceneToStop())
        }
        onEventSync<EventData.SnoozeAlert> { uiInteraction.stopAlarm("Muted from wear") }
        // Not gated by the wear control switch, like the mute above: they only answer an alarm
        // Dismiss there is Dismiss here. A swipe, and Silence of a watch app older than 4.1, is quiet on this phone only. The
        // watch names the alarm it shows; one that shows a card that is no alert, and an older watch app, cannot
        onEventSync<EventData.DismissAlert> {
            when {
                it.everywhere                        -> uiInteraction.dismissAlarm("Dismissed from wear", it.source, it.key)
                it.source != null && it.key != null -> uiInteraction.muteAlarm(null, "Swiped on wear", it.source, it.key)
                else                                 -> uiInteraction.stopAlarm("Silenced from wear")
            }
        }
        onEventSync<EventData.MuteAlert> { uiInteraction.muteAlarm(it.minutes, "Silenced from wear for ${it.minutes} min", it.source, it.key) }
        // Not gated by the wear control switch, like the mute above: it only ends or moves a reminder
        onEvent<EventData.ActionEatReminder> { handleEatReminder(it) }
        onEventSync<EventData.WearException> { fabricPrivacy.logWearException(it) }
        // Coalesce Wear reconnect-flush bursts (Data Layer replays queued events back-to-back).
        // chunkedOnQuietPeriod keeps the timer idle when no events arrive, unlike a fixed window.
        // The collector is sequential, so batches are still handled one after another the way
        // concatMapCompletable did, and collectResilient logs and continues like doOnError +
        // onErrorComplete.
        rxBus.toFlow(EventData.ActionHeartRate::class)
            .chunkedOnQuietPeriod(HEALTH_EVENT_QUIET_PERIOD_MS)
            .collectResilient(scope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) { handleHeartRateBatch(it) }
        rxBus.toFlow(EventData.ActionStepsRate::class)
            .chunkedOnQuietPeriod(HEALTH_EVENT_QUIET_PERIOD_MS)
            .collectResilient(scope, aapsLogger, LTag.WEAR, start = CoroutineStart.UNDISPATCHED) { handleStepsCountBatch(it) }
        onEventSync<EventData.ActionGetCustomWatchface>(detail = { " watchface=${it.customWatchface}" }) { handleGetCustomWatchface(it) }
    }

    private fun maxOfNullable(vararg values: Long?): Long? {
        return values.filterNotNull().maxOrNull()
    }

    private suspend fun buildLoopStatusData(): LoopStatusData {
        val tempTarget = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())
        val profile = profileFunction.getProfile()
        val usedAPS = activePlugin.activeAPS
        // The records the active scene created, so the watch can mark a temp target or a profile
        // switch as the scene's doing. Read once: the same answer serves both cards.
        val sceneRecords = activeSceneSync.getActiveState()?.scopedRecords

        // Get data based on app type
        val (lastRunTimestamp, lastEnactTimestamp, apsResult) = if (config.APS) {
            // AAPS - use local loop data
            val lastRun = loop.lastRun

            // For enacted timestamp, use the LATEST of TBR or SMB
            val lastTbrEnact = lastRun?.lastTBREnact?.takeIf { it != 0L }
            val lastSmbEnact = lastRun?.lastSMBEnact?.takeIf { it != 0L }
            val lastEnact = maxOfNullable(lastTbrEnact, lastSmbEnact)

            Triple(
                lastRun?.lastAPSRun,
                lastEnact,
                lastRun?.constraintsProcessed
            )
        } else {
            // AAPSClient - use data from NS/device status
            val apsData = processedDeviceStatusData.openAPSData

            // Use clockEnacted only if it's within 30s of clockSuggested or newer
            val timeWindowMs = 30_000L
            val apsDataLastEnact = if (apsData.clockEnacted >= apsData.clockSuggested - timeWindowMs) {
                apsData.clockEnacted
            } else {
                null
            }
            Triple(
                apsData.clockSuggested,
                apsDataLastEnact,
                processedDeviceStatusData.getAPSResult()
            )
        }

        // Map loop mode
        val runningModeRecord = loop.runningModeRecord()
        val loopMode = runningModeRecord.mode.toLoopMode()
        val modeEndTime = runningModeRecord.endTimeForWatch()

        // Build temp target info
        val tempTargetInfo = tempTarget?.let {
            val units = if (profileUtil.units == GlucoseUnit.MGDL) "mg/dL" else "mmol/L"
            val targetString = profileUtil.toTargetRangeString(
                it.lowTarget,
                it.highTarget,
                GlucoseUnit.MGDL
            )
            val durationMin = ((it.end - dateUtil.now()) / 60000).toInt()

            TempTargetInfo(
                targetDisplay = targetString,
                endTime = it.end,
                durationMinutes = durationMin,
                units = units,
                fromScene = it.id == sceneRecords?.ttId
            )
        }

        // Build autosens-adjusted target (only when no TT active)
        val autosensTarget = if (tempTarget == null && profile != null) {
            val adjustedTarget = profile.apsAdjustedTargetMgdl(loop, config, processedDeviceStatusData)
            if (adjustedTarget != null) profileUtil.fromMgdlToStringWithUnits(adjustedTarget)
            else null
        } else null

        // Build default range
        val defaultRange = if (profile != null) {
            val units = if (profileUtil.units == GlucoseUnit.MGDL) "mg/dL" else "mmol/L"
            TargetRange(
                lowDisplay = profileUtil.fromMgdlToStringInUnits(profile.getTargetLowMgdl()),
                highDisplay = profileUtil.fromMgdlToStringInUnits(profile.getTargetHighMgdl()),
                targetDisplay = profileUtil.fromMgdlToStringInUnits(profile.getTargetMgdl()),
                units = units
            )
        } else {
            TargetRange("--", "--", "--", "")
        }

        // Build OAPS result info
        val oapsResultInfo = apsResult?.let { result ->
            val constrainedRate = result.rate
            val constrainedDuration = result.duration

            // Check if this is "let temp basal run" scenario
            // AAPS: rate=0.0 and duration=-1
            // AAPSClient: rate=-1.0 and duration=-1
            val isLetTempRun = if (config.APS) {
                constrainedRate == 0.0 && constrainedDuration == -1
            } else {
                constrainedRate == -1.0 && constrainedDuration == -1
            }

            // The percentage is a share of the profile basal, as in the "insulin now" field of the Overview
            // watchface that opens this screen: the two must show the same number. The base rate of the
            // pump can be another one, and stands in only without a profile.
            val basalForPercent = profile?.getBasal(dateUtil.now()) ?: ch.fromPump(activePlugin.activePump.baseBasalRate)
            // The result of the loop counts only while the loop gives its insulin by itself. Open loop only
            // suggests it, and a paused loop gives nothing. On AAPSClient this is the mode of the master.
            val loopGivesInsulin = runningModeRecord.mode.isClosedLoopOrLgs()

            // Determine what to display
            val (displayRate, displayDuration, displayPercent) = if (isLetTempRun) {
                // Get currently running temp basal from database
                val currentTbr = persistenceLayer.getTemporaryBasalActiveAt(dateUtil.now())

                if (currentTbr != null) {
                    // Calculate absolute rate
                    val rate = currentTbr.absoluteRateForWatch(dateUtil.now(), profile) ?: currentTbr.rate

                    // Calculate remaining duration
                    val remainingMin = ((currentTbr.end - dateUtil.now()) / 60000).toInt()

                    val percentValue = percentOfBasalForWatch(rate, basalForPercent) ?: 0

                    aapsLogger.debug(LTag.WEAR, "Let temp run - rate: $rate U/h ($percentValue%), remaining: $remainingMin min")

                    Triple(rate, remainingMin, percentValue)
                } else {
                    aapsLogger.debug(LTag.WEAR, "Let temp run requested but no active TBR found")
                    Triple(null, null, null)
                }
            } else {
                // Normal case - what runs now, as in the "insulin now" field, see tempBasalForWatch
                val runningTbr = persistenceLayer.getTemporaryBasalActiveAt(dateUtil.now())
                tempBasalForWatch(
                    runningRate = runningTbr?.absoluteRateForWatch(dateUtil.now(), profile),
                    runningDuration = runningTbr?.let { T.msecs(it.duration).mins().toInt() },
                    requestedRate = constrainedRate,
                    requestedDuration = constrainedDuration,
                    requestedPercent = if (result.usePercent) result.percent else null,
                    loopGivesInsulin = loopGivesInsulin,
                    basal = basalForPercent
                )
            }

            // The SMB that the pump gave for this run, by the rule of the "insulin now" field, so the two show
            // the same SMB. Without one, the SMB that the loop asked for: it can still be on its way to the pump.
            // No SMB while the loop does not give insulin by itself, as in insulin now.
            val givenSmb = lastRunTimestamp?.takeIf { it > 0 }?.let { runAt ->
                persistenceLayer.getNewestBolusOfType(BS.Type.SMB)?.takeIf { it.wasGivenForRun(runAt) }
            }

            OapsResultInfo(
                changeRequested = result.isChangeRequested() && !isLetTempRun,
                isLetTempRun = isLetTempRun,
                rate = displayRate,
                ratePercent = displayPercent,
                duration = displayDuration,
                reason = result.reason,
                smbAmount = if (loopGivesInsulin) givenSmb?.amount ?: result.smb else null
            )
        }

        return LoopStatusData(
            timestamp = System.currentTimeMillis(),
            loopMode = loopMode,
            apsName = if (runningModeRecord.mode.isLoopRunning())
                (usedAPS as? PluginBase)?.name else null,
            lastRun = lastRunTimestamp,
            lastEnact = lastEnactTimestamp,
            tempTarget = tempTargetInfo,
            autosensTarget = autosensTarget,
            defaultRange = defaultRange,
            oapsResult = oapsResultInfo,
            modeEndTime = modeEndTime,
            activeScene = activeSceneInfo(),
            profile = profileInfo(dateUtil.now(), sceneRecords),
            modeFromScene = runningModeRecord.id == sceneRecords?.rmId,
            sensitivity = sensitivityOverview.build().lines
        )
    }

    private suspend fun handleTddStatus() {
        val activePump = activePlugin.activePump
        val dummies: MutableList<TDD> = LinkedList()
        val historyList = getTDDList(dummies)
        if (isOldData(historyList)) {
            val busy = activePump.isBusy()
            val message = rh.gs(
                InterfacesStrings.values_with_comma,
                rh.gs(CoreUiStrings.tdd_old_data),
                if (busy) rh.gs(CoreUiStrings.pump_busy) else rh.gs(SyncStrings.pump_fetching_data)
            )
            sendToWear(EventData.ConfirmAction(rh.gs(CoreUiStrings.tdd_short), message, returnCommand = null))
            if (!busy) {
                commandQueue.loadTDDs()
                val dummies1: MutableList<TDD> = LinkedList()
                val historyList1 = getTDDList(dummies1)
                val reloadMessage =
                    if (isOldData(historyList1))
                        rh.gs(SyncStrings.pump_old_data) + "\n" + generateTDDMessage(historyList1, dummies1)
                    else
                        generateTDDMessage(historyList1, dummies1)
                sendToWear(EventData.ConfirmAction(rh.gs(CoreUiStrings.tdd_short), reloadMessage, returnCommand = null))
            }
        } else {
            sendToWear(EventData.ConfirmAction(rh.gs(CoreUiStrings.tdd_short), generateTDDMessage(historyList, dummies), returnCommand = null))
        }
    }

    private fun rejectIfAapsClient(): Boolean {
        if (config.AAPSCLIENT) {
            sendError(rh.gs(SyncStrings.wear_remote_insulin_not_allowed_in_client))
            return true
        }
        return false
    }

    /**
     * A patch pump fills and primes in its own activation wizard. Say so before the watch asks to confirm
     * a prime; `deliverFillBolus` refuses it anyway.
     */
    private fun rejectIfPrimeNotAvailable(): Boolean {
        if (!activePlugin.activePump.pumpDescription.isRefillingCapable) {
            sendError(rh.gs(CoreUiStrings.prime_not_available))
            return true
        }
        return false
    }

    /**
     * The phone cannot act on this yet, and the watch is told so instead of being left waiting.
     *
     * [app.aaps.core.interfaces.configuration.Config.appInitialized] is false in two situations, and the
     * watch cannot tell them apart or do anything about either: start up has not finished, or a settings
     * import is rebuilding plugin state. In both, reading the active plugin would hit `PluginStore`'s
     * deliberate "No pump selected" assertion.
     *
     * Every handler guarded by this is something the user just did on the watch - cancel a bolus, accept
     * a change request, fill. A bare `return` there leaves the watch showing a spinner that never
     * resolves, so the action looks accepted when nothing happened. Saying "try again" is the whole
     * difference.
     *
     * The three gates on the DATA path (`resendData` and the two display builders) deliberately do NOT
     * use this: nothing asked for them, so there is nobody to answer, and they retry on the next state
     * change by themselves.
     */
    // internal, not private, so the test can drive it directly - the same reason the handlers are.
    // Driving it through rxBus instead would re-enter the bus while the incoming event is still being
    // collected, and the reply is then not seen by a test collector.
    internal fun rejectIfNotReady(): Boolean {
        if (!config.appInitialized) {
            aapsLogger.debug(LTag.WEAR, "Refusing a watch action: app not initialized or reconfiguring")
            sendError(rh.gs(SyncStrings.wear_phone_not_ready))
            return true
        }
        return false
    }

    /**
     * The phone's "Wear control" switch is the user's word that the watch may change therapy. The watch
     * hides its control screens when the switch is off, but the watch is the device the switch is meant
     * to restrain (a child's watch, a borrowed one, a stale build), so the phone must not rely on the
     * watch UI to enforce it. Every command that changes therapy is refused here with an error reply,
     * so the watch does not show a spinner that never resolves.
     *
     * Read-only requests (status, TDD, resend, health data, watchfaces) are not gated: the watch still
     * displays data with control off. `CancelBolus` is not gated either - stopping a running bolus is a
     * safety action, not control.
     */
    internal fun rejectIfWearControlOff(): Boolean {
        if (!preferences.get(BooleanKey.WearControl)) {
            aapsLogger.debug(LTag.WEAR, "Refusing a watch action: Wear control is off")
            sendError(rh.gs(SyncStrings.wear_control_disabled))
            return true
        }
        return false
    }

    // internal + suspend so DataHandlerMobileWearBolusTest can drive it; routes through the shared recompute path.
    internal suspend fun handleWizardPreCheck(command: EventData.ActionWizardPreCheck) {
        // Role-transparent recompute: MASTER recomputes + caps + parks + authors lines locally; CLIENT relays a
        // WizardPrepare(inputs) to the master (gated on masterReachable). The watch renders the master's lines in
        // AcceptActivity (no bespoke breakdown — same as the phone confirm). The recompute trusts inputs.bg, so the
        // caller supplies the current BG (the master's own on a master; the follower's NS-synced BG on a client, as
        // the manual-wizard dialog does) and null-checks it; profile/pump/COB/constraints/zero-net live in prepareWizard.
        val bgReading = iobCobCalculator.ads.actualBg() ?: run {
            sendError(rh.gs(CoreUiStrings.wizard_no_actual_bg))
            return
        }
        val inputs = MasterActionExecutor.WizardInputs(
            bg = bgReading.valueToUnits(profileFunction.getUnits()),
            // The meal type splits the grams like the phone wizard does: part now, part as eCarbs.
            carbs = command.carbsType.carbsNow(command.carbs),
            percentage = command.percentage,
            directCorrection = 0.0,
            carbTime = command.carbTime,
            useBg = preferences.get(BooleanKey.WearWizardBg),
            useCob = preferences.get(BooleanKey.WearWizardCob),
            useIob = preferences.get(BooleanKey.WearWizardIob),
            useTt = preferences.get(BooleanKey.WearWizardTt),
            useTrend = preferences.get(BooleanKey.WearWizardTrend),
            alarm = command.alarm && command.carbTime > 0,
            notes = "",
            eCarbsGrams = command.carbsType.eCarbs(command.carbs),
            // The eCarbs start relative to the meal, as on the phone
            eCarbsDelayMinutes = command.carbsType.eCarbsDelayMinutes + command.carbTime,
            eCarbsDurationHours = command.carbsType.eCarbsDurationHours,
            source = Sources.Wear
        )
        contacting()
        shipPrepared(
            wizardExecutor.prepare(WizardExecutor.WizardSource.Manual(inputs), rh.gs(CoreUiStrings.boluswizard)),
            rh.gs(CoreUiStrings.boluswizard)
        ) { EventData.ActionWizardConfirmed(it) }
    }

    private suspend fun handleUserActionPreCheck(command: EventData.ActionUserActionPreCheck) {
        val pump = activePlugin.activePump
        val profile = profileFunction.getProfile()
        if (loop.runningMode().isLoopRunning() && pump.isInitialized() && profile != null) {
            // Stable UUID lookup. findEventById finds any event regardless of userAction flag;
            // we re-check isEnabled/canRun below as the gating policy.
            automation.findEventById(command.id)?.takeIf { it.userAction }?.let { event ->
                if (event.isEnabled && event.canRun()) {
                    sendToWear(
                        EventData.ConfirmAction(
                            rh.gs(CoreUiStrings.confirm).uppercase(), command.title,
                            returnCommand = EventData.ActionUserActionConfirmed(command.id, command.title)
                        )
                    )
                } else {
                    sendError(rh.gs(SyncStrings.user_action_not_available, command.title))
                }
            } ?: apply {
                sendError(rh.gs(SyncStrings.user_action_not_available, command.title))
            }
        } else {
            sendError(rh.gs(CoreUiStrings.wizard_pump_not_available))
        }
    }

    internal suspend fun handleUserActionConfirmed(command: EventData.ActionUserActionConfirmed) {
        val pump = activePlugin.activePump
        val profile = profileFunction.getProfile()
        if (loop.runningMode().isLoopRunning() && pump.isInitialized() && profile != null) {
            // Symmetric with handleUserActionPreCheck: surface sendError on every failure path so a
            // race between PreCheck and Confirmed (event deleted, userAction flag cleared, canRun
            // flipped) doesn't silently drop the user's tap — the watch UI would otherwise dismiss
            // the dialog as if the action ran.
            val event = automation.findEventById(command.id)?.takeIf { it.userAction }
            val ok = event != null && event.isEnabled && event.canRun() &&
                // canRun() is suspend and can yield; re-verify the same event instance is still in
                // the cache afterward so a concurrent autoRemove / user delete / NS-synced removal
                // during the suspension doesn't let us run an orphan that no longer exists in the
                // plugin's list.
                automation.findEventById(command.id) === event
            if (ok) {
                automation.processEvent(event)
            } else {
                sendError(rh.gs(SyncStrings.user_action_not_available, command.title))
            }
        } else {
            sendError(rh.gs(CoreUiStrings.wizard_pump_not_available))
        }
    }

    private suspend fun handleScenePreCheck(command: EventData.ActionScenePreCheck) {
        val label = rh.gs(CoreUiStrings.scenes)
        contacting()
        shipPrepared(sceneActions.prepareStart(command.id), label) { bolusId ->
            EventData.ActionSceneConfirmed(command.id, command.title, bolusId)
        }
    }

    private suspend fun handleSceneConfirmed(command: EventData.ActionSceneConfirmed) {
        if (command.bolusId != null) {
            onCommitResult(sceneActions.commitStart(command.bolusId!!))
        } else {
            // Fallback for watch builds that pre-date the SceneActions flow (no bolusId).
            when (val result = scenes.runScene(command.id)) {
                is SceneAutomationResult.Success        -> Unit
                is SceneAutomationResult.SceneNotFound,
                is SceneAutomationResult.SceneDisabled  -> sendError(rh.gs(SyncStrings.scene_not_available, command.title))
                is SceneAutomationResult.Failed         -> sendError(result.message ?: rh.gs(SyncStrings.scene_not_available, command.title))
                is SceneAutomationResult.ChainCompleted -> Unit
            }
        }
    }

    /**
     * A change of the running scene from the watch, or with no scene running the start of the Ongoing scene. The
     * master checks it and writes the confirmation, as for a change from the scenes sheet of the phone.
     */
    // internal (not private) so DataHandlerMobileSceneTest can drive it without RxBus scaffolding.
    internal suspend fun handleSceneChangePreCheck(command: EventData.ActionSceneChangePreCheck) {
        val change = SceneChange(endsAt = command.endsAt, profilePercentage = command.profilePercentage, targetMgdl = command.targetMgdl, smb = command.smb)
        contacting()
        shipPrepared(sceneActions.prepareChange(change), rh.gs(CoreUiStrings.scenes)) { id -> EventData.ActionSceneChangeConfirmed(id) }
    }

    // internal (not private) so DataHandlerMobileSceneTest can drive it without RxBus scaffolding.
    internal suspend fun handleSceneChangeConfirmed(command: EventData.ActionSceneChangeConfirmed) {
        val progress = sceneActions.commitChange(command.id)
        onCommitResult(progress)
        // A change starts no scene and ends none, so the push that follows `scenes.activeFlow` does not come for it.
        // The watch gets the new values here.
        if (progress is ActionProgress.Applied) sendActiveSceneState(scenes.hasSceneToStop())
    }

    // internal (not private) so DataHandlerMobileSceneTest can drive it without RxBus scaffolding.
    internal suspend fun handleSceneStopPreCheck(command: EventData.ActionSceneStopPreCheck) {
        // Build confirm locally — no master round-trip needed before showing "End active scene".
        // The watch waits for RemoteDelivered (deferConfirm) while the stop relays to master.
        // Wider than "a scene is running": ending an expired-but-undismissed scene from the watch is a
        // valid stop (stopActiveScene dismisses it), and it is the only remote way to clear that banner.
        if (!scenes.hasSceneToStop()) return sendError(rh.gs(CoreUiStrings.scene_ended))
        val state = activeSceneSync.getActiveState()
        val chainTarget = state?.let { chainTargetOf(it) }
        // Skip was offered for a follow-up that can have been disabled or deleted since the tile
        // was drawn; with nothing to skip to, this is a plain End and the confirm says so
        val triggerChain = command.triggerChain && chainTarget != null
        val lines = buildList {
            // Both confirms open the same way, "End active scene" over the scene's name, then say what
            // differs: Skip names the scene that starts, End says which follow-up will not start -
            // the phone's own dialog offers the two side by side, the watch has one button per choice
            add(EventData.ConfirmActionLine(ConfirmationRole.NORMAL.name, rh.gs(CoreUiStrings.scene_end_active)))
            state?.let { add(EventData.ConfirmActionLine(ConfirmationRole.SCENE.name, it.scene.name)) }
            if (triggerChain) {
                add(EventData.ConfirmActionLine(ConfirmationRole.NORMAL.name, rh.gs(CoreUiStrings.scene_skip_to_label)))
                add(EventData.ConfirmActionLine(ConfirmationRole.SCENE.name, chainTarget.name))
            } else {
                chainTarget?.let { add(EventData.ConfirmActionLine(ConfirmationRole.INFO.name, rh.gs(CoreUiStrings.scene_end_follow_up_not_started, it.name))) }
            }
        }
        sendToWear(
            EventData.ConfirmAction(
                title = rh.gs(CoreUiStrings.scenes),
                message = "",
                returnCommand = EventData.ActionSceneStopConfirmed(triggerChain = triggerChain),
                lines = lines,
                deferConfirm = true
            )
        )
    }

    /**
     * The follow-up the active scene would start, resolved the way the phone's own End dialog does
     * it: the master checks that the target can run right now, a client only that it exists and
     * is enabled, since the master re-validates on commit. Null once the scene has expired: the
     * master's expiry already dealt with the follow-up, so there is nothing left to skip to.
     */
    private suspend fun chainTargetOf(state: ActiveSceneState): Scene? = when {
        state.lifecycle != SceneLifecycle.ACTIVE -> null
        config.AAPSCLIENT                       -> sceneChainResolver.resolveCatalogChainTarget(state.scene)
        else                                    -> sceneChainResolver.resolveRunnableChainTarget(state.scene)
    }

    // internal (not private) so DataHandlerMobileWearBolusTest can drive it without RxBus scaffolding.
    internal suspend fun handleQuickWizardPreCheck(command: EventData.ActionQuickWizardPreCheck) {
        // Branch on the entry mode exactly like the phone (MainViewModel.executeQuickWizard): a fixed INSULIN/CARBS
        // button goes through the generic BatchExecutor (no wizard recompute — that would deliver insulin for a
        // carbs-only button), while a WIZARD button recomputes the dose. All three stay role-transparent (MASTER →
        // local; CLIENT → signed round-trip) and the master is the single capping + confirmation authority.
        // A null entry (guid gone) falls through to the wizard path, which ships a proper "not available" error.
        val entry = quickWizard.get(command.guid)
        when (entry?.mode()) {
            QuickWizardMode.INSULIN -> sendBatchPreCheck(
                BatchAction.Bolus(
                    insulin = entry.insulin(), carbs = 0, carbsTimeOffsetMinutes = 0, carbsDurationHours = 0,
                    recordOnly = false, notes = entry.buttonText(), timestamp = 0L, iCfg = null,
                    quickWizardGuid = command.guid // the MASTER marks the entry used on commit (SOT) — no local pref write
                ),
                label = rh.gs(InterfacesStrings.bolus)
            ) { bolusId -> EventData.ActionBolusConfirmed(bolusId) }

            QuickWizardMode.CARBS   -> {
                val hasEcarbs = entry.useEcarbs() == QuickWizardEntry.ALWAYS
                sendBatchPreCheck(
                    BatchAction.Bolus(
                        insulin = 0.0, carbs = entry.carbs(), carbsTimeOffsetMinutes = 0, carbsDurationHours = 0,
                        recordOnly = false, notes = entry.buttonText(), timestamp = 0L, iCfg = null,
                        eCarbsGrams = if (hasEcarbs) entry.carbs2() else 0,
                        eCarbsDelayMinutes = if (hasEcarbs) entry.time() else 0,
                        eCarbsDurationHours = if (hasEcarbs) entry.duration() else 0,
                        quickWizardGuid = command.guid // the MASTER marks the entry used on commit (SOT) — no local pref write
                    ),
                    label = rh.gs(InterfacesStrings.carbs)
                ) { bolusId -> EventData.ActionBolusConfirmed(bolusId) }
            }

            else                    -> {
                // Role-transparent recompute: MASTER computes + caps + parks + authors lines locally; CLIENT relays a
                // BolusPrepare(guid) to the master (gated on masterReachable). The watch renders the master's EXACT lines.
                contacting()
                shipPrepared(
                    wizardExecutor.prepare(WizardExecutor.WizardSource.QuickWizard(command.guid), rh.gs(CoreUiStrings.boluswizard)),
                    rh.gs(CoreUiStrings.boluswizard)
                ) { EventData.ActionWizardConfirmed(it) }
            }
        }
    }

    // internal (not private) so DataHandlerMobileWearBolusTest can drive it without RxBus scaffolding.
    internal suspend fun handleBolusPreCheck(command: EventData.ActionBolusPreCheck) {
        // Role-transparent: MASTER caps + parks + authors lines locally; CLIENT relays a BatchPrepare to the master
        // (gated on masterReachable). The watch renders the master's lines and echoes back only the bolusId on confirm
        // (consume-once) — no locally-capped amount travels back. The gate is now masterReachable (inside BatchExecutor),
        // not a blanket client refusal. NOTE: a carbs-only watch *bolus* on an offline client is blocked here — offline
        // carb entry goes through eCarbs (handleECarbsPreCheck), which stays local + NS-syncs.
        contacting()
        shipPrepared(
            batchExecutor.prepare(
                listOf(
                    BatchAction.Bolus(
                        insulin = command.insulin, carbs = command.carbs, carbsTimeOffsetMinutes = 0, carbsDurationHours = 0,
                        recordOnly = false, notes = "", timestamp = 0L, iCfg = null
                    )
                ),
                Sources.Wear, rh.gs(CoreUiStrings.overview_treatment_label)
            ),
            rh.gs(CoreUiStrings.overview_treatment_label)
        ) { EventData.ActionBolusConfirmed(it) }
    }

    internal suspend fun handleECarbsPreCheck(command: EventData.ActionECarbsPreCheck) {
        sendBatchPreCheck(
            BatchAction.Bolus(
                insulin = 0.0, carbs = command.carbs, carbsTimeOffsetMinutes = command.carbsTimeShift, carbsDurationHours = command.duration,
                recordOnly = false, notes = "", timestamp = 0L, iCfg = null
            )
        ) { EventData.ActionECarbsConfirmed(it) }
    }

    /**
     * Shared wear eCarbs precheck: cap + park + author the confirmation on the MASTER via the role-transparent
     * [BatchExecutor] (MASTER → local prepareBatch; CLIENT → signed BatchPrepare so the master records them), then push
     * the master-authored [lines][EventData.ConfirmAction.lines] to the watch with the parked bolusId. The wear ✓
     * commits by id (consume-once). (Was a local-only `masterActionExecutor.prepareBatch`; now everything runs on the master.)
     */
    private suspend fun sendBatchPreCheck(
        bolus: BatchAction.Bolus,
        label: String = rh.gs(CoreUiStrings.overview_treatment_label),
        returnCommand: (bolusId: Long) -> EventData
    ) {
        contacting()
        shipPrepared(batchExecutor.prepare(listOf(bolus), Sources.Wear, label), label, returnCommand)
    }

    /** Show the watch's transient "Contacting master…" spinner while a CLIENT→master round-trip is in flight (no-op on a master). */
    private fun contacting() {
        if (config.AAPSCLIENT) sendToWear(EventData.ContactingMaster)
    }

    /**
     * Relay a role-transparent PREPARE ([BatchExecutor]/[WizardExecutor]) result to the watch: a [ActionProgress.Prepared]
     * becomes the master-authored confirmation lines screen (carrying only the parked [returnCommand] bolusId); any
     * failure becomes a [sendError]. [title] is the watch's curved header. The confirm is marked
     * [EventData.ConfirmAction.deferConfirm] so the watch waits for the real commit terminal (no false "sent").
     * This is the same on a master and on a CLIENT: the message of the watch can get lost on its way to the phone
     * too, and then the watch must not show a success.
     */
    private fun shipPrepared(progress: ActionProgress, title: String, returnCommand: (bolusId: Long) -> EventData) {
        when (progress) {
            is ActionProgress.Prepared -> sendToWear(
                EventData.ConfirmAction(
                    title, message = "",
                    returnCommand = returnCommand(progress.id),
                    lines = progress.lines.map { EventData.ConfirmActionLine(it.role.name, it.text) },
                    deferConfirm = true,
                    wizardDetail = progress.wizardDetail,
                )
            )

            else                       -> sendError(relayReason(progress))
        }
    }

    /**
     * Map a role-transparent COMMIT result: [ActionProgress.Applied] runs [onApplied] and tells the watch to show
     * its (deferred) success animation via [EventData.RemoteDelivered]; any failure → [sendError].
     *
     * On a master, Applied means that the phone took the command. A bolus is given after that: a pump failure comes
     * later as the delivery alarm, not through this answer.
     */
    private fun onCommitResult(progress: ActionProgress, onApplied: () -> Unit = {}) {
        when (progress) {
            is ActionProgress.Applied -> {
                onApplied()
                sendToWear(EventData.RemoteDelivered)
            }

            else                      -> sendError(relayReason(progress))
        }
    }

    /**
     * Localized failure text for a relayed prepare/commit. [Unconfirmed][ActionProgress.Unconfirmed] (commit timed out —
     * the dose state is UNKNOWN) gets a distinct, do-not-re-bolus message, NOT the same wording as a definite rejection.
     */
    private fun relayReason(progress: ActionProgress): String = when (progress) {
        is ActionProgress.Unconfirmed -> rh.gs(CoreUiStrings.clientcontrol_unconfirmed_wear)
        is ActionProgress.Rejected    -> progress.detail ?: rh.gs(progress.reason.failText())
        else                          -> rh.gs(CoreUiStrings.error)
    }

    private suspend fun handleFillPresetPreCheck(command: EventData.ActionFillPresetPreCheck) {
        if (rejectIfAapsClient()) return
        if (rejectIfPrimeNotAvailable()) return
        runningModeGuard.rejectionMessage(PumpCommandGate.CommandKind.PRIME)?.let {
            sendError(it)
            return
        }
        val amount: Double = when (command.button) {
            1    -> preferences.get(DoubleKey.ActionsFillButton1)
            2    -> preferences.get(DoubleKey.ActionsFillButton2)
            3    -> preferences.get(DoubleKey.ActionsFillButton3)
            else -> return
        }
        // A prime is in pump units.
        val insulinAfterConstraints = constraintChecker.applyPrimingConstraints(PumpInsulin(amount)).cU
        var message = rh.gs(InterfacesStrings.confirmation_line, rh.gs(CoreUiStrings.prime_fill), rh.gs(InterfacesStrings.format_insulin_units, insulinAfterConstraints))
        if (insulinAfterConstraints - amount != 0.0) message += "\n" + rh.gs(CoreUiStrings.constraint_applied)
        sendToWear(
            EventData.ConfirmAction(
                rh.gs(CoreUiStrings.confirm).uppercase(), message,
                returnCommand = EventData.ActionFillConfirmed(insulinAfterConstraints)
            )
        )
    }

    private suspend fun handleFillPreCheck(command: EventData.ActionFillPreCheck) {
        if (rejectIfAapsClient()) return
        if (rejectIfPrimeNotAvailable()) return
        runningModeGuard.rejectionMessage(PumpCommandGate.CommandKind.PRIME)?.let {
            sendError(it)
            return
        }
        // A prime is in pump units.
        val insulinAfterConstraints = constraintChecker.applyPrimingConstraints(PumpInsulin(command.insulin)).cU
        var message = rh.gs(InterfacesStrings.confirmation_line, rh.gs(CoreUiStrings.prime_fill), rh.gs(InterfacesStrings.format_insulin_units, insulinAfterConstraints))
        if (insulinAfterConstraints - command.insulin != 0.0) message += "\n" + rh.gs(CoreUiStrings.constraint_applied)
        sendToWear(
            EventData.ConfirmAction(
                rh.gs(CoreUiStrings.confirm).uppercase(), message,
                returnCommand = EventData.ActionFillConfirmed(insulinAfterConstraints)
            )
        )
    }

    /** Until this time the profile picker of the watch counts as open, see [PROFILE_PICKER_OPEN_MS]. */
    @Volatile private var profilePickerOpenUntil = 0L

    /**
     * A profile switch changed in the database: the requested one, or the effective one, which is written when the
     * pump took a switch or a temporary switch ended. A profile picker that is open on the watch gets the new
     * data, so it does not show the profile from before the switch.
     *
     * The picker asks for its data when the wearer comes back to it, and that is some seconds before the pump has
     * the new profile. The requested switch counts too: an AAPSClient phone stores the effective switch a moment
     * before the requested one, which holds the end of a temporary switch.
     *
     * Only a watch with the profile picker gets this message, see [handleProfileSwitchSendInitialData]. A watch
     * from before the picker would open the profile switch dialog for it.
     */
    suspend fun onProfileSwitchChanged() {
        if (dateUtil.now() < profilePickerOpenUntil) sendProfileSwitchData(EventData.ActionProfileSwitchSendInitialData.Use.REFRESH)
    }

    // internal so DataHandlerMobileWearBolusTest can drive it
    internal suspend fun handleProfileSwitchSendInitialData(use: EventData.ActionProfileSwitchSendInitialData.Use) {
        // The picker is open from now on: a menu opened it, or it asks for its data again. Not for OPEN: that is
        // also what a watch from before the picker sends. A picker that a tile opened asks with REFRESH when it
        // is new.
        if (use != EventData.ActionProfileSwitchSendInitialData.Use.OPEN) profilePickerOpenUntil = dateUtil.now() + PROFILE_PICKER_OPEN_MS
        sendProfileSwitchData(use)
    }

    /**
     * True while the pump does not have the requested profile switch yet: the effective switch is then the one from
     * before the request. [profileInfo] uses the same rule.
     *
     * Read from the database, not with `ProfileFunction.isProfileChangePending`. That one reads the profile cache,
     * and the cache is cleared by another collector of the same database change as [onProfileSwitchChanged], with
     * no order between the two. It could say "pending" for the switch that the pump took a moment ago.
     */
    private suspend fun profileSwitchWaitsForPump(now: Long): Boolean {
        val inForce = persistenceLayer.getEffectiveProfileSwitchActiveAt(now) ?: return false
        val requested = persistenceLayer.getProfileSwitchActiveAt(now) ?: return false
        return inForce.timestamp < requested.timestamp
    }

    private suspend fun sendProfileSwitchData(use: EventData.ActionProfileSwitchSendInitialData.Use) {
        // No new data for the open picker while a switch is on its way to the pump. What the picker shows is right
        // until the pump has the switch, and the new data goes out then (see onProfileSwitchChanged). Data from
        // these seconds is the profile from before the switch without its end: the wearer saw that for a moment and
        // took it for a switch with no end.
        if (use == EventData.ActionProfileSwitchSendInitialData.Use.REFRESH && profileSwitchWaitsForPump(dateUtil.now())) return
        val activeProfileSwitch = persistenceLayer.getEffectiveProfileSwitchActiveAt(dateUtil.now())
        if (activeProfileSwitch != null) { // read CPP values
            // The duration is the requested switch's: the EPS has none
            val duration = persistenceLayer.getProfileSwitchActiveAt(dateUtil.now())?.duration ?: 0L
            sendToWear(
                EventData.ActionProfileSwitchOpenActivity(
                    timeShift = T.msecs(activeProfileSwitch.originalTimeshift).hours().toInt(),
                    percentage = activeProfileSwitch.originalPercentage,
                    duration = duration.toInt(),
                    // For the profile picker of the watch. The watch sends back the name that the wearer picked,
                    // and the master finds the profile by that name, so a list that is old by then does no harm.
                    profiles = profileRepository.profile.value?.getProfileList()?.map { it.toString() } ?: emptyList(),
                    // The same data as the profile card of Loop Status, so the header of the picker shows the same
                    profile = profileInfo(dateUtil.now(), activeSceneSync.getActiveState()?.scopedRecords),
                    // Back to the watch: it says what the watch does with this answer
                    use = use
                )
            )
        } else if (use != EventData.ActionProfileSwitchSendInitialData.Use.REFRESH) {
            // The picker that is open asked by itself, so the wearer gets no error for it
            sendError(rh.gs(SyncStrings.no_active_profile))
        }
    }

    // internal + suspend so DataHandlerMobileWearBolusTest can drive it; routes through the role-transparent relay.
    internal suspend fun handleProfileSwitchPreCheck(command: EventData.ActionProfileSwitchPreCheck) {
        // Validate (active profile + CPP ranges) + park + author the confirmation on the MASTER via BatchExecutor
        // (MASTER → local; CLIENT → signed BatchPrepare so the master applies the switch, not the follower locally).
        // The wear ✓ then commits by bolusId → the shared applyProfileSwitch on the master.
        val label = rh.gs(CoreUiStrings.careportal_profileswitch)
        contacting()
        shipPrepared(
            // With a name the master switches to that profile of its store, and refuses a name it does not have.
            // Without one it changes its last switch that has no end, as for a watch without the profile picker.
            batchExecutor.prepare(listOf(BatchAction.ProfileSwitch(command.percentage, command.timeShift, command.duration, profileName = command.profileName)), Sources.Wear, label),
            label
        ) { EventData.ActionProfileSwitchConfirmed(it) }
    }

    private fun formatGlucose(value: Double, isMgdl: Boolean): String {
        return if (isMgdl)
            String.format(Locale.getDefault(), "%.0f mg/dL", value)
        else
            String.format(Locale.getDefault(), "%.1f mmol/L", value)
    }

    // internal + suspend so DataHandlerMobileWearBolusTest can drive it; routes through the shared prepare/confirm.
    internal suspend fun handleTempTargetPreCheck(action: EventData.ActionTempTargetPreCheck) {
        val presetIsMGDL = profileFunction.getUnits() == GlucoseUnit.MGDL

        // Park + author the confirmation on the MASTER via BatchExecutor (MASTER → local applyTempTarget;
        // CLIENT → signed BatchPrepare so the master applies it, not the follower locally). Wear ✓ commits by id.
        suspend fun sendTt(tt: BatchAction.TempTarget) {
            val label = rh.gs(CoreUiStrings.temporary_target)
            contacting()
            shipPrepared(batchExecutor.prepare(listOf(tt), Sources.Wear, label), label) { EventData.ActionTempTargetConfirmed(it) }
        }

        suspend fun sendPreset(reason: TT.Reason) {
            val mgdl = preferences.ttTargetMgdl(reason)
            sendTt(BatchAction.TempTarget(reason.text, mgdl, mgdl, preferences.ttDurationMinutes(reason), 0))
        }

        when (action.command) {
            EventData.ActionTempTargetPreCheck.TempTargetCommand.PRESET_ACTIVITY -> sendPreset(TT.Reason.ACTIVITY)
            EventData.ActionTempTargetPreCheck.TempTargetCommand.PRESET_HYPO     -> sendPreset(TT.Reason.HYPOGLYCEMIA)
            EventData.ActionTempTargetPreCheck.TempTargetCommand.PRESET_EATING   -> sendPreset(TT.Reason.EATING_SOON)
            EventData.ActionTempTargetPreCheck.TempTargetCommand.CANCEL          -> sendTt(BatchAction.TempTarget(TT.Reason.WEAR.text, 0.0, 0.0, 0, 0))

            // A preset of the list the watch got from this phone (sendTempTargetPresets). The values are read
            // again here, so a preset that was changed after the watch got the list starts with its new values.
            EventData.ActionTempTargetPreCheck.TempTargetCommand.PRESET_ID       -> {
                val preset = preferences.ttPresets().firstOrNull { it.id == action.presetId }
                if (preset == null) {
                    sendError(rh.gs(SyncStrings.wear_action_tempt_preset_error))
                    return
                }
                sendTt(BatchAction.TempTarget(preset.reason.text, preset.targetValue, preset.targetValue, T.msecs(preset.duration).mins().toInt(), 0))
            }

            EventData.ActionTempTargetPreCheck.TempTargetCommand.MANUAL          -> {
                if (profileFunction.getUnits() == GlucoseUnit.MGDL != action.isMgdl) {
                    sendError(rh.gs(SyncStrings.wear_action_tempt_unit_error))
                    return
                }
                if (action.duration == 0) {
                    sendTt(BatchAction.TempTarget(TT.Reason.WEAR.text, 0.0, 0.0, 0, 0))
                    return
                }
                val lowMgdl = if (action.isMgdl) action.low else action.low * Constants.MMOLL_TO_MGDL
                val highMgdl = if (action.isMgdl) action.high else action.high * Constants.MMOLL_TO_MGDL
                if (lowMgdl !in HardLimits.LIMIT_TEMP_MIN_BG) {
                    sendError(rh.gs(SyncStrings.wear_action_tempt_min_bg_error))
                    return
                }
                if (highMgdl !in HardLimits.LIMIT_TEMP_MAX_BG) {
                    sendError(rh.gs(SyncStrings.wear_action_tempt_max_bg_error))
                    return
                }
                if (lowMgdl > highMgdl) {
                    sendError(rh.gs(SyncStrings.wear_action_tempt_range_error, formatGlucose(action.low, presetIsMGDL), formatGlucose(action.high, presetIsMGDL)))
                    return
                }
                sendTt(BatchAction.TempTarget(TT.Reason.WEAR.text, lowMgdl, highMgdl, action.duration, 0))
            }
        }
    }

    // To make sure WearOS-sent running mode change is constrained
    private var lastAuthorizedRunningModeChangeTS: Long? = null
    private var lastRunningModes: List<AvailableRunningMode>? = null

    // internal so DataHandlerMobileWearBolusTest can negotiate the available modes (populating the nonce + tile list).
    internal suspend fun handleAvailableRunningModes() {
        if (!profileFunction.isProfileValid("WearDataHandler_LoopChangeState")) return

        val pumpDescription = activePlugin.activePump.pumpDescription
        val disconnectDurs = arrayListOf<Int>().apply {
            if (pumpDescription.tempDurationStep15mAllowed) add(15)
            if (pumpDescription.tempDurationStep30mAllowed) add(30)
            for (i in listOf(1, 2, 3)) add(i * 60)
        }

        suspend fun mapMode(mode: RM.Mode): AvailableRunningMode? =
            when (mode) {
                RM.Mode.CLOSED_LOOP       -> AvailableRunningMode(AvailableRunningMode.RunningMode.LOOP_CLOSED)
                RM.Mode.CLOSED_LOOP_LGS   -> AvailableRunningMode(AvailableRunningMode.RunningMode.LOOP_LGS)
                RM.Mode.OPEN_LOOP         -> AvailableRunningMode(AvailableRunningMode.RunningMode.LOOP_OPEN)
                RM.Mode.DISABLED_LOOP     -> AvailableRunningMode(AvailableRunningMode.RunningMode.LOOP_DISABLE)
                RM.Mode.SUPER_BOLUS       -> null
                RM.Mode.DISCONNECTED_PUMP -> AvailableRunningMode(AvailableRunningMode.RunningMode.PUMP_DISCONNECT, disconnectDurs)
                RM.Mode.SUSPENDED_BY_PUMP -> null
                RM.Mode.SUSPENDED_BY_USER -> AvailableRunningMode(AvailableRunningMode.RunningMode.LOOP_USER_SUSPEND, listOf(1, 2, 3, 10).map { it * 60 })
                RM.Mode.SUSPENDED_BY_DST  -> null
                RM.Mode.RESUME            -> if (loop.runningMode() == RM.Mode.DISCONNECTED_PUMP)
                    AvailableRunningMode(AvailableRunningMode.RunningMode.PUMP_RECONNECT)
                else
                    AvailableRunningMode(AvailableRunningMode.RunningMode.LOOP_RESUME)
            }

        // Send the FULL list. The 4-slot tile drops LOOP_DISABLE on the watch side
        // (RunningModeSource); the running-mode picker shows every entry.
        val states = loop.allowedNextModes().mapNotNull { mapMode(it) }
        // Only rotate the timestamp when available modes actually change.
        // Keeping the old TS when modes are identical lets in-flight tile taps (e.g. from a
        // just-woken watch) succeed without a "Please try again" race against onTileEnterEvent.
        if (states != lastRunningModes || lastAuthorizedRunningModeChangeTS == null) {
            lastAuthorizedRunningModeChangeTS = System.currentTimeMillis()
            lastRunningModes = states
        }
        sendToWear(
            EventData.RunningModeList(lastAuthorizedRunningModeChangeTS!!, states)
        )
    }

    /** Domain [RM.Mode] → wear wire mode used by the loop status screen and the running-mode complication. */
    private fun RM.Mode.toLoopMode(): LoopStatusData.LoopMode = when (this) {
        RM.Mode.CLOSED_LOOP       -> LoopStatusData.LoopMode.CLOSED
        RM.Mode.OPEN_LOOP         -> LoopStatusData.LoopMode.OPEN
        RM.Mode.CLOSED_LOOP_LGS   -> LoopStatusData.LoopMode.LGS
        RM.Mode.DISABLED_LOOP     -> LoopStatusData.LoopMode.DISABLED
        RM.Mode.SUSPENDED_BY_USER -> LoopStatusData.LoopMode.SUSPENDED
        RM.Mode.SUSPENDED_BY_PUMP -> LoopStatusData.LoopMode.PUMP_SUSPENDED
        RM.Mode.SUSPENDED_BY_DST  -> LoopStatusData.LoopMode.DST_SUSPENDED
        RM.Mode.DISCONNECTED_PUMP -> LoopStatusData.LoopMode.DISCONNECTED
        RM.Mode.SUPER_BOLUS       -> LoopStatusData.LoopMode.SUPERBOLUS
        else                      -> LoopStatusData.LoopMode.UNKNOWN
    }

    /** Wire (wear-tile) running mode → domain [RM.Mode]; null for the non-user-selectable states (gated out anyway). */
    private fun AvailableRunningMode.RunningMode.toRmMode(): RM.Mode? = when (this) {
        AvailableRunningMode.RunningMode.LOOP_CLOSED       -> RM.Mode.CLOSED_LOOP
        AvailableRunningMode.RunningMode.LOOP_LGS          -> RM.Mode.CLOSED_LOOP_LGS
        AvailableRunningMode.RunningMode.LOOP_OPEN         -> RM.Mode.OPEN_LOOP
        AvailableRunningMode.RunningMode.LOOP_DISABLE      -> RM.Mode.DISABLED_LOOP
        AvailableRunningMode.RunningMode.LOOP_RESUME,
        AvailableRunningMode.RunningMode.PUMP_RECONNECT    -> RM.Mode.RESUME

        AvailableRunningMode.RunningMode.LOOP_USER_SUSPEND -> RM.Mode.SUSPENDED_BY_USER
        AvailableRunningMode.RunningMode.PUMP_DISCONNECT   -> RM.Mode.DISCONNECTED_PUMP
        AvailableRunningMode.RunningMode.SUPERBOLUS,
        AvailableRunningMode.RunningMode.LOOP_UNKNOWN,
        AvailableRunningMode.RunningMode.LOOP_PUMP_SUSPEND -> null
    }

    // internal + suspend so DataHandlerMobileWearBolusTest can drive it; routes through the shared prepare/confirm.
    internal suspend fun handleRunningModeSelected(action: EventData.RunningModeSelected) {
        if (action.timeStamp != lastAuthorizedRunningModeChangeTS) return sendError(rh.gs(SyncStrings.wear_action_loop_state_unauthorized))
        val newState = lastRunningModes?.elementAtOrNull(action.index) ?: return sendError(rh.gs(SyncStrings.wear_action_loop_state_invalid))
        // The watch names the mode that the wearer picked. Another mode at this position means a choice from an
        // old list: the wearer must not get a confirmation for a mode that they did not pick.
        if (action.mode != null && action.mode != newState.state) return sendError(rh.gs(SyncStrings.wear_action_loop_state_unauthorized))
        val mode = newState.state.toRmMode() ?: return sendError(rh.gs(SyncStrings.wear_action_loop_state_invalid))
        // Park + author the confirmation on the MASTER via BatchExecutor (which re-validates the transition + caps the
        // duration). MASTER → local prepareBatch; CLIENT → signed BatchPrepare so the MASTER applies the mode change
        // (not the follower locally). The wear ✓ then commits by bolusId → the shared applyRunningMode on the master.
        val label = rh.gs(SyncStrings.wear_action_running_mode_title)
        contacting()
        shipPrepared(
            batchExecutor.prepare(listOf(BatchAction.RunningMode(mode, action.duration ?: 0)), Sources.Wear, label),
            label
        ) { EventData.RunningModeConfirmed(it) }
    }

    internal suspend fun handleRunningModeConfirmed(action: EventData.RunningModeConfirmed) {
        // Commit the parked mode change through the relay (MASTER → local applyRunningMode; CLIENT → master applies),
        // then refresh the wear tiles so the next negotiation reflects the new mode (and issues a fresh nonce).
        contacting() // CLIENT: show the spinner during the commit round-trip too (no-op on master).
        onCommitResult(batchExecutor.commit(action.bolusId, Sources.Wear, rh.gs(SyncStrings.wear_action_running_mode_title)))
        handleAvailableRunningModes()
    }

    private fun QuickWizardEntry.toWear(): EventData.QuickWizard.QuickWizardEntry =
        EventData.QuickWizard.QuickWizardEntry(
            guid = guid(),
            buttonText = buttonText(),
            carbs = carbs(),
            validFrom = validFrom(),
            validTo = validTo(),
            lastUsed = lastUsed(),
            mode = mode().value,
            insulin = insulin()
        )

    private fun sendQuickWizardListToWear() =
        sendToWear(EventData.QuickWizard(ArrayList(quickWizard.list().filter { e -> e.forDevice(QuickWizardEntry.DEVICE_WATCH) }.map { e -> e.toWear() })))

    suspend fun resendData(from: String) {
        aapsLogger.debug(LTag.WEAR, "Sending data to wear from $from")
        // Wear can request a resend before MainApp's init scope has populated pluginStore.plugins
        // (e.g. immediately after device reboot). Skip until the active pump is selectable —
        // the wear app will retry on its next state change.
        if (!config.appInitialized) {
            aapsLogger.debug(LTag.WEAR, "Skipping resendData — app not yet initialized")
            return
        }
        // SingleBg
        iobCobCalculator.ads.lastBg()?.let { sendToWear(getSingleBG(it)) }
        // Preferences
        sendToWear(
            EventData.Preferences(
                timeStamp = System.currentTimeMillis(),
                wearControl = preferences.get(BooleanKey.WearControl),
                unitsMgdl = profileFunction.getUnits() == GlucoseUnit.MGDL,
                bolusPercentage = preferences.get(IntKey.OverviewBolusPercentage),
                maxCarbs = preferences.get(IntKey.SafetyMaxCarbs),
                maxBolus = preferences.get(DoubleKey.SafetyMaxBolus),
                insulinButtonIncrement1 = preferences.get(DoubleKey.OverviewInsulinButtonIncrement1),
                insulinButtonIncrement2 = preferences.get(DoubleKey.OverviewInsulinButtonIncrement2),
                carbsButtonIncrement1 = preferences.get(IntKey.OverviewCarbsButtonIncrement1),
                carbsButtonIncrement2 = preferences.get(IntKey.OverviewCarbsButtonIncrement2),
                pushedWatchface = preferences.get(StringKey.WearPushedWatchface),
                alertOverrideDnd = preferences.get(BooleanKey.AlertOverrideDoNotDisturb)
            )
        )
        // QuickWizard
        sendQuickWizardListToWear()
        //UserAction
        sendUserActions()
        // Scenes
        sendScenes()
        // Same condition as the live push in WearPlugin (scenes.activeFlow) — the tile is fed by both,
        // so a resend must not disagree with the flow about whether the STOP button belongs there.
        sendActiveSceneState(scenes.hasSceneToStop())
        // Temp target presets
        sendTempTargetPresets()
        // GraphData
        buildGraphData()?.let { sendToWear(it) }
        // Treatments
        sendTreatments()
        // Status
        // Keep status last. Wear start refreshing after status received
        sendStatus(from)
        handleAvailableRunningModes()
    }

    /**
     * The BG history for the watch graph, or null before the bucketed table exists.
     *
     * The table holds 24 h plus the longest DIA, about 400 buckets; the watch draws at most
     * [WEAR_GRAPH_HOURS] of it. Sending all of it cost the watch a ~100 KB message, its parse, four
     * DataStore writes and a log line - every BG, all day.
     *
     * A point has only what the watch draws, see [buildGraphPoint].
     */
    // internal, not private, so the test can drive it without the rest of resendData.
    internal suspend fun buildGraphData(): EventData.GraphData? =
        iobCobCalculator.ads.getBucketedDataTableCopy()?.let { bucketedData ->
            val units = profileFunction.getUnits()
            val lowLine = profileUtil.convertToMgdl(preferences.get(UnitDoubleKey.OverviewLowMark), units)
            val highLine = profileUtil.convertToMgdl(preferences.get(UnitDoubleKey.OverviewHighMark), units)
            val graphStart = dateUtil.now() - T.hours(WEAR_GRAPH_HOURS).msecs()
            val recent = bucketedData.filter { it.timestamp >= graphStart }
            EventData.GraphData(ArrayList(recent.map { buildGraphPoint(it, lowLine, highLine) }))
        }

    /**
     * One point of the BG graph of the watch: the time, the value, its level and the two lines.
     *
     * The texts (BG, unit, arrow, deltas) and the two delta numbers stay at their defaults, and the JSON of the
     * message then does not have them. The watch reads them only from the single BG of [getSingleBG]. Before,
     * each of the 72 points had the texts of the newest reading, which was two thirds of the graph message.
     * The prediction points of `sendTreatments` have no texts either.
     */
    private fun buildGraphPoint(glucoseValue: InMemoryGlucoseValue, lowLine: Double, highLine: Double): EventData.SingleBg =
        EventData.SingleBg(
            dataset = 0,
            timeStamp = glucoseValue.timestamp,
            sgvLevel = sgvLevel(glucoseValue.recalculated, lowLine, highLine),
            sgv = glucoseValue.recalculated,
            high = highLine,
            low = lowLine
        )

    // The entries used to carry the send time. Nothing on the watch reads it, but the watch only
    // writes a list and refreshes its tile when the serialized list differs from the stored one - and
    // with a fresh time in every entry it always differed. The field stays, for older watches, at 0.
    private fun AutomationEvent.toWear(): EventData.UserAction.UserActionEntry =
        EventData.UserAction.UserActionEntry(timeStamp = 0L, id = id, title = title)

    suspend fun sendUserActions() {
        val filtered = mutableListOf<AutomationEvent>()
        // Automation executes on master only — clients show no user-action tiles (tapping one would
        // run nothing). Send an empty list so the watch clears any stale tiles.
        if (automation.executionEnabled)
            for (event in automation.events.value) {
                if (event.userAction && event.isEnabled && event.canRun()) filtered.add(event)
            }
        sendToWear(EventData.UserAction(ArrayList(filtered.map { it.toWear() })))
    }

    private fun Scene.toWear(): EventData.SceneList.SceneEntry =
        EventData.SceneList.SceneEntry(timeStamp = 0L, id = id, title = name)

    fun sendScenes() {
        val enabled = scenes.getScenes().filter { it.isEnabled }
        sendToWear(EventData.SceneList(ArrayList(enabled.map { it.toWear() })))
    }

    /**
     * The temp target presets for the picker on the watch, in the order the phone shows them. A fixed preset has
     * no stored name, so its name comes from its reason, as on the phone.
     */
    // internal, not private, so the test can drive it without the rest of resendData.
    internal fun sendTempTargetPresets() {
        val units = profileFunction.getUnits()
        val entries = preferences.ttPresets().map { preset ->
            val kind = if (preset.isDeletable) EventData.TempTargetPresetList.Kind.CUSTOM else preset.reason.toPresetKind()
            EventData.TempTargetPresetList.PresetEntry(
                id = preset.id,
                title = kind.fixedName() ?: preset.name ?: "",
                target = profileUtil.toTargetRangeString(preset.targetValue, preset.targetValue, GlucoseUnit.MGDL, units),
                durationMinutes = T.msecs(preset.duration).mins().toInt(),
                kind = kind
            )
        }
        sendToWear(EventData.TempTargetPresetList(ArrayList(entries)))
    }

    private fun TT.Reason.toPresetKind(): EventData.TempTargetPresetList.Kind = when (this) {
        TT.Reason.EATING_SOON  -> EventData.TempTargetPresetList.Kind.EATING_SOON
        TT.Reason.ACTIVITY     -> EventData.TempTargetPresetList.Kind.ACTIVITY
        TT.Reason.HYPOGLYCEMIA -> EventData.TempTargetPresetList.Kind.HYPO
        else                   -> EventData.TempTargetPresetList.Kind.CUSTOM
    }

    /** The name of a fixed preset as the phone shows it, or null for a preset of the wearer. */
    private fun EventData.TempTargetPresetList.Kind.fixedName(): String? = when (this) {
        EventData.TempTargetPresetList.Kind.EATING_SOON -> rh.gs(CoreUiStrings.eatingsoon)
        EventData.TempTargetPresetList.Kind.ACTIVITY    -> rh.gs(CoreUiStrings.activity)
        EventData.TempTargetPresetList.Kind.HYPO        -> rh.gs(CoreUiStrings.hypo)
        EventData.TempTargetPresetList.Kind.CUSTOM      -> null
    }

    /**
     * What the watch shows for the active scene: the tile's End button, its Skip button when a
     * follow-up can start, and the Loop Status card. [active] comes from the caller so this agrees
     * with `scenes.activeFlow`, which is wider than "running": an expired scene whose banner is
     * still up can be ended too, and then carries its name but no follow-up.
     *
     * The card goes with it: the values a change from the watch starts from. It is the card of the scenes sheet,
     * from the same [SceneCardSource]. With no scene running it is the card of the Ongoing scene.
     */
    suspend fun sendActiveSceneState(active: Boolean) {
        val state = if (active) activeSceneSync.getActiveState() else null
        sendToWear(
            EventData.ActiveSceneState(
                active = active,
                sceneName = state?.scene?.name,
                endTime = state?.endsAt,
                chainTargetName = state?.let { chainTargetOf(it) }?.name,
                card = sceneCardSource.card()?.toWear()
            )
        )
    }

    private fun SceneCardState.toWear(): EventData.ActiveSceneState.SceneCard =
        EventData.ActiveSceneState.SceneCard(
            ongoing = ongoing,
            endsAt = base.endsAt,
            percentage = base.percentage,
            targetMgdl = base.targetMgdl,
            smb = base.smb,
            startTargetMgdl = startTargetMgdl
        )

    /**
     * The profile in force for Loop Status, or null when none is set.
     *
     * The name and values are the effective switch's, what the pump runs. It has no duration, so the
     * end is the one of the profile switch in force now, and the profile that returns is whichever
     * switch is in force one millisecond after that, the same rule the phone's profile management
     * uses. A switch the active scene made is marked, so the watch can show the scene's icon beside it.
     *
     * A requested switch that the pump does not have yet gives none of these: the profile in force is
     * still the one from before it.
     *
     * internal so DataHandlerMobileProfileInfoTest can drive it without the whole status builder.
     */
    internal suspend fun profileInfo(now: Long, sceneRecords: ActiveSceneState.ScopedRecords?): ProfileInfo? {
        val switch = persistenceLayer.getEffectiveProfileSwitchActiveAt(now) ?: return null
        // The effective switch is written when the pump has the requested one, so it is the later of the two.
        // While the pump still works on a new request, the effective switch is the one from before it. The end,
        // the profile that returns and the scene mark of that request are then not those of the profile that runs:
        // the watch showed the old name with the time of the new switch for some seconds. The rule is the one of
        // profileSwitchWaitsForPump.
        val requested = persistenceLayer.getProfileSwitchActiveAt(now)?.takeIf { switch.timestamp >= it.timestamp }
        val end = requested?.takeIf { it.duration > 0 }?.end
        // The scene's profile switch id is a local id on both sides: the client resolves it by
        // Nightscout id. The link stored on the effective switch is not: a client gets the master's
        // id from Nightscout. So the mark compares against the profile switch in force now instead.
        val scenePsId = sceneRecords?.psId
        val fromScene = scenePsId != null && requested?.id == scenePsId
        return ProfileInfo(
            name = switch.originalProfileName,
            percentage = switch.originalPercentage,
            timeshiftHours = T.msecs(switch.originalTimeshift).hours().toInt(),
            endTime = end,
            returnsTo = end?.let { persistenceLayer.getProfileSwitchActiveAt(it + 1)?.profileName },
            fromScene = fromScene
        )
    }

    /** The active scene for Loop Status, or null; same source and same follow-up rule as [sendActiveSceneState] */
    private suspend fun activeSceneInfo(): ActiveSceneInfo? =
        activeSceneSync.getActiveState()?.takeIf { scenes.hasSceneToStop() }?.let { state ->
            ActiveSceneInfo(name = state.scene.name, endTime = state.endsAt, chainTargetName = chainTargetOf(state)?.name, smb = sceneSmbChange())
        }

    /**
     * SMB as the running scene sets it, when that is not what the user's own SMB setting says. Null when no scene
     * runs, when the scene does not set SMB, and when it sets what the setting already says: Loop Status on the
     * watch then has no SMB row. The scene's word comes from [SmbSwitch], the one answer to "is SMB switched on".
     */
    // internal (not private) so DataHandlerMobileSceneTest can drive it without the rest of the loop status.
    internal fun sceneSmbChange(): Boolean? =
        smbSwitch.inForce().takeIf { it.sceneName != null && it.isOn != preferences.get(BooleanKey.ApsUseSmb) }?.isOn

    /** The basal of the watch graph: the profile's segments and the temp basals over them. */
    internal class BasalData(val basals: ArrayList<EventData.TreatmentData.Basal>, val temps: ArrayList<EventData.TreatmentData.TempBasal>) {

        /**
         * The part up to [now], for `TreatmentData.basals` and `temps`. The code-based faces draw all of these
         * two lists and their chart follows the data, and a watch with an older app has no cut at the chart
         * end. So nothing in them is after [now]. A temp that still runs ends at [now] with its own rate as the
         * rate after it: it has no riser there.
         */
        fun until(now: Long) = BasalData(ArrayList(basals.basalsBefore(now)), ArrayList(temps.tempsBefore(now)))

        /** The part after [now], for `TreatmentData.basalsAhead` and `tempsAhead`. Only the basal band reads it. */
        fun after(now: Long) = BasalData(ArrayList(basals.basalsAfter(now)), ArrayList(temps.tempsAfter(now)))
    }

    /**
     * The basal for the watch graph, [WEAR_GRAPH_HOURS] back and [WEAR_BASAL_FUTURE_MINUTES] ahead of
     * [now], walked in 1 min steps as the phone's own graph is. A short piece between two temps is then
     * on the watch too: with 5 min steps it was lost when no step fell on it. A `Basal` is one flat piece
     * of the profile, the profile valid at that time, so a profile switch inside the window shows. A
     * `TempBasal` is one flat piece of a temp basal in absolute units, with the rates before and after it
     * for the risers of the code-based faces. A temp starts and ends at its own times, not at the step
     * that first sees the change. A temp still running at [now] goes on to its planned end, and the
     * profile reaches the end of the window: the band on the watch then runs out under the predictions
     * as it does on the phone. Null without a profile.
     *
     * After [now] the profile is the one that runs at [now], as on the phone's graph: a temporary profile
     * switch that ends inside the window is drawn on to the end of it.
     */
    internal suspend fun buildBasalData(now: Long): BasalData? {
        val from = now - T.hours(WEAR_GRAPH_HOURS).msecs()
        val to = now + T.mins(WEAR_BASAL_FUTURE_MINUTES).msecs()
        val step = T.mins(1).msecs()
        // One read for the whole window; the one running at now is in it with its planned end
        val tempBasals = processedTbrEbData.getTempBasalsIncludingConvertedExtended(from, now)
        // The profile changes only where an effective profile switch starts. So it is read at the start of
        // the window and at each of those times, not at each step: a read per step is a database read
        // each time, because the times of this walk are new with every send.
        val profileChanges = persistenceLayer.getEffectiveProfileSwitchesFromTimeToTime(from, to, true).map { it.timestamp }.filter { it > from }.sorted()
        var nextProfileChange = 0
        var profile = profileFunction.getProfile(from) ?: return null
        val basals = arrayListOf<EventData.TreatmentData.Basal>()
        val temps = arrayListOf<EventData.TreatmentData.TempBasal>()
        var segmentStart = from
        var segmentRate = Double.NaN
        var temp: TB? = null
        var tempStart = from
        var tempBefore = 0.0
        var tempRate = 0.0
        var time = from
        // The step before [time]. A change first seen at [time] came after it.
        var previous = from

        // The start of a temp first seen at this step: its own start, not the step's time. A temp that
        // started a moment ago is first seen at now. With the step's time it would start at now, and the
        // lists that end at now would not have it.
        fun startOf(tb: TB) = max(tb.timestamp, previous)
        while (time < to) {
            while (nextProfileChange < profileChanges.size && profileChanges[nextProfileChange] <= time) {
                profile = profileFunction.getProfile(time) ?: return null
                nextProfileChange++
            }
            val profileRate = profile.getBasal(time)
            if (segmentRate.isNaN()) segmentRate = profileRate
            if (profileRate != segmentRate) {
                basals.add(EventData.TreatmentData.Basal(segmentStart, time, segmentRate))
                segmentStart = time
                segmentRate = profileRate
            }
            val running = tempBasals.at(time)
            val runningRate = running?.convertedToAbsolute(time, profile)
            when {
                temp == null && running == null -> Unit
                temp != null && running == null -> {
                    // The temp's own end, inside the step that saw it end
                    temps.add(EventData.TreatmentData.TempBasal(tempStart, tempBefore, temp.end.coerceIn(previous, time), profileRate, tempRate))
                    temp = null
                }

                temp == null && running != null -> {
                    temp = running
                    tempStart = startOf(running)
                    tempBefore = profileRate
                    tempRate = runningRate!!
                }

                else                            -> if (runningRate != tempRate) {
                    // One temp follows another: the change is at the start of the new one. Or a percent
                    // temp crosses a profile basal change: the change is at this step.
                    val changeAt = if (running!!.timestamp != temp?.timestamp) startOf(running) else time
                    temps.add(EventData.TreatmentData.TempBasal(tempStart, tempBefore, changeAt, runningRate!!, tempRate))
                    temp = running
                    tempStart = changeAt
                    tempBefore = tempRate
                    tempRate = runningRate
                }
            }
            previous = time
            // The walk visits now itself: the split into the lists up to now and after now is there
            val next = time + step
            time = if (time < now && next > now) now else next
        }
        if (!segmentRate.isNaN()) basals.add(EventData.TreatmentData.Basal(segmentStart, to, segmentRate))
        if (temp != null) temps.add(EventData.TreatmentData.TempBasal(tempStart, tempBefore, to, tempRate, tempRate))
        return BasalData(basals, temps)
    }

    private suspend fun sendTreatments() {
        val now = System.currentTimeMillis()
        val startTimeWindow = now - T.hours(WEAR_GRAPH_HOURS).msecs()
        if (!config.appInitialized) return
        val profile = profileFunction.getProfile() ?: return
        val basalData = buildBasalData(now) ?: return
        val basalUntilNow = basalData.until(now)
        val basalAhead = basalData.after(now)
        val boluses = arrayListOf<EventData.TreatmentData.Treatment>()
        val predictions = arrayListOf<EventData.SingleBg>()
        // A day of boluses and carbs: the last hours go to the watch, the whole day sets the size
        // cuts, the same day the phone's graphs take them from
        val dayStart = now - T.hours(Constants.GRAPH_TIME_RANGE_HOURS.toLong()).msecs()
        val dayBoluses = persistenceLayer.getBolusesFromTimeIncludingInvalid(dayStart, true)
            .filter { it.type != BS.Type.PRIMING }
        dayBoluses.filter { it.timestamp >= startTimeWindow }
            .forEach { boluses.add(EventData.TreatmentData.Treatment(it.timestamp, it.amount, 0.0, it.type == BS.Type.SMB, it.isValid)) }
        val smbSizeClasses = MarkerSizeClasses.ofMax(dayBoluses.filter { it.isValid && it.type == BS.Type.SMB && it.amount > 0 }.map { it.amount })
        val bolusSizeClasses = MarkerSizeClasses.ofMax(dayBoluses.filter { it.isValid && it.type == BS.Type.NORMAL }.map { it.amount })
        val dayCarbs = persistenceLayer.getCarbsFromTimeExpanded(dayStart, true)
        dayCarbs.filter { it.timestamp >= startTimeWindow }
            .forEach { boluses.add(EventData.TreatmentData.Treatment(it.timestamp, 0.0, it.amount, false, it.isValid)) }
        val carbsSizeClasses = MarkerSizeClasses.ofMax(dayCarbs.filter { it.isValid && it.amount > 0 }.map { it.amount })
        val apsResult = if (config.APS) {
            val lastRun = loop.lastRun
            if (lastRun?.request?.hasPredictions == true) {
                lastRun.constraintsProcessed
            } else null
        } else {
            processedDeviceStatusData.getAPSResult()
        }

        apsResult
            ?.predictionsAsGv
            ?.filter { it.value > 39 }
            ?.forEach { bg ->
                predictions.add(
                    EventData.SingleBg(
                        dataset = 0,
                        timeStamp = bg.timestamp,
                        glucoseUnits = GlucoseUnit.MGDL.asText,
                        sgv = bg.value,
                        high = 0.0,
                        low = 0.0,
                        color = predictionColor(bg)
                    )
                )
            }
        // The target line as on the phone's BG graph, out past the watch's prediction area. One read of the
        // temporary targets for the whole window; the running one at the start is not "from" the start.
        val temporaryTargets = (persistenceLayer.getTemporaryTargetsActiveAt(startTimeWindow) +
            persistenceLayer.getTemporaryTargetDataFromTime(startTimeWindow, true)).distinctBy { it.id }
        val targets = ArrayList(
            buildTargetLine(startTimeWindow, now + T.hours(2).msecs(), temporaryTargets, profile::targetMiddleMgdl) { it }
                .map { EventData.TreatmentData.Target(it.timestamp, it.value) }
        )
        sendToWear(
            EventData.TreatmentData(
                basalUntilNow.temps, basalUntilNow.basals, boluses, predictions,
                targets = targets,
                basalsAhead = basalAhead.basals,
                tempsAhead = basalAhead.temps,
                smbSmallBelow = smbSizeClasses?.smallBelow ?: -1.0,
                smbLargeFrom = smbSizeClasses?.largeFrom ?: -1.0,
                bolusSmallBelow = bolusSizeClasses?.smallBelow ?: -1.0,
                bolusLargeFrom = bolusSizeClasses?.largeFrom ?: -1.0,
                carbsSmallBelow = carbsSizeClasses?.smallBelow ?: -1.0,
                carbsLargeFrom = carbsSizeClasses?.largeFrom ?: -1.0
            )
        )
    }

    private fun predictionColor(data: GV): Int {
        val isDark = (context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val colors = if (isDark) DarkGeneralColors else LightGeneralColors
        return when (data.sourceSensor) {
            SourceSensor.IOB_PREDICTION   -> colors.iobPrediction.toArgb()
            SourceSensor.COB_PREDICTION   -> colors.cobPrediction.toArgb()
            SourceSensor.A_COB_PREDICTION -> colors.aCobPrediction.toArgb()
            SourceSensor.UAM_PREDICTION   -> colors.uamPrediction.toArgb()
            SourceSensor.ZT_PREDICTION    -> colors.ztPrediction.toArgb()
            else                          -> android.graphics.Color.WHITE
        }
    }

    private suspend fun sendStatus(caller: String) {
        val profile = profileFunction.getProfile()
        var status = rh.gs(CoreUiStrings.noprofile)
        var iobSum = ""
        var iobDetail = ""
        var cobString = ""
        var cobValue = -1.0
        var currentBasal = ""
        var bgiString = ""
        if (config.appInitialized && profile != null) {
            val bolusIob = iobCobCalculator.calculateIobFromBolus().round()
            val basalIob = iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round()
            iobSum = decimalFormatter.to2Decimal(bolusIob.iob + basalIob.basaliob)
            iobDetail = "(${decimalFormatter.to2Decimal(bolusIob.iob)}|${decimalFormatter.to2Decimal(basalIob.basaliob)})"
            val cobInfo = iobCobCalculator.getCobInfo("WatcherUpdaterService")
            cobString = cobInfo.generateCOBString(decimalFormatter)
            cobValue = cobInfo.displayCob ?: -1.0
            currentBasal =
                processedTbrEbData.getTempBasalIncludingConvertedExtended(System.currentTimeMillis())?.toStringShort(rh) ?: rh.gs(CoreUiStrings.pump_base_basal_rate, profile.getBasal())

            //bgi
            if (glucoseStatusProvider.glucoseStatusData != null) {
                val bgi = -(bolusIob.activity + basalIob.activity) * 5 * profileUtil.fromMgdlToUnits(profile.getIsfMgdl("DataHandlerMobile $caller"))
                bgiString = "" + (if (bgi >= 0) "+" else "") + decimalFormatter.to1Decimal(bgi)
            }
            status = generateStatusString(profile)
        }

        //batteries
        val phoneBattery = receiverStatusStore.batteryLevel
        val rigBattery = processedDeviceStatusData.uploaderStatus.trim { it <= ' ' }
        //OpenAPS status
        val openApsStatus =
            if (config.APS) loop.lastRun?.let { if (it.lastTBREnact != 0L) it.lastTBREnact else -1 } ?: -1
            else processedDeviceStatusData.openApsTimestamp
        // Instance name for followers
        val instanceName = preferences.get(StringKey.GeneralInstanceName)
        //temptarget
        val units = profileFunction.getUnits()
        var tempTargetLevel = 0
        var tempTargetDuration = -1L
        var tempTargetTotalDuration = -1L
        var tempTargetFromScene = false
        val tempTarget = persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())?.let { tempTarget ->
            tempTargetLevel = 2     // Yellow
            tempTargetDuration = tempTarget.end - dateUtil.now()
            tempTargetTotalDuration = tempTarget.duration
            tempTargetFromScene = tempTarget.id == activeSceneSync.getActiveState()?.scopedRecords?.ttId
            profileUtil.toTargetRangeString(tempTarget.lowTarget, tempTarget.highTarget, GlucoseUnit.MGDL, units)
        } ?: profileFunction.getProfile()?.let { profile ->
            // If the target is not the same as set in the profile then oref has overridden it
            val adjustedTarget = profile.apsAdjustedTargetMgdl(loop, config, processedDeviceStatusData)
            if (adjustedTarget != null) {
                tempTargetLevel = 1     // Green
                profileUtil.toTargetRangeString(adjustedTarget, adjustedTarget, GlucoseUnit.MGDL, units)
            } else {
                profileUtil.toTargetRangeString(profile.getTargetLowMgdl(), profile.getTargetHighMgdl(), GlucoseUnit.MGDL, units)
            }
        } ?: ""
        // Reservoir Level
        val pump = activePlugin.activePump
        val maxReading = pump.pumpDescription.maxReservoirReading.toDouble()
        // Concentration comes from the running profile, which owns the authoritative iCfg. With no
        // profile there is no IU conversion to make, so the reservoir is reported as unavailable
        // rather than converted at a guessed concentration.
        val concentration = profile?.iCfg?.concentration
        // Null also when the pump has not told it yet, as after an app start. On AAPSClient the local pump is the
        // VirtualPump with a fixed 50 U: the master's reservoir comes with its device status, in insulin units already.
        val reservoirKnown: Double? =
            if (config.AAPSCLIENT) processedDeviceStatusData.pumpData?.reservoir
            else concentration?.let { c ->
                pump.reservoirLevel.value?.iU(c)?.let { if (pump.pumpDescription.isPatchPump && it > maxReading) maxReading else it }
            }
        val reservoir = reservoirKnown ?: 0.0
        // Above what the pump can measure: the phone's status lights show "50+ U", so does the watch. On a client
        // the master says so with a display override (PumpStatusProviderImpl), as for the status lights.
        val reservoirAboveRange =
            if (config.AAPSCLIENT) processedDeviceStatusData.pumpData?.reservoirDisplayOverride?.isNotEmpty() == true
            else pump.pumpDescription.isPatchPump && reservoirKnown != null && reservoirKnown >= maxReading
        val reservoirRangeMax = reservoirRangeMaxForWatch(
            masterLimit = reservoir.takeIf { config.AAPSCLIENT && reservoirAboveRange },
            isPatchPump = pump.pumpDescription.isPatchPump,
            maxReading = maxReading,
            reservoir = reservoir
        )
        val reservoirString = when {
            reservoir <= 0      -> ""
            reservoirAboveRange -> rh.gs(CoreUiStrings.value_with_unit, decimalFormatter.to0Decimal(reservoir) + "+", rh.gs(CoreUiStrings.insulin_unit_shortname))
            else                -> decimalFormatter.to0Decimal(reservoir, rh.gs(CoreUiStrings.insulin_unit_shortname))
        }
        val resUrgent = preferences.get(IntKey.OverviewResCritical)
        val resWarn = preferences.get(IntKey.OverviewResWarning)
        val reservoirLevel = when {
            // Unknown must not fall through the thresholds: a 0.0 reservoir is <= resUrgent and would
            // raise a false critical-reservoir alarm on the watch.
            reservoirKnown == null -> 0
            reservoir <= resUrgent -> 2
            reservoir <= resWarn   -> 1
            else                   -> 0
        }

        // Current running mode (+ end time of a temporary one) for the running-mode complication and picker
        val runningModeRecord = loop.runningModeRecord()
        // The "time to eat" timer, on a client the copy of the master's
        val eatReminderState = eatReminder.state.value
        // SMB and insulin now, from the same source as the overview, so the watch never shows something else
        val insulinNow = insulinNowProvider.insulinNow(overviewDataCache.tbrFlow.value, dateUtil.now())
        val smbState = insulinNowProvider.smbState(smbSwitch.inForce().isOn)

        sendToWear(
            EventData.Status(
                dataset = 0,
                externalStatus = status,
                iobSum = iobSum,
                iobDetail = iobDetail,
                cob = cobString,
                cobValue = cobValue,
                currentBasal = currentBasal,
                battery = phoneBattery.toString(),
                rigBattery = rigBattery,
                openApsStatus = openApsStatus,
                bgi = bgiString,
                batteryLevel = if (phoneBattery >= 30) 1 else 0,
                patientName = instanceName, // wire field name is fixed by the watch contract
                tempTarget = tempTarget,
                tempTargetLevel = tempTargetLevel,
                tempTargetDuration = tempTargetDuration,
                reservoirString = reservoirString,
                reservoir = reservoir,
                reservoirLevel = reservoirLevel,
                loopMode = runningModeRecord.mode.toLoopMode(),
                modeEndTime = runningModeRecord.endTimeForWatch(),
                modeFromScene = runningModeRecord.id == activeSceneSync.getActiveState()?.scopedRecords?.rmId,
                eatReminderStartedAt = eatReminderState?.startedAt,
                eatReminderEndsAt = eatReminderState?.endsAt,
                smbState = smbState,
                insulinDirection = insulinNow.direction,
                insulinRateText = insulinNow.rateText,
                insulinSmbText = insulinNow.smbText,
                reservoirRangeMax = reservoirRangeMax,
                tempTargetTotalDuration = tempTargetTotalDuration,
                tempTargetFromScene = tempTargetFromScene
            )
        )
    }

    private fun deltaString(deltaMGDL: Double, deltaMMOL: Double, units: GlucoseUnit): String {
        var deltaString = if (deltaMGDL >= 0) "+" else "-"
        deltaString += if (units == GlucoseUnit.MGDL) {
            decimalFormatter.to0Decimal(abs(deltaMGDL))
        } else {
            decimalFormatter.to1Decimal(abs(deltaMMOL))
        }
        return deltaString
    }

    private fun deltaStringDetailed(deltaMGDL: Double, deltaMMOL: Double, units: GlucoseUnit): String {
        var deltaStringDetailed = if (deltaMGDL >= 0) "+" else "-"
        deltaStringDetailed += if (units == GlucoseUnit.MGDL) {
            decimalFormatter.to1Decimal(abs(deltaMGDL))
        } else {
            decimalFormatter.to2Decimal(abs(deltaMMOL))
        }
        return deltaStringDetailed
    }

    /** 1 for a value above the high line, -1 for one below the low line, else 0. All in mg/dL. */
    private fun sgvLevel(mgdl: Double, lowLine: Double, highLine: Double): Long =
        if (mgdl > highLine) 1L else if (mgdl < lowLine) -1L else 0L

    // internal, not private, so the test can drive it without the rest of resendData.
    internal fun getSingleBG(glucoseValue: InMemoryGlucoseValue): EventData.SingleBg {
        val glucoseStatus = glucoseStatusProvider.getGlucoseStatusData(true)
        val units = profileFunction.getUnits()
        val lowLine = profileUtil.convertToMgdl(preferences.get(UnitDoubleKey.OverviewLowMark), units)
        val highLine = profileUtil.convertToMgdl(preferences.get(UnitDoubleKey.OverviewHighMark), units)
        val slopeArrow = (trendCalculator.getTrendArrow(iobCobCalculator.ads) ?: TrendArrow.NONE).symbol
        return buildSingleBg(glucoseValue, glucoseStatus, units, lowLine, highLine, slopeArrow)
    }

    private fun buildSingleBg(
        glucoseValue: InMemoryGlucoseValue,
        glucoseStatus: GlucoseStatus?,
        units: GlucoseUnit,
        lowLine: Double,
        highLine: Double,
        slopeArrow: String
    ): EventData.SingleBg =
        EventData.SingleBg(
            dataset = 0,
            timeStamp = glucoseValue.timestamp,
            // `recalculated` is always in mg/dL. A function that finds the unit from the size of the value took a
            // calibrated reading below 36 mg/dL as mmol/L, and the watch showed 30 mg/dL as 540.
            sgvString = profileUtil.fromMgdlToStringInUnits(glucoseValue.recalculated, units),
            glucoseUnits = units.asText,
            slopeArrow = slopeArrow,
            delta = glucoseStatus?.let { deltaString(it.delta, it.delta * Constants.MGDL_TO_MMOLL, units) } ?: "--",
            deltaDetailed = glucoseStatus?.let { deltaStringDetailed(it.delta, it.delta * Constants.MGDL_TO_MMOLL, units) } ?: "--",
            avgDelta = glucoseStatus?.let { deltaString(it.shortAvgDelta, it.shortAvgDelta * Constants.MGDL_TO_MMOLL, units) } ?: "--",
            avgDeltaDetailed = glucoseStatus?.let { deltaStringDetailed(it.shortAvgDelta, it.shortAvgDelta * Constants.MGDL_TO_MMOLL, units) } ?: "--",
            sgvLevel = sgvLevel(glucoseValue.recalculated, lowLine, highLine),
            sgv = glucoseValue.recalculated,
            high = highLine,
            low = lowLine,
            color = 0,
            deltaMgdl = glucoseStatus?.delta,
            avgDeltaMgdl = glucoseStatus?.shortAvgDelta
        )

    //Check for Temp-Target:
    // Read-only "Targets" section of the wear Loop-Status screen, as confirmation lines (template-built, translatable).
    private suspend fun targetsStatus(): List<ConfirmationLine> {
        if (!config.APS) return listOf(ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(SyncStrings.target_only_aps_mode)))
        val profile = profileFunction.getProfile() ?: return listOf(ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(SyncStrings.no_profile)))
        val out = mutableListOf(ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(CoreUiStrings.loopstatus_targets)))
        persistenceLayer.getTemporaryTargetActiveAt(dateUtil.now())?.let { tt ->
            // Show the full low–high range (was passing lowTarget twice — a range TT only showed its low bound).
            out += ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(InterfacesStrings.confirmation_line, rh.gs(SyncStrings.temp_target), profileUtil.toTargetRangeString(tt.lowTarget, tt.highTarget, GlucoseUnit.MGDL)))
            // A target without an end (a scene without a duration) has no "until" line.
            if (tt.hasEnd)
                out += ConfirmationLine(ConfirmationRole.INFO, rh.gs(InterfacesStrings.confirmation_line, rh.gs(SyncStrings.until), dateUtil.timeString(tt.end)))
        }
        out += ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(InterfacesStrings.confirmation_line, rh.gs(SyncStrings.default_range), profileUtil.toTargetRangeString(profile.getTargetLowMgdl(), profile.getTargetHighMgdl(), GlucoseUnit.MGDL)))
        out += ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(InterfacesStrings.confirmation_line, rh.gs(SyncStrings.target), profileUtil.fromMgdlToStringInUnits(profile.getTargetMgdl())))
        return out
    }

    // Read-only "OAPS result" section of the wear Loop-Status screen, as confirmation lines.
    private suspend fun oAPSResultStatus(): List<ConfirmationLine> {
        if (!config.APS) return listOf(ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(SyncStrings.aps_only)))
        val usedAPS = activePlugin.activeAPS ?: return listOf(ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(SyncStrings.last_aps_result_na)))
        val result = usedAPS.lastAPSResult ?: return listOf(ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(SyncStrings.last_aps_result_na)))
        val out = mutableListOf(ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(CoreUiStrings.loopstatus_OAPS_result)))
        out += when {
            !result.isChangeRequested()                -> ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(CoreUiStrings.nochangerequested))
            result.rate == 0.0 && result.duration == 0 -> ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(CoreUiStrings.cancel_temp))
            else                                       -> ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(SyncStrings.rate_duration, result.rate, result.rate / ch.fromPump(activePlugin.activePump.baseBasalRate) * 100, result.duration))
        }
        out += ConfirmationLine(ConfirmationRole.INFO, rh.gs(InterfacesStrings.confirmation_line, rh.gs(CoreUiStrings.reason), result.reason))
        return out
    }

    // Read-only "Loop" section of the wear Loop-Status screen, as confirmation lines. Decides enabled/disabled
    // closed/open + which plugin is APS.
    private suspend fun loopStatus(): List<ConfirmationLine> {
        val out = mutableListOf<ConfirmationLine>()
        val rm = loop.runningMode()
        when (rm) {
            RM.Mode.CLOSED_LOOP     -> out += ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(SyncStrings.loop_status_closed))
            RM.Mode.OPEN_LOOP       -> out += ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(SyncStrings.loop_status_open))
            RM.Mode.CLOSED_LOOP_LGS -> out += ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(SyncStrings.loop_status_lgs))
            RM.Mode.DISABLED_LOOP   -> out += ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(SyncStrings.loop_status_disabled))

            else                    -> { /* no line */
            }
        }
        if (rm.isLoopRunning()) {
            out += ConfirmationLine(ConfirmationRole.NORMAL, rh.gs(InterfacesStrings.confirmation_line, rh.gs(SyncStrings.aps), (activePlugin.activeAPS as? PluginBase)?.name ?: ""))
            loop.lastRun?.let { lastRun ->
                out += ConfirmationLine(ConfirmationRole.INFO, rh.gs(InterfacesStrings.confirmation_line, rh.gs(SyncStrings.last_run), dateUtil.timeString(lastRun.lastAPSRun)))
                if (lastRun.lastTBREnact != 0L) out += ConfirmationLine(ConfirmationRole.INFO, rh.gs(InterfacesStrings.confirmation_line, rh.gs(SyncStrings.last_enact), dateUtil.timeString(lastRun.lastTBREnact)))
            }
        }
        return out
    }

    private fun isOldData(historyList: List<TDD>): Boolean {
        val startsYesterday = activePlugin.activePump.pumpDescription.supportsTDDs
        val df: DateFormat = SimpleDateFormat("dd.MM.", Locale.getDefault())
        return historyList.size < 3 || df.format(Date(historyList[0].timestamp)) != df.format(Date(System.currentTimeMillis() - if (startsYesterday) 1000 * 60 * 60 * 24 else 0))
    }

    private suspend fun getTDDList(returnDummies: List<TDD>): MutableList<TDD> {
        var historyList = persistenceLayer.getLastTotalDailyDoses(10, false).toMutableList()
        //var historyList = databaseHelper.getTDDs().toMutableList()
        historyList = historyList.subList(0, min(10, historyList.size))
        // fill single gaps - only needed for Dana*R data
        val dummies: MutableList<TDD> = returnDummies.toMutableList()
        val df: DateFormat = SimpleDateFormat("dd.MM.", Locale.getDefault())
        for (i in 0 until historyList.size - 1) {
            val elem1 = historyList[i]
            val elem2 = historyList[i + 1]
            if (df.format(Date(elem1.timestamp)) != df.format(Date(elem2.timestamp + 25 * 60 * 60 * 1000))) {
                val dummy = TDD(timestamp = elem1.timestamp - T.hours(24).msecs(), bolusAmount = elem1.bolusAmount / 2, basalAmount = elem1.basalAmount / 2)
                dummies.add(dummy)
                elem1.basalAmount /= 2.0
                elem1.bolusAmount /= 2.0
            }
        }
        historyList.addAll(dummies)
        historyList.sortWith { lhs, rhs -> (rhs.timestamp - lhs.timestamp).toInt() }
        return historyList
    }

    private val TDD.total
        get() = if (totalAmount > 0) totalAmount else basalAmount + bolusAmount

    private suspend fun generateTDDMessage(historyList: MutableList<TDD>, dummies: List<TDD>): String {
        val profile = profileFunction.getProfile() ?: return rh.gs(SyncStrings.no_profile)
        if (historyList.isEmpty()) {
            return rh.gs(SyncStrings.no_history)
        }
        val df: DateFormat = SimpleDateFormat("dd.MM.", Locale.getDefault())
        var message = ""
        val refTDD = profile.baseBasalSum() * 2
        if (df.format(Date(historyList[0].timestamp)) == df.format(Date())) {
            val tdd = historyList[0].total
            historyList.removeAt(0)

            message += rh.gs(InterfacesStrings.confirmation_line, rh.gs(SyncStrings.today), rh.gs(SyncStrings.tdd_line, tdd, 100 * tdd / refTDD)) + "\n"
            message += "\n"
        }
        var weighted03 = 0.0
        var weighted05 = 0.0
        var weighted07 = 0.0
        historyList.reverse()
        for ((i, record) in historyList.withIndex()) {
            val tdd = record.total
            if (i == 0) {
                weighted03 = tdd
                weighted05 = tdd
                weighted07 = tdd
            } else {
                weighted07 = weighted07 * 0.3 + tdd * 0.7
                weighted05 = weighted05 * 0.5 + tdd * 0.5
                weighted03 = weighted03 * 0.7 + tdd * 0.3
            }
        }
        message += rh.gs(CoreUiStrings.label_with_colon, rh.gs(SyncStrings.weighted)) + "\n"
        for ((weight, value) in listOf("0.3" to weighted03, "0.5" to weighted05, "0.7" to weighted07))
            message += rh.gs(InterfacesStrings.confirmation_line, weight, rh.gs(SyncStrings.tdd_line, value, 100 * value / refTDD)) + "\n"
        message += "\n"
        historyList.reverse()
        // add TDDs:
        for (record in historyList) {
            val tdd = record.total
            val dayLine = rh.gs(CoreUiStrings.value_with_unit, df.format(Date(record.timestamp)), rh.gs(SyncStrings.tdd_line, tdd, 100 * tdd / refTDD))
            // x marks a day that is estimated, not read from the pump
            message += (if (dummies.contains(record)) rh.gs(CoreUiStrings.value_with_unit, dayLine, "x") else dayLine) + "\n"
        }
        return message
    }

    private suspend fun generateStatusString(profile: Profile?): String {
        var status = ""
        profile ?: return rh.gs(CoreUiStrings.noprofile)
        if (!loop.runningMode().isLoopRunning()) status += rh.gs(CoreUiStrings.disabled_loop) + "\n"
        return status
    }

    /**
     * Stop or +5 min from the watch. On a master the timer changes here; a client asks its master, as its own bar does.
     * The same two functions as every other Stop and +5 min, so the watch does what the phone does. A +5 min whose alarm
     * cannot be set is told once, by the alarm code on the phone, as for the bar; the next status puts the watch back.
     */
    private suspend fun handleEatReminder(command: EventData.ActionEatReminder) {
        clientControlDispatcher.execute(
            ClientControlActionDispatcher.Command.EatReminderControl(command.action),
            rh.gs(CoreUiStrings.clientcontrol_action_eat_reminder)
        ) {
            when (command.action) {
                EatReminderAction.STOP   -> eatReminder.stop()
                EatReminderAction.EXTEND -> eatReminder.extend()
            }
            ActionProgress.Applied
        }
    }

    private fun sendError(errorMessage: String) {
        sendToWear(EventData.ConfirmAction(rh.gs(CoreUiStrings.error), errorMessage, returnCommand = EventData.Error(dateUtil.now()))) // ignore return path
    }

    private fun sendToWear(event: EventData) {
        rxBus.send(EventMobileToWear(event))
    }

    /** Stores heart rate events coming from the Wear device. */
    private suspend fun handleHeartRateBatch(events: List<EventData.ActionHeartRate>) {
        aapsLogger.debug(LTag.WEAR, "Heart rate batch received: ${events.size} event(s)")
        val rows = events.map { e ->
            HR(
                duration = e.duration,
                timestamp = e.timestamp,
                beatsPerMinute = e.beatsPerMinute,
                device = e.device
            )
        }
        persistenceLayer.insertOrUpdateHeartRates(rows)
    }

    private suspend fun handleStepsCountBatch(events: List<EventData.ActionStepsRate>) {
        aapsLogger.debug(LTag.WEAR, "Steps count batch received: ${events.size} event(s)")
        val rows = events.map { e ->
            SC(
                duration = e.duration,
                timestamp = e.timestamp,
                steps5min = e.steps5min,
                steps10min = e.steps10min,
                steps15min = e.steps15min,
                steps30min = e.steps30min,
                steps60min = e.steps60min,
                steps180min = e.steps180min,
                device = e.device
            )
        }
        persistenceLayer.insertOrUpdateStepsCounts(rows)
    }

    private fun handleGetCustomWatchface(command: EventData.ActionGetCustomWatchface) {
        val customWatchface = command.customWatchface
        aapsLogger.debug(LTag.WEAR, "Custom Watchface received from ${command.sourceNodeId}")
        val cwfData = customWatchface.customWatchfaceData
        rxBus.send(EventWearUpdateGui(cwfData, command.exportFile))
        val watchfaceName = preferences.get(StringNonKey.WearCwfWatchfaceName)
        val authorVersion = preferences.get(StringNonKey.WearCwfAuthorVersion)
        if (cwfData.metadata[CwfMetadataKey.CWF_NAME] != watchfaceName || cwfData.metadata[CwfMetadataKey.CWF_AUTHOR_VERSION] != authorVersion) {
            preferences.put(StringNonKey.WearCwfWatchfaceName, cwfData.metadata[CwfMetadataKey.CWF_NAME] ?: "")
            preferences.put(StringNonKey.WearCwfAuthorVersion, cwfData.metadata[CwfMetadataKey.CWF_AUTHOR_VERSION] ?: "")
            preferences.put(StringNonKey.WearCwfFileName, cwfData.metadata[CwfMetadataKey.CWF_FILENAME] ?: "")
        }

        if (command.exportFile)
            importExportPrefs.exportCustomWatchface(cwfData, command.withDate)
    }

}

/**
 * End time of a temporary mode (suspend / disconnect / superbolus) so the watch can show the
 * remaining time, or null when there is none to show. A pump suspend has no end the user chose:
 * `LoopPlugin.runningModePreCheck` stores Int.MAX_VALUE minutes, which the watch showed as
 * "35791394 h". The Overview chip treats a duration of 30 days or more as open-ended and shows
 * no time; the same rule here keeps phone and watch in agreement.
 */
internal fun RM.endTimeForWatch(): Long? =
    if (isTemporary() && duration < T.days(30).msecs()) timestamp + duration else null

/**
 * Rate of a temp basal in U/h for the Loop Status screen of the watch, or null when it is not known.
 * A percent temp basal holds the percentage in `rate` (150 for 150 %), and only the profile can turn
 * that into U/h. A master whose pump uses percent temp basals uploads the percentage, so a client
 * stores a percentage too.
 */
internal fun TB.absoluteRateForWatch(time: Long, profile: Profile?): Double? = when {
    isAbsolute      -> rate
    profile != null -> convertedToAbsolute(time, profile)
    else            -> null
}

/**
 * How many percent of the base basal rate a rate is, or null when the base rate is not known.
 * Rounded and not cut, as on the phone: 1.25 U/h of 0.30 U/h is 417 % there, and was 416 % on the watch.
 */
internal fun percentOfBasalForWatch(rate: Double, baseBasal: Double): Int? =
    if (baseBasal > 0) (rate / baseBasal * 100).roundToInt() else null

/**
 * The rate, the duration in minutes and the percentage that the Loop Status screen of the watch shows when
 * the loop asked for a temp basal. The screen shows what runs now, as the insulin now field that opens it:
 * - A temp basal runs: that one, with its own duration and percentage. The pump can round the rate that the
 *   loop asked for (0.68 U/h became 0.65 U/h), and the user can set another temp basal by hand.
 * - None runs and the loop gives insulin by itself: the request. The pump has it soon, or the request is
 *   to go back to the profile basal.
 * - None runs and the loop only suggests (open loop) or is paused: the profile basal, 100 %. The suggestion
 *   stays in the reason text.
 *
 * @param runningRate the rate in U/h of the temp basal that runs now, null with none
 * @param runningDuration the full duration of that temp basal
 * @param requestedPercent the percentage of the request when the loop works in percent, else null
 * @param loopGivesInsulin true in closed loop and low glucose suspend
 * @param basal the profile basal now, 0 when it is not known
 */
internal fun tempBasalForWatch(
    runningRate: Double?,
    runningDuration: Int?,
    requestedRate: Double,
    requestedDuration: Int,
    requestedPercent: Int?,
    loopGivesInsulin: Boolean,
    basal: Double
): Triple<Double?, Int?, Int?> = when {
    runningRate != null -> Triple(runningRate, runningDuration, percentOfBasalForWatch(runningRate, basal))
    loopGivesInsulin    -> Triple(requestedRate, requestedDuration, requestedPercent ?: percentOfBasalForWatch(requestedRate, basal))
    basal > 0           -> Triple(basal, null, 100)
    else                -> Triple(null, null, null)
}

/**
 * The most the pump can measure, as the range of the watch's reservoir bar, or -1 when it is not known
 * (the watch then takes a usual reservoir size).
 *
 * A patch pump measures only up to [maxReading] (50 U for a pod), so that is the full bar. On AAPSClient
 * the pump is the VirtualPump with the master's pump type, which the master sends with its configuration
 * (`RunningConfiguration.applyCold`), so the same limit holds there, also below it. Without it the bar
 * fell from full at "50+ U" to a quarter at 45 U.
 *
 * @param masterLimit on AAPSClient, the master's limit when its device status says the reservoir is
 * above it ("50+ U"); else null. It comes first: the master knows its own pump.
 * @param reservoir the insulin left. More than [maxReading] means the pump type here is not the
 * master's (an older master, or the configuration did not arrive yet), so the limit is not known.
 */
internal fun reservoirRangeMaxForWatch(masterLimit: Double?, isPatchPump: Boolean, maxReading: Double, reservoir: Double): Double = when {
    masterLimit != null                    -> masterLimit
    isPatchPump && reservoir <= maxReading -> maxReading
    else                                   -> -1.0
}
