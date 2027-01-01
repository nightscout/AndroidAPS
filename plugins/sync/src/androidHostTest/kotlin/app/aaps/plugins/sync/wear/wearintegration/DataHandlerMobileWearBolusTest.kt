package app.aaps.plugins.sync.wear.wearintegration
import app.aaps.core.data.model.CarbsType
import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TT
import app.aaps.core.data.model.TTPreset
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ui.ConfirmationLine
import app.aaps.core.data.ui.ConfirmationRole
import app.aaps.core.interfaces.aps.AutosensDataStore
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.automation.Automation
import app.aaps.core.interfaces.bolus.BatchAction
import app.aaps.core.interfaces.bolus.BatchExecutor
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.bolus.WizardExecutor
import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.clientcontrol.FailureReason
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.maintenance.ImportExportPrefs
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.profile.ProfileStore
import app.aaps.core.interfaces.pump.PumpStatusProvider
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.receivers.ReceiverStatusStore
import app.aaps.core.interfaces.rx.events.EventMobileToWear
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.RunningModeList.AvailableRunningMode
import app.aaps.core.interfaces.rx.weardata.ProfileInfo
import app.aaps.core.interfaces.tempTargets.toJson
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.TrendCalculator
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.objects.runningMode.RunningModeGuard
import app.aaps.core.objects.wizard.QuickWizard
import app.aaps.core.objects.wizard.QuickWizardEntry
import app.aaps.core.objects.wizard.QuickWizardMode
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Tests for the unified wear **manual-bolus** ([DataHandlerMobile.handleBolusPreCheck]) and
 * **eCarbs** ([DataHandlerMobile.handleECarbsPreCheck]) precheck handlers.
 *
 * These two were migrated off their bespoke local capping + concatenated confirm-strings + echoed
 * amounts onto the role-transparent [BatchExecutor] (master→local prepare/commit, client→signed
 * round-trip). The behaviour this locks in:
 * - the master caps/parks (executor is the single authority) — the handler only adapts the wear
 *   command into a [BatchAction.Bolus] and ships the master's [ConfirmAction.lines] verbatim,
 * - the confirm round-trip carries **only the parked `bolusId`** (consume-once), never an echoed
 *   amount that a stale watch could resend,
 * - a `Prepared` is forwarded as a `ConfirmAction`; a `Rejected`/`Unconfirmed` becomes a `sendError`,
 * - the confirm is always deferred (no false local success): the watch waits for `RemoteDelivered`,
 * - on a client ([Config.AAPSCLIENT]) the handler emits a `ContactingMaster` spinner first; on a master
 *   it does not, because the prepare is local.
 *
 * The handlers are `internal` (not private) so they can be driven directly here, without scaffolding
 * the full RxBus wiring around DataHandlerMobile's 30+ constructor deps. The emitted [EventMobileToWear]
 * is captured off the real [RxBusImpl] (a synchronous `onNext`).
 */
class DataHandlerMobileWearBolusTest : TestBaseWithProfile() {
    @Mock private lateinit var loop: Loop
    @Mock private lateinit var processedDeviceStatusData: ProcessedDeviceStatusData
    @Mock private lateinit var receiverStatusStore: ReceiverStatusStore
    @Mock private lateinit var quickWizard: QuickWizard
    @Mock private lateinit var trendCalculator: TrendCalculator
    @Mock private lateinit var commandQueue: CommandQueue
    @Mock private lateinit var uiInteraction: UiInteraction
    @Mock private lateinit var persistenceLayer: PersistenceLayer
    @Mock private lateinit var importExportPrefs: ImportExportPrefs
    @Mock private lateinit var pumpStatusProvider: PumpStatusProvider
    @Mock private lateinit var runningModeGuard: RunningModeGuard
    @Mock private lateinit var masterActionExecutor: MasterActionExecutor
    @Mock private lateinit var batchExecutor: BatchExecutor
    @Mock private lateinit var wizardExecutor: WizardExecutor
    @Mock private lateinit var pump: PumpWithConcentration
    @Mock private lateinit var automation: Automation
    private lateinit var sut: DataHandlerMobile
    @BeforeEach fun prepare() {
        sut = DataHandlerMobile(
            context, rxBus, aapsLogger, rh, preferences, config,
            iobCobCalculator, processedTbrEbData, smbGlucoseStatusProvider, profileFunction, profileUtil,
            loop, processedDeviceStatusData, receiverStatusStore, quickWizard, trendCalculator, dateUtil,
            constraintsChecker, activePlugin, commandQueue, fabricPrivacy, uiInteraction,
            persistenceLayer, importExportPrefs, decimalFormatter, pumpStatusProvider,
            ch, runningModeGuard, masterActionExecutor, batchExecutor, wizardExecutor,
            automation = automation, scenes = mock(), sceneActions = mock(), sceneCardSource = mock(), activeSceneSync = mock(),
            sceneChainResolver = mock(), sensitivityOverview = mock(), eatReminder = mock(), clientControlDispatcher = mock(),
            insulinNowProvider = mock(), overviewDataCache = mock(), smbSwitch = mock(), profileRepository = profileRepository
        )
        // Confirm-title + error-title + client-reject string all go through the single-arg gs().
        doAnswer { "CONFIRM" }.whenever(rh).gs(any<TextRef>())
        whenever(rh.gs(any<TextRef>())).thenReturn("CONFIRM")
        whenever(activePlugin.activePump).thenReturn(pump)
        whenever(pump.isInitialized()).thenReturn(true)
        // The phone-side gate every therapy command passes on its way from the bus to its handler.
        // The tests that post onto the bus need it open; the gate itself is tested at the bottom.
        whenever(preferences.get(BooleanKey.WearControl)).thenReturn(true)
    }
    /**
     * Collects the payloads the handler ships to the watch. UNDISPATCHED so the collector is
     * subscribed before the block runs: RxBus has no replay, so a scheduled collector would miss
     * everything the block sends.
     */
    private fun collectMobileToWear(onPayload: (EventData) -> Unit): Job =
        CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            rxBus.toFlow(EventMobileToWear::class).collect { onPayload(it.payload) }
        }
    /** Capture the single [ConfirmAction] the handler ships to the watch via [EventMobileToWear]. */
    private inline fun capturedConfirm(block: () -> Unit): EventData.ConfirmAction {
        var captured: EventData? = null
        val job = collectMobileToWear { captured = it }
        block()
        job.cancel()
        return captured as EventData.ConfirmAction
    }
    /** Capture EVERY [EventMobileToWear] payload (e.g. a ContactingMaster spinner followed by the ConfirmAction). */
    private inline fun captureAll(block: () -> Unit): List<EventData> {
        val out = mutableListOf<EventData>()
        val job = collectMobileToWear { out += it }
        block()
        job.cancel()
        return out
    }
    // Bolus / eCarbs / TT / PS / RM all relay through the role-transparent BatchExecutor (master→local / client→round-trip).
    private suspend fun stubBatchPrepared(bolusId: Long, lines: List<ConfirmationLine>) =
        whenever(batchExecutor.prepare(any(), any(), any())).thenReturn(ActionProgress.Prepared(bolusId, lines))
    // QuickWizard + full Wizard relay through the role-transparent WizardExecutor.
    private suspend fun stubWizardPrepared(bolusId: Long, lines: List<ConfirmationLine>) =
        whenever(wizardExecutor.prepare(any(), any())).thenReturn(ActionProgress.Prepared(bolusId, lines))
    @Test fun `bolus precheck relays via BatchExecutor and ships bolusId plus master lines`() = runTest {
        stubBatchPrepared(
            bolusId = 4242L,
            lines = listOf(ConfirmationLine(ConfirmationRole.BOLUS, "Bolus: 1.00 U"), ConfirmationLine(ConfirmationRole.CARBS, "Carbs: 10 g"))
        )
        val confirm = capturedConfirm { sut.handleBolusPreCheck(EventData.ActionBolusPreCheck(insulin = 1.0, carbs = 10)) }
        // Role-transparent BatchExecutor is the single capping/parking authority — driven with a FIXED, immediate bolus.
        val captor = argumentCaptor<List<BatchAction>>()
        verifyBlocking(batchExecutor) { prepare(captor.capture(), any(), any()) }
        val bolus = captor.firstValue.single() as BatchAction.Bolus
        assertThat(bolus.insulin).isEqualTo(1.0)
        assertThat(bolus.carbs).isEqualTo(10)
        assertThat(bolus.carbsTimeOffsetMinutes).isEqualTo(0)
        assertThat(bolus.carbsDurationHours).isEqualTo(0)
        assertThat(bolus.recordOnly).isFalse()
        // Insulin no longer goes through the LOCAL executor — it relays.
        verifyBlocking(masterActionExecutor, never()) { prepareBatch(any(), anyOrNull()) }
        // The round-trip carries only the parked bolusId + the master's lines — no echoed amount, no concatenated message.
        assertThat(confirm.returnCommand).isEqualTo(EventData.ActionBolusConfirmed(4242L))
        assertThat(confirm.message).isEmpty()
        assertThat(confirm.lines).containsExactly(
            EventData.ConfirmActionLine("BOLUS", "Bolus: 1.00 U"),
            EventData.ConfirmActionLine("CARBS", "Carbs: 10 g")
        ).inOrder()
    }
    @Test fun `bolus precheck rejected by the relay becomes a sendError to the watch`() = runTest {
        whenever(batchExecutor.prepare(any(), any(), any())).thenReturn(ActionProgress.Rejected(FailureReason.ExecutionFailed, "boom"))
        val sent = capturedConfirm { sut.handleBolusPreCheck(EventData.ActionBolusPreCheck(insulin = 1.0, carbs = 0)) }
        assertThat(sent.returnCommand).isInstanceOf(EventData.Error::class.java)
        assertThat(sent.message).isEqualTo("boom")
    }
    @Test fun `insulin bolus on a client relays to the master instead of a local refusal`() = runTest {
        whenever(config.AAPSCLIENT).thenReturn(true)
        // Master offline → the role-transparent relay returns NotReachable (the gate moved inside BatchExecutor).
        whenever(batchExecutor.prepare(any(), any(), any())).thenReturn(ActionProgress.Rejected(FailureReason.NotReachable))
        val sent = capturedConfirm { sut.handleBolusPreCheck(EventData.ActionBolusPreCheck(insulin = 1.0, carbs = 0)) }
        // No blanket local refusal any more — the handler attempts the relay; it did NOT go to the local executor.
        verifyBlocking(batchExecutor) { prepare(any(), any(), any()) }
        verifyBlocking(masterActionExecutor, never()) { prepareBatch(any(), anyOrNull()) }
        assertThat(sent.returnCommand).isInstanceOf(EventData.Error::class.java)
    }
    @Test fun `carbs-only bolus also relays through the role-transparent executor`() = runTest {
        whenever(config.AAPSCLIENT).thenReturn(true)
        stubBatchPrepared(7L, lines = listOf(ConfirmationLine(ConfirmationRole.CARBS, "Carbs: 10 g")))
        val confirm = capturedConfirm { sut.handleBolusPreCheck(EventData.ActionBolusPreCheck(insulin = 0.0, carbs = 10)) }
        verifyBlocking(batchExecutor) { prepare(any(), any(), any()) }
        assertThat(confirm.returnCommand).isEqualTo(EventData.ActionBolusConfirmed(7L))
    }
    // --- Watch-on-client feedback: ContactingMaster spinner + deferred confirm (no false success) ---
    @Test fun `bolus precheck on a client emits ContactingMaster and defers the confirm`() = runTest {
        whenever(config.AAPSCLIENT).thenReturn(true)
        stubBatchPrepared(1L, lines = listOf(ConfirmationLine(ConfirmationRole.BOLUS, "Bolus: 1.0 U")))
        val events = captureAll { sut.handleBolusPreCheck(EventData.ActionBolusPreCheck(insulin = 1.0, carbs = 0)) }
        // Spinner emitted before the round-trip; the confirm is deferred so the watch won't flash a false success.
        assertThat(events.any { it is EventData.ContactingMaster }).isTrue()
        assertThat(events.filterIsInstance<EventData.ConfirmAction>().single().deferConfirm).isTrue()
    }
    @Test fun `bolus precheck on a master does not contact but defers the confirm`() = runTest {
        // config.AAPSCLIENT defaults to false → local instant prepare, so no spinner before the confirm. The confirm
        // is deferred all the same: the watch shows the success only when the phone says that it took the command.
        stubBatchPrepared(1L, lines = listOf(ConfirmationLine(ConfirmationRole.BOLUS, "Bolus: 1.0 U")))
        val events = captureAll { sut.handleBolusPreCheck(EventData.ActionBolusPreCheck(insulin = 1.0, carbs = 0)) }
        assertThat(events.none { it is EventData.ContactingMaster }).isTrue()
        assertThat(events.filterIsInstance<EventData.ConfirmAction>().single().deferConfirm).isTrue()
    }
    @Test fun `a confirm that the master applied tells the watch so`() {
        // config.AAPSCLIENT defaults to false. eCarbs has no extra step after the commit, so only the answer is sent.
        runBlocking { whenever(batchExecutor.commit(any(), any(), any(), any())).thenReturn(ActionProgress.Applied) }
        val delivered = CompletableDeferred<Unit>()
        val job = collectMobileToWear { if (it is EventData.RemoteDelivered) delivered.complete(Unit) }
        rxBus.send(EventData.ActionECarbsConfirmed(5L))
        runBlocking { withTimeout(2000) { delivered.await() } }
        job.cancel()
    }
    @Test fun `a confirm that the master refused shows an error and no success on the watch`() {
        runBlocking { whenever(batchExecutor.commit(any(), any(), any(), any())).thenReturn(ActionProgress.Rejected(FailureReason.NoPendingBolus, "gone")) }
        val error = CompletableDeferred<EventData.ConfirmAction>()
        // The collector runs on the thread that sends, the assert on the test thread
        val delivered = AtomicBoolean(false)
        val job = collectMobileToWear {
            if (it is EventData.RemoteDelivered) delivered.set(true)
            if (it is EventData.ConfirmAction) error.complete(it)
        }
        rxBus.send(EventData.ActionECarbsConfirmed(5L))
        val sent = runBlocking { withTimeout(2000) { error.await() } }
        job.cancel()
        assertThat(sent.returnCommand).isInstanceOf(EventData.Error::class.java)
        assertThat(sent.message).isEqualTo("gone")
        assertThat(delivered.get()).isFalse()
    }
    @Test fun `bolus confirm relays the parked id through BatchExecutor commit`() {
        // The confirm runs through the async onEvent chain → timeout-verify (mirrors the other wiring tests).
        runBlocking { whenever(batchExecutor.commit(any(), any(), any(), any())).thenReturn(ActionProgress.Applied) }
        rxBus.send(EventData.ActionBolusConfirmed(5L))
        verifyBlocking(batchExecutor, timeout(2000)) { commit(eq(5L), any(), any(), any()) }
    }
    @Test fun `ecarbs precheck maps to a fixed carbs-only bolus carrying offset plus duration with an ECarbs confirm`() = runTest {
        stubBatchPrepared(
            99L,
            lines = listOf(ConfirmationLine(ConfirmationRole.CARBS, "Carbs: 20 g"), ConfirmationLine(ConfirmationRole.NORMAL, "Duration: 3 h"))
        )
        val confirm = capturedConfirm { sut.handleECarbsPreCheck(EventData.ActionECarbsPreCheck(carbs = 20, carbsTimeShift = 15, duration = 3)) }
        val captor = argumentCaptor<List<BatchAction>>()
        verifyBlocking(batchExecutor) { prepare(captor.capture(), any(), any()) }
        val bolus = captor.firstValue.single() as BatchAction.Bolus
        assertThat(bolus.insulin).isEqualTo(0.0)
        assertThat(bolus.carbs).isEqualTo(20)
        assertThat(bolus.carbsTimeOffsetMinutes).isEqualTo(15)
        assertThat(bolus.carbsDurationHours).isEqualTo(3)
        assertThat(confirm.returnCommand).isEqualTo(EventData.ActionECarbsConfirmed(99L))
        assertThat(confirm.lines).containsExactly(
            EventData.ConfirmActionLine("CARBS", "Carbs: 20 g"),
            EventData.ConfirmActionLine("NORMAL", "Duration: 3 h")
        ).inOrder()
    }
    // --- Temp target (fully unified onto the shared prepareBatch/confirm + applyTempTarget path) -----------
    @Test fun `manual temp target relays a TempTarget batch and ships its bolusId + master lines`() = runTest {
        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MGDL)
        stubBatchPrepared(555L, lines = listOf(ConfirmationLine(ConfirmationRole.NORMAL, "Temporary target: 100 – 120 mg/dl (30 mins)")))
        val confirm = capturedConfirm {
            sut.handleTempTargetPreCheck(
                EventData.ActionTempTargetPreCheck(EventData.ActionTempTargetPreCheck.TempTargetCommand.MANUAL, isMgdl = true, duration = 30, low = 100.0, high = 120.0)
            )
        }
        // Routed through the role-transparent BatchExecutor (mg/dL range, reason WEAR) → the MASTER applies it via
        // applyTempTarget (local on master, BatchPrepare round-trip on a client); the wear ✓ commits by bolusId.
        verifyBlocking(batchExecutor) { prepare(eq(listOf(BatchAction.TempTarget(TT.Reason.WEAR.text, 100.0, 120.0, 30, 0))), any(), any()) }
        assertThat(confirm.returnCommand).isEqualTo(EventData.ActionTempTargetConfirmed(555L))
        assertThat(confirm.lines).containsExactly(EventData.ConfirmActionLine("NORMAL", "Temporary target: 100 – 120 mg/dl (30 mins)"))
    }
    @Test fun `cancel temp target relays a zero-duration TempTarget batch`() = runTest {
        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MGDL)
        stubBatchPrepared(7L, lines = listOf(ConfirmationLine(ConfirmationRole.NORMAL, "Temporary target: Cancel")))
        val confirm = capturedConfirm {
            sut.handleTempTargetPreCheck(EventData.ActionTempTargetPreCheck(EventData.ActionTempTargetPreCheck.TempTargetCommand.CANCEL))
        }
        verifyBlocking(batchExecutor) { prepare(eq(listOf(BatchAction.TempTarget(TT.Reason.WEAR.text, 0.0, 0.0, 0, 0))), any(), any()) }
        assertThat(confirm.returnCommand).isEqualTo(EventData.ActionTempTargetConfirmed(7L))
    }
    @Test fun `manual temp target with mismatched units sends an error, not a relay`() = runTest {
        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MGDL) // profile mg/dL but the action says mmol
        val sent = capturedConfirm {
            sut.handleTempTargetPreCheck(
                EventData.ActionTempTargetPreCheck(EventData.ActionTempTargetPreCheck.TempTargetCommand.MANUAL, isMgdl = false, duration = 30, low = 5.5, high = 6.5)
            )
        }
        verifyBlocking(batchExecutor, never()) { prepare(any(), any(), any()) }
        assertThat(sent.returnCommand).isInstanceOf(EventData.Error::class.java)
    }
    // --- Temp target presets for the picker on the watch ---------------------------------------------------
    /** The fixed "eating soon" preset, then one preset of the wearer, as the phone stores them. */
    private fun stubPresets() {
        val presets = listOf(
            TTPreset(id = "eatingsoon", reason = TT.Reason.EATING_SOON, targetValue = 90.0, duration = 45 * 60_000L, isDeletable = false),
            TTPreset(id = "abc", name = "Bike", reason = TT.Reason.CUSTOM, targetValue = 140.0, duration = 90 * 60_000L)
        )
        whenever(preferences.get(StringNonKey.TempTargetPresets)).thenReturn(presets.toJson())
    }
    @Test fun `a preset by its id relays the target and the duration of that preset`() = runTest {
        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MGDL)
        stubPresets()
        stubBatchPrepared(9L, lines = listOf(ConfirmationLine(ConfirmationRole.NORMAL, "Temporary target: 140 mg/dl (90 mins)")))
        val confirm = capturedConfirm {
            sut.handleTempTargetPreCheck(
                EventData.ActionTempTargetPreCheck(EventData.ActionTempTargetPreCheck.TempTargetCommand.PRESET_ID, presetId = "abc")
            )
        }
        verifyBlocking(batchExecutor) { prepare(eq(listOf(BatchAction.TempTarget(TT.Reason.CUSTOM.text, 140.0, 140.0, 90, 0))), any(), any()) }
        assertThat(confirm.returnCommand).isEqualTo(EventData.ActionTempTargetConfirmed(9L))
    }
    @Test fun `a preset id that the phone no longer has sends an error and no relay`() = runTest {
        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MGDL)
        stubPresets()
        val sent = capturedConfirm {
            sut.handleTempTargetPreCheck(
                EventData.ActionTempTargetPreCheck(EventData.ActionTempTargetPreCheck.TempTargetCommand.PRESET_ID, presetId = "gone")
            )
        }
        verifyBlocking(batchExecutor, never()) { prepare(any(), any(), any()) }
        assertThat(sent.returnCommand).isInstanceOf(EventData.Error::class.java)
    }
    @Test fun `the preset list goes to the watch in the order of the phone`() {
        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MMOL)
        stubPresets()
        whenever(rh.gs(CoreUiStrings.eatingsoon)).thenReturn("Eating Soon")
        // The targets as the phone writes them in its own unit, as in the status it sends
        val eatingSoonTarget = profileUtil.toTargetRangeString(90.0, 90.0, GlucoseUnit.MGDL, GlucoseUnit.MMOL)
        val bikeTarget = profileUtil.toTargetRangeString(140.0, 140.0, GlucoseUnit.MGDL, GlucoseUnit.MMOL)
        val sent = captureAll { sut.sendTempTargetPresets() }
        assertThat(sent).containsExactly(
            EventData.TempTargetPresetList(
                arrayListOf(
                    // A fixed preset has no stored name: the phone sends the name it shows
                    EventData.TempTargetPresetList.PresetEntry("eatingsoon", "Eating Soon", eatingSoonTarget, 45, EventData.TempTargetPresetList.Kind.EATING_SOON),
                    EventData.TempTargetPresetList.PresetEntry("abc", "Bike", bikeTarget, 90, EventData.TempTargetPresetList.Kind.CUSTOM)
                )
            )
        )
        assertThat(eatingSoonTarget).isNotEqualTo(bikeTarget)
    }
    // --- Profile switch (unified onto the shared prepareBatch/confirm + applyProfileSwitch path) -----------
    @Test fun `profile switch precheck relays a ProfileSwitch batch and ships its bolusId + master lines`() = runTest {
        stubBatchPrepared(321L, lines = listOf(ConfirmationLine(ConfirmationRole.PRIMARY, "Profile: Test")))
        val confirm = capturedConfirm {
            sut.handleProfileSwitchPreCheck(EventData.ActionProfileSwitchPreCheck(timeShift = 2, percentage = 120, duration = 60))
        }
        // The wear command maps to a single ProfileSwitch batch action; the MASTER validates/parks and the ✓ commits by bolusId.
        verifyBlocking(batchExecutor) { prepare(eq(listOf(BatchAction.ProfileSwitch(120, 2, 60))), any(), any()) }
        assertThat(confirm.returnCommand).isEqualTo(EventData.ActionProfileSwitchConfirmed(321L))
        assertThat(confirm.lines).containsExactly(EventData.ConfirmActionLine("PRIMARY", "Profile: Test"))
    }
    @Test fun `profile switch precheck rejected by the relay becomes a sendError to the watch`() = runTest {
        whenever(batchExecutor.prepare(any(), any(), any())).thenReturn(ActionProgress.Rejected(FailureReason.ExecutionFailed, "no profile"))
        val sent = capturedConfirm { sut.handleProfileSwitchPreCheck(EventData.ActionProfileSwitchPreCheck(timeShift = 0, percentage = 100, duration = 30)) }
        assertThat(sent.returnCommand).isInstanceOf(EventData.Error::class.java)
        assertThat(sent.message).isEqualTo("no profile")
    }
    @Test fun `profile switch precheck with a profile name relays that name`() = runTest {
        stubBatchPrepared(322L, lines = listOf(ConfirmationLine(ConfirmationRole.PRIMARY, "Profile: Night")))
        capturedConfirm {
            sut.handleProfileSwitchPreCheck(EventData.ActionProfileSwitchPreCheck(timeShift = 0, percentage = 100, duration = 0, profileName = "Night"))
        }
        // The master finds the profile by this name in its store, and refuses a name it does not have
        verifyBlocking(batchExecutor) { prepare(eq(listOf(BatchAction.ProfileSwitch(100, 0, 0, profileName = "Night"))), any(), any()) }
    }
    /** The profile that runs now, as the database hands it out */
    private fun runningProfile(name: String, percentage: Int, timeshiftHours: Int): EPS =
        mock<EPS>().also {
            whenever(it.originalProfileName).thenReturn(name)
            whenever(it.originalPercentage).thenReturn(percentage)
            whenever(it.originalTimeshift).thenReturn(T.hours(timeshiftHours.toLong()).msecs())
        }
    @Test fun `profile switch request answers with the stored profiles and the one that runs`() = runTest {
        val store = mock<ProfileStore>().also { whenever(it.getProfileList()).thenReturn(arrayListOf<CharSequence>("Day", "Night")) }
        whenever(profileRepository.profile).thenReturn(MutableStateFlow(store))
        // Built before the stubbing call: a mock made inside thenReturn() is a stubbing inside a stubbing
        val running = runningProfile("Day", percentage = 110, timeshiftHours = 1)
        whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(any())).thenReturn(running)

        val sent = captureAll { sut.handleProfileSwitchSendInitialData(EventData.ActionProfileSwitchSendInitialData.Use.OPEN_FROM_MENU) }

        assertThat(sent).containsExactly(
            EventData.ActionProfileSwitchOpenActivity(timeShift = 1, percentage = 110, duration = 0, profiles = listOf("Day", "Night"),
                profile = ProfileInfo(name = "Day", percentage = 110, timeshiftHours = 1, endTime = null, returnsTo = null),
                // Back to the watch, which then knows what to do with the answer
                use = EventData.ActionProfileSwitchSendInitialData.Use.OPEN_FROM_MENU
            )
        )
    }
    @Test fun `profile switch request without a profile store still answers with the profile that runs`() = runTest {
        whenever(profileRepository.profile).thenReturn(MutableStateFlow(null))
        val running = runningProfile("Day", percentage = 100, timeshiftHours = 0)
        whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(any())).thenReturn(running)

        val sent = captureAll { sut.handleProfileSwitchSendInitialData(EventData.ActionProfileSwitchSendInitialData.Use.OPEN) }

        assertThat(sent).containsExactly(
            EventData.ActionProfileSwitchOpenActivity(timeShift = 0, percentage = 100, duration = 0, profiles = emptyList(),
                profile = ProfileInfo(name = "Day", percentage = 100, timeshiftHours = 0, endTime = null, returnsTo = null)
            )
        )
    }
    @Test fun `profile switch request without a running profile answers with an error`() = runTest {
        whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(any())).thenReturn(null)

        val sent = capturedConfirm { sut.handleProfileSwitchSendInitialData(EventData.ActionProfileSwitchSendInitialData.Use.OPEN) }

        assertThat(sent.returnCommand).isInstanceOf(EventData.Error::class.java)
    }
    @Test fun `a refresh of the open picker without a running profile sends nothing`() = runTest {
        // The picker asked by itself, so the wearer must not get an error screen for it
        whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(any())).thenReturn(null)

        val sent = captureAll { sut.handleProfileSwitchSendInitialData(EventData.ActionProfileSwitchSendInitialData.Use.REFRESH) }

        assertThat(sent).isEmpty()
    }
    /** The watch asks as [use] while the profile "Day" is in force. */
    private suspend fun watchAsksForProfileData(use: EventData.ActionProfileSwitchSendInitialData.Use) {
        whenever(profileRepository.profile).thenReturn(MutableStateFlow(null))
        val before = runningProfile("Day", percentage = 100, timeshiftHours = 0)
        whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(any())).thenReturn(before)
        captureAll { sut.handleProfileSwitchSendInitialData(use) }
    }
    @Test fun `after a refresh of the open picker a change of the profile in force sends the new data`() = runTest {
        // The picker asks when the wearer comes back to it. The pump takes the switch some seconds later.
        watchAsksForProfileData(EventData.ActionProfileSwitchSendInitialData.Use.REFRESH)
        val after = runningProfile("Night", percentage = 120, timeshiftHours = 0)
        whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(any())).thenReturn(after)

        val sent = captureAll { sut.onProfileSwitchChanged() }

        assertThat(sent).containsExactly(
            EventData.ActionProfileSwitchOpenActivity(timeShift = 0, percentage = 120, duration = 0, profiles = emptyList(),
                profile = ProfileInfo(name = "Night", percentage = 120, timeshiftHours = 0, endTime = null, returnsTo = null),
                use = EventData.ActionProfileSwitchSendInitialData.Use.REFRESH
            )
        )
    }
    @Test fun `a refresh gets no answer while the pump does not have the requested switch, and the data when it has`() = runTest {
        // The wearer confirmed a switch and is back on the picker. The effective switch "Day" is from before the
        // request. An answer now would be "Day" without its end, which looks like a switch with no end.
        val before = runningProfile("Day", percentage = 115, timeshiftHours = 1)
        whenever(before.timestamp).thenReturn(now - T.mins(10).msecs())
        whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(any())).thenReturn(before)
        whenever(persistenceLayer.getProfileSwitchActiveAt(any())).thenReturn(profileSwitch.copy(timestamp = now - 2_000L))
        whenever(profileRepository.profile).thenReturn(MutableStateFlow(null))

        val answer = captureAll { sut.handleProfileSwitchSendInitialData(EventData.ActionProfileSwitchSendInitialData.Use.REFRESH) }

        assertThat(answer).isEmpty()

        // The pump took the switch: the effective switch is the new profile now
        val after = runningProfile("Night", percentage = 100, timeshiftHours = 0)
        whenever(after.timestamp).thenReturn(now)
        whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(any())).thenReturn(after)

        val pushed = captureAll { sut.onProfileSwitchChanged() }

        assertThat(pushed).containsExactly(
            EventData.ActionProfileSwitchOpenActivity(timeShift = 0, percentage = 100, duration = 0, profiles = emptyList(),
                profile = ProfileInfo(name = "Night", percentage = 100, timeshiftHours = 0, endTime = null, returnsTo = null),
                use = EventData.ActionProfileSwitchSendInitialData.Use.REFRESH
            )
        )
    }
    @Test fun `the picker that opens gets its data also while the pump does not have the requested switch`() = runTest {
        // Only the picker that is open can keep what it shows. A picker that opens needs an answer.
        val before = runningProfile("Day", percentage = 115, timeshiftHours = 1)
        whenever(before.timestamp).thenReturn(now - T.mins(10).msecs())
        whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(any())).thenReturn(before)
        whenever(persistenceLayer.getProfileSwitchActiveAt(any())).thenReturn(profileSwitch.copy(timestamp = now - 2_000L, duration = T.mins(30).msecs()))
        whenever(profileRepository.profile).thenReturn(MutableStateFlow(null))

        val sent = captureAll { sut.handleProfileSwitchSendInitialData(EventData.ActionProfileSwitchSendInitialData.Use.OPEN_FROM_MENU) }

        // The profile in force, without the end of the switch that the pump does not have yet
        assertThat((sent.single() as EventData.ActionProfileSwitchOpenActivity).profile)
            .isEqualTo(ProfileInfo(name = "Day", percentage = 115, timeshiftHours = 1, endTime = null, returnsTo = null))
    }
    @Test fun `a change of the profile in force sends nothing to a watch that asked as a watch without the picker does`() = runTest {
        // OPEN is what a watch from before the profile picker sends. It would open the dialog for this message.
        watchAsksForProfileData(EventData.ActionProfileSwitchSendInitialData.Use.OPEN)

        val sent = captureAll { sut.onProfileSwitchChanged() }

        assertThat(sent).isEmpty()
    }
    @Test fun `a picker that the menu opened gets the new data without a refresh request first`() = runTest {
        // A switch waits for the pump when the picker opens. The picker asks for a refresh only when it shows again,
        // so without this it kept the profile from before the switch.
        watchAsksForProfileData(EventData.ActionProfileSwitchSendInitialData.Use.OPEN_FROM_MENU)
        val after = runningProfile("Night", percentage = 100, timeshiftHours = 0)
        whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(any())).thenReturn(after)

        val sent = captureAll { sut.onProfileSwitchChanged() }

        assertThat((sent.single() as EventData.ActionProfileSwitchOpenActivity).profile?.name).isEqualTo("Night")
        assertThat((sent.single() as EventData.ActionProfileSwitchOpenActivity).use).isEqualTo(EventData.ActionProfileSwitchSendInitialData.Use.REFRESH)
    }
    @Test fun `a change of the profile in force sends nothing when the refresh was five minutes ago`() = runTest {
        watchAsksForProfileData(EventData.ActionProfileSwitchSendInitialData.Use.REFRESH)
        whenever(dateUtil.now()).thenReturn(now + T.mins(5).msecs())

        val sent = captureAll { sut.onProfileSwitchChanged() }

        assertThat(sent).isEmpty()
    }
    // --- Running mode (unified onto the shared negotiate → prepareBatch/confirm + applyRunningMode path) ---
    /** Negotiate the available modes and return the master-issued nonce + the wear-tile list (to pick an index). */
    private suspend fun negotiateRunningModes(allowed: List<RM.Mode>): EventData.RunningModeList {
        whenever(pump.pumpDescription).thenReturn(PumpDescription())
        whenever(profileFunction.isProfileValid(any())).thenReturn(true)
        whenever(loop.allowedNextModes()).thenReturn(allowed)
        var list: EventData.RunningModeList? = null
        val job = collectMobileToWear { (it as? EventData.RunningModeList)?.let { l -> list = l } }
        sut.handleAvailableRunningModes()
        job.cancel()
        return list!!
    }
    @Test fun `running mode selected relays a RunningMode batch and ships its bolusId + master lines`() = runTest {
        val list = negotiateRunningModes(listOf(RM.Mode.CLOSED_LOOP, RM.Mode.OPEN_LOOP))
        val idx = list.states.indexOfFirst { it.state == AvailableRunningMode.RunningMode.LOOP_CLOSED }
        stubBatchPrepared(555L, lines = listOf(ConfirmationLine(ConfirmationRole.PRIMARY, "Running mode: Closed Loop")))
        val confirm = capturedConfirm { sut.handleRunningModeSelected(EventData.RunningModeSelected(list.timeStamp, idx, null)) }
        // The selected tile maps to a single RunningMode batch action; the MASTER re-validates/parks and the ✓ commits by bolusId.
        verifyBlocking(batchExecutor) { prepare(eq(listOf(BatchAction.RunningMode(RM.Mode.CLOSED_LOOP, 0))), any(), any()) }
        assertThat(confirm.returnCommand).isEqualTo(EventData.RunningModeConfirmed(555L))
        assertThat(confirm.lines).containsExactly(EventData.ConfirmActionLine("PRIMARY", "Running mode: Closed Loop"))
    }
    @Test fun `running mode selected with a stale nonce is rejected before the relay`() = runTest {
        negotiateRunningModes(listOf(RM.Mode.CLOSED_LOOP))
        val sent = capturedConfirm { sut.handleRunningModeSelected(EventData.RunningModeSelected(timeStamp = 1L, index = 0, duration = null)) }
        assertThat(sent.returnCommand).isInstanceOf(EventData.Error::class.java)
        verifyBlocking(batchExecutor, never()) { prepare(any(), any(), any()) }
    }
    @Test fun `running mode selected with the mode that the list has at that position is relayed`() = runTest {
        val list = negotiateRunningModes(listOf(RM.Mode.CLOSED_LOOP, RM.Mode.OPEN_LOOP))
        val idx = list.states.indexOfFirst { it.state == AvailableRunningMode.RunningMode.LOOP_OPEN }
        stubBatchPrepared(556L, lines = listOf(ConfirmationLine(ConfirmationRole.PRIMARY, "Running mode: Open Loop")))
        val confirm = capturedConfirm {
            sut.handleRunningModeSelected(EventData.RunningModeSelected(list.timeStamp, idx, null, AvailableRunningMode.RunningMode.LOOP_OPEN))
        }
        verifyBlocking(batchExecutor) { prepare(eq(listOf(BatchAction.RunningMode(RM.Mode.OPEN_LOOP, 0))), any(), any()) }
        assertThat(confirm.returnCommand).isEqualTo(EventData.RunningModeConfirmed(556L))
    }
    @Test fun `running mode selected with another mode than the list has at that position is rejected before the relay`() = runTest {
        // The newest time stamp with a position from an older list (#5888): the wearer picked LGS, and the position
        // now holds Open Loop. The phone must not ask the wearer to confirm Open Loop.
        val list = negotiateRunningModes(listOf(RM.Mode.CLOSED_LOOP, RM.Mode.OPEN_LOOP))
        val idx = list.states.indexOfFirst { it.state == AvailableRunningMode.RunningMode.LOOP_OPEN }
        val sent = capturedConfirm {
            sut.handleRunningModeSelected(EventData.RunningModeSelected(list.timeStamp, idx, null, AvailableRunningMode.RunningMode.LOOP_LGS))
        }
        assertThat(sent.returnCommand).isInstanceOf(EventData.Error::class.java)
        verifyBlocking(batchExecutor, never()) { prepare(any(), any(), any()) }
    }
    @Test fun `running mode confirmed commits the parked bolusId via the relay`() = runTest {
        // The post-confirm tile refresh short-circuits when no profile is valid (no pumpDescription stub needed).
        whenever(batchExecutor.commit(any(), any(), any(), any())).thenReturn(ActionProgress.Applied)
        whenever(profileFunction.isProfileValid(any())).thenReturn(false)
        sut.handleRunningModeConfirmed(EventData.RunningModeConfirmed(777L))
        verifyBlocking(batchExecutor) { commit(eq(777L), eq(Sources.Wear), any(), any()) }
    }
    // --- Full wizard (unified onto the shared prepareWizard/confirm + master-authored lines) ---------------
    @Test fun `wizard precheck relays via WizardExecutor and ships its bolusId + master lines`() = runTest {
        // The full watch wizard recomputes through the role-transparent WizardExecutor (master→local prepareWizard /
        // client→WizardPrepare round-trip), rendering the master-authored lines (no bespoke WizardResultActivity).
        val ads = mock<AutosensDataStore>()
        whenever(iobCobCalculator.ads).thenReturn(ads)
        whenever(ads.actualBg()).thenReturn(mock()) // BG present (the caller supplies inputs.bg; null-checked here)
        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MGDL)
        whenever(preferences.get(any<BooleanKey>())).thenReturn(true) // WearWizard* toggles
        stubWizardPrepared(555L, lines = listOf(ConfirmationLine(ConfirmationRole.BOLUS, "Bolus: 1.50 U")))
        val confirm = capturedConfirm { sut.handleWizardPreCheck(EventData.ActionWizardPreCheck(carbs = 30, percentage = 100)) }
        verifyBlocking(wizardExecutor) { prepare(any<WizardExecutor.WizardSource.Manual>(), any()) }
        assertThat(confirm.returnCommand).isEqualTo(EventData.ActionWizardConfirmed(555L))
        assertThat(confirm.lines).containsExactly(EventData.ConfirmActionLine("BOLUS", "Bolus: 1.50 U"))
    }
    @Test fun `wizard precheck with no master BG sends an error without reaching the relay`() = runTest {
        val ads = mock<AutosensDataStore>()
        whenever(iobCobCalculator.ads).thenReturn(ads)
        whenever(ads.actualBg()).thenReturn(null)
        val sent = capturedConfirm { sut.handleWizardPreCheck(EventData.ActionWizardPreCheck(carbs = 0, percentage = 100)) }
        assertThat(sent.returnCommand).isInstanceOf(EventData.Error::class.java)
        verifyBlocking(wizardExecutor, never()) { prepare(any(), any()) }
    }
    @Test fun `wizard precheck with a meal type splits the grams into carbs now and eCarbs`() = runTest {
        // The watch sends the total and the type. The phone splits like its own wizard: pizza = 80 % now,
        // 35 % as eCarbs after 60 min over 3 h. A watch without the type sends none, and bread keeps all carbs now.
        val ads = mock<AutosensDataStore>()
        whenever(iobCobCalculator.ads).thenReturn(ads)
        whenever(ads.actualBg()).thenReturn(mock())
        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MGDL)
        whenever(preferences.get(any<BooleanKey>())).thenReturn(true)
        stubWizardPrepared(555L, lines = emptyList())
        capturedConfirm { sut.handleWizardPreCheck(EventData.ActionWizardPreCheck(carbs = 65, percentage = 100, carbsType = CarbsType.PIZZA)) }
        val captor = argumentCaptor<WizardExecutor.WizardSource>()
        verifyBlocking(wizardExecutor) { prepare(captor.capture(), any()) }
        val inputs = (captor.firstValue as WizardExecutor.WizardSource.Manual).inputs
        assertThat(inputs.carbs).isEqualTo(52)
        assertThat(inputs.eCarbsGrams).isEqualTo(22)
        assertThat(inputs.eCarbsDelayMinutes).isEqualTo(60)
        assertThat(inputs.eCarbsDurationHours).isEqualTo(3)
    }

    @Test fun `wizard precheck with a carb time starts the eat reminder and moves the eCarbs with the meal`() = runTest {
        // The watch's carb time page: the carbs come 15 min later and the alarm is on. The eCarbs of the
        // meal type start relative to the meal, as on the phone (60 + 15).
        val ads = mock<AutosensDataStore>()
        whenever(iobCobCalculator.ads).thenReturn(ads)
        whenever(ads.actualBg()).thenReturn(mock())
        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MGDL)
        whenever(preferences.get(any<BooleanKey>())).thenReturn(true)
        stubWizardPrepared(555L, lines = emptyList())
        capturedConfirm { sut.handleWizardPreCheck(EventData.ActionWizardPreCheck(carbs = 65, percentage = 100, carbsType = CarbsType.PIZZA, carbTime = 15, alarm = true)) }
        val captor = argumentCaptor<WizardExecutor.WizardSource>()
        verifyBlocking(wizardExecutor) { prepare(captor.capture(), any()) }
        val inputs = (captor.firstValue as WizardExecutor.WizardSource.Manual).inputs
        assertThat(inputs.carbTime).isEqualTo(15)
        assertThat(inputs.alarm).isTrue()
        assertThat(inputs.eCarbsDelayMinutes).isEqualTo(75)
    }

    @Test fun `wizard precheck drops the alarm when the carbs are not later`() = runTest {
        // Nothing to wait for: the alarm only counts with a carb time in the future.
        val ads = mock<AutosensDataStore>()
        whenever(iobCobCalculator.ads).thenReturn(ads)
        whenever(ads.actualBg()).thenReturn(mock())
        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MGDL)
        whenever(preferences.get(any<BooleanKey>())).thenReturn(true)
        stubWizardPrepared(555L, lines = emptyList())
        capturedConfirm { sut.handleWizardPreCheck(EventData.ActionWizardPreCheck(carbs = 30, percentage = 100, carbTime = 0, alarm = true)) }
        val captor = argumentCaptor<WizardExecutor.WizardSource>()
        verifyBlocking(wizardExecutor) { prepare(captor.capture(), any()) }
        val inputs = (captor.firstValue as WizardExecutor.WizardSource.Manual).inputs
        assertThat(inputs.carbTime).isEqualTo(0)
        assertThat(inputs.alarm).isFalse()
    }
    // --- QuickWizard tile modes (branch on entry.mode() exactly like the phone's MainViewModel) -----------
    //
    // The wear QuickWizard handler used to ALWAYS recompute via WizardExecutor, so a fixed INSULIN button
    // computed a wizard dose and a CARBS-only button could deliver correction insulin. It now branches:
    // INSULIN/CARBS → fixed BatchExecutor bolus (ActionBolusConfirmed); WIZARD → recompute (ActionWizardConfirmed).
    /** A mocked synced [QuickWizardEntry] resolved by [guid], with the given mode + fixed amounts. */
    private fun stubQuickWizard(guid: String, mode: QuickWizardMode, insulin: Double = 0.0, carbs: Int = 0, text: String = "QW"): QuickWizardEntry {
        val entry = mock<QuickWizardEntry>()
        whenever(entry.mode()).thenReturn(mode)
        whenever(entry.insulin()).thenReturn(insulin)
        whenever(entry.carbs()).thenReturn(carbs)
        whenever(entry.buttonText()).thenReturn(text)
        whenever(quickWizard.get(guid)).thenReturn(entry)
        return entry
    }
    @Test fun `quick wizard INSULIN mode relays a fixed insulin batch with an ActionBolusConfirmed`() = runTest {
        stubQuickWizard("g1", QuickWizardMode.INSULIN, insulin = 1.5, text = "Bolus")
        stubBatchPrepared(11L, lines = listOf(ConfirmationLine(ConfirmationRole.BOLUS, "Bolus: 1.50 U")))
        val confirm = capturedConfirm { sut.handleQuickWizardPreCheck(EventData.ActionQuickWizardPreCheck("g1")) }
        val captor = argumentCaptor<List<BatchAction>>()
        verifyBlocking(batchExecutor) { prepare(captor.capture(), any(), any()) }
        val bolus = captor.firstValue.single() as BatchAction.Bolus
        assertThat(bolus.insulin).isEqualTo(1.5)
        assertThat(bolus.carbs).isEqualTo(0)
        assertThat(bolus.quickWizardGuid).isEqualTo("g1") // the MASTER marks the entry used on commit via this guid (SOT)
        // A fixed button must NOT recompute the wizard (the bug).
        verifyBlocking(wizardExecutor, never()) { prepare(any(), any()) }
        assertThat(confirm.returnCommand).isEqualTo(EventData.ActionBolusConfirmed(11L))
    }
    @Test fun `quick wizard CARBS mode relays a fixed carbs batch with an ActionBolusConfirmed`() = runTest {
        stubQuickWizard("g2", QuickWizardMode.CARBS, carbs = 20, text = "Carbs")
        stubBatchPrepared(12L, lines = listOf(ConfirmationLine(ConfirmationRole.CARBS, "Carbs: 20 g")))
        val confirm = capturedConfirm { sut.handleQuickWizardPreCheck(EventData.ActionQuickWizardPreCheck("g2")) }
        val captor = argumentCaptor<List<BatchAction>>()
        verifyBlocking(batchExecutor) { prepare(captor.capture(), any(), any()) }
        val bolus = captor.firstValue.single() as BatchAction.Bolus
        // Carbs-only: zero insulin (the wizard recompute could have injected a correction bolus).
        assertThat(bolus.insulin).isEqualTo(0.0)
        assertThat(bolus.carbs).isEqualTo(20)
        assertThat(bolus.quickWizardGuid).isEqualTo("g2") // the MASTER marks the entry used on commit via this guid (SOT)
        verifyBlocking(wizardExecutor, never()) { prepare(any(), any()) }
        assertThat(confirm.returnCommand).isEqualTo(EventData.ActionBolusConfirmed(12L))
    }
    @Test fun `quick wizard WIZARD mode recomputes via WizardExecutor with an ActionWizardConfirmed`() = runTest {
        stubQuickWizard("g3", QuickWizardMode.WIZARD, carbs = 30, text = "Wizard")
        stubWizardPrepared(13L, lines = listOf(ConfirmationLine(ConfirmationRole.BOLUS, "Bolus: 2.00 U")))
        val confirm = capturedConfirm { sut.handleQuickWizardPreCheck(EventData.ActionQuickWizardPreCheck("g3")) }
        verifyBlocking(wizardExecutor) { prepare(any<WizardExecutor.WizardSource.QuickWizard>(), any()) }
        verifyBlocking(batchExecutor, never()) { prepare(any(), any(), any()) }
        assertThat(confirm.returnCommand).isEqualTo(EventData.ActionWizardConfirmed(13L))
    }
    @Test fun `quick wizard with an unknown guid falls through to the wizard path for a proper not-available error`() = runTest {
        // quickWizard.get(guid) returns null (entry deleted/unsynced) → no mode to branch on; route to WizardExecutor,
        // which ships a "quick wizard not available" error rather than silently dropping the tap.
        whenever(quickWizard.get("gone")).thenReturn(null)
        stubWizardPrepared(99L, lines = listOf(ConfirmationLine(ConfirmationRole.BOLUS, "Bolus: 1.00 U")))
        val confirm = capturedConfirm { sut.handleQuickWizardPreCheck(EventData.ActionQuickWizardPreCheck("gone")) }
        verifyBlocking(wizardExecutor) { prepare(any<WizardExecutor.WizardSource.QuickWizard>(), any()) }
        verifyBlocking(batchExecutor, never()) { prepare(any(), any(), any()) }
        assertThat(confirm.returnCommand).isEqualTo(EventData.ActionWizardConfirmed(99L))
    }
    @Test fun `quick wizard fixed-mode tags the batch with the guid and never marks the entry locally`() = runTest {
        // SOT: the guid travels in the batch so the MASTER marks the entry used in confirm(); this device must NOT write
        // the synced QuickWizard pref itself (on a client that pushes it back over the round-trip → "Update settings …
        // Another action is already in progress").
        val entry = stubQuickWizard("g4", QuickWizardMode.INSULIN, insulin = 1.0, text = "Bolus")
        stubBatchPrepared(14L, lines = listOf(ConfirmationLine(ConfirmationRole.BOLUS, "Bolus: 1.00 U")))
        whenever(batchExecutor.commit(any(), any(), any(), any())).thenReturn(ActionProgress.Applied)
        val captor = argumentCaptor<List<BatchAction>>()
        capturedConfirm { sut.handleQuickWizardPreCheck(EventData.ActionQuickWizardPreCheck("g4")) }
        verifyBlocking(batchExecutor) { prepare(captor.capture(), any(), any()) }
        rxBus.send(EventData.ActionBolusConfirmed(14L))
        verifyBlocking(batchExecutor, timeout(2000)) { commit(eq(14L), any(), any(), any()) } // the commit handler ran
        assertThat((captor.firstValue.single() as BatchAction.Bolus).quickWizardGuid).isEqualTo("g4")
        verify(entry, never()).markAsUsed() // …and it did NOT mark locally — the master does, via the guid
    }
    // --- Subscription wiring (the onEvent / onEventSync helpers actually register each type) --------------
    //
    // The tests above drive the handler methods directly. These two instead post the event onto the real
    // RxBus and assert the handler runs — locking in that the helper-based subscriptions in init {} are
    // wired (a dropped subscription is a mechanical refactor error the compiler can't catch).
    @Test fun `onEventSync dispatches a posted SnoozeAlert to its handler`() {
        // Was a bare verify: the test's trampoline io scheduler ran the Rx subscription inline on the
        // posting thread. onEventSync collects a Flow on Dispatchers.IO now, so the handler runs off
        // the posting thread and this needs the timeout verify its onEvent siblings already use.
        // Production behaviour is unchanged - observeOn(aapsSchedulers.io) was never inline there.
        // Delivery itself is not racy: the collector subscribes UNDISPATCHED, so it is registered
        // before send() is reached.
        rxBus.send(EventData.SnoozeAlert(0L))
        verify(uiInteraction, timeout(2000)).stopAlarm("Muted from wear")
    }
    @Test fun `onEventSync dispatches a posted DismissAlert to its handler`() {
        // Dismiss on the watch is Dismiss on the phone: the alarm goes away, on every paired phone
        rxBus.send(EventData.DismissAlert(0L, everywhere = true, source = "bg", key = "glucose"))
        verify(uiInteraction, timeout(2000)).dismissAlarm("Dismissed from wear", "bg", "glucose")
    }
    @Test fun `a swipe on the watch, and Silence of an old watch app, only silence this phone`() {
        rxBus.send(EventData.DismissAlert(0L))
        verify(uiInteraction, timeout(2000)).stopAlarm("Silenced from wear")
        verify(uiInteraction, never()).dismissAlarm(any(), anyOrNull(), anyOrNull())
    }
    @Test fun `a swipe on the watch that names its alarm silences only that one`() {
        rxBus.send(EventData.DismissAlert(0L, source = "bg", key = "glucose"))
        verify(uiInteraction, timeout(2000)).muteAlarm(null, "Swiped on wear", "bg", "glucose")
        verify(uiInteraction, never()).stopAlarm(any())
    }
    @Test fun `onEventSync dispatches a posted MuteAlert to its handler`() {
        rxBus.send(EventData.MuteAlert(0L, minutes = 5, source = "bg", key = "glucose"))
        verify(uiInteraction, timeout(2000)).muteAlarm(5, "Silenced from wear for 5 min", "bg", "glucose")
    }
    @Test fun `onEvent dispatches a posted ActionBolusPreCheck to the suspend handler`() {
        // onEvent wraps the handler in rxCompletable, which runs the coroutine off the posting thread —
        // hence a timeout verify rather than a synchronous capture. The unstubbed prepare() returns the
        // mockito default; we only assert it was reached.
        rxBus.send(EventData.ActionBolusPreCheck(insulin = 1.0, carbs = 10))
        verifyBlocking(batchExecutor, timeout(2000)) { prepare(any(), any(), any()) }
    }
    @Test fun `onEvent dispatches a posted ActionProfileSwitchPreCheck to the handler`() {
        rxBus.send(EventData.ActionProfileSwitchPreCheck(timeShift = 0, percentage = 110, duration = 30))
        verifyBlocking(batchExecutor, timeout(2000)) { prepare(any(), any(), any()) }
    }
    // --- Wear control gate (issue #5215) ------------------------------------------------------------------
    //
    // "Wear control" used to be enforced only by the watch UI hiding its buttons. The phone is the device
    // the user flipped the switch on, so it must refuse a therapy command by itself - whatever the watch
    // currently shows - and tell the watch, so no spinner is left hanging.
    @Test fun `with Wear control off a posted therapy command is refused and never reaches the executor`() {
        whenever(preferences.get(BooleanKey.WearControl)).thenReturn(false)
        // The reply comes from the collector on Dispatchers.IO, so wait for it with the same window the wiring tests use.
        val reply = CompletableDeferred<EventData>()
        val job = collectMobileToWear { reply.complete(it) }
        rxBus.send(EventData.ActionBolusPreCheck(insulin = 1.0, carbs = 10))
        val sent = runBlocking { withTimeout(2000) { reply.await() } }
        job.cancel()
        verifyBlocking(batchExecutor, never()) { prepare(any(), any(), any()) }
        assertThat((sent as EventData.ConfirmAction).returnCommand).isInstanceOf(EventData.Error::class.java)
    }
    @Test fun `with Wear control off a read-only request still runs`() {
        // Status, resend, snooze and the like are not control: the watch keeps showing data with the switch off.
        whenever(preferences.get(BooleanKey.WearControl)).thenReturn(false)
        rxBus.send(EventData.SnoozeAlert(0L))
        verify(uiInteraction, timeout(2000)).stopAlarm("Muted from wear")
    }
    @Test fun `rejectIfWearControlOff refuses with an Error reply when off and passes when on`() {
        whenever(preferences.get(BooleanKey.WearControl)).thenReturn(false)
        val refusedEvents = captureAll { assertThat(sut.rejectIfWearControlOff()).isTrue() }
        assertThat((refusedEvents.single() as EventData.ConfirmAction).returnCommand).isInstanceOf(EventData.Error::class.java)

        whenever(preferences.get(BooleanKey.WearControl)).thenReturn(true)
        val passedEvents = captureAll { assertThat(sut.rejectIfWearControlOff()).isFalse() }
        assertThat(passedEvents).isEmpty()
    }
}
