package app.aaps.implementation.queue

import android.content.Context
import android.os.PowerManager
import androidx.compose.ui.text.font.FontWeight
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.CA
import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.data.Block
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.interfaces.alerts.LocalAlertUtils
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOption
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.Profile.ProfileValue
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.BolusProgressState
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.ECarbs
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.Command
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.queue.SmbPause
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventProfileChangeRequested
import app.aaps.core.interfaces.rx.events.EventQueueChanged
import app.aaps.core.interfaces.smsCommunicator.SmsCommunicator
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.ui.CoreUiStrings
import app.aaps.implementation.profile.ProfileSwitchSilentGate
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mock
import org.mockito.kotlin.KArgumentCaptor
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argThat
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeast
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.verification.VerificationMode
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.reflect.KClass
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class CommandQueueImplementationTest : TestBaseWithProfile() {

    /** The switches of two drivers: the queue knows no driver, only the kind of each switch. */
    private enum class TestOption(override val filename: String, override val isPumpEmulator: Boolean) : ExternalOption {
        EMULATED_PUMP("emulated_pump", true),
        EMULATED_SENSOR("emulated_sensor", false)
    }

    @Mock lateinit var constraintChecker: ConstraintsChecker
    @Mock lateinit var powerManager: PowerManager
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var localAlertUtils: LocalAlertUtils
    private val localAlertUtilsProvider: () -> LocalAlertUtils by lazy { { localAlertUtils } }
    @Mock lateinit var smsCommunicator: SmsCommunicator
    private val smsCommunicatorProvider: () -> SmsCommunicator by lazy { { smsCommunicator } }
    @Mock lateinit var commandExecutor: CommandExecutor
    @Mock lateinit var uiInteraction: UiInteraction
    @Mock lateinit var alerts: Alerts
    private val commandExecutorProvider: () -> CommandExecutor by lazy { { commandExecutor } }

    private val testScope = CoroutineScope(Dispatchers.Unconfined)
    private val bolusProgressData by lazy { BolusProgressData(ch, testScope) }
    private val profileSwitchSilentGate = ProfileSwitchSilentGate()
    private val smbPause by lazy { SmbPauseImpl(aapsLogger, dateUtil) }

    class CommandQueueMocked(
        aapsLogger: AAPSLogger,
        rxBus: RxBus,
        rh: TextResolver,
        constraintChecker: ConstraintsChecker,
        profileFunction: ProfileFunction,
        activePlugin: ActivePlugin,
        config: Config,
        dateUtil: DateUtil,
        fabricPrivacy: FabricPrivacy,
        notificationManager: NotificationManager,
        persistenceLayer: PersistenceLayer,
        decimalFormatter: DecimalFormatter,
        pumpEnactResultProvider: () -> PumpEnactResult,
        pumpSync: PumpSync,
        preferences: Preferences,
        profileSwitchSilentGate: ProfileSwitchSilentGate,
        localAlertUtils: () -> LocalAlertUtils,
        smsCommunicator: () -> SmsCommunicator,
        commandExecutor: () -> CommandExecutor,
        appScope: CoroutineScope,
        bolusProgressData: BolusProgressData,
        smbPause: SmbPause,
        uiInteraction: () -> UiInteraction,
        alerts: () -> Alerts
    ) : CommandQueueImplementation(
        aapsLogger, rxBus, rh, constraintChecker, profileFunction,
        activePlugin, config, dateUtil, fabricPrivacy,
        notificationManager, persistenceLayer, decimalFormatter, pumpEnactResultProvider, pumpSync, preferences, profileSwitchSilentGate, localAlertUtils, smsCommunicator, commandExecutor, appScope, bolusProgressData,
        smbPause, uiInteraction, alerts
    ) {

        override fun notifyAboutNewCommand(): Boolean = true

    }

    /** Real English for the generated strings, falling through to the mock for the ids that remain. */
    private val text by lazy { generatedTextResolver(rh) }

    private lateinit var commandQueue: CommandQueueImplementation

    /** [appScope] is where the queue launches its own work - pass a test scope to control its time. */
    private fun newQueue(appScope: CoroutineScope): CommandQueueImplementation =
        CommandQueueMocked(
            aapsLogger,
            rxBus,
            text,
            constraintChecker,
            profileFunction,
            activePlugin,
            config,
            dateUtil,
            fabricPrivacy,
            notificationManager,
            persistenceLayer,
            decimalFormatter,
            { pumpEnactResultProvider() },
            pumpSync,
            preferences,
            profileSwitchSilentGate,
            localAlertUtilsProvider,
            smsCommunicatorProvider,
            commandExecutorProvider,
            appScope,
            bolusProgressData,
            smbPause,
            { uiInteraction },
            { alerts }
        )

    @BeforeEach
    fun prepare() {
        runTest {
            whenever(persistenceLayer.observeChanges(anyOrNull<KClass<*>>())).thenReturn(emptyFlow())
            whenever(alerts.active).thenReturn(MutableStateFlow(emptyList()))
            commandQueue = newQueue(testScope)
            testPumpPlugin.pumpDescription.basalMinimumRate = 0.1
            testPumpPlugin.connected = true

            whenever(context.getSystemService(Context.POWER_SERVICE)).thenReturn(powerManager)
            whenever(activePlugin.activePump).thenReturn(testPumpPlugin)
            whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(anyLong())).thenReturn(effectiveProfileSwitch)
            whenever(persistenceLayer.getNewestBolus()).thenReturn(
                BS(
                    timestamp = Calendar.getInstance().also { it.set(2000, 0, 1) }.timeInMillis,
                    type = BS.Type.NORMAL,
                    amount = 0.0,
                    iCfg = someICfg
                )
            )
            whenever(profileFunction.getProfile()).thenReturn(effectiveProfile)
            // The executor holds every command until the app has finished starting.
            whenever(config.appInitialized).thenReturn(true)

            val bolusConstraint = ConstraintObject(0.0, aapsLogger)
            whenever(constraintChecker.applyBolusConstraints(anyOrNull())).thenReturn(bolusConstraint)
            whenever(constraintChecker.applyPrimingConstraints(anyOrNull())).thenReturn(PumpInsulin(0.0))
            whenever(constraintChecker.applyExtendedBolusConstraints(anyOrNull())).thenReturn(bolusConstraint)
            val carbsConstraint = ConstraintObject(0, aapsLogger)
            whenever(constraintChecker.applyCarbsConstraints(anyOrNull())).thenReturn(carbsConstraint)
            val rateConstraint = ConstraintObject(0.0, aapsLogger)
            whenever(constraintChecker.applyBasalConstraints(anyOrNull(), anyOrNull())).thenReturn(rateConstraint)
            val percentageConstraint = ConstraintObject(0, aapsLogger)
            whenever(constraintChecker.applyBasalPercentConstraints(anyOrNull(), anyOrNull())).thenReturn(percentageConstraint)
            whenever(rh.gs(app.aaps.core.ui.R.string.connectiontimedout)).thenReturn("Connection timed out")
            whenever(rh.gs(app.aaps.implementation.R.string.executing_right_now)).thenReturn("Executing right now")
            whenever(rh.gs(app.aaps.core.ui.R.string.command_replaced)).thenReturn("Replaced by newer command")
            whenever(rh.gs(app.aaps.core.ui.R.string.goingtodeliver)).thenReturn("Going to deliver %1\$.2f U")
        }
    }

    @Test
    fun commandIsPickedUp() = runTest {
        lateinit var executor: CommandExecutor
        commandQueue = CommandQueueImplementation(
            aapsLogger, rxBus, text, constraintChecker, profileFunction, activePlugin, config, dateUtil,
            fabricPrivacy, notificationManager, persistenceLayer, decimalFormatter, { pumpEnactResultProvider() },
            pumpSync, preferences, profileSwitchSilentGate, localAlertUtilsProvider, smsCommunicatorProvider,
            { executor }, testScope, bolusProgressData, smbPause, { uiInteraction }, { alerts }
        )
        // Real executor sharing this queue: notifyAboutNewCommand() signals it and it drains on its own thread.
        executor = CommandExecutor(
            aapsLogger, fabricPrivacy, commandQueue, rxBus, activePlugin, text, preferences, config, bolusProgressData, TestCommandExecutionPlatform(), notificationManager
        )

        // start with empty queue
        assertThat(commandQueue.size()).isEqualTo(0)

        // Run bolus() on a real dispatcher, same as the carbs test below: its internal deferred.await()
        // is completed by the executor off the test scheduler, so only real threads can resume it.
        var result: PumpEnactResult? = null
        CoroutineScope(Dispatchers.IO).launch { result = commandQueue.bolus(DetailedBolusInfo()) }

        // Wait for the command to finish instead of sleeping a fixed time.
        //
        // The queue size is deliberately not asserted while the command is in flight. CommandExecutor
        // takes the command with pickup(), which removes it from the queue before running it, so the
        // size goes 0 -> 1 -> 0 on the executor's own thread and "1" can be gone before the next line
        // reads it. Asserting it made this test fail in CI with `expected 1 but was 0`, and a fixed
        // sleep afterwards could just as easily be too short on a loaded machine.
        var waitedMs = 0
        while (result == null && waitedMs < 8000) {
            Thread.sleep(100); waitedMs += 100
        }

        // A successful result can only come back through the executor: every early return in bolus()
        // reports failure, so this proves the command was queued, picked up and run.
        assertThat(result?.success).isTrue()
        // And the queue is empty again afterwards - checked once the work is known to be over.
        assertThat(commandQueue.size()).isEqualTo(0)
    }

    /**
     * A driver that throws an Error, not an Exception (Combo does when it has no pump). The command was never completed,
     * so its caller waited for ever: the loop with its lock held, until the app restarted (#5724).
     */
    @Test
    fun `a command whose driver throws an Error fails instead of waiting for ever`() = runTest {
        testPumpPlugin.duringBolus = { throw Error("There is no currently acquired pump") }
        lateinit var executor: CommandExecutor
        commandQueue = CommandQueueImplementation(
            aapsLogger, rxBus, text, constraintChecker, profileFunction, activePlugin, config, dateUtil,
            fabricPrivacy, notificationManager, persistenceLayer, decimalFormatter, { pumpEnactResultProvider() },
            pumpSync, preferences, profileSwitchSilentGate, localAlertUtilsProvider, smsCommunicatorProvider,
            { executor }, testScope, bolusProgressData, smbPause, { uiInteraction }, { alerts }
        )
        executor = CommandExecutor(
            aapsLogger, fabricPrivacy, commandQueue, rxBus, activePlugin, text, preferences, config, bolusProgressData, TestCommandExecutionPlatform(), notificationManager
        )

        var result: PumpEnactResult? = null
        CoroutineScope(Dispatchers.IO).launch { result = commandQueue.bolus(DetailedBolusInfo()) }
        var waitedMs = 0
        while (result == null && waitedMs < 8000) {
            Thread.sleep(100); waitedMs += 100
        }

        assertThat(result).isNotNull()
        assertThat(result!!.success).isFalse()
        // The caller gets its result first. The executor clears the command after that, in its finally block.
        while (commandQueue.performing() != null && waitedMs < 8000) {
            Thread.sleep(10); waitedMs += 10
        }
        assertThat(commandQueue.performing()).isNull()
    }

    /**
     * A pump that is neither connected nor connecting is asked to connect, and then the command runs. A Medtronic
     * after a failed tune-up reports this now: it reported connecting, so the queue only waited until it timed out
     * and never asked it to connect, and nothing tuned again (#3253).
     */
    @Test
    fun `a pump that is not connected and not connecting is asked to connect`() = runTest {
        testPumpPlugin.connected = false
        lateinit var executor: CommandExecutor
        commandQueue = CommandQueueImplementation(
            aapsLogger, rxBus, text, constraintChecker, profileFunction, activePlugin, config, dateUtil,
            fabricPrivacy, notificationManager, persistenceLayer, decimalFormatter, { pumpEnactResultProvider() },
            pumpSync, preferences, profileSwitchSilentGate, localAlertUtilsProvider, smsCommunicatorProvider,
            { executor }, testScope, bolusProgressData, smbPause, { uiInteraction }, { alerts }
        )
        executor = CommandExecutor(
            aapsLogger, fabricPrivacy, commandQueue, rxBus, activePlugin, text, preferences, config, bolusProgressData, TestCommandExecutionPlatform(), notificationManager
        )

        var result: PumpEnactResult? = null
        CoroutineScope(Dispatchers.IO).launch { result = commandQueue.bolus(DetailedBolusInfo()) }
        var waitedMs = 0
        while (result == null && waitedMs < 8000) {
            Thread.sleep(100); waitedMs += 100
        }

        // Without the call the queue waits for the connection until it times out. Counted, not read from `connected`:
        // the queue disconnects as soon as the bolus is done (the test pump keeps the link 0 s), often before this runs.
        assertThat(testPumpPlugin.connectCalls).isAtLeast(1)
        assertThat(result?.success).isTrue()
    }

    /**
     * The link closed while the queue waited to disconnect after its last command: nothing is left to send, so the
     * queue ends without connecting again. It used to connect only to disconnect; with a pump that could not connect
     * (a stopped driver) it went on trying until the connection timeout, and the Bluetooth watchdog then switched the
     * phone's Bluetooth off and on for no command.
     */
    @Test
    fun `a link that closes while the queue waits to disconnect is not opened again`() = runTest {
        testPumpPlugin.connected = false
        testPumpPlugin.lingerSeconds = 30
        lateinit var executor: CommandExecutor
        commandQueue = CommandQueueImplementation(
            aapsLogger, rxBus, text, constraintChecker, profileFunction, activePlugin, config, dateUtil,
            fabricPrivacy, notificationManager, persistenceLayer, decimalFormatter, { pumpEnactResultProvider() },
            pumpSync, preferences, profileSwitchSilentGate, localAlertUtilsProvider, smsCommunicatorProvider,
            { executor }, testScope, bolusProgressData, smbPause, { uiInteraction }, { alerts }
        )
        executor = CommandExecutor(
            aapsLogger, fabricPrivacy, commandQueue, rxBus, activePlugin, text, preferences, config, bolusProgressData, TestCommandExecutionPlatform(), notificationManager
        )
        var result: PumpEnactResult? = null
        CoroutineScope(Dispatchers.IO).launch { result = commandQueue.bolus(DetailedBolusInfo()) }
        var waitedMs = 0
        while (result == null && waitedMs < 8000) {
            Thread.sleep(100); waitedMs += 100
        }
        assertThat(result?.success).isTrue()
        val connects = testPumpPlugin.connectCalls

        // The queue now keeps the link for 30 s. The pump ends it.
        testPumpPlugin.connected = false
        waitedMs = 0
        while (executor.isProcessing() && waitedMs < 5000) {
            Thread.sleep(100); waitedMs += 100
        }

        assertThat(executor.isProcessing()).isFalse()
        assertThat(testPumpPlugin.connectCalls).isEqualTo(connects)
        assertThat(testPumpPlugin.connected).isFalse()
    }

    /**
     * The pump is unpaired while the queue keeps its link after the last command (D10). The queue closes the link
     * before it stops. It used to drop its commands and stop with the link up: a real Diaconn G8 stayed connected after
     * its unpair, did not advertise, and the pairing wizard could not find it again (2026-12-11).
     */
    @Test
    fun `a pump unpaired while the queue keeps its link is disconnected`() = runTest {
        testPumpPlugin.lingerSeconds = 30
        lateinit var executor: CommandExecutor
        commandQueue = CommandQueueImplementation(
            aapsLogger, rxBus, text, constraintChecker, profileFunction, activePlugin, config, dateUtil,
            fabricPrivacy, notificationManager, persistenceLayer, decimalFormatter, { pumpEnactResultProvider() },
            pumpSync, preferences, profileSwitchSilentGate, localAlertUtilsProvider, smsCommunicatorProvider,
            { executor }, testScope, bolusProgressData, smbPause, { uiInteraction }, { alerts }
        )
        executor = CommandExecutor(
            aapsLogger, fabricPrivacy, commandQueue, rxBus, activePlugin, text, preferences, config, bolusProgressData, TestCommandExecutionPlatform(), notificationManager
        )
        var result: PumpEnactResult? = null
        CoroutineScope(Dispatchers.IO).launch { result = commandQueue.bolus(DetailedBolusInfo()) }
        var waitedMs = 0
        while (result == null && waitedMs < 8000) {
            Thread.sleep(100); waitedMs += 100
        }
        assertThat(result?.success).isTrue()
        assertThat(testPumpPlugin.connected).isTrue()

        // The queue now keeps the link for 30 s. The user unpairs.
        testPumpPlugin.configured = false
        waitedMs = 0
        while (executor.isProcessing() && waitedMs < 5000) {
            Thread.sleep(100); waitedMs += 100
        }

        assertThat(executor.isProcessing()).isFalse()
        assertThat(testPumpPlugin.disconnectCalls).isEqualTo(1)
        assertThat(testPumpPlugin.connected).isFalse()
    }

    /**
     * A pump that is not set up may be connected by its pairing wizard (D2). The queue, which did not open that link,
     * drops its commands and leaves the link alone.
     */
    @Test
    fun `the queue leaves alone a link it did not open to a pump that is not set up`() = runTest {
        testPumpPlugin.configured = false
        testPumpPlugin.connected = true
        lateinit var executor: CommandExecutor
        commandQueue = CommandQueueImplementation(
            aapsLogger, rxBus, text, constraintChecker, profileFunction, activePlugin, config, dateUtil,
            fabricPrivacy, notificationManager, persistenceLayer, decimalFormatter, { pumpEnactResultProvider() },
            pumpSync, preferences, profileSwitchSilentGate, localAlertUtilsProvider, smsCommunicatorProvider,
            { executor }, testScope, bolusProgressData, smbPause, { uiInteraction }, { alerts }
        )
        executor = CommandExecutor(
            aapsLogger, fabricPrivacy, commandQueue, rxBus, activePlugin, text, preferences, config, bolusProgressData, TestCommandExecutionPlatform(), notificationManager
        )

        var result: PumpEnactResult? = null
        CoroutineScope(Dispatchers.IO).launch { result = commandQueue.readStatus("test") }
        var waitedMs = 0
        while (result == null && waitedMs < 5000) {
            Thread.sleep(100); waitedMs += 100
        }

        assertThat(result?.success).isFalse()
        assertThat(testPumpPlugin.connectCalls).isEqualTo(0)
        assertThat(testPumpPlugin.disconnectCalls).isEqualTo(0)
        assertThat(testPumpPlugin.connected).isTrue()
    }

    /**
     * A command took longer than the connection limit and the link was lost during it: the next command still gets a
     * try to connect. The time of the commands already run used to count as connection time, so the queue dropped the
     * next one at once as "timed out", with no try. Seen on an Omnipod 5 pod out of range: a bolus of 4.5 minutes, and
     * the status read queued after it was dropped in the same second.
     */
    @Test
    fun `after a long command that lost the link the next command still tries to connect`() = runTest {
        // A status read is a success only with pump data from the last minute.
        testPumpPlugin.lastData = System.currentTimeMillis()
        lateinit var executor: CommandExecutor
        commandQueue = CommandQueueImplementation(
            aapsLogger, rxBus, text, constraintChecker, profileFunction, activePlugin, config, dateUtil,
            fabricPrivacy, notificationManager, persistenceLayer, decimalFormatter, { pumpEnactResultProvider() },
            pumpSync, preferences, profileSwitchSilentGate, localAlertUtilsProvider, smsCommunicatorProvider,
            { executor }, testScope, bolusProgressData, smbPause, { uiInteraction }, { alerts }
        )
        executor = CommandExecutor(
            aapsLogger, fabricPrivacy, commandQueue, rxBus, activePlugin, text, preferences, config, bolusProgressData, TestCommandExecutionPlatform(), notificationManager
        )
        // 1 s instead of the real 2 minutes, and a bolus of 2.5 s: longer than the limit.
        executor.maxConnectionSeconds = 1
        var readStatusResult: PumpEnactResult? = null
        testPumpPlugin.duringBolus = {
            // Queued while the bolus runs, so it waits for it.
            CoroutineScope(Dispatchers.IO).launch { readStatusResult = commandQueue.readStatus("test") }
            delay(2_500)
            testPumpPlugin.connected = false
        }

        var bolusResult: PumpEnactResult? = null
        CoroutineScope(Dispatchers.IO).launch { bolusResult = commandQueue.bolus(DetailedBolusInfo()) }
        var waitedMs = 0
        while (readStatusResult == null && waitedMs < 10_000) {
            Thread.sleep(100); waitedMs += 100
        }

        assertThat(bolusResult?.success).isTrue()
        assertThat(testPumpPlugin.connectCalls).isAtLeast(1)
        assertThat(readStatusResult?.success).isTrue()
    }

    /**
     * The pump could not be reached until the Bluetooth watchdog switched the phone's Bluetooth off and on, and then the
     * bolus ran. It keeps its progress: the drivers count the insulin given from it. The connection timeout cleared it,
     * so a Dana-i bolus the pump gave in full read as 0 U and raised the delivery error alarm (2026-12-10), and the
     * bolus ran with no dialog and no Stop button.
     */
    @Test
    fun `a bolus that waits for the Bluetooth watchdog keeps its progress`() = runTest {
        whenever(preferences.get(BooleanKey.PumpBtWatchdog)).thenReturn(true)
        testPumpPlugin.connected = false
        testPumpPlugin.refusesConnect = true
        // Switching the radio off and on brings the pump back
        val platform = TestCommandExecutionPlatform().apply { onRestartBluetooth = { testPumpPlugin.refusesConnect = false } }
        lateinit var executor: CommandExecutor
        commandQueue = CommandQueueImplementation(
            aapsLogger, rxBus, text, constraintChecker, profileFunction, activePlugin, config, dateUtil,
            fabricPrivacy, notificationManager, persistenceLayer, decimalFormatter, { pumpEnactResultProvider() },
            pumpSync, preferences, profileSwitchSilentGate, localAlertUtilsProvider, smsCommunicatorProvider,
            { executor }, testScope, bolusProgressData, smbPause, { uiInteraction }, { alerts }
        )
        executor = CommandExecutor(
            aapsLogger, fabricPrivacy, commandQueue, rxBus, activePlugin, text, preferences, config, bolusProgressData, platform, notificationManager
        )
        // 1 s instead of the real 2 minutes
        executor.maxConnectionSeconds = 1
        var progressAtDelivery: BolusProgressState? = null
        testPumpPlugin.duringBolus = {
            // As a driver does: it reports what the pump gave, and reads it back for the result
            bolusProgressData.updateProgress(PumpInsulin(0.35))
            progressAtDelivery = bolusProgressData.state.value
        }

        var result: PumpEnactResult? = null
        CoroutineScope(Dispatchers.IO).launch { result = commandQueue.bolus(DetailedBolusInfo()) }
        var waitedMs = 0
        while (result == null && waitedMs < 10_000) {
            Thread.sleep(100); waitedMs += 100
        }

        assertThat(platform.bluetoothRestarts).isEqualTo(1)
        assertThat(result?.success).isTrue()
        assertThat(progressAtDelivery?.delivered).isEqualTo(PumpInsulin(0.35))
    }

    /** Without the Bluetooth watchdog the queue is dropped when the pump cannot be reached, and the bolus progress with it. */
    @Test
    fun `without the Bluetooth watchdog a bolus the pump cannot get is dropped with its progress`() = runTest {
        whenever(preferences.get(BooleanKey.PumpBtWatchdog)).thenReturn(false)
        testPumpPlugin.connected = false
        testPumpPlugin.refusesConnect = true
        val platform = TestCommandExecutionPlatform()
        lateinit var executor: CommandExecutor
        commandQueue = CommandQueueImplementation(
            aapsLogger, rxBus, text, constraintChecker, profileFunction, activePlugin, config, dateUtil,
            fabricPrivacy, notificationManager, persistenceLayer, decimalFormatter, { pumpEnactResultProvider() },
            pumpSync, preferences, profileSwitchSilentGate, localAlertUtilsProvider, smsCommunicatorProvider,
            { executor }, testScope, bolusProgressData, smbPause, { uiInteraction }, { alerts }
        )
        executor = CommandExecutor(
            aapsLogger, fabricPrivacy, commandQueue, rxBus, activePlugin, text, preferences, config, bolusProgressData, platform, notificationManager
        )
        executor.maxConnectionSeconds = 1
        var delivered = false
        testPumpPlugin.duringBolus = { delivered = true }

        var result: PumpEnactResult? = null
        CoroutineScope(Dispatchers.IO).launch { result = commandQueue.bolus(DetailedBolusInfo()) }
        var waitedMs = 0
        while (result == null && waitedMs < 10_000) {
            Thread.sleep(100); waitedMs += 100
        }

        assertThat(platform.bluetoothRestarts).isEqualTo(0)
        assertThat(delivered).isFalse()
        assertThat(result?.success).isFalse()
        assertThat(bolusProgressData.state.value).isNull()
    }

    /**
     * The queue does not reach the pump before the app has finished starting. Until then there is no profile, so the
     * records a command brings were dropped by PumpSync for good: seen on a real pump, whose status read at app start
     * read a bolus from the pump history and lost it. Every driver queues a status read while the app starts, through
     * `PumpPluginBase.onStart`.
     */
    @Test
    fun `the queue does not reach the pump before the app has finished starting`() = runTest {
        val started = AtomicBoolean(false)
        whenever(config.appInitialized).thenAnswer { started.get() }
        testPumpPlugin.connected = false
        // The queue keeps the link, so the check of the connection below cannot come after the disconnect
        testPumpPlugin.lingerSeconds = 30
        lateinit var executor: CommandExecutor
        commandQueue = CommandQueueImplementation(
            aapsLogger, rxBus, text, constraintChecker, profileFunction, activePlugin, config, dateUtil,
            fabricPrivacy, notificationManager, persistenceLayer, decimalFormatter, { pumpEnactResultProvider() },
            pumpSync, preferences, profileSwitchSilentGate, localAlertUtilsProvider, smsCommunicatorProvider,
            { executor }, testScope, bolusProgressData, smbPause, { uiInteraction }, { alerts }
        )
        executor = CommandExecutor(
            aapsLogger, fabricPrivacy, commandQueue, rxBus, activePlugin, text, preferences, config, bolusProgressData, TestCommandExecutionPlatform(), notificationManager
        )

        var result: PumpEnactResult? = null
        CoroutineScope(Dispatchers.IO).launch { result = commandQueue.bolus(DetailedBolusInfo()) }
        Thread.sleep(1_500)
        assertThat(testPumpPlugin.connected).isFalse()
        assertThat(result).isNull()

        started.set(true)
        var waitedMs = 0
        while (result == null && waitedMs < 8000) {
            Thread.sleep(100); waitedMs += 100
        }
        assertThat(testPumpPlugin.connected).isTrue()
        assertThat(result?.success).isTrue()
    }

    /** A bolus through a real executor on a phone that has no Bluetooth permission, for a real pump. */
    private fun bolusWithoutBluetoothPermission(): PumpEnactResult? {
        whenever(config.PUMPDRIVERS).thenReturn(true)
        lateinit var executor: CommandExecutor
        commandQueue = CommandQueueImplementation(
            aapsLogger, rxBus, text, constraintChecker, profileFunction, activePlugin, config, dateUtil,
            fabricPrivacy, notificationManager, persistenceLayer, decimalFormatter, { pumpEnactResultProvider() },
            pumpSync, preferences, profileSwitchSilentGate, localAlertUtilsProvider, smsCommunicatorProvider,
            { executor }, testScope, bolusProgressData, smbPause, { uiInteraction }, { alerts }
        )
        executor = CommandExecutor(
            aapsLogger, fabricPrivacy, commandQueue, rxBus, activePlugin, text, preferences, config, bolusProgressData,
            TestCommandExecutionPlatform(bluetoothPermission = false), notificationManager
        )
        var result: PumpEnactResult? = null
        CoroutineScope(Dispatchers.IO).launch { result = commandQueue.bolus(DetailedBolusInfo()) }
        var waitedMs = 0
        while (result == null && waitedMs < 8000) {
            Thread.sleep(100); waitedMs += 100
        }
        return result
    }

    /**
     * Without the Bluetooth permission no command can reach the pump. The bolus fails at once with that reason, and a
     * notification says what to fix (#5440). It used to wait in a loop with a snackbar every 5 s, and the bolus was
     * given whenever the permission came back, maybe hours late.
     */
    @Test
    fun `without the Bluetooth permission a bolus fails at once and says why`() = runTest {
        whenever(notificationManager.notifications).thenReturn(MutableStateFlow(emptyList()))

        val result = bolusWithoutBluetoothPermission()

        assertThat(result?.success).isFalse()
        // A failure with its alarm, not a quiet cancel: the user wanted this insulin.
        assertThat(result?.cancelled).isFalse()
        assertThat(result?.comment).isEqualTo("Application needs bluetooth permission")
        verify(notificationManager).post(
            eq(NotificationId.BLUETOOTH_PERMISSION_MISSING), eq(CoreUiStrings.need_connect_permission),
            any<NotificationLevel>(), any<Int>(), any<Long>(), any<Long>(), anyOrNull(), any<List<NotificationAction>>(), anyOrNull()
        )
    }

    /** Posting again would replace it with a new date and raise the Android notification again. */
    @Test
    fun `the Bluetooth permission notification is not posted again while it is shown`() = runTest {
        val shown = AapsNotification(NotificationId.BLUETOOTH_PERMISSION_MISSING, instanceKey = 0, text = "", level = NotificationLevel.IMPORTANT)
        whenever(notificationManager.notifications).thenReturn(MutableStateFlow(listOf(shown)))

        val result = bolusWithoutBluetoothPermission()

        assertThat(result?.success).isFalse()
        verify(notificationManager, never()).post(
            eq(NotificationId.BLUETOOTH_PERMISSION_MISSING), any<TextRef>(),
            any<NotificationLevel>(), any<Int>(), any<Long>(), any<Long>(), anyOrNull(), any<List<NotificationAction>>(), anyOrNull()
        )
    }

    /** A bolus through a real executor for a real pump on [platform], whose Bluetooth may be off for [allowedOffSeconds]. */
    private fun bolusOn(platform: TestCommandExecutionPlatform, allowedOffSeconds: Long): PumpEnactResult? {
        whenever(config.PUMPDRIVERS).thenReturn(true)
        testPumpPlugin.connected = false
        lateinit var executor: CommandExecutor
        commandQueue = CommandQueueImplementation(
            aapsLogger, rxBus, text, constraintChecker, profileFunction, activePlugin, config, dateUtil,
            fabricPrivacy, notificationManager, persistenceLayer, decimalFormatter, { pumpEnactResultProvider() },
            pumpSync, preferences, profileSwitchSilentGate, localAlertUtilsProvider, smsCommunicatorProvider,
            { executor }, testScope, bolusProgressData, smbPause, { uiInteraction }, { alerts }
        )
        executor = CommandExecutor(
            aapsLogger, fabricPrivacy, commandQueue, rxBus, activePlugin, text, preferences, config, bolusProgressData, platform, notificationManager
        )
        executor.maxBluetoothOffSeconds = allowedOffSeconds
        var result: PumpEnactResult? = null
        CoroutineScope(Dispatchers.IO).launch { result = commandQueue.bolus(DetailedBolusInfo()) }
        var waitedMs = 0
        while (result == null && waitedMs < 10_000) {
            Thread.sleep(100); waitedMs += 100
        }
        return result
    }

    private fun verifyBluetoothOffCard(mode: VerificationMode, validityCheck: KArgumentCaptor<() -> Boolean>? = null) {
        verify(notificationManager, mode).post(
            eq(NotificationId.BLUETOOTH_NOT_ENABLED), eq(CoreUiStrings.bluetooth_off_pump),
            any<NotificationLevel>(), any<Int>(), any<Long>(), any<Long>(), anyOrNull(), any<List<NotificationAction>>(),
            // Not with ?: - a captor gives null, and a second matcher would be counted
            if (validityCheck != null) validityCheck.capture() else anyOrNull()
        )
    }

    /**
     * With Bluetooth off no command can reach the pump. It used to wait for 2 minutes, and the reason was only in the
     * log. Now it fails with that reason and with its alarm, and a card says what to do until Bluetooth is on again.
     */
    @Test
    fun `with Bluetooth off a bolus fails soon and says why`() = runTest {
        whenever(notificationManager.notifications).thenReturn(MutableStateFlow(emptyList()))
        val platform = TestCommandExecutionPlatform().apply { bluetoothOff = true }

        val result = bolusOn(platform, allowedOffSeconds = 1)

        assertThat(result?.success).isFalse()
        assertThat(result?.cancelled).isFalse()
        assertThat(result?.comment).isEqualTo("Bluetooth is off on the phone")
        assertThat(testPumpPlugin.connectCalls).isEqualTo(0)
        assertThat(bolusProgressData.state.value).isNull()
        val stillOff = argumentCaptor<() -> Boolean>()
        verifyBluetoothOffCard(times(1), stillOff)
        assertThat(stillOff.firstValue()).isTrue()
        platform.bluetoothOff = false
        assertThat(stillOff.firstValue()).isFalse()
    }

    /** Posting again would replace it with a new date and raise the system notification again, at each run of the loop. */
    @Test
    fun `the Bluetooth off card is not posted again while it is shown`() = runTest {
        val shown = AapsNotification(NotificationId.BLUETOOTH_NOT_ENABLED, instanceKey = 0, text = "", level = NotificationLevel.IMPORTANT)
        whenever(notificationManager.notifications).thenReturn(MutableStateFlow(listOf(shown)))

        val result = bolusOn(TestCommandExecutionPlatform().apply { bluetoothOff = true }, allowedOffSeconds = 0)

        assertThat(result?.success).isFalse()
        verifyBluetoothOffCard(never())
    }

    /** Bluetooth restarted by the user or the phone: the bolus waits for it, and no card comes. */
    @Test
    fun `a bolus waits while Bluetooth is off for a moment`() = runTest {
        val platform = TestCommandExecutionPlatform().apply { bluetoothOff = true }
        CoroutineScope(Dispatchers.IO).launch {
            Thread.sleep(1000)
            platform.bluetoothOff = false
        }

        val result = bolusOn(platform, allowedOffSeconds = 8)

        assertThat(result?.success).isTrue()
        verifyBluetoothOffCard(never())
    }

    /** Where the Bluetooth watchdog can switch Bluetooth on by itself, the commands wait for it, as before. */
    @Test
    fun `with Bluetooth off the commands wait for a watchdog that can switch it on`() = runTest {
        whenever(preferences.get(BooleanKey.PumpBtWatchdog)).thenReturn(true)
        val platform = TestCommandExecutionPlatform().apply { bluetoothOff = true; canSwitchBluetoothOn = true }

        val result = bolusOn(platform, allowedOffSeconds = 0)

        assertThat(testPumpPlugin.connectCalls).isEqualTo(1)
        assertThat(result?.success).isTrue()
        verifyBluetoothOffCard(never())
    }

    /** An emulated pump does not use the phone's Bluetooth. */
    @Test
    fun `an emulated pump gets its bolus with Bluetooth off`() = runTest {
        whenever(config.externalOptions).thenReturn(TestOption.entries)
        whenever(config.isEnabled(TestOption.EMULATED_PUMP)).thenReturn(true)

        val result = bolusOn(TestCommandExecutionPlatform().apply { bluetoothOff = true }, allowedOffSeconds = 0)

        assertThat(result?.success).isTrue()
        verifyBluetoothOffCard(never())
    }

    /** An emulated sensor says nothing about the pump: it can be a real one, and that one needs Bluetooth. */
    @Test
    fun `a real pump beside an emulated sensor fails with Bluetooth off`() = runTest {
        whenever(notificationManager.notifications).thenReturn(MutableStateFlow(emptyList()))
        whenever(config.externalOptions).thenReturn(TestOption.entries)
        whenever(config.isEnabled(TestOption.EMULATED_SENSOR)).thenReturn(true)

        val result = bolusOn(TestCommandExecutionPlatform().apply { bluetoothOff = true }, allowedOffSeconds = 0)

        assertThat(result?.success).isFalse()
        assertThat(testPumpPlugin.connectCalls).isEqualTo(0)
        verifyBluetoothOffCard(times(1))
    }

    /** A queue with a real [CommandExecutor], so a bolus is really given by the TestPumpPlugin. */
    private fun useRealExecutor() {
        lateinit var executor: CommandExecutor
        commandQueue = CommandQueueImplementation(
            aapsLogger, rxBus, text, constraintChecker, profileFunction, activePlugin, config, dateUtil,
            fabricPrivacy, notificationManager, persistenceLayer, decimalFormatter, { pumpEnactResultProvider() },
            pumpSync, preferences, profileSwitchSilentGate, localAlertUtilsProvider, smsCommunicatorProvider,
            { executor }, testScope, bolusProgressData, smbPause, { uiInteraction }, { alerts }
        )
        executor = CommandExecutor(
            aapsLogger, fabricPrivacy, commandQueue, rxBus, activePlugin, text, preferences, config, bolusProgressData, TestCommandExecutionPlatform(), notificationManager
        )
    }

    /**
     * [CommandQueueImplementation.bolus] on a real dispatcher: its internal deferred.await() must resume on real
     * threads (the queue worker completes it off the test scheduler), which Thread.sleep can advance.
     */
    private fun bolusOnRealThreads(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult? {
        var result: PumpEnactResult? = null
        CoroutineScope(Dispatchers.IO).launch { result = commandQueue.bolus(detailedBolusInfo) }
        var waitedMs = 0
        while (result == null && waitedMs < 8000) {
            Thread.sleep(100); waitedMs += 100
        }
        return result
    }

    @Test
    fun bolusSucceedsButCarbsFailToStore_postsCarbsLostNotification() = runTest {
        // Regression: bolus delivered, but persisting the accompanying carbs threw. This used to be
        // swallowed log-only, leaving COB/IOB silently wrong. The failure must now surface a notification
        // so the user knows to re-enter the carbs. See CommandQueueImplementation.bolus() post-bolus catch.
        useRealExecutor()
        whenever(rh.gs(app.aaps.core.ui.R.string.carbs_not_saved_after_bolus)).thenReturn("Carbs could not be saved")
        // The pump delivers successfully (TestPumpPlugin), but storing carbs blows up.
        whenever(persistenceLayer.insertOrUpdateCarbs(anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()))
            .thenThrow(RuntimeException("db unavailable"))

        // insulin != 0 → NOT the carbs-only path; carbs != 0 → carbs persisted only after the bolus succeeds.
        val result = bolusOnRealThreads(DetailedBolusInfo().apply { insulin = 1.0; carbs = 20.0 })
        assertThat(result?.success).isTrue()

        // The user is alerted (one chime and a card) that the carbs were lost — not silently dropped.
        val alert = raisedAlerts().single()
        assertThat(alert.kind).isEqualTo(CoreAlert.CARBS_NOT_SAVED)
        assertThat(alert.severity).isEqualTo(AlertSeverity.WARNING)
        assertThat(alert.text).isEqualTo(CoreUiStrings.carbs_not_saved_after_bolus)
    }

    @Test
    fun profileChangeCollectorSurvivesException() = runTest {
        // Regression: a throwable during one profile change must not permanently wedge the
        // profile-change collector. Before hardening, the first failure cancelled the flow and every
        // later ProfileSwitch was silently dropped (no pump push, no EffectiveProfileSwitch created,
        // isProfileChangePending() stuck true). See onProfileChanged() try/catch + retryWhen backstop.

        // First emission blows up inside onProfileChanged(); the second must still be processed.
        whenever(profileFunction.getRequestedProfile())
            .thenThrow(RuntimeException("induced failure"))
            .thenReturn(profileSwitch)

        rxBus.send(EventProfileChangeRequested())
        rxBus.send(EventProfileChangeRequested())

        // Collector reacted to BOTH events. With the old (unguarded) collector the first throw would
        // have cancelled the flow and the second event would never reach getRequestedProfile() (== 1).
        verify(profileFunction, times(2)).getRequestedProfile()
    }

    // region onProfileChanged - a PS that is already effective, and the basal in the pump

    /** The requested PS has id 140; [effectiveFromPs] is the PS id the active EPS was made from. */
    private suspend fun givenActiveEpsFrom(effectiveFromPs: Long?) {
        whenever(profileFunction.getRequestedProfile()).thenReturn(profileSwitch.copy(id = 140))
        whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(anyLong())).thenReturn(effectiveProfileSwitch.copy(id = 311, originalPsId = effectiveFromPs))
    }

    /** Lets the queued profile command finish as a pump that wrote it. */
    private fun completeQueuedProfileSet(enacted: Boolean = true) {
        commandQueue.pickup()
        val command = commandQueue.performing()
        assertThat(command?.commandType).isEqualTo(Command.CommandType.BASAL_PROFILE)
        command?.completion?.complete(enactResult(isSuccess = true, isEnacted = enacted))
    }

    /** NSClient updating the PS with its nsId, or KeepAlive with the pump in order: nothing to do. */
    @Test
    fun `a PS that is already effective and in the pump is not set again`() = runTest {
        givenActiveEpsFrom(140)
        testPumpPlugin.isProfileSet = true

        rxBus.send(EventProfileChangeRequested())

        assertThat(commandQueue.size()).isEqualTo(0)
        verify(persistenceLayer, never()).insertOrUpdateEffectiveProfileSwitch(any())
    }

    /**
     * KeepAliveWorker found another basal in the pump (a new or replaced pump, or the basal changed on the
     * pump). The PS is already effective, which used to stop it here, so the pump kept its own basal. It must
     * be set in the pump again - without a second EPS for the same PS, which was the reason for the skip.
     */
    @Test
    fun `a PS that is already effective is set again when the pump has another basal, without a new EPS`() = runTest {
        givenActiveEpsFrom(140)
        testPumpPlugin.isProfileSet = false

        rxBus.send(EventProfileChangeRequested())
        assertThat(commandQueue.size()).isEqualTo(1)
        completeQueuedProfileSet()

        verify(persistenceLayer, never()).insertOrUpdateEffectiveProfileSwitch(any())
    }

    /** A new PS is set in the pump and gets its EPS. */
    @Test
    fun `a new PS is set in the pump and gets an EPS`() = runTest {
        givenActiveEpsFrom(139)
        testPumpPlugin.isProfileSet = false

        rxBus.send(EventProfileChangeRequested())
        assertThat(commandQueue.size()).isEqualTo(1)
        completeQueuedProfileSet()

        verify(persistenceLayer, times(1)).insertOrUpdateEffectiveProfileSwitch(any())
    }

    /**
     * The switches changed while the pump was busy: on a Medtronic a scene ended 40 s into the write and cut this
     * switch. Its EPS put the scene's percentage in force again until the next pump write. The event for the change
     * waits behind this one and sets the switch then in force, so this one gets no EPS and no notice.
     */
    @Test
    fun `a PS that is no longer requested when the pump has set it gets no EPS`() = runTest {
        givenActiveEpsFrom(139)
        testPumpPlugin.isProfileSet = false

        rxBus.send(EventProfileChangeRequested())
        assertThat(commandQueue.size()).isEqualTo(1)
        whenever(profileFunction.getRequestedProfile()).thenReturn(profileSwitch.copy(id = 141))
        completeQueuedProfileSet()

        verify(persistenceLayer, never()).insertOrUpdateEffectiveProfileSwitch(any())
        assertThat(roundingNotices()).isEmpty()
        verifyNoPlainOkPosted()
    }

    // endregion

    // region #5486 - a failed write after an insulin change: the new insulin is in the pump and the old program runs

    /** A new PS whose write ends with [result] while the concentration change is [pending] or not. */
    private suspend fun writeEndsWith(result: PumpEnactResult, pending: Boolean) {
        givenActiveEpsFrom(139)
        testPumpPlugin.isProfileSet = false
        whenever(profileFunction.isConcentrationChangePending()).thenReturn(pending)
        rxBus.send(EventProfileChangeRequested())
        commandQueue.pickup()
        commandQueue.performing()?.completion?.complete(result)
        commandQueue.resetPerforming()
    }

    private fun verifyAlarm(mode: VerificationMode) =
        verify(uiInteraction, mode).runAlarm(eq(UiInteraction.KEY_INSULIN_CHANGE_FAILED), any(), eq("Insulin change failed"), eq(AlarmSound.BOLUS_ERROR))

    @Test
    fun `a failed write with a concentration change pending raises the alarm over the screen`() = runTest {
        writeEndsWith(enactResult(isSuccess = false, isEnacted = false), pending = true)

        verifyAlarm(times(1))
        verify(persistenceLayer, never()).insertOrUpdateEffectiveProfileSwitch(any())
    }

    /** KeepAlive tries again about every 5 minutes: a dismissed alarm must come back while the write keeps failing. */
    @Test
    fun `every failed retry raises the alarm again`() = runTest {
        writeEndsWith(enactResult(isSuccess = false, isEnacted = false), pending = true)
        writeEndsWith(enactResult(isSuccess = false, isEnacted = false), pending = true)

        verifyAlarm(times(2))
    }

    /** The same failure with the same concentration, e.g. a percentage switch: the card only, as before. */
    @Test
    fun `a failed write without a concentration change raises no alarm`() = runTest {
        writeEndsWith(enactResult(isSuccess = false, isEnacted = false), pending = false)

        verifyAlarm(never())
    }

    /** Dropped on purpose (an import, a cleared queue): no failed update, and KeepAlive sets it again. */
    @Test
    fun `a cancelled write raises no alarm`() = runTest {
        writeEndsWith(pumpEnactResultProvider().success(false).enacted(false).also { it.cancelled = true }, pending = true)

        verifyAlarm(never())
    }

    @Test
    fun `a successful write raises no alarm`() = runTest {
        writeEndsWith(enactResult(isSuccess = true, isEnacted = true), pending = true)

        verifyAlarm(never())
    }

    // endregion

    // region #5487 - a write that did not happen is not reported as done

    /**
     * A Dana or Diaconn that is not initialized yet writes nothing and says so (success=false, cancelled=true). With
     * success=true an EPS was saved for a program the pump does not run, and with a new insulin it also ended the dose
     * block of #5486 while the pump kept the old program.
     */
    @Test
    fun `a write the pump could not do yet gets no EPS`() = runTest {
        writeEndsWith(enactResult(isSuccess = false, isEnacted = false, isCancelled = true), pending = true)

        verify(persistenceLayer, never()).insertOrUpdateEffectiveProfileSwitch(any())
    }

    /** The write before took longer than the timeout and still runs. This profile is not written, so it is not done. */
    @Test
    fun `a profile set while another profile write runs is not reported as done`() = runTest {
        val running = mock<Command>()
        whenever(running.commandType).thenReturn(Command.CommandType.BASAL_PROFILE)
        commandQueue.performing = running

        val result = commandQueue.setProfile(effectiveProfile, false)

        assertThat(result.success).isFalse()
        assertThat(result.cancelled).isFalse()
        assertThat(commandQueue.size()).isEqualTo(0)
        commandQueue.performing = null
    }

    // endregion

    // region #2454 - the EPS holds the basal the pump really gives

    private val hour = 1.hours.inWholeMilliseconds

    private suspend fun savedEps(): EPS = argumentCaptor<EPS>().run {
        verify(persistenceLayer).insertOrUpdateEffectiveProfileSwitch(capture())
        firstValue
    }

    /** "Basal profile in pump updated" with the rounding text: the String post, not the plain TextRef one. */
    private fun roundingNotices(): List<String> = argumentCaptor<String>().run {
        verify(notificationManager, atLeast(0)).post(
            eq(NotificationId.PROFILE_SET_OK), capture(), any<NotificationLevel>(), any<Int>(), anyOrNull(), any<List<NotificationAction>>(), anyOrNull()
        )
        allValues
    }

    /** A new PS (id 140) set in a pump that reports [delivered]. */
    private suspend fun setNewPsInPumpThatGives(delivered: List<ProfileValue>?, event: EventProfileChangeRequested = EventProfileChangeRequested(), enacted: Boolean = true) {
        givenActiveEpsFrom(139)
        testPumpPlugin.isProfileSet = false
        testPumpPlugin.delivered = delivered
        rxBus.send(event)
        completeQueuedProfileSet(enacted)
    }

    /** One notice for one profile switch: the rounding is said in "Basal profile in pump updated", not beside it. */
    @Test
    fun `a pump that rounds the basal gets an EPS with the rates it really gives`() = runTest {
        setNewPsInPumpThatGives(listOf(ProfileValue(0, 0.95), ProfileValue(6 * 3600, 1.0)))

        assertThat(savedEps().basalBlocks).containsExactly(Block(6 * hour, 0.95), Block(18 * hour, 1.0)).inOrder()
        // The profile asks 1 U/h all day: 24 U. The pump gives 6 * 0.95 + 18 * 1.0 = 23.7 U.
        assertThat(roundingNotices()).containsExactly(
            "Basal profile in pump updated. The pump rounds the basal to its own step: it gives ${"%.2f".format(23.7)} U per day instead of ${"%.2f".format(24.0)} U."
        )
        verifyNoPlainOkPosted()
    }

    @Test
    fun `a pump that gives the profile exactly gets the profile basal and the plain notice`() = runTest {
        setNewPsInPumpThatGives(null)

        assertThat(savedEps().basalBlocks).isEqualTo(profileSwitch.basalBlocks)
        assertThat(roundingNotices()).isEmpty()
        verifyOkPosted()
    }

    @Test
    fun `rounding that does not change the insulin per day gives the plain notice`() = runTest {
        setNewPsInPumpThatGives(listOf(ProfileValue(0, 0.95), ProfileValue(12 * 3600, 1.05)))

        assertThat(savedEps().basalBlocks).containsExactly(Block(12 * hour, 0.95), Block(12 * hour, 1.05)).inOrder()
        assertThat(roundingNotices()).isEmpty()
        verifyOkPosted()
    }

    // #4959 on a Medtronic: a scene ended during a 38 s write, the events queued up, and the write that followed was
    // made for a Nightscout id arriving, which carries no silent flag. So the scene marks the switch it writes.

    @Test
    fun `a write of a switch a scene marked posts no notice whichever event led to it`() = runTest {
        profileSwitchSilentGate.markSilent(140, now)

        setNewPsInPumpThatGives(null)

        assertThat(roundingNotices()).isEmpty()
        verifyNoPlainOkPosted()
    }

    @Test
    fun `a mark for another switch does not make this write silent`() = runTest {
        profileSwitchSilentGate.markSilent(141, now)

        setNewPsInPumpThatGives(null)

        verifyOkPosted()
    }

    // A mark lasts as long as the queue waits for one write, so it cannot silence a later write of the same switch,
    // for example the pump's basal changed by hand hours later.
    @Test
    fun `a mark from more than ten minutes ago does not make this write silent`() = runTest {
        profileSwitchSilentGate.markSilent(140, now - ProfileSwitchSilentGate.SILENT_FOR - 1)

        setNewPsInPumpThatGives(null)

        verifyOkPosted()
    }

    /** The pump had this basal already (enacted == false): nothing was updated, so nothing is said. */
    @Test
    fun `a set the pump did not need posts no notice but gets an EPS`() = runTest {
        setNewPsInPumpThatGives(listOf(ProfileValue(0, 0.95)), enacted = false)

        assertThat(savedEps().basalBlocks).containsExactly(Block(24 * hour, 0.95))
        assertThat(roundingNotices()).isEmpty()
        verifyNoPlainOkPosted()
    }

    /** The running profile is still the old one (U100) when the new one (U200) has just been set. */
    @Test
    fun `the rates are converted with the concentration of the profile that was set`() = runTest {
        whenever(profileFunction.getRequestedProfile()).thenReturn(profileSwitch.copy(id = 140, iCfg = someICfg.copy(concentration = 2.0)))
        whenever(persistenceLayer.getEffectiveProfileSwitchActiveAt(anyLong())).thenReturn(effectiveProfileSwitch.copy(id = 311, originalPsId = 139))
        testPumpPlugin.isProfileSet = false
        testPumpPlugin.delivered = listOf(ProfileValue(0, 0.5))

        rxBus.send(EventProfileChangeRequested())
        completeQueuedProfileSet()

        assertThat(savedEps().basalBlocks).containsExactly(Block(24 * hour, 1.0))
        assertThat(roundingNotices()).isEmpty()
    }

    @Test
    fun `a report that does not start at midnight is not used`() = runTest {
        setNewPsInPumpThatGives(listOf(ProfileValue(3600, 0.9)))

        assertThat(savedEps().basalBlocks).isEqualTo(profileSwitch.basalBlocks)
        assertThat(roundingNotices()).isEmpty()
    }

    /** The running profile holds hour values only. */
    @Test
    fun `a report with a half hour is not used`() = runTest {
        setNewPsInPumpThatGives(listOf(ProfileValue(0, 0.9), ProfileValue(1800, 1.0)))

        assertThat(savedEps().basalBlocks).isEqualTo(profileSwitch.basalBlocks)
    }

    /** One value per hour, as EOPatch reports it, is merged like the profile itself. */
    @Test
    fun `hours with the same rate are merged into one block`() = runTest {
        setNewPsInPumpThatGives((0 until 24).map { hour -> ProfileValue(hour * 3600, if (hour < 6) 0.95 else 1.0) })

        assertThat(savedEps().basalBlocks).containsExactly(Block(6 * hour, 0.95), Block(18 * hour, 1.0)).inOrder()
    }

    /** The texts of the "far from the profile" alarms raised. */
    private fun failedUpdateNotices(): List<String> =
        raisedAlerts().filter { it.kind == CoreAlert.BASAL_FAR_FROM_PROFILE }.map { text.gs(checkNotNull(it.text)) }

    /** Every alert the queue raised. */
    private fun raisedAlerts(): List<Alert> = argumentCaptor<Alert>().run {
        verify(alerts, atLeast(0)).raise(capture())
        allValues
    }

    /**
     * Seen on the DanaR emulator: a read one byte off gave 130.56 U/h for 0.51. A report that far from the profile is
     * not a rounding. The EPS must not take it, and the user must check the pump.
     */
    @Test
    fun `a report far from the profile is not used and the user is told to check the pump`() = runTest {
        setNewPsInPumpThatGives(listOf(ProfileValue(0, 0.0), ProfileValue(3600, 130.56)))

        assertThat(savedEps().basalBlocks).isEqualTo(profileSwitch.basalBlocks)
        assertThat(failedUpdateNotices()).containsExactly("The pump reports a basal far from the profile. AAPS keeps the profile basal. Check the basal rates in the pump.")
        // No "updated" beside the alarm.
        assertThat(roundingNotices()).isEmpty()
        verifyNoPlainOkPosted()
    }

    /** One hour far off is enough: the rest of the day does not make up for it. */
    @Test
    fun `one hour far from the profile is enough to not use the report`() = runTest {
        setNewPsInPumpThatGives((0 until 24).map { hour -> ProfileValue(hour * 3600, if (hour == 13) 1.5 else 1.0) })

        assertThat(savedEps().basalBlocks).isEqualTo(profileSwitch.basalBlocks)
    }

    /** A pump with a coarse step rounds by more than 0.1 U/h: up to its own step is a rounding. */
    @Test
    fun `a pump with a coarse step may round by its step`() = runTest {
        testPumpPlugin.pumpDescription.basalStep = 0.1
        setNewPsInPumpThatGives(listOf(ProfileValue(0, 0.85)))

        assertThat(savedEps().basalBlocks).containsExactly(Block(24 * hour, 0.85))
    }

    @Test
    fun `a report with times out of order is not used`() = runTest {
        setNewPsInPumpThatGives(listOf(ProfileValue(0, 0.9), ProfileValue(7200, 1.0), ProfileValue(3600, 1.1)))

        assertThat(savedEps().basalBlocks).isEqualTo(profileSwitch.basalBlocks)
    }

    /**
     * Issue #4959: a Scene reverting its own ProfileSwitch enacts a real write but must stay silent - no "Basal profile
     * in pump updated" card, with or without rounding. It still gets its EPS and clears a stale failure.
     */
    @Test
    fun `a set by a scene posts no notice`() = runTest {
        setNewPsInPumpThatGives(listOf(ProfileValue(0, 0.95)), EventProfileChangeRequested(silent = true))

        assertThat(savedEps().basalBlocks).containsExactly(Block(24 * hour, 0.95))
        assertThat(roundingNotices()).isEmpty()
        verifyNoPlainOkPosted()
        verify(alerts).resolve(UiInteraction.SOURCE, CoreAlert.PROFILE_UPDATE_FAILED.key)
    }

    /** A new pump with another step: the PS is the same, but the EPS must hold what this pump gives. */
    @Test
    fun `an effective PS set again gets a new EPS when this pump gives other rates`() = runTest {
        givenActiveEpsFrom(140)
        testPumpPlugin.isProfileSet = false
        testPumpPlugin.delivered = listOf(ProfileValue(0, 0.95))

        rxBus.send(EventProfileChangeRequested())
        completeQueuedProfileSet()

        assertThat(savedEps().basalBlocks).containsExactly(Block(24 * hour, 0.95))
    }

    /** Before, the rounded EPS never matched the PS by value, so a profile that was set looked unset for good. */
    @Test
    fun `a PS is set when the pump has it and its EPS holds the rounded basal`() = runTest {
        // Built before whenever(): the constructor reads activePlugin, a mock.
        val running = ProfileSealed.EPS(effectiveProfileSwitch.copy(originalPsId = 140, basalBlocks = listOf(Block(24 * hour, 0.95))), activePlugin)
        whenever(profileFunction.getProfile()).thenReturn(running)
        testPumpPlugin.isProfileSet = true

        assertThat(commandQueue.isThisProfileSet(ProfileSealed.PS(profileSwitch.copy(id = 140), activePlugin))).isTrue()
        assertThat(commandQueue.isThisProfileSet(ProfileSealed.PS(profileSwitch.copy(id = 141), activePlugin))).isFalse()
    }

    // endregion

    // region postProfileWriteResult — the central, driver-agnostic profile-set notification contract.
    // Drivers now only return (success, enacted, comment); every notification decision lives here.

    private fun enactResult(isSuccess: Boolean, isEnacted: Boolean, commentText: String = "", isCancelled: Boolean = false): PumpEnactResult {
        val result = mock<PumpEnactResult>()
        whenever(result.success).thenReturn(isSuccess)
        whenever(result.enacted).thenReturn(isEnacted)
        whenever(result.comment).thenReturn(commentText)
        whenever(result.cancelled).thenReturn(isCancelled)
        return result
    }

    // Both helpers match the String post() overload (id, text, level, validMinutes, sound, actions, validityCheck).
    // PROFILE_SET_OK now passes the TextRef and lets the notification resolve it, so this matches the
    // TextRef overload (id, textRef, level, validMinutes, date, validTo, sound, actions, validityCheck).
    private fun verifyOkPosted() =
        verify(notificationManager).post(
            eq(NotificationId.PROFILE_SET_OK), eq(CoreUiStrings.profile_set_ok),
            any<NotificationLevel>(), any<Int>(), any<Long>(), any<Long>(),
            anyOrNull(), any<List<NotificationAction>>(), anyOrNull()
        )

    private fun verifyNoPlainOkPosted() =
        verify(notificationManager, never()).post(
            eq(NotificationId.PROFILE_SET_OK), any<TextRef>(),
            any<NotificationLevel>(), any<Int>(), any<Long>(), any<Long>(),
            anyOrNull(), any<List<NotificationAction>>(), anyOrNull()
        )

    /** The profile alarm: CRITICAL with the bolus-error sound, until a write works. */
    private fun verifyFailureRaised(expected: TextRef) {
        val alert = raisedAlerts().single()
        assertThat(alert.kind).isEqualTo(CoreAlert.PROFILE_UPDATE_FAILED)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(alert.sound).isEqualTo(AlarmSound.BOLUS_ERROR)
        assertThat(alert.text).isEqualTo(expected)
    }

    private fun verifyNothingPosted() {
        verify(notificationManager, never()).post(any<NotificationId>(), any<String>(), any<NotificationLevel>(), any<Int>(), anyOrNull(), any<List<NotificationAction>>(), anyOrNull())
        verify(alerts, never()).raise(any())
    }

    @Test
    fun postProfileWriteResult_updated_clearsFailureAndLeavesTheConfirmationToNotifyProfileSet() {
        // profile updated: success=true, enacted=true → stale failure cleared. The confirmation waits for the basal
        // the pump gives, so it is posted later by notifyProfileSet, as one notice.
        val persisted = commandQueue.postProfileWriteResult(enactResult(isSuccess = true, isEnacted = true))

        assertThat(persisted).isTrue()
        verify(alerts).resolve(UiInteraction.SOURCE, CoreAlert.PROFILE_UPDATE_FAILED.key)
        verifyNothingPosted()
        verifyNoPlainOkPosted()
    }

    @Test
    fun postProfileWriteResult_alreadySet_isSilentButPersists() {
        // already set (basal unchanged): success=true, enacted=false → no confirmation, but still persist EPS.
        val persisted = commandQueue.postProfileWriteResult(enactResult(isSuccess = true, isEnacted = false))

        assertThat(persisted).isTrue()
        verify(alerts).resolve(UiInteraction.SOURCE, CoreAlert.PROFILE_UPDATE_FAILED.key)
        verifyNothingPosted()
    }

    @Test
    fun postProfileWriteResult_notInitialized_isSilentAndDoesNotPersist() {
        // not initialized: nothing was written, so the driver answers success=false, cancelled=true (#5487).
        // No alarm and no confirmation, and no EPS for a profile the pump does not run. KeepAlive sends it again.
        val persisted = commandQueue.postProfileWriteResult(enactResult(isSuccess = false, isEnacted = false, isCancelled = true))

        assertThat(persisted).isFalse()
        verifyNothingPosted()
        verify(notificationManager, never()).dismiss(any<NotificationId>())
    }

    @Test
    fun postProfileWriteResult_error_ringsFailureAlarmAndDoesNotPersist() {
        // any error: success=false → the profile alarm, rung with boluserror until a write works; driver comment surfaces.
        val persisted = commandQueue.postProfileWriteResult(enactResult(isSuccess = false, isEnacted = false, commentText = "pump rejected"))

        assertThat(persisted).isFalse()
        verifyFailureRaised(TextRef.Literal("pump rejected"))
        verify(alerts, never()).resolve(any(), any())
    }

    @Test
    fun postProfileWriteResult_timeout_ringsFailureAlarmWithFallbackText() {
        // timeout: result == null (the command was never completed) → treated as failure, generic fallback text.
        val persisted = commandQueue.postProfileWriteResult(null)

        assertThat(persisted).isFalse()
        verifyFailureRaised(CoreUiStrings.failed_update_basal_profile)
        verify(alerts, never()).resolve(any(), any())
    }
    // endregion

    /** A prime is in pump units, so it gets the priming constraint, not the bolus one that takes insulin units. */
    @Test
    fun `a prime is constrained in pump units`() = runTest {
        whenever(constraintChecker.applyPrimingConstraints(anyOrNull())).thenReturn(PumpInsulin(2.5))
        val prime = DetailedBolusInfo().apply { insulin = 3.0; bolusType = BS.Type.PRIMING }

        backgroundScope.launch { commandQueue.bolus(prime) }
        yield()

        assertThat(prime.insulin).isEqualTo(2.5)
        verify(constraintChecker, never()).applyBolusConstraints(any())
    }

    @Test
    fun doTests() = runTest {

        // start with empty queue
        assertThat(commandQueue.size()).isEqualTo(0)

        // add bolus command
        backgroundScope.launch { commandQueue.bolus(DetailedBolusInfo()) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)

        // add READSTATUS
        backgroundScope.launch { commandQueue.readStatus("anyString") }
        yield()
        assertThat(commandQueue.size()).isEqualTo(2)

        // adding another bolus should remove the first one (size still == 2)
        backgroundScope.launch { commandQueue.bolus(DetailedBolusInfo()) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(2)

        // clear the queue should reset size
        commandQueue.clear()
        assertThat(commandQueue.size()).isEqualTo(0)

        // add tempbasal
        backgroundScope.launch { commandQueue.tempBasalAbsolute(0.0, 30, true, validProfile, PumpSync.TemporaryBasalType.NORMAL) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)

        // add tempbasal percent. it should replace previous TEMPBASAL
        backgroundScope.launch { commandQueue.tempBasalPercent(0, 30, true, validProfile, PumpSync.TemporaryBasalType.NORMAL) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)

        // cancel tempbasal it should replace previous TEMPBASAL
        backgroundScope.launch { commandQueue.cancelTempBasal(enforceNew = false, autoForced = false) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)

        // add extended bolus
        backgroundScope.launch { commandQueue.extendedBolus(1.0, 30) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(2)

        // add extended should remove previous extended setting
        backgroundScope.launch { commandQueue.extendedBolus(1.0, 30) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(2)

        // cancel extended bolus should replace previous extended
        backgroundScope.launch { commandQueue.cancelExtended() }
        yield()
        assertThat(commandQueue.size()).isEqualTo(2)

        // add setProfile
        // TODO: this crash the test
        //        commandQueue.setProfile(validProfile, null)
        //        assertThat(commandQueue.size()).isEqualTo(3)

        // add loadHistory
        backgroundScope.launch { commandQueue.loadHistory(0.toByte()) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(3)

        // add loadEvents
        backgroundScope.launch { commandQueue.loadEvents() }
        yield()
        assertThat(commandQueue.size()).isEqualTo(4)

        // add clearAlarms
        backgroundScope.launch { commandQueue.clearAlarms() }
        yield()
        assertThat(commandQueue.size()).isEqualTo(5)

        // add deactivate
        backgroundScope.launch { commandQueue.deactivate() }
        yield()
        assertThat(commandQueue.size()).isEqualTo(6)

        commandQueue.clear()
        backgroundScope.launch { commandQueue.tempBasalAbsolute(0.0, 30, true, validProfile, PumpSync.TemporaryBasalType.NORMAL) }
        yield()
        commandQueue.pickup()
        assertThat(commandQueue.size()).isEqualTo(0)
        assertThat(commandQueue.performing).isNotNull()
        assertThat(commandQueue.performing?.commandType).isEqualTo(Command.CommandType.TEMPBASAL)
        commandQueue.resetPerforming()
        assertThat(commandQueue.performing).isNull()
    }

    @Test
    fun callingCancelAllBolusesClearsQueue() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)
        val smb = DetailedBolusInfo()
        smb.lastKnownBolusTime = System.currentTimeMillis()
        smb.bolusType = BS.Type.SMB
        // A manual bolus drops a queued SMB, so the two are never queued together: one at a time
        backgroundScope.launch { commandQueue.bolus(smb) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)
        commandQueue.cancelAllBoluses(null)
        assertThat(commandQueue.size()).isEqualTo(0)

        backgroundScope.launch { commandQueue.bolus(DetailedBolusInfo()) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)
        commandQueue.cancelAllBoluses(null)
        assertThat(commandQueue.size()).isEqualTo(0)
    }

    /** #4546: the SMB did not count the manual bolus, and the manual bolus did not count the SMB. */
    @Test
    fun `a manual bolus drops a queued SMB`() = runTest {
        var smbResult: PumpEnactResult? = null
        val smb = DetailedBolusInfo().apply {
            bolusType = BS.Type.SMB
            lastKnownBolusTime = System.currentTimeMillis()
        }
        backgroundScope.launch { smbResult = commandQueue.bolus(smb) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)

        backgroundScope.launch { commandQueue.bolus(DetailedBolusInfo().apply { insulin = 1.0 }) }
        yield() // the manual bolus drops the SMB
        yield() // the SMB caller resumes with its result

        assertThat(commandQueue.size()).isEqualTo(1)
        commandQueue.pickup()
        assertThat(commandQueue.performing()?.commandType).isEqualTo(Command.CommandType.BOLUS)
        assertThat(smbResult).isNotNull()
        assertThat(smbResult!!.success).isFalse()
        // Not a delivery failure: the loop runs again, and no bolus error alarm
        assertThat(smbResult.cancelled).isTrue()
        // The progress belongs to the manual bolus now
        assertThat(bolusProgressData.state.value?.isSMB).isFalse()
    }

    /**
     * #4546: an SMB that is being delivered cannot be dropped. Queued behind it, the manual bolus would share
     * the progress state with the SMB, so it is refused and the SMB is left alone.
     */
    @Test
    fun `a manual bolus is refused while an SMB is being delivered`() = runTest {
        var smbResult: PumpEnactResult? = null
        val smb = DetailedBolusInfo().apply {
            bolusType = BS.Type.SMB
            lastKnownBolusTime = System.currentTimeMillis()
        }
        backgroundScope.launch { smbResult = commandQueue.bolus(smb) }
        yield()
        commandQueue.pickup()

        val manual = commandQueue.bolus(DetailedBolusInfo().apply { insulin = 1.0 })

        assertThat(manual.success).isFalse()
        // No insulin was given: the user is told, but it is not a delivery error alarm
        assertThat(manual.cancelled).isTrue()
        assertThat(commandQueue.size()).isEqualTo(0)
        assertThat(commandQueue.performing()?.commandType).isEqualTo(Command.CommandType.SMB_BOLUS)
        assertThat(smbResult).isNull()
        assertThat(bolusProgressData.state.value?.isSMB).isTrue()
    }

    // ---- #5381: the bolus screens see an SMB being delivered, and no SMB starts while a bolus is confirmed ----

    @Test
    fun `smbBeingDelivered is true only while an SMB is the running command`() = runTest {
        val smb = DetailedBolusInfo().apply {
            bolusType = BS.Type.SMB
            lastKnownBolusTime = System.currentTimeMillis()
        }
        backgroundScope.launch { commandQueue.bolus(smb) }
        yield()
        // Waiting in the queue: it can still be dropped, so nothing waits for it.
        assertThat(commandQueue.smbBeingDelivered.value).isFalse()

        commandQueue.pickup()
        assertThat(commandQueue.smbBeingDelivered.value).isTrue()

        commandQueue.resetPerforming()
        assertThat(commandQueue.smbBeingDelivered.value).isFalse()
    }

    @Test
    fun `no SMB is queued while a bolus is waiting for confirmation`() = runTest {
        val pause = smbPause.begin()
        val smb = DetailedBolusInfo().apply {
            bolusType = BS.Type.SMB
            lastKnownBolusTime = System.currentTimeMillis()
        }

        val refused = commandQueue.bolus(smb)

        assertThat(refused.success).isFalse()
        assertThat(refused.enacted).isFalse()
        assertThat(commandQueue.size()).isEqualTo(0)

        // Confirmed or dropped: SMBs are queued again.
        smbPause.end(pause)
        backgroundScope.launch { commandQueue.bolus(smb) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun `dropWaitingSmb drops a waiting SMB and tells the loop it was not given`() = runTest {
        var smbResult: PumpEnactResult? = null
        val smb = DetailedBolusInfo().apply {
            bolusType = BS.Type.SMB
            lastKnownBolusTime = System.currentTimeMillis()
        }
        backgroundScope.launch { smbResult = commandQueue.bolus(smb) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)

        commandQueue.dropWaitingSmb()
        yield()

        assertThat(commandQueue.size()).isEqualTo(0)
        assertThat(smbResult!!.success).isFalse()
        // Not a delivery failure: the loop runs again with a temp basal, and no alarm rings
        assertThat(smbResult.cancelled).isTrue()
    }

    @Test
    fun `dropWaitingSmb leaves an SMB that is being delivered alone`() = runTest {
        val smb = DetailedBolusInfo().apply {
            bolusType = BS.Type.SMB
            lastKnownBolusTime = System.currentTimeMillis()
        }
        backgroundScope.launch { commandQueue.bolus(smb) }
        yield()
        commandQueue.pickup()

        commandQueue.dropWaitingSmb()

        assertThat(commandQueue.isRunning(Command.CommandType.SMB_BOLUS)).isTrue()
    }

    @Test
    fun smbIsRejectedIfABolusIsQueued() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.bolus(DetailedBolusInfo()) }
        yield()
        val smb = DetailedBolusInfo()
        smb.bolusType = BS.Type.SMB
        backgroundScope.launch { commandQueue.bolus(smb) }
        yield()

        // then
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun smbIsRejectedIfLastKnownBolusIsOutdated() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        val bolus = DetailedBolusInfo()
        bolus.bolusType = BS.Type.SMB
        bolus.lastKnownBolusTime = 0
        backgroundScope.launch { commandQueue.bolus(bolus) }
        yield()

        // then
        assertThat(commandQueue.size()).isEqualTo(0)
    }

    @Test
    fun isCustomCommandRunning() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.customCommand(CustomCommand1()) }
        yield()
        backgroundScope.launch { commandQueue.customCommand(CustomCommand2()) }
        yield()
        commandQueue.pickup()

        // then
        assertThat(commandQueue.isCustomCommandInQueue(CustomCommand1::class)).isTrue()
        assertThat(commandQueue.isCustomCommandInQueue(CustomCommand2::class)).isTrue()
        assertThat(commandQueue.isCustomCommandInQueue(CustomCommand3::class)).isFalse()

        assertThat(commandQueue.isCustomCommandRunning(CustomCommand1::class)).isTrue()
        assertThat(commandQueue.isCustomCommandRunning(CustomCommand2::class)).isFalse()
        assertThat(commandQueue.isCustomCommandRunning(CustomCommand3::class)).isFalse()

        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun isSetUserOptionsCommandInQueue() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.setUserOptions() }
        yield()

        // then
        assertThat(commandQueue.isReadStatusScheduled()).isFalse()
        assertThat(commandQueue.size()).isEqualTo(1)
        // next replaces the previously queued command (size stays at 1)
        backgroundScope.launch { commandQueue.setUserOptions() }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun isLoadEventsCommandInQueue() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.loadEvents() }
        yield()

        // then
        assertThat(commandQueue.isReadStatusScheduled()).isFalse()
        assertThat(commandQueue.size()).isEqualTo(1)
        // next replaces the previously queued command (size stays at 1)
        backgroundScope.launch { commandQueue.loadEvents() }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun isClearAlarmsCommandInQueue() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.clearAlarms() }
        yield()

        // then
        assertThat(commandQueue.isReadStatusScheduled()).isFalse()
        assertThat(commandQueue.size()).isEqualTo(1)
        // next replaces the previously queued command (size stays at 1)
        backgroundScope.launch { commandQueue.clearAlarms() }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun isDeactivateCommandInQueue() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.deactivate() }
        yield()

        // then
        assertThat(commandQueue.isReadStatusScheduled()).isFalse()
        assertThat(commandQueue.size()).isEqualTo(1)
        // next replaces the previously queued command (size stays at 1)
        backgroundScope.launch { commandQueue.deactivate() }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun isUpdateTimeCommandInQueue() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.updateTime() }
        yield() // let coroutine enqueue the command and suspend on the result Deferred

        // then
        assertThat(commandQueue.isReadStatusScheduled()).isFalse()
        assertThat(commandQueue.size()).isEqualTo(1)
        // next should be ignored
        backgroundScope.launch { commandQueue.updateTime() }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun isLoadTDDsCommandInQueue() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.loadTDDs() }
        yield()

        // then
        assertThat(commandQueue.size()).isEqualTo(1)
        // next replaces the previously queued command (size stays at 1)
        backgroundScope.launch { commandQueue.loadTDDs() }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun isLoadHistoryCommandInQueue() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.loadHistory(0) }
        yield()

        // then
        assertThat(commandQueue.isReadStatusScheduled()).isFalse()
        assertThat(commandQueue.size()).isEqualTo(1)
        // next replaces the previously queued command (size stays at 1)
        backgroundScope.launch { commandQueue.loadHistory(0) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun isProfileSetCommandInQueue() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when the same profile is already set — early return, nothing queued
        testPumpPlugin.isProfileSet = true
        val sameProfileResult = commandQueue.setProfile(effectiveProfile, false)
        assertThat(sameProfileResult.success).isTrue()
        assertThat(sameProfileResult.enacted).isFalse()
        assertThat(commandQueue.size()).isEqualTo(0)

        // different profile -> queued (awaits deferred, so run in backgroundScope)
        testPumpPlugin.isProfileSet = false
        backgroundScope.launch { commandQueue.setProfile(effectiveProfile, false) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)

        // next replaces the previously queued command (size stays at 1)
        backgroundScope.launch { commandQueue.setProfile(effectiveProfile, false) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)
        testPumpPlugin.isProfileSet = true
    }

    @Test
    fun isStopCommandInQueue() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.stopPump() }
        yield()

        // then
        assertThat(commandQueue.isReadStatusScheduled()).isFalse()
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun isStarCommandInQueue() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.startPump() }
        yield()

        // then
        assertThat(commandQueue.isReadStatusScheduled()).isFalse()
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun isSetTbrNotificationCommandInQueue() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.setTBROverNotification(true) }
        yield()

        // then
        assertThat(commandQueue.isReadStatusScheduled()).isFalse()
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun differentCustomCommandsAllowed() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.customCommand(CustomCommand1()) }
        yield()
        backgroundScope.launch { commandQueue.customCommand(CustomCommand2()) }
        yield()

        // then
        assertThat(commandQueue.size()).isEqualTo(2)
    }

    @Test
    fun sameCustomCommandNotAllowed() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.customCommand(CustomCommand1()) }
        yield()
        backgroundScope.launch { commandQueue.customCommand(CustomCommand1()) }
        yield()

        // then
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    @Test
    fun readStatusTwiceIsNotAllowed() = runTest {
        // given
        assertThat(commandQueue.size()).isEqualTo(0)

        // when
        backgroundScope.launch { commandQueue.readStatus("1") }
        yield()
        backgroundScope.launch { commandQueue.readStatus("2") }
        yield()

        // then
        assertThat(commandQueue.size()).isEqualTo(1)
        assertThat(commandQueue.statusInQueue()).isTrue()
    }

    @Test
    fun aReadStatusThatWaitsMoreThan15Minutes_isReportedOnce() = runTest {
        // The queue does not move, and KeepAlive asks for the status every 5 minutes (#5801).
        backgroundScope.launch { commandQueue.readStatus("waiting") }
        yield()

        for (minute in 0L..30L step 5) {
            whenever(dateUtil.now()).thenReturn(now + minute * 60_000L)
            assertThat(commandQueue.isReadStatusScheduled()).isTrue()
        }

        verify(fabricPrivacy, times(1)).logCustom("CommandExecutorStuck")
    }

    @Test
    fun aReadStatusThatRan_isNotReportedAfterALongGap() = runTest {
        backgroundScope.launch { commandQueue.readStatus("runs") }
        yield()
        assertThat(commandQueue.isReadStatusScheduled()).isTrue()
        // The executor takes it: it is no longer waiting in the queue.
        commandQueue.pickup()

        // The next question comes after a long gap, as in Doze (#5801).
        whenever(dateUtil.now()).thenReturn(now + 20 * 60_000L)

        assertThat(commandQueue.isReadStatusScheduled()).isFalse()
        verify(fabricPrivacy, never()).logCustom("CommandExecutorStuck")
    }

    private class CustomCommand1 : CustomCommand {

        override val statusDescription: String
            get() = "CUSTOM COMMAND 1"
    }

    private class CustomCommand2 : CustomCommand {

        override val statusDescription: String
            get() = "CUSTOM COMMAND 2"
    }

    private class CustomCommand3 : CustomCommand {

        override val statusDescription: String
            get() = "CUSTOM COMMAND 3"
    }

    // --- Running-mode gate tests ---
    //
    // These verify the queue rejects commands when the active running mode forbids them.
    // The gate itself is exhaustively tested in PumpCommandGateTest; here we only verify the queue
    // calls the gate and returns its decision to the caller.

    @Test
    fun `tempBasalAbsolute non-zero is rejected during DISCONNECTED_PUMP`() = runTest {
        stubActiveMode(app.aaps.core.data.model.RM.Mode.DISCONNECTED_PUMP)
        val result = commandQueue.tempBasalAbsolute(1.5, 30, true, validProfile, PumpSync.TemporaryBasalType.NORMAL)
        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
    }

    @Test
    fun `tempBasalAbsolute rate zero passes during DISCONNECTED_PUMP`() = runTest {
        // The reconciler must be able to enact zero-TBR while DISCONNECTED_PUMP is active.
        stubActiveMode(app.aaps.core.data.model.RM.Mode.DISCONNECTED_PUMP)
        backgroundScope.launch { commandQueue.tempBasalAbsolute(0.0, 30, true, validProfile, PumpSync.TemporaryBasalType.EMULATED_PUMP_SUSPEND) }
        yield()
        assertThat(commandQueue.size()).isGreaterThan(0)
    }

    @Test
    fun `bolus is rejected during DISCONNECTED_PUMP`() = runTest {
        stubActiveMode(app.aaps.core.data.model.RM.Mode.DISCONNECTED_PUMP)
        val info = DetailedBolusInfo().also { it.insulin = 1.0 }
        val result = commandQueue.bolus(info)
        assertThat(result.success).isFalse()
    }

    /** A prime goes into the air, and the user primes exactly while the pump is disconnected (#5469). */
    @Test
    fun `prime is queued during DISCONNECTED_PUMP`() = runTest {
        stubActiveMode(RM.Mode.DISCONNECTED_PUMP)
        whenever(constraintChecker.applyPrimingConstraints(anyOrNull())).thenReturn(PumpInsulin(0.5))
        val prime = DetailedBolusInfo().apply { insulin = 0.5; bolusType = BS.Type.PRIMING }

        backgroundScope.launch { commandQueue.bolus(prime) }
        yield()

        assertThat(commandQueue.bolusInQueue()).isTrue()
    }

    @Test
    fun `extendedBolus is rejected during DISCONNECTED_PUMP`() = runTest {
        stubActiveMode(app.aaps.core.data.model.RM.Mode.DISCONNECTED_PUMP)
        val result = commandQueue.extendedBolus(2.0, 30)
        assertThat(result.success).isFalse()
    }

    @Test
    fun `cancelTempBasal is allowed during DISCONNECTED_PUMP`() = runTest {
        // Cancel is always allowed — it is the primitive used by RESUME and startup drift.
        stubActiveMode(app.aaps.core.data.model.RM.Mode.DISCONNECTED_PUMP)
        backgroundScope.launch { commandQueue.cancelTempBasal(enforceNew = true, autoForced = false) }
        yield()
        assertThat(commandQueue.size()).isGreaterThan(0)
    }

    @Test
    fun `tempBasalAbsolute non-zero is allowed during SUSPENDED_BY_USER`() = runTest {
        // SUSPENDED_BY_USER is the temporary counterpart of DISABLED_LOOP — manual delivery stays
        // available; the gate does not block TBR / bolus / EB.
        stubActiveMode(app.aaps.core.data.model.RM.Mode.SUSPENDED_BY_USER)
        backgroundScope.launch { commandQueue.tempBasalAbsolute(1.5, 30, true, validProfile, PumpSync.TemporaryBasalType.NORMAL) }
        yield()
        assertThat(commandQueue.size()).isGreaterThan(0)
    }

    @Test
    fun `bolus is allowed during SUSPENDED_BY_USER`() = runTest {
        stubActiveMode(app.aaps.core.data.model.RM.Mode.SUSPENDED_BY_USER)
        val info = DetailedBolusInfo().also { it.insulin = 1.0 }
        backgroundScope.launch { commandQueue.bolus(info) }
        yield()
        assertThat(commandQueue.size()).isGreaterThan(0)
    }

    @Test
    fun `working mode allows all commands`() = runTest {
        stubActiveMode(app.aaps.core.data.model.RM.Mode.CLOSED_LOOP)
        backgroundScope.launch { commandQueue.tempBasalAbsolute(1.5, 30, true, validProfile, PumpSync.TemporaryBasalType.NORMAL) }
        yield()
        // cancelTempBasal replaces pending TEMPBASAL commands, so size stays at 1
        backgroundScope.launch { commandQueue.cancelTempBasal(enforceNew = true, autoForced = false) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)
    }

    /**
     * The queue status carries real styling now.
     *
     * It used to be assembled as an HTML string and handed to `Html.fromHtml`, but the only consumer
     * flattened that with `toString()` - which keeps the line breaks and silently drops the bold,
     * because a String cannot carry spans. So the emphasis on the command actually executing never
     * reached the screen. These two tests pin both halves of the replacement: one line per command,
     * and the running one actually bold.
     */
    /**
     * The two command captions the status list is built from.
     *
     * `read_status` takes an argument, and the shared mock formats it from the NO-ARG `gs(id)`, so
     * this has to hand back the template rather than the finished string.
     */
    private fun stubStatusCaptions() {
    }

    @Test
    fun `queued commands are listed one per line`() = runTest {
        stubStatusCaptions()
        backgroundScope.launch { commandQueue.readStatus("test") }
        yield()

        val status = commandQueue.statusAsAnnotated()

        assertThat(status.text).isNotEmpty()
        // Only one command queued and nothing running, so there is no separator yet.
        assertThat(status.text).doesNotContain("\n")
        assertThat(status.spanStyles).isEmpty()
    }

    @Test
    fun `the executing command is bold, the queued ones are not`() = runTest {
        stubStatusCaptions()
        backgroundScope.launch { commandQueue.readStatus("test") }
        yield()
        // pickup() moves the head of the queue into `performing`, which is what the bold marks.
        commandQueue.pickup()
        backgroundScope.launch { commandQueue.loadEvents() }
        yield()

        val status = commandQueue.statusAsAnnotated()

        assertThat(status.text).contains("\n")
        val bold = status.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }
        assertThat(bold).hasSize(1)
        // Exactly the first line - the running command - and nothing after it.
        assertThat(bold.single().start).isEqualTo(0)
        assertThat(bold.single().end).isEqualTo(status.text.indexOf('\n'))
    }

    // ---- withHold ----
    //
    // Holding exists for applying imported settings, which stops and starts pump drivers. Sampling
    // size()/performing() and then applying is not enough on its own: the loop or an automation can
    // enqueue between the check and the teardown, and that command starts against a driver that is
    // being pulled out from under it.

    @Test
    fun `withHold runs the block and reports success when nothing is in flight`() = runTest {
        var ran = false

        val held = commandQueue.withHold("test", 1.seconds) { ran = true }

        assertThat(held).isTrue()
        assertThat(ran).isTrue()
    }

    /** What the executor loop reads. It must be up for the whole block and down again afterwards. */
    @Test
    fun `the queue reports itself held only while the block runs`() = runTest {
        assertThat(commandQueue.isHeld()).isFalse()

        commandQueue.withHold("test", 1.seconds) {
            assertThat(commandQueue.isHeld()).isTrue()
        }

        assertThat(commandQueue.isHeld()).isFalse()
    }

    /**
     * The flag goes up before the wait, not after it. That ordering is the point: from the moment the
     * hold is asked for, nothing new is picked up, so waiting for `performing` to clear actually
     * reaches an idle pump instead of racing the next command onto it.
     */
    @Test
    fun `the hold is up while it is still waiting for the command in flight`() = runTest {
        commandQueue.performing = mock<Command>()
        var ran = false

        val holder = backgroundScope.launch { commandQueue.withHold("test", 5.seconds) { ran = true } }
        yield()

        assertThat(commandQueue.isHeld()).isTrue()
        assertThat(ran).isFalse()   // still waiting - nothing applied yet

        commandQueue.performing = null
        holder.join()

        assertThat(ran).isTrue()
    }

    /** A command that never finishes must not leave the caller waiting for ever, or the queue held. */
    @Test
    fun `a command that never finishes refuses the hold`() = runTest {
        commandQueue.performing = mock<Command>()
        var ran = false

        val held = commandQueue.withHold("test", 200.milliseconds) { ran = true }

        assertThat(held).isFalse()
        assertThat(ran).isFalse()   // nothing is applied when the hold is refused
        assertThat(commandQueue.isHeld()).isFalse()
    }

    /**
     * The one failure that would matter most: a hold that leaks. The queue would stop picking up
     * anything for the rest of the session - no bolus, no temporary basal - so the release is in a
     * `finally` and this pins it.
     */
    @Test
    fun `the hold is released when the block throws`() = runTest {
        val thrown = runCatching {
            commandQueue.withHold("test", 1.seconds) { error("boom") }
        }

        assertThat(thrown.isFailure).isTrue()
        assertThat(commandQueue.isHeld()).isFalse()
    }

    /** Two holders do not overlap: the second waits rather than ending the first one's hold early. */
    @Test
    fun `holders do not overlap`() = runTest {
        val order = mutableListOf<String>()

        val first = backgroundScope.launch {
            commandQueue.withHold("first", 5.seconds) {
                order += "first in"
                delay(100)
                order += "first out"
            }
        }
        yield()
        val second = backgroundScope.launch {
            commandQueue.withHold("second", 5.seconds) { order += "second in" }
        }
        first.join()
        second.join()

        assertThat(order).containsExactly("first in", "first out", "second in").inOrder()
    }

    private suspend fun stubActiveMode(mode: app.aaps.core.data.model.RM.Mode) {
        whenever(persistenceLayer.getRunningModeActiveAt(anyLong())).thenReturn(
            app.aaps.core.data.model.RM(timestamp = 0, mode = mode, duration = 0L)
        )
        // Resource strings used by the gate's rejection comment.
        whenever(rh.gs(app.aaps.core.interfaces.R.string.pump_disconnected)).thenReturn("pump disconnected")
        whenever(rh.gs(app.aaps.core.interfaces.R.string.loopsuspended)).thenReturn("loop suspended")
        whenever(rh.gs(app.aaps.core.interfaces.R.string.pumpsuspended)).thenReturn("pump suspended")
    }

    // ---- dropping the queue ---------------------------------------------------------------

    /**
     * What a dropped command tells the caller.
     *
     * The drain used to answer `success = true` for the import, and `LoopPlugin.invoke` branches on
     * `enacted || success`: it carried on behind a temp basal that never reached the pump and then
     * delivered an SMB against it. `CommandQueueImplementation.bolus` also persists carbs on a
     * successful result, for insulin that was never given.
     */
    @Test
    fun `a dropped command reports failure when the drain says so`() = runTest {
        var result: PumpEnactResult? = null
        backgroundScope.launch { result = commandQueue.bolus(DetailedBolusInfo()) }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)

        commandQueue.cancelAll(TextRef.Literal("import"), success = false)
        yield()

        assertThat(commandQueue.size()).isEqualTo(0)
        assertThat(result).isNotNull()
        assertThat(result!!.success).isFalse()
        assertThat(result.enacted).isFalse()
    }

    /**
     * What the `success` flag actually costs. `CommandExecutor` drops the queue when the pump is not
     * configured - selected but never paired - and it used to do that with `success = true`. [bolus]
     * persists the accompanying carbs on a successful result, so the carbs were written for insulin
     * that never left the pump, and the loop then counted them.
     */
    @Test
    fun `carbs are not persisted when the bolus was dropped`() = runTest {
        backgroundScope.launch { commandQueue.bolus(DetailedBolusInfo().apply { insulin = 1.0; carbs = 20.0 }) }
        yield()

        commandQueue.cancelAll(TextRef.Literal("pump not configured"), success = false)
        yield()

        verify(persistenceLayer, never()).insertOrUpdateCarbs(anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())
    }

    // ---- the eCarbs of a meal are stored exactly when its carbs are (#5491) ----

    /** 80 g now and 35 g of eCarbs from +60 min for 3 h, as a pizza in the wizard. */
    private fun meal(insulin: Double) = DetailedBolusInfo().apply {
        this.insulin = insulin
        carbs = 80.0
        eCarbs = ECarbs(grams = 35, timestamp = 1_700_003_600_000L, durationHours = 3, delayMinutes = 60)
    }

    /** They used to be stored before the pump answered, so a failed bolus left them alone in the database. */
    @Test
    fun `eCarbs are not persisted when the bolus was dropped`() = runTest {
        backgroundScope.launch { commandQueue.bolus(meal(insulin = 1.0)) }
        yield()
        // Or the check below would pass without a bolus ever being queued
        assertThat(commandQueue.bolusInQueue()).isTrue()

        commandQueue.cancelAll(TextRef.Literal("pump not configured"), success = false)
        yield()

        verify(persistenceLayer, never()).insertOrUpdateCarbs(anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())
    }

    @Test
    fun `eCarbs are stored with the carbs after a successful bolus`() = runTest {
        useRealExecutor()

        val result = bolusOnRealThreads(meal(insulin = 1.0))

        assertThat(result?.success).isTrue()
        val stored = argumentCaptor<CA>()
        verify(persistenceLayer, times(2)).insertOrUpdateCarbs(stored.capture(), anyOrNull(), anyOrNull(), anyOrNull())
        assertThat(stored.allValues.map { it.amount }).containsExactly(80.0, 35.0).inOrder()
    }

    /** No insulin, nothing for the pump: both are stored at once, and the eCarbs keep their own time and duration. */
    @Test
    fun `a carbs-only entry stores its eCarbs at once with the carbs`() = runTest {
        val result = commandQueue.bolus(meal(insulin = 0.0))

        assertThat(result.success).isTrue()
        val stored = argumentCaptor<CA>()
        verify(persistenceLayer, times(2)).insertOrUpdateCarbs(stored.capture(), anyOrNull(), anyOrNull(), anyOrNull())
        assertThat(stored.firstValue.amount).isEqualTo(80.0)
        assertThat(stored.secondValue.amount).isEqualTo(35.0)
        assertThat(stored.secondValue.timestamp).isEqualTo(1_700_003_600_000L)
        assertThat(stored.secondValue.duration).isEqualTo(3 * 3_600_000L)
    }

    /**
     * Dropping is not failing. The alarm in `MasterActionExecutorImpl` fires on `!success`, so
     * without this flag the import would start raising BOLUS_DELIVERY_FAILED where nothing failed -
     * the same reason a bolus the user stopped does not alarm.
     */
    @Test
    fun `a dropped command is marked cancelled, whatever it reports`() = runTest {
        var failed: PumpEnactResult? = null
        backgroundScope.launch { failed = commandQueue.bolus(DetailedBolusInfo()) }
        yield()
        commandQueue.cancelAll(TextRef.Literal("import"), success = false)
        yield()

        var noOp: PumpEnactResult? = null
        backgroundScope.launch { noOp = commandQueue.bolus(DetailedBolusInfo()) }
        yield()
        // A drain that still reports success. No production caller passes true any more - the last one,
        // CommandExecutor's "pump not configured", was flipped to false - but the flag is part of the
        // API, and the point here is that `cancelled` is set either way.
        commandQueue.cancelAll(TextRef.Literal("drained, reported as success"), success = true)
        yield()

        assertThat(failed!!.cancelled).isTrue()
        assertThat(noOp!!.cancelled).isTrue()
        assertThat(noOp.success).isTrue()
    }

    /**
     * A connection timeout is a real delivery failure, not a drop on purpose, so it must NOT be
     * marked cancelled - otherwise the BOLUS_DELIVERY_FAILED alarm stops firing when the pump
     * cannot be reached, which is exactly when it is needed.
     */
    @Test
    fun `a connection timeout is a failure, not a cancellation`() = runTest {
        var result: PumpEnactResult? = null
        backgroundScope.launch { result = commandQueue.bolus(DetailedBolusInfo()) }
        yield()

        commandQueue.clear()
        yield()

        assertThat(result!!.success).isFalse()
        assertThat(result.cancelled).isFalse()
    }

    // region stuck command alarm (#5209)

    private fun verifyDriverAlarm(mode: VerificationMode) =
        verify(alerts, mode).raise(argThat { kind == CoreAlert.PUMP_DRIVER_NOT_RESPONDING })

    @Test
    fun `a command still running after 30 minutes raises the driver alarm and finishing it dismisses the alarm`() = runTest {
        val queue = newQueue(backgroundScope)
        backgroundScope.launch { queue.readStatus("test") }
        runCurrent()
        queue.pickup()
        val command = checkNotNull(queue.performing())

        advanceTimeBy(29.minutes)
        runCurrent()
        verifyDriverAlarm(never())

        advanceTimeBy(2.minutes)
        runCurrent()
        verifyDriverAlarm(times(1))
        verify(alerts, never()).resolve(UiInteraction.SOURCE, CoreAlert.PUMP_DRIVER_NOT_RESPONDING.key)

        command.completion.complete(enactResult(isSuccess = true, isEnacted = false))
        runCurrent()
        verify(alerts).resolve(UiInteraction.SOURCE, CoreAlert.PUMP_DRIVER_NOT_RESPONDING.key)
    }

    @Test
    fun `a command that finishes in time raises no driver alarm`() = runTest {
        val queue = newQueue(backgroundScope)
        backgroundScope.launch { queue.readStatus("test") }
        runCurrent()
        queue.pickup()
        val command = checkNotNull(queue.performing())

        advanceTimeBy(10.minutes)
        command.completion.complete(enactResult(isSuccess = true, isEnacted = false))
        advanceTimeBy(60.minutes)
        runCurrent()

        verifyDriverAlarm(never())
        verify(alerts, never()).resolve(UiInteraction.SOURCE, CoreAlert.PUMP_DRIVER_NOT_RESPONDING.key)
    }

    /** A drain clears `performing` while the command is still running. The alarm must still come. */
    @Test
    fun `a drain while a command is stuck does not hide the driver alarm`() = runTest {
        val queue = newQueue(backgroundScope)
        backgroundScope.launch { queue.readStatus("test") }
        runCurrent()
        queue.pickup()

        queue.cancelAll(CoreUiStrings.connectiontimedout, success = false)
        assertThat(queue.performing()).isNull()
        advanceTimeBy(31.minutes)
        runCurrent()

        verifyDriverAlarm(times(1))
    }

    // endregion

    /**
     * #5193: cancelAllBoluses went through removeAll, which reports success because it is meant for a
     * newer command replacing an older one. bolus() then saved the carbs of a bolus the pump never got.
     */
    @Test
    fun `carbs are not persisted when a queued bolus is cancelled by cancelAllBoluses`() = runTest {
        var result: PumpEnactResult? = null
        backgroundScope.launch {
            result = commandQueue.bolus(DetailedBolusInfo().apply { insulin = 1.0; carbs = 20.0 })
        }
        yield()
        assertThat(commandQueue.size()).isEqualTo(1)

        commandQueue.cancelAllBoluses(null)
        yield()

        assertThat(commandQueue.size()).isEqualTo(0)
        assertThat(result).isNotNull()
        assertThat(result!!.success).isFalse()
        // A stop by the user is not a delivery failure, so it must not ring the bolus error alarm.
        assertThat(result.cancelled).isTrue()
        verify(persistenceLayer, never()).insertOrUpdateCarbs(anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())
    }

    /** #5193, the replace path: a queued bolus replaced by a newer one was not delivered either. */
    @Test
    fun `carbs are not persisted when a queued bolus is replaced by a newer one`() = runTest {
        var replaced: PumpEnactResult? = null
        backgroundScope.launch {
            replaced = commandQueue.bolus(DetailedBolusInfo().apply { insulin = 1.0; carbs = 20.0 })
        }
        yield()
        backgroundScope.launch { commandQueue.bolus(DetailedBolusInfo().apply { insulin = 2.0 }) }
        yield() // the second bolus replaces the first
        yield() // the first caller resumes with its result

        assertThat(commandQueue.size()).isEqualTo(1)
        assertThat(replaced).isNotNull()
        assertThat(replaced!!.success).isFalse()
        assertThat(replaced.cancelled).isTrue()
        verify(persistenceLayer, never()).insertOrUpdateCarbs(anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull())
    }

    /**
     * The drain used to complete the caller directly, so `CommandBolus.cancel` never ran and the
     * bolus progress it owns was left running with nothing to finish it.
     */
    @Test
    fun `dropping a bolus clears the progress it owns`() = runTest {
        backgroundScope.launch { commandQueue.bolus(DetailedBolusInfo()) }
        yield()
        assertThat(bolusProgressData.state.value).isNotNull()

        commandQueue.cancelAll(TextRef.Literal("import"), success = false)
        yield()

        assertThat(bolusProgressData.state.value).isNull()
    }

    /**
     * The pump screens update the queue text only on [EventQueueChanged]. A queue dropped because no connection was
     * possible sent none, so the Pod screen kept showing "DEACTIVATE POD" after the pod was discarded.
     */
    @Test
    fun `a dropped queue tells the screens`() = runTest {
        backgroundScope.launch { commandQueue.readStatus("test") }
        runCurrent()
        assertThat(commandQueue.size()).isEqualTo(1)
        var changes = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { rxBus.toFlow(EventQueueChanged::class).collect { changes++ } }

        commandQueue.clear()
        runCurrent()

        assertThat(commandQueue.size()).isEqualTo(0)
        assertThat(changes).isEqualTo(1)
    }
}
