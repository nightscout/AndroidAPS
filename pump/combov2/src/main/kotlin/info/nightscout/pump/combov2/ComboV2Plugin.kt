package info.nightscout.pump.combov2

import android.content.Context
import android.content.Intent
import androidx.annotation.VisibleForTesting
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.TE
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.constraints.PluginConstraints
import app.aaps.core.interfaces.constraints.PumpPluginConstraints
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpPluginBase
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.comment
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.pump.mapState
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventInitializationChanged
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.rx.events.EventShowSnackbar
import app.aaps.core.interfaces.sharedPreferences.KeyValueStore
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.ui.compose.icons.IcPluginCombo
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import info.nightscout.comboctl.android.AndroidBluetoothInterface
import info.nightscout.comboctl.base.BasicProgressStage
import info.nightscout.comboctl.base.BluetoothBusyException
import info.nightscout.comboctl.base.BluetoothNotAvailableException
import info.nightscout.comboctl.base.BluetoothNotEnabledException
import info.nightscout.comboctl.base.ComboException
import info.nightscout.comboctl.base.DisplayFrame
import info.nightscout.comboctl.base.NullDisplayFrame
import info.nightscout.comboctl.base.PairingPIN
import info.nightscout.comboctl.base.ProgressReport
import info.nightscout.comboctl.main.BasalProfile
import info.nightscout.comboctl.main.QuantityNotChangingException
import info.nightscout.comboctl.main.RTCommandProgressStage
import info.nightscout.comboctl.parser.AlertScreenContent
import info.nightscout.comboctl.parser.AlertScreenException
import info.nightscout.comboctl.parser.BatteryState
import info.nightscout.comboctl.parser.ReservoirState
import info.nightscout.pump.combov2.alerts.ComboAlerts
import info.nightscout.pump.combov2.compose.ComboV2ComposeContent
import info.nightscout.pump.combov2.keys.ComboBooleanKey
import info.nightscout.pump.combov2.keys.ComboBooleanNonKey
import info.nightscout.pump.combov2.keys.ComboIntKey
import info.nightscout.pump.combov2.keys.ComboIntNonKey
import info.nightscout.pump.combov2.keys.ComboLongNonKey
import info.nightscout.pump.combov2.keys.ComboStringNonKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.joda.time.DateTime
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import dev.zacsweers.metro.IntKey as MetroIntKey
import info.nightscout.comboctl.base.BluetoothAddress as ComboCtlBluetoothAddress
import info.nightscout.comboctl.base.LogLevel as ComboCtlLogLevel
import info.nightscout.comboctl.base.Logger as ComboCtlLogger
import info.nightscout.comboctl.base.Tbr as ComboCtlTbr
import info.nightscout.comboctl.main.Pump as ComboCtlPump
import info.nightscout.comboctl.main.PumpManager as ComboCtlPumpManager

/** The name of this driver in the user log. */
internal val ComboLogSource = DriverLogSource("Combo")

internal const val PUMP_ERROR_TIMEOUT_INTERVAL_MSECS = 1000L * 60 * 5

/**
 * Caps an absolute temp basal [rate] at [maxTempPercent] of the pump's current [baseRate], both in
 * pump units per hour. No cap while the base rate is unknown (0): a cap of 0 would turn every temp
 * basal into 0 U/h.
 */
internal fun capToMaxTempPercent(rate: Double, baseRate: Double, maxTempPercent: Int): Double =
    if (baseRate <= 0.0) rate else rate.coerceAtMost(baseRate * maxTempPercent / 100.0)

/**
 * The Combo temp basal percentage for [rate], given the pump's current [baseRate] (more than 0). The Combo takes steps
 * of 10 %.
 *
 * Above 100 % it is rounded down, as `SafetyPlugin` does for pumps with absolute temp basals: [rate] may already be cut
 * to the max basal, and rounding up would give more than that (#5725). At or below 100 % it is the nearest step.
 */
internal fun tempPercentFor(rate: Double, baseRate: Double): Int {
    val percentage = rate / baseRate * 100.0
    return (if (percentage > 100.0) Round.floorTo(percentage, 10.0) else Round.roundTo(percentage, 10.0)).roundToInt()
}

/**
 * Milliseconds from [now] until the next full hour, at least 1.
 *
 * Never 0: delay(0) returns at once, without suspending and without checking for a cancellation.
 * The basal UI loop used to wait max(58 - minute, 0) minutes, so at minute 58 and 59 it spun until
 * the hour turned, and a disconnect waited for it for up to a minute (#5261).
 */
internal fun millisUntilNextHour(now: DateTime): Long {
    val millisIntoHour = now.minuteOfHour().get() * 60_000L + now.secondOfMinute().get() * 1000L + now.millisOfSecond().get()
    return (60 * 60_000L - millisIntoHour).coerceAtLeast(1L)
}

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@PumpDriver
@MetroIntKey(1060)
@SingleIn(AppScope::class)
@Inject
class ComboV2Plugin(
    aapsLogger: AAPSLogger,
    override val rh: ResourceHelper,
    preferences: Preferences,
    commandQueue: CommandQueue,
    private val context: Context,
    private val rxBus: RxBus,
    sp: KeyValueStore,
    private val pumpSync: PumpSync,
    private val dateUtil: DateUtil,
    notificationManager: NotificationManager,
    private val config: Config,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val bolusProgressData: BolusProgressData,
    private val concentrationHelper: ConcentrationHelper,
    private val comboAlerts: ComboAlerts
) :
    PumpPluginBase(
        pluginDescription = PluginDescription()
            .mainType(PluginType.PUMP)
            .composeContent { plugin ->
                ComboV2ComposeContent(
                    pluginName = rh.gs(R.string.combov2_plugin_name),
                    combov2Plugin = plugin as ComboV2Plugin
                )
            }
            .icon(IcPluginCombo)
            .pluginName(TextRef.AndroidRes(R.string.combov2_plugin_name))
            .description(TextRef.AndroidRes(R.string.combov2_plugin_description)),
        ownPreferences = ComboIntKey.entries + ComboBooleanKey.entries + ComboStringNonKey.entries + ComboIntNonKey.entries + ComboLongNonKey.entries +
            ComboBooleanNonKey.entries,
        aapsLogger, rh, preferences, commandQueue, notificationManager
    ), Pump, PluginConstraints, PumpPluginConstraints {

    override val logSources: List<LogSource> = listOf(ComboLogSource)

    // Coroutine scope and the associated job. All coroutines
    // that are started in this plugin are part of this scope.
    private var pumpCoroutineScopeJob = SupervisorJob()
    private var pumpCoroutineScope = CoroutineScope(Dispatchers.Default + pumpCoroutineScopeJob)

    private val _pumpDescription = PumpDescription()

    private val pumpStateStore = AAPSPumpStateStore(sp)
    private var pumpStateBackup: AAPSPumpStateStore.StatesBackup? = null

    // These are initialized in onStart() and torn down in onStop().
    private var bluetoothInterface: AndroidBluetoothInterface? = null
    @VisibleForTesting internal var pumpManager: ComboCtlPumpManager? = null
    private var initializationChangedEventSent = false

    // These are initialized in connect() and torn down in disconnect().
    @VisibleForTesting internal var pump: ComboCtlPump? = null
    // Volatile: the job itself sets it to null, the queue reads it in connect().
    @Volatile @VisibleForTesting internal var connectionSetupJob: Job? = null
    private var stateAndStatusFlowsDeferred: Deferred<Unit>? = null
    private var pumpUIFlowsDeferred: Deferred<Unit>? = null

    // States for the Pump interface and for the UI.
    private var pumpStatus: ComboCtlPump.Status? = null
    private val _lastConnectionTimestamp = MutableStateFlow(0L)
    private val _lastBolusUIFlow = MutableStateFlow<ComboCtlPump.LastBolus?>(null)
    private var lastComboAlert: AlertScreenContent? = null

    // States for when the pump reports an error. We then want isInitialized()
    // to return false until either the user presses the Refresh button or the
    // pumpErrorTimeoutJob expires. That way, the loop won't run until then,
    // giving the user a chance to handle the error.
    // Volatile: set by the pump coroutine, read by the queue, cleared by the timer and the UI.
    @Volatile
    @get:VisibleForTesting
    internal var pumpErrorObserved = false
        private set
    private var pumpErrorTimeoutJob: Job? = null

    /** Changes [pumpErrorObserved] and [pumpErrorTimeoutJob] together, so an error never finds a timer that is ending. */
    private val pumpErrorLock = Any()

    // A var only so that a test can make it short.
    @VisibleForTesting internal var pumpErrorTimeoutMillis = PUMP_ERROR_TIMEOUT_INTERVAL_MSECS

    // Set to true if a disconnect request came in while the driver
    // was in the Connecting, CheckingPump, or ExecutingCommand
    // state (in other words, while isBusy() was returning true).
    private var disconnectRequestPending = false

    // Removes an unpaired pump in the background, see startRemoval().
    // Volatile: set by the UI thread, read by the pairing coroutine.
    @Volatile @VisibleForTesting internal var removalJob: Job? = null

    // The current driver state. We use a StateFlow here to
    // allow other components to react to state changes.
    private val _driverStateFlow = MutableStateFlow<DriverState>(DriverState.NotInitialized)

    // If true, the pump was found to be suspended during the connect()
    // call. This is separate from driverStateFlow and driverStateUIFlow.
    // It is set immediately after connect() (while the other two may be
    // set in a separate coroutine), which is important for check
    // inside connect() and checks before commands like deliverTreatment()
    // are run. This is what drives the isSuspended() call, and is _not_
    // to be used for UI update purposes (use driverStateUIFlow for that).
    // Like driverStateUIFlow, this state persists even after disconnecting
    // from the pump. This is necessary, because AAPS may call isSuspended()
    // even when the pump is not connected.
    private var pumpIsSuspended = false

    // The basal profile that the pump runs, as far as we know. The Pump class
    // compares its profile with the pump at each connect, and reads it again
    // if they differ. takeBasalProfileFrom() then copies it to here.
    @VisibleForTesting internal var activeBasalProfile: BasalProfile? = null

    // This is used for checking that the correct basal profile is
    // active in the Combo. If not, loop invocation is disallowed.
    // This is _not_ reset by disconnect(). That's on purpose; it
    // is read by isLoopInvocationAllowed(), which is called even
    // if the pump is not connected.
    private var lastActiveBasalProfileNumber: Int? = null

    // Volatile: set by the bolus coroutine, read by stopBolusDelivering() on another thread.
    @Volatile private var bolusJob: Job? = null

    /*** Public functions and base class & interface overrides ***/

    sealed class DriverState(@Suppress("unused") val label: String) {

        // Initial state when the driver is created.
        data object NotInitialized : DriverState("notInitialized")

        // Driver is disconnected from the pump, or no pump
        // is currently paired. In onStart() the driver state
        // changes from NotInitialized to this.
        data object Disconnected : DriverState("disconnected")

        // Driver is currently connecting to the pump. isBusy()
        // will return true in this state.
        data object Connecting : DriverState("connecting")

        // Driver is running checks on the pump, like verifying
        // that the basal rate is OK, checking for any bolus
        // and TBR activity that AAPS doesn't know about etc.
        // isBusy() will return true in this state.
        data object CheckingPump : DriverState("checkingPump")

        // Driver is connected and ready to execute commands.
        data object Ready : DriverState("ready")

        // Driver is connected, but pump is suspended and
        // cannot currently execute commands. This state is
        // special in that it technically persists even after
        // disconnecting (because the pump remains suspended
        // until the user resumes it, not until the connection
        // is terminated), but it does not persists the same
        // way here (it is replaced by Disconnected after
        // the connection is terminated). This state is used
        // for UI updates (see driverStateUIFlow) and for
        // checks during driver state updates and connection
        // attempts.
        // NOTE: Do not compare against this state to check
        // prior to commands like deliverTreatment() if
        // the pump is currently suspended or not. Use
        // isSuspended() instead. See the pumpIsSuspended
        // documentation for details.
        data object Suspended : DriverState("suspended")

        // Driver is currently executing a command.
        // isBusy() will return true in this state.
        class ExecutingCommand(val description: ComboCtlPump.CommandDescription) : DriverState("executingCommand")
        data object Error : DriverState("error")
    }

    @VisibleForTesting internal val driverStateFlow = _driverStateFlow.asStateFlow()

    // Used by the pairing wizard to launch BT discoverability activities for result.
    var customDiscoveryActivityStartCallback: ((intent: Intent) -> Unit)?
        set(value) {
            bluetoothInterface?.customDiscoveryActivityStartCallback = value
        }
        get() = bluetoothInterface?.customDiscoveryActivityStartCallback

    init {
        ComboCtlLogger.backend = AAPSComboCtlLogger(aapsLogger)
        _pumpDescription.fillFor(PumpType.ACCU_CHEK_COMBO)
    }

    override suspend fun onStart() {
        aapsLogger.info(LTag.PUMP, "Starting combov2 driver")

        super.onStart()

        updateComboCtlLogLevel()

        aapsLogger.debug(LTag.PUMP, "Creating bluetooth interface")
        val newBluetoothInterface = AndroidBluetoothInterface(context)
        bluetoothInterface = newBluetoothInterface

        aapsLogger.info(LTag.PUMP, "Continuing combov2 driver start in coroutine")

        // Continue initialization in a separate coroutine. This allows us to call
        // runWithPermissionCheck(), which will keep trying to run the code block
        // until either the necessary Bluetooth permissions are granted, or the
        // coroutine is cancelled (see onStop() below).
        pumpCoroutineScope.launch {
            try {
                runWithPermissionCheck(
                    context, config, aapsLogger,
                    permissionsToCheckFor = listOf("android.permission.BLUETOOTH_CONNECT")
                ) {
                    aapsLogger.debug(LTag.PUMP, "Setting up bluetooth interface")

                    try {
                        newBluetoothInterface.setup()

                        notificationManager.dismiss(NotificationId.BLUETOOTH_NOT_ENABLED)

                        aapsLogger.debug(LTag.PUMP, "Setting up pump manager")
                        val newPumpManager = ComboCtlPumpManager(newBluetoothInterface, pumpStateStore)
                        newPumpManager.setup { onPumpUnpaired(it) }

                        // UI flows that must have defined values right
                        // at start are initialized here.

                        // The paired state UI flow is special in that it is also
                        // used as the backing store for the isPaired() function,
                        // so setting up that UI state flow equals updating that
                        // paired state.
                        val paired = newPumpManager.getPairedPumpAddresses().isNotEmpty()
                        _pairedStateUIFlow.value = paired

                        pumpManager = newPumpManager
                    } catch (_: BluetoothNotAvailableException) {
                        notificationManager.post(NotificationId.BLUETOOTH_NOT_SUPPORTED, TextRef.AndroidRes(R.string.combov2_bluetooth_not_supported))

                        // Deliberately _not_ setting the driver state here before
                        // exiting this scope. We are essentially aborting the start
                        // since Bluetooth is not supported by the hardware, so the
                        // driver cannot do anything, and therefore cannot leave the
                        // DriverState.NotInitialized state.
                        aapsLogger.error(LTag.PUMP, "combov2 driver start cannot be completed since the hardware does not support Bluetooth")
                        return@runWithPermissionCheck
                    } catch (_: BluetoothNotEnabledException) {
                        notificationManager.post(NotificationId.BLUETOOTH_NOT_ENABLED, TextRef.AndroidRes(R.string.combov2_bluetooth_disabled))

                        // If the user currently has Bluetooth disabled, retry until
                        // the user turns it on. AAPS will automatically show a dialog
                        // box which requests the user to enable Bluetooth. Upon
                        // catching this exception, runWithPermissionCheck() will wait
                        // a bit before retrying, so no delay() call is needed here.
                        throw RetryPermissionCheckException()
                    }

                    setDriverState(DriverState.Disconnected)

                    aapsLogger.info(LTag.PUMP, "combov2 driver start complete")

                    // NOTE: EventInitializationChanged is sent in getPumpStatus() .
                }
            } catch (e: CancellationException) {
                aapsLogger.info(LTag.PUMP, "combov2 driver start cancelled")
                throw e
            }
        }
    }

    override suspend fun onStop() {
        aapsLogger.info(LTag.PUMP, "Stopping combov2 driver")

        run {
            // Cancel any ongoing background coroutines. This includes an ongoing
            // unfinished initialization that still waits for the user to grant
            // Bluetooth permissions. Also join to wait for the coroutines to
            // finish. Otherwise, race conditions can occur, for example, when
            // a coroutine tries to access bluetoothInterface right after it
            // was torn down below.
            pumpCoroutineScopeJob.cancelAndJoin()

            // Normally this should not happen, but to be safe,
            // make sure any running pump instance is disconnected.
            pump?.disconnect()
            pump = null
        }

        pumpManager = null
        bluetoothInterface?.teardown()
        bluetoothInterface = null

        setDriverState(DriverState.NotInitialized)

        comboAlerts.resolveAll()
        notificationManager.dismiss(NotificationId.COMBO_BLUETOOTH_BUSY)
        notificationManager.dismiss(NotificationId.PUMP_SUSPENDED)

        rxBus.send(EventInitializationChanged())
        initializationChangedEventSent = false

        // The old job and scope were completed. We need new ones.
        pumpCoroutineScopeJob = SupervisorJob()
        pumpCoroutineScope = CoroutineScope(Dispatchers.Default + pumpCoroutineScopeJob)

        super.onStop()

        aapsLogger.info(LTag.PUMP, "combov2 driver stopped")
    }

    override fun isConfigured(): Boolean = isPaired()

    override fun isInitialized(): Boolean =
        isConfigured() && (driverStateFlow.value != DriverState.NotInitialized) && !pumpErrorObserved

    override fun isSuspended(): Boolean = pumpIsSuspended

    override fun isBusy(): Boolean =
        when (driverStateFlow.value) {
            // DriverState.Connecting is _not_ listed here. Even though the pump
            // is technically busy and unable to execute commands in that state,
            // returning true then causes problems with AAPS' KeepAlive mechanism.
            DriverState.CheckingPump,
            is DriverState.ExecutingCommand -> true

            else                            -> false
        }

    override fun isConnected(): Boolean =
        when (driverStateFlow.value) {
            // NOTE: Even though the Combo is technically already connected by the
            // time the DriverState.CheckingPump state is reached, do not return
            // true then. That's because the pump still tries to issue commands
            // during that state. isBusy() informs about the pump being busy during
            // that state, but that function is not always called before commands
            // are dispatched, so we announce to the queue thread that we aren't
            // connected yet.
            DriverState.Ready,
            DriverState.Suspended,
            is DriverState.ExecutingCommand -> true

            else                            -> false
        }

    override fun isConnecting(): Boolean =
        when (driverStateFlow.value) {
            DriverState.Connecting,
            DriverState.CheckingPump -> true

            else                     -> false
        }

    // There is no corresponding indicator for this
    // in Combo connections, so just return false
    override fun isHandshakeInProgress() = false

    override fun beforeImport() {
        pumpStateBackup = pumpStateStore.createBackup()
        if (pumpStateBackup != null)
            aapsLogger.debug(LTag.PUMP, "Making backup of pump state before importing new configuration")
        else
            aapsLogger.debug(LTag.PUMP, "There is no pump state present; not making any pump state backup before importing new configuration")
    }

    override fun afterImport() {
        val pumpStateExistsInConfig = pumpStateStore.hasAnyPumpState()

        pumpStateBackup?.let { backup ->
            if (pumpStateExistsInConfig)
                aapsLogger.debug(LTag.PUMP, "Restoring pump state backup after importing new configuration, overwriting the existing one from the imported configuration")
            else
                aapsLogger.debug(LTag.PUMP, "Restoring pump state backup after importing new configuration (the configuration does not have a pump state of its own)")

            pumpStateStore.applyBackup(backup)
            pumpStateBackup = null
        } ?: run {
            if (pumpStateExistsInConfig)
                aapsLogger.debug(LTag.PUMP, "There is no pump state backup to restore after importing new configuration; keeping existing one from the imported configuration")
            else
                aapsLogger.debug(LTag.PUMP, "There is no pump state backup to restore after importing new configuration, and the configuration does not have a pump state of its own")
        }
    }

    override fun connect(reason: String) {
        aapsLogger.debug(LTag.PUMP, "Connecting to Combo; reason: $reason")

        if (pumpErrorObserved) {
            // No notification here. The queue tries to connect about once a second, and a post here
            // replaced the card that names the error every time (#5263). notifyAboutComboAlert() posts
            // the "cannot connect" hint once instead.
            aapsLogger.debug(LTag.PUMP, "Aborting connect attempt since the pumpErrorObserved flag is set")
            return
        }

        when (driverStateFlow.value) {
            DriverState.Connecting,
            DriverState.CheckingPump,
            DriverState.Ready,
            DriverState.Suspended,
            is DriverState.ExecutingCommand -> {
                aapsLogger.debug(
                    LTag.PUMP,
                    "Cannot connect while driver is in the ${driverStateFlow.value} state"
                )
                return
            }

            // The link was lost while no command ran, for example because somebody pressed a button on the pump:
            // the pump closes the link then. The queue calls no disconnect() when it has nothing to send and no
            // link, so the old connection is cleaned up here, and the next try of the queue connects again.
            // A failed connection attempt cleans up in its own job. Leave it alone: that job and this call would
            // wait for each other.
            DriverState.Error -> {
                if (connectionSetupJob?.isCompleted == false) {
                    aapsLogger.debug(LTag.PUMP, "Cannot connect while a failed connection attempt still cleans up")
                    return
                }
                aapsLogger.debug(LTag.PUMP, "Cleaning up the lost connection before the next connect attempt")
                disconnectInternal(forceDisconnect = true)
                return
            }

            else              -> Unit
        }

        if (!isPaired()) {
            aapsLogger.debug(LTag.PUMP, "Cannot connect since no Combo has been paired")
            return
        }

        // It makes no sense to reach this location with pump
        // being non-null due to the checks above.
        assert(pump == null)

        lastComboAlert = null
        pumpStatus = null

        val bluetoothAddress = when (val address = getBluetoothAddress()) {
            null -> {
                aapsLogger.error(LTag.PUMP, "No Bluetooth address stored - pump state store may be corrupted")
                unpairDueToPumpDataError()
                return
            }

            else -> address
        }

        try {
            val curPumpManager = pumpManager ?: throw Error("Could not get pump manager; this should not happen. Please report this as a bug.")

            val acquiredPump = runBlocking {
                curPumpManager.acquirePump(bluetoothAddress, activeBasalProfile) { event -> handlePumpEvent(event) }
            }

            pump = acquiredPump

            _bluetoothAddressUIFlow.value = bluetoothAddress.toString()
            _serialNumberUIFlow.value = curPumpManager.getPumpID(bluetoothAddress)

            notificationManager.dismiss(NotificationId.BLUETOOTH_NOT_ENABLED)

            // Erase any display frame that may be left over from a previous connection.
            @OptIn(ExperimentalCoroutinesApi::class)
            _displayFrameUIFlow.resetReplayCache()

            stateAndStatusFlowsDeferred = pumpCoroutineScope.async {
                coroutineScope {
                    acquiredPump.stateFlow
                        .onEach { pumpState ->
                            val driverState = when (pumpState) {
                                // The Disconnected pump state is ignored, since the Disconnected
                                // *driver* state is manually set anyway when disconnecting in
                                // in connect() and disconnectInternal(). Passing it to setDriverState()
                                // here would trigger an EventPumpStatusChanged event to be sent over
                                // the rxBus too early, potentially causing a situation where the connect()
                                // call isn't fully done yet, but the queue gets that event and thinks that
                                // it can try to reconnect now.
                                ComboCtlPump.State.Disconnected        -> return@onEach
                                ComboCtlPump.State.Connecting          -> DriverState.Connecting
                                ComboCtlPump.State.CheckingPump        -> DriverState.CheckingPump
                                ComboCtlPump.State.ReadyForCommands    -> DriverState.Ready
                                is ComboCtlPump.State.ExecutingCommand -> DriverState.ExecutingCommand(pumpState.description)
                                ComboCtlPump.State.Suspended           -> DriverState.Suspended
                                is ComboCtlPump.State.Error            -> DriverState.Error
                            }
                            setDriverState(driverState)
                        }
                        .launchIn(this)
                    acquiredPump.statusFlow
                        .onEach { newPumpStatus ->
                            if (newPumpStatus == null)
                                return@onEach

                            _batteryStateUIFlow.value = newPumpStatus.batteryState
                            _reservoirLevelUIFlow.value = ReservoirLevel(
                                newPumpStatus.reservoirState,
                                newPumpStatus.availableUnitsInReservoir
                            )

                            pumpStatus = newPumpStatus
                            updateLevels()

                            // Send the EventRefreshOverview to keep the overview fragment's content
                            // up to date. Other actions like a CommandQueue.readStatus() call trigger
                            // such a refresh, but if the pump status is updated by something else,
                            // a refresh may not happen automatically. This event send call eliminates
                            // that possibility.
                            rxBus.send(EventRefreshOverview("ComboV2 pump status updated"))
                        }
                        .launchIn(this)
                    acquiredPump.lastBolusFlow
                        .onEach { lastBolus ->
                            if (lastBolus == null)
                                return@onEach

                            _lastBolusUIFlow.value = lastBolus
                        }
                        .launchIn(this)
                    acquiredPump.currentTbrFlow
                        .onEach { currentTbr ->
                            _currentTbrUIFlow.value = currentTbr
                        }
                        .launchIn(this)
                }
            }

            setupUiFlows(acquiredPump)

            ////
            // The actual connect procedure begins here.
            ////

            disconnectRequestPending = false
            setDriverState(DriverState.Connecting)

            connectionSetupJob = pumpCoroutineScope.launch {
                var forciblyDisconnectDueToError = false

                try {
                    runWithPermissionCheck(
                        context, config, aapsLogger,
                        permissionsToCheckFor = listOf("android.permission.BLUETOOTH_CONNECT")
                    ) {
                        // Set maxNumAttempts to null to turn off the connection attempt limit inside the connect() call.
                        // The AAPS queue thread will anyway cause the connectionSetupJob to be canceled when its
                        // connection timeout expires, so the Pump class' own connection attempt limiter is redundant.
                        pump?.connect(maxNumAttempts = null)
                    }
                    notificationManager.dismiss(NotificationId.COMBO_BLUETOOTH_BUSY)

                    // No need to set the driver state here, since the pump's stateFlow will announce that.

                    pump?.let {
                        pumpIsSuspended = when (it.stateFlow.value) {
                            ComboCtlPump.State.Suspended,
                            is ComboCtlPump.State.Error -> true

                            else                        -> false
                        }

                        aapsLogger.debug(LTag.PUMP, "Pump is suspended: $pumpIsSuspended")

                        // We can't read the active profile number in the suspended state, since
                        // the Combo's screen does not show any profile number then.
                        if (!isSuspended()) {
                            // Get the active basal profile number. If it is not profile #1, alert
                            // the user. We also keep a copy of that number to be able to disable
                            // loop invocation if this isn't profile #1 (see the implementation of
                            // isLoopInvocationAllowed() below).
                            val activeBasalProfileNumber = it.statusFlow.value?.activeBasalProfileNumber
                            aapsLogger.debug(LTag.PUMP, "Active basal profile number: $activeBasalProfileNumber")
                            activeBasalProfileNumber?.let { number -> comboAlerts.activeBasalProfile(number) }
                            lastActiveBasalProfileNumber = activeBasalProfileNumber
                        }

                        // Know the pump's basal profile, for the check if a new profile has to be set.
                        takeBasalProfileFrom(it)
                    }
                } catch (e: CancellationException) {
                    // In case of a cancellation, the Pump.connect() call
                    // rolls back any partially started connection and
                    // switches back to the disconnected state automatically.
                    // We just clean up our states here to reflect that the
                    // pump is already disconnected by this point.
                    disconnectRequestPending = false
                    setDriverState(DriverState.Disconnected)
                    // Re-throw to mark this coroutine as cancelled.
                    throw e
                } catch (e: AlertScreenException) {
                    notifyAboutComboAlert(e.alertScreenContent)
                    forciblyDisconnectDueToError = true
                } catch (e: Exception) {
                    notificationManager.post(
                        NotificationId.COMBO_CONNECTION_ERROR,
                        TextRef.AndroidRes(R.string.combov2_connection_error, listOf(e.message.toString())))

                    aapsLogger.error(LTag.PUMP, "Exception while connecting: ${e.stackTraceToString()}")

                    forciblyDisconnectDueToError = true
                }

                if (forciblyDisconnectDueToError) {
                    // In case of a connection failure, just disconnect. The command
                    // queue will retry after a while. Repeated failed attempts will
                    // eventually trigger a "pump unreachable" error message.
                    //
                    // Set this to null _before_ disconnecting, since
                    // disconnectInternal() tries to call cancelAndJoin()
                    // on connectionSetupJob, leading to a deadlock.
                    // connectionSetupJob is set to null further below
                    // as well before the executePendingDisconnect()
                    // call, for the same reason. This coroutine is
                    // close to ending anyway, and there won't be any
                    // coroutine suspension happening anymore, so there's
                    // no point in a such cancelAndJoin() call by now.
                    connectionSetupJob = null
                    disconnectInternal(forceDisconnect = true)

                    rxBus.send(EventShowSnackbar(rh.gs(R.string.combov2_could_not_connect), EventShowSnackbar.Type.Error))
                } else {
                    connectionSetupJob = null
                    // In case the pump queue issued a disconnect while the checks
                    // were running inside the connect() call above, do that
                    // postponed disconnect now. (The checks can take a long time
                    // if for example the pump's datetime deviates significantly
                    // from the system's current datetime.)
                    executePendingDisconnect()
                }
            }
        } catch (_: BluetoothNotEnabledException) {
            notificationManager.post(NotificationId.BLUETOOTH_NOT_ENABLED, TextRef.AndroidRes(R.string.combov2_bluetooth_disabled))
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMP, "Connection failure: $e")
            rxBus.send(EventShowSnackbar(rh.gs(R.string.combov2_could_not_connect), EventShowSnackbar.Type.Error))
            disconnectInternal(forceDisconnect = true)
        }
    }

    override fun disconnect(reason: String) {
        aapsLogger.debug(LTag.PUMP, "Disconnecting from Combo; reason: $reason")
        disconnectInternal(forceDisconnect = false)
    }

    // This is called when (a) the AAPS watchdog is about to toggle
    // Bluetooth (if permission is given by the user) and (b) when
    // the command queue is being emptied. In both cases, the
    // connection attempt must be stopped immediately, which is why
    // forceDisconnect is set to true.
    override fun stopConnecting() {
        aapsLogger.debug(LTag.PUMP, "Stopping connect attempt by (forcibly) disconnecting")
        disconnectInternal(forceDisconnect = true)
    }

    override suspend fun getPumpStatus(reason: String) {
        aapsLogger.debug(LTag.PUMP, "Getting pump status; reason: $reason")

        lastComboAlert = null

        try {
            executeCommand {
                pump?.updateStatus()
            }

            // We send this event here, and not in onStart(), to include
            // the initial pump status update before emitting the event.
            if (!initializationChangedEventSent) {
                rxBus.send(EventInitializationChanged())
                initializationChangedEventSent = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }

    }

    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult {
        if (!isInitialized()) {
            aapsLogger.error(LTag.PUMP, "Cannot set profile since driver is not initialized")
            // Not initialized yet — deferred, not a genuine error. success=true keeps this out of the central
            // failure alarm; the profile is re-pushed on reconnect. enacted=false => no PROFILE_SET_OK. Profile-set
            // notifications are owned centrally by CommandQueueImplementation.onProfileChanged.
            return pumpEnactResultProvider().apply {
                success = true
                enacted = false
                comment = rh.gs(app.aaps.core.ui.R.string.pump_not_initialized_profile_not_set)
            }
        }

        val acquiredPump = getAcquiredPump()

        val pumpEnactResult = pumpEnactResultProvider()

        val requestedBasalProfile = profile.toComboCtlBasalProfile()
        aapsLogger.debug(LTag.PUMP, "Basal profile to set: $requestedBasalProfile")

        try {
            executeCommand {
                val changed = acquiredPump.setBasalProfile(requestedBasalProfile)
                // Also when nothing was set: the pump has this profile, and we may not know it yet (#5832).
                takeBasalProfileFrom(acquiredPump)
                if (changed) {
                    aapsLogger.debug(LTag.PUMP, "Basal profiles are different; new profile set")
                    // PROFILE_SET_OK is posted centrally (CommandQueueImplementation.onProfileChanged) on success && enacted.
                } else {
                    aapsLogger.debug(LTag.PUMP, "Basal profiles are equal; did not have to set anything")
                }

                // enacted=true only when an actual write happened, so the central OK fires only on a real change.
                // The previous code deliberately forced enacted=true on the no-op to cover AAPS first-setup (AAPS
                // not yet knowing a profile is set); that is now handled without forcing enacted, because AAPS
                // records the EffectiveProfileSwitch on success regardless of enacted (onProfileChanged keys the
                // EPS on success, not enacted).
                pumpEnactResult.apply {
                    success = true
                    enacted = changed
                }
            }
        } catch (e: CancellationException) {
            // Cancellation is not an error, but it also means
            // that the profile update was not enacted.
            pumpEnactResult.apply {
                success = true
                enacted = false
            }
            throw e
        } catch (e: Exception) {
            aapsLogger.error("Exception thrown during basal profile update: $e")
            // FAILED_UPDATE_PROFILE posted centrally (onProfileChanged) from success=false; comment carries the reason.
            pumpEnactResult.apply {
                success = false
                enacted = false
                comment = rh.gs(app.aaps.core.ui.R.string.failed_update_basal_profile)
            }
        }
        return pumpEnactResult
    }

    /**
     * Takes over the basal profile that [connectedPump] knows. The Pump class reads it again when the main screen
     * shows another rate than it expects, as after the user changed the profile on the pump. That profile used to be
     * taken only when none was known, so AAPS counted the old one and never wrote its own again (#5832).
     */
    @VisibleForTesting
    internal fun takeBasalProfileFrom(connectedPump: ComboCtlPump) {
        val pumpProfile = connectedPump.currentBasalProfile ?: return
        if (activeBasalProfile != pumpProfile)
            aapsLogger.debug(LTag.PUMP, "The pump runs another basal profile than known; old: $activeBasalProfile new: $pumpProfile")
        activeBasalProfile = pumpProfile
        updateBaseBasalRateUI()
    }

    override fun isThisProfileSet(profile: PumpProfile): Boolean {
        if (!isInitialized())
            return true

        return (activeBasalProfile == profile.toComboCtlBasalProfile())
    }

    /**
     * The 24 hourly rates the pump runs, as the driver set them or read them at connect. The Combo takes 0.01 U/h
     * steps below 1 U/h, 0.05 U/h steps up to 10 U/h and 0.1 U/h steps above (#2454). null while they are not
     * known: the profile counts as it was sent.
     */
    override fun deliveredBasal(): List<Profile.ProfileValue>? =
        if (!isInitialized()) null else activeBasalProfile?.toHourlyProfileValues()

    override val lastDataTime: StateFlow<Long> = _lastConnectionTimestamp

    @OptIn(ExperimentalTime::class)
    override val lastBolusTime: StateFlow<Long?> = _lastBolusUIFlow.mapState { it?.timestamp?.toEpochMilliseconds() }

    override val lastBolusAmount: StateFlow<PumpInsulin?> = _lastBolusUIFlow.mapState { it?.bolusAmount?.cctlBolusToIU()?.let(::PumpInsulin) }

    override val baseBasalRate: PumpRate
        get() {
            val currentHour = DateTime().hourOfDay().get()
            return PumpRate(activeBasalProfile?.get(currentHour)?.cctlBasalToIU() ?: 0.0)
        }

    // Store the levels as MutableStateFlows. That way, the last reported
    // levels are shown on the UI even when the driver connects to the
    // pump again and resets the current pump state.

    // The last levels seen, also of a pump that was unpaired since: a higher level on the next pump gives the
    // automatic reservoir and battery change records. What AAPS is told is kept apart, as an unpaired pump has none.
    private val _reservoirLevelValue = MutableStateFlow<Double?>(null)
    private val _reportedReservoirLevel = MutableStateFlow<PumpInsulin?>(null)
    override val reservoirLevel: StateFlow<PumpInsulin?> = _reportedReservoirLevel

    private val _batteryLevelValue = MutableStateFlow<Int?>(null)
    private val _reportedBatteryLevel = MutableStateFlow<Int?>(null)
    override val batteryLevel: StateFlow<Int?> = _reportedBatteryLevel

    private fun updateLevels() {
        pumpStatus?.availableUnitsInReservoir?.let { newLevel ->
            _reservoirLevelValue.value?.let { currentLevel ->
                aapsLogger.debug(LTag.PUMP, "Current/new reservoir levels: $currentLevel / $newLevel")
                if (preferences.get(ComboBooleanKey.AutomaticReservoirEntry) && (newLevel > currentLevel)) {
                    aapsLogger.debug(LTag.PUMP, "Auto-inserting reservoir change therapy event")
                    runBlocking {
                        pumpSync.insertTherapyEventIfNewWithTimestamp(
                            timestamp = System.currentTimeMillis(),
                            type = TE.Type.INSULIN_CHANGE,
                            pumpId = null,
                            pumpType = PumpType.ACCU_CHEK_COMBO,
                            pumpSerial = serialNumber()
                        )
                    }
                }
            }

            _reservoirLevelValue.value = newLevel.toDouble()
            _reportedReservoirLevel.value = PumpInsulin(newLevel.toDouble())
        }

        pumpStatus?.batteryState?.let { newState ->
            val newLevel = when (newState) {
                BatteryState.NO_BATTERY   -> 5
                BatteryState.LOW_BATTERY  -> 25
                BatteryState.FULL_BATTERY -> 100
            }

            _batteryLevelValue.value?.let { currentLevel ->
                aapsLogger.debug(LTag.PUMP, "Current/new battery levels: $currentLevel / $newLevel")
                if (preferences.get(ComboBooleanKey.AutomaticBatteryEntry) && (newLevel > currentLevel)) {
                    aapsLogger.debug(LTag.PUMP, "Auto-inserting battery change therapy event")
                    runBlocking {
                        pumpSync.insertTherapyEventIfNewWithTimestamp(
                            timestamp = System.currentTimeMillis(),
                            type = TE.Type.PUMP_BATTERY_CHANGE,
                            pumpId = null,
                            pumpType = PumpType.ACCU_CHEK_COMBO,
                            pumpSerial = serialNumber()
                        )
                    }
                }
            }

            _batteryLevelValue.value = newLevel
            _reportedBatteryLevel.value = newLevel
        }
    }

    override suspend fun deliverTreatment(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        // Insulin value must be greater than 0
        require(detailedBolusInfo.carbs == 0.0) { detailedBolusInfo.toString() }
        require(detailedBolusInfo.insulin > 0) { detailedBolusInfo.toString() }

        val acquiredPump = getAcquiredPump()

        val requestedBolusAmount = detailedBolusInfo.insulin.iuToCctlBolus()
        val bolusReason = when (detailedBolusInfo.bolusType) {
            BS.Type.NORMAL  -> ComboCtlPump.StandardBolusReason.NORMAL
            BS.Type.SMB     -> ComboCtlPump.StandardBolusReason.SUPERBOLUS
            BS.Type.PRIMING -> ComboCtlPump.StandardBolusReason.PRIMING_INFUSION_SET
        }

        // Never later than now: a time in the future would switch off the check for an unknown bolus
        val requestedAt = Instant.fromEpochMilliseconds(minOf(detailedBolusInfo.timestamp, dateUtil.now()))

        val pumpEnactResult = pumpEnactResultProvider()
        pumpEnactResult.success = false

        // The last bolus known before this one. lastBolusFlow is not reset per bolus, so without
        // this a bolus that failed before any insulin was given reported the previous bolus.
        val lastBolusBefore = acquiredPump.lastBolusFlow.value

        if (isSuspended()) {
            aapsLogger.info(LTag.PUMP, "Cannot deliver bolus since the pump is suspended")
            pumpEnactResult.apply {
                success = false
                enacted = false
                comment = rh.gs(R.string.combov2_cannot_deliver_pump_suspended)
            }
            return pumpEnactResult
        }

        val bolusProgressJob = pumpCoroutineScope.launch {
            acquiredPump.bolusDeliveryProgressFlow
                .collect { progressReport ->
                    when (progressReport.stage) {
                        is RTCommandProgressStage.DeliveringBolus -> {
                            val percent = (progressReport.overallProgress * 100).toInt()
                            val totalInsulin = bolusProgressData.state.value?.insulin ?: detailedBolusInfo.insulin
                            val status = if (percent == 100) InterfacesStrings.bolus_delivered_successfully.withArgs(totalInsulin)
                            else InterfacesStrings.bolus_delivering.withArgs(totalInsulin * percent / 100.0)
                            bolusProgressData.updateProgress(percent, status)
                        }

                        BasicProgressStage.Finished               -> {
                            val percent = (progressReport.overallProgress * 100).toInt()
                            bolusProgressData.updateProgress(percent, TextRef.Literal("Bolus finished, performing post-bolus checks"))
                        }

                        else                                      -> Unit
                    }
                }
        }

        // Run the delivery in a sub-coroutine to be able
        // to cancel it via stopBolusDelivering().
        val newBolusJob = pumpCoroutineScope.async {
            // Before the check of isStopPressed below, and from inside this coroutine. Stop first
            // sets isStopPressed and then cancels bolusJob, so a stop is seen by one of the two.
            // It was set after the start of this coroutine, and a stop in between was lost (#5812).
            bolusJob = coroutineContext.job

            // NOTE: Above, we take a local reference to the acquired Pump instance,
            // with a check that throws an exception in case the "pump" member is
            // null. This local reference is particularly important inside this
            // coroutine, because the "pump" member is set to null in case of an
            // error or other disconnect reason (see disconnectInternal()). However,
            // we still need to access the last delivered bolus inside this coroutine
            // from the pump's lastBolusFlow, even if an error happened. Accessing
            // it through the "pump" member would then result in an NPE. This is
            // solved by instead accessing the lastBolusFlow through the local
            // "acquiredPump" reference.

            // True when this bolus was not given because the pump history had a bolus
            // that was not known yet (#5359).
            var bolusNotGiven = false
            // Set when the pump accepted the bolus, but the connection failed before the
            // history showed the amount (#5359). The amount the pump reported until then,
            // in 0.1 IU units.
            var amountSoFarWhenOutcomeUnknown: Int? = null

            // Amounts here are in pump units, and the user reads them next to amounts in IU (#5379)
            val deliveredSuccessfully = rh.gs(
                app.aaps.core.interfaces.R.string.bolus_delivered_successfully,
                concentrationHelper.fromPump(PumpInsulin(detailedBolusInfo.insulin), isPriming = detailedBolusInfo.bolusType == BS.Type.PRIMING)
            )

            // The pump may be giving the bolus, so this is never "not delivered" (#5359). What the user
            // is told depends on how far the bolus got (#5379).
            fun reportOutcomeUnknown(e: ComboCtlPump.BolusOutcomeUnknownException) {
                amountSoFarWhenOutcomeUnknown = e.deliveredAmountSoFar
                val amountSoFar = concentrationHelper.insulinAmountString(PumpInsulin(e.deliveredAmountSoFar.cctlBolusToIU()))
                when {
                    e.stage == ComboCtlPump.BolusOutcomeUnknownException.Stage.REQUEST         ->
                        reportFinishedBolus(R.string.combov2_bolus_request_outcome_unknown, detailedBolusInfo.id, pumpEnactResult, succeeded = false)

                    e.stage == ComboCtlPump.BolusOutcomeUnknownException.Stage.STOPPED_BY_PUMP ->
                        reportFinishedBolus(rh.gs(R.string.combov2_bolus_stopped_history_unknown, amountSoFar), detailedBolusInfo.id, pumpEnactResult, succeeded = false)

                    // The pump already reported the whole bolus as given. Only the history
                    // entry is missing, and the next connection reads it.
                    e.deliveredAmountSoFar >= e.totalAmount                                   ->
                        reportFinishedBolus(deliveredSuccessfully, detailedBolusInfo.id, pumpEnactResult, succeeded = true)

                    else                                                                      ->
                        reportFinishedBolus(rh.gs(R.string.combov2_bolus_outcome_unknown, amountSoFar), detailedBolusInfo.id, pumpEnactResult, succeeded = false)
                }
            }

            // This bolus was given, but the history after it also had other boluses. All of
            // them are recorded now. Reporting it as failed made the user think no insulin
            // was given, and the carbs were not stored (#5359).
            fun reportOtherBolusesFound() {
                comboAlerts.otherBolusesFound()
                reportFinishedBolus(R.string.combov2_bolus_given_other_boluses_found, detailedBolusInfo.id, pumpEnactResult, succeeded = true)
            }

            // An alert screen, a cancel or another error can take the place of the result on the way
            // out of deliverBolus(), which keeps what it knows for this (#5379, #5377). One that was
            // there before is from an earlier bolus.
            val outcomeBefore = acquiredPump.lastBolusOutcome
            fun outcomeOfThisBolus() = acquiredPump.lastBolusOutcome?.takeIf { it !== outcomeBefore }

            // The history after this bolus was read, so it tells what the bolus gave. Without this,
            // a bolus given in full and then followed by an alert screen was reported as "It appears
            // no bolus was delivered", and the user could give it again (#5377).
            fun reportFromHistory(outcome: ComboCtlPump.BolusOutcome.HistoryRead) {
                val givenAmount = acquiredPump.lastBolusFlow.value?.takeIf { it != lastBolusBefore }?.bolusAmount ?: 0
                when (bolusResultFromHistory(givenAmount, requestedBolusAmount, outcome)) {
                    BolusResultFromHistory.GIVEN                    ->
                        reportFinishedBolus(deliveredSuccessfully, detailedBolusInfo.id, pumpEnactResult, succeeded = true)

                    BolusResultFromHistory.GIVEN_WITH_OTHER_BOLUSES -> reportOtherBolusesFound()

                    BolusResultFromHistory.CANCELLED                ->
                        reportFinishedBolus(R.string.combov2_bolus_cancelled, detailedBolusInfo.id, pumpEnactResult, succeeded = true)

                    BolusResultFromHistory.STOPPED_EARLY            -> {
                        val given = concentrationHelper.insulinAmountString(PumpInsulin(givenAmount.cctlBolusToIU()))
                        reportFinishedBolus(rh.gs(R.string.combov2_bolus_stopped_after_error, given), detailedBolusInfo.id, pumpEnactResult, succeeded = false)
                    }

                    BolusResultFromHistory.NOT_GIVEN                ->
                        reportFinishedBolus(R.string.combov2_bolus_not_delivered, detailedBolusInfo.id, pumpEnactResult, succeeded = false)
                }
            }

            // For an exception that does not tell what this bolus gave: an alert screen, a cancel,
            // a stop after a pump error, or another error. orElse is used when the pump did not
            // accept the bolus.
            fun reportByOutcome(orElse: () -> Unit) {
                when (val outcome = outcomeOfThisBolus()) {
                    is ComboCtlPump.BolusOutcome.Unknown     -> reportOutcomeUnknown(outcome.exception)
                    is ComboCtlPump.BolusOutcome.HistoryRead -> reportFromHistory(outcome)
                    null                                     -> orElse()
                }
            }

            try {
                if (bolusProgressData.isStopPressed) {
                    aapsLogger.info(LTag.PUMP, "Bolus stopped by the user before the delivery started")
                    reportFinishedBolus(R.string.combov2_bolus_cancelled, detailedBolusInfo.id, pumpEnactResult, succeeded = true)
                } else {
                    executeCommand {
                        acquiredPump.deliverBolus(requestedBolusAmount, bolusReason, requestedAt)
                    }

                    reportFinishedBolus(deliveredSuccessfully, detailedBolusInfo.id, pumpEnactResult, succeeded = true)
                }
            } catch (e: CancellationException) {
                // Cancellation is not an error, but it also means
                // that the profile update was not enacted.

                reportByOutcome { reportFinishedBolus(R.string.combov2_bolus_cancelled, detailedBolusInfo.id, pumpEnactResult, succeeded = true) }

                // Rethrowing to finish coroutine cancellation.
                throw e
            } catch (_: ComboCtlPump.BolusCancelledByUserException) {
                aapsLogger.info(LTag.PUMP, "Bolus cancelled via Combo CMD_CANCEL_BOLUS command")

                // This exception is thrown when the bolus is cancelled
                // through a cancel bolus command that was sent to the Combo,
                // and not due to a coroutine cancellation. Like the
                // CancellationException block above, this is not an
                // error, hence the "success = true".

                reportFinishedBolus(R.string.combov2_bolus_cancelled, detailedBolusInfo.id, pumpEnactResult, succeeded = true)
            } catch (_: ComboCtlPump.BolusNotDeliveredException) {
                aapsLogger.error(LTag.PUMP, "Bolus not delivered")
                reportFinishedBolus(R.string.combov2_bolus_not_delivered, detailedBolusInfo.id, pumpEnactResult, succeeded = false)
            } catch (_: ComboCtlPump.UnaccountedBolusDetectedException) {
                aapsLogger.error(LTag.PUMP, "Unaccounted bolus detected after the bolus was given")
                reportOtherBolusesFound()
            } catch (_: ComboCtlPump.UnknownBolusInHistoryException) {
                aapsLogger.error(LTag.PUMP, "Pump history has a bolus that was not known yet; this bolus was not given")
                bolusNotGiven = true
                reportFinishedBolus(R.string.combov2_unknown_bolus_in_history, detailedBolusInfo.id, pumpEnactResult, succeeded = false)
            } catch (e: ComboCtlPump.BolusOutcomeUnknownException) {
                aapsLogger.error(LTag.PUMP, "Bolus outcome unknown: $e")
                reportOutcomeUnknown(e)
            } catch (_: ComboCtlPump.InsufficientInsulinAvailableException) {
                aapsLogger.error(LTag.PUMP, "Insufficient insulin in reservoir")
                reportFinishedBolus(R.string.combov2_insufficient_insulin_in_reservoir, detailedBolusInfo.id, pumpEnactResult, succeeded = false)
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMP, "Exception thrown during bolus delivery: $e")
                reportByOutcome { reportFinishedBolus(R.string.combov2_bolus_delivery_failed, detailedBolusInfo.id, pumpEnactResult, succeeded = false) }
            } finally {
                // Only the history read after this bolus shows what it gave. A read before it that
                // failed part-way reports the boluses it got (#5377), and those are not this bolus.
                val newBolus = acquiredPump.lastBolusFlow.value?.takeIf {
                    it != lastBolusBefore && outcomeOfThisBolus() is ComboCtlPump.BolusOutcome.HistoryRead
                }
                when {
                    // A bolus that the history read found before this one is not this bolus.
                    bolusNotGiven                         -> {
                        pumpEnactResult.enacted = false
                        pumpEnactResult.bolusDelivered = 0.0
                    }

                    // The pump accepted the bolus. Report what it gave until the connection
                    // failed; the history at the next connection records the real amount.
                    amountSoFarWhenOutcomeUnknown != null -> {
                        pumpEnactResult.enacted = true
                        pumpEnactResult.bolusDelivered = amountSoFarWhenOutcomeUnknown.cctlBolusToIU()
                    }

                    // The delivery was enacted if even a partial amount was infused.
                    newBolus != null                      -> {
                        pumpEnactResult.enacted = (newBolus.bolusAmount > 0)
                        pumpEnactResult.bolusDelivered = newBolus.bolusAmount.cctlBolusToIU()
                    }

                    else                                  -> {
                        pumpEnactResult.enacted = false
                        pumpEnactResult.bolusDelivered = 0.0
                    }
                }
                aapsLogger.debug(
                    LTag.PUMP,
                    "Pump enact result: success ${pumpEnactResult.success} enacted ${pumpEnactResult.enacted} bolusDelivered ${pumpEnactResult.bolusDelivered}"
                )
                bolusJob = null
                bolusProgressJob.cancelAndJoin()
            }
        }

        // AAPS expects deliverTreatment() calls to block and to be cancellable
        // (via stopBolusDelivering()), so we run a separate bolus coroutine and
        // wait here until it is done.
        try {
            aapsLogger.debug(LTag.PUMP, "Waiting for bolus coroutine to finish")
            newBolusJob.join()
            aapsLogger.debug(LTag.PUMP, "Bolus coroutine finished")
        } catch (_: CancellationException) {
            aapsLogger.debug(LTag.PUMP, "Bolus coroutine was cancelled")
        }

        return pumpEnactResult
    }

    override fun stopBolusDelivering() {
        aapsLogger.debug(LTag.PUMP, "Stopping bolus delivery")
        runBlocking {
            bolusJob?.cancelAndJoin()
            bolusJob = null
        }
        aapsLogger.debug(LTag.PUMP, "Bolus delivery stopped")
    }

    override suspend fun setTempBasalAbsolute(absoluteRate: Double, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult {
        val pumpEnactResult = pumpEnactResultProvider()
        pumpEnactResult.isPercent = false

        // Corner case: Current base basal rate is 0 IU. We cannot do
        // anything then, otherwise we get into a division by zero below
        // when converting absoluteRate to a percentage.
        if (baseBasalRate.cU == 0.0) {
            pumpEnactResult.apply {
                success = false
                enacted = false
                comment = rh.gs(R.string.combov2_cannot_set_absolute_tbr_if_basal_zero)
            }
            return pumpEnactResult
        }

        // The Combo cannot handle absolute rates directly.
        // We have to convert it to a percentage instead,
        // and the percentage must be an integer multiple
        // of 10, otherwise the Combo won't accept it.

        val percentage = absoluteRate / baseBasalRate.cU * 100
        val roundedPercentage = tempPercentFor(absoluteRate, baseBasalRate.cU)
        val limitedPercentage = min(roundedPercentage, _pumpDescription.maxTempPercent)

        aapsLogger.debug(LTag.PUMP, "Calculated percentage of $percentage% out of absolute rate $absoluteRate; rounded to: $roundedPercentage%; limited to: $limitedPercentage%")

        val cctlTbrType = when (tbrType) {
            PumpSync.TemporaryBasalType.NORMAL                -> ComboCtlTbr.Type.NORMAL
            PumpSync.TemporaryBasalType.EMULATED_PUMP_SUSPEND -> ComboCtlTbr.Type.EMULATED_COMBO_STOP
            PumpSync.TemporaryBasalType.SUPERBOLUS            -> ComboCtlTbr.Type.SUPERBOLUS

            PumpSync.TemporaryBasalType.PUMP_SUSPEND          -> {
                aapsLogger.error(
                    LTag.PUMP,
                    "PUMP_SUSPEND TBR type produced by AAPS for the TBR initiation even though this is supposed to only be produced by pump drivers"
                )
                pumpEnactResult.apply {
                    success = false
                    enacted = false
                    comment = rh.gs(app.aaps.core.ui.R.string.error)
                }
                return pumpEnactResult
            }
        }

        setTbrInternal(limitedPercentage, durationInMinutes, cctlTbrType, force100Percent = false, pumpEnactResult)

        return pumpEnactResult
    }

    override suspend fun setTempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult {
        val pumpEnactResult = pumpEnactResultProvider()
        pumpEnactResult.isPercent = true

        val roundedPercentage = ((percent + 5) / 10) * 10
        val limitedPercentage = min(roundedPercentage, _pumpDescription.maxTempPercent)
        aapsLogger.debug(LTag.PUMP, "Got percentage of $percent%; rounded to: $roundedPercentage%; limited to: $limitedPercentage%")

        val cctlTbrType = when (tbrType) {
            PumpSync.TemporaryBasalType.NORMAL                -> ComboCtlTbr.Type.NORMAL
            PumpSync.TemporaryBasalType.EMULATED_PUMP_SUSPEND -> ComboCtlTbr.Type.EMULATED_COMBO_STOP
            PumpSync.TemporaryBasalType.SUPERBOLUS            -> ComboCtlTbr.Type.SUPERBOLUS

            PumpSync.TemporaryBasalType.PUMP_SUSPEND          -> {
                aapsLogger.error(
                    LTag.PUMP,
                    "PUMP_SUSPEND TBR type produced by AAPS for the TBR initiation even though this is supposed to only be produced by pump drivers"
                )
                pumpEnactResult.apply {
                    success = false
                    enacted = false
                    comment = rh.gs(app.aaps.core.ui.R.string.error)
                }
                return pumpEnactResult
            }
        }

        setTbrInternal(limitedPercentage, durationInMinutes, cctlTbrType, force100Percent = false, pumpEnactResult)

        return pumpEnactResult
    }

    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult {
        val pumpEnactResult = pumpEnactResultProvider()
        pumpEnactResult.isPercent = true
        pumpEnactResult.isTempCancel = enforceNew
        setTbrInternal(100, 0, tbrType = ComboCtlTbr.Type.NORMAL, force100Percent = enforceNew, pumpEnactResult)
        return pumpEnactResult
    }

    private fun setTbrInternal(
        percentage: Int,
        durationInMinutes: Int,
        tbrType: ComboCtlTbr.Type,
        force100Percent: Boolean,
        pumpEnactResult: PumpEnactResult
    ) {
        if (isSuspended()) {
            aapsLogger.info(LTag.PUMP, "Cannot set TBR since the pump is suspended")
            pumpEnactResult.apply {
                success = false
                enacted = false
                comment = rh.gs(R.string.combov2_pump_is_suspended)
            }
            return
        }

        val acquiredPump = getAcquiredPump()

        runBlocking {
            try {
                executeCommand {

                    val tbrComment = when (acquiredPump.setTbr(percentage, durationInMinutes, tbrType, force100Percent)) {
                        ComboCtlPump.SetTbrOutcome.SET_NORMAL_TBR                  ->
                            rh.gs(R.string.combov2_setting_tbr_succeeded)

                        ComboCtlPump.SetTbrOutcome.SET_EMULATED_100_TBR            ->
                            rh.gs(R.string.combov2_set_emulated_100_tbr)

                        ComboCtlPump.SetTbrOutcome.LETTING_EMULATED_100_TBR_FINISH ->
                            rh.gs(R.string.combov2_letting_emulated_100_tbr_finish)

                        ComboCtlPump.SetTbrOutcome.IGNORED_REDUNDANT_100_TBR       ->
                            rh.gs(R.string.combov2_ignoring_redundant_100_tbr)
                    }

                    pumpEnactResult.apply {
                        success = true
                        enacted = true
                        comment = tbrComment
                    }
                }
            } catch (e: QuantityNotChangingException) {
                aapsLogger.error(LTag.PUMP, "TBR percentage adjustment hit a limit: $e")
                pumpEnactResult.apply {
                    success = false
                    enacted = false
                    comment = rh.gs(R.string.combov2_hit_unexpected_tbr_limit, e.targetQuantity, e.hitLimitAt)
                }
            } catch (e: ComboCtlPump.UnexpectedTbrStateException) {
                aapsLogger.error(LTag.PUMP, "Setting TBR failed with exception: $e")
                pumpEnactResult.apply {
                    success = false
                    enacted = false
                    comment = rh.gs(R.string.combov2_setting_tbr_failed)
                }
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMP, "Setting TBR failed with exception: $e")
                pumpEnactResult.apply {
                    success = false
                    enacted = false
                    comment = rh.gs(R.string.combov2_setting_tbr_failed)
                }
            }
        }
    }

    // It is currently not known how to program an extended bolus into the Combo.
    // Until that is reverse engineered, inform callers that we can't handle this.

    override suspend fun setExtendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult =
        createFailurePumpEnactResult(R.string.combov2_extended_bolus_not_supported)

    override suspend fun cancelExtendedBolus(): PumpEnactResult =
        createFailurePumpEnactResult(R.string.combov2_extended_bolus_not_supported)

    override fun extendedStatus(): JsonObject = buildJsonObject {
        when (val alert = lastComboAlert) {
            is AlertScreenContent.Warning -> put("WarningCode", alert.code)
            is AlertScreenContent.Error   -> put("ErrorCode", alert.code)
            else                          -> Unit
        }
    }

    override fun manufacturer() = ManufacturerType.Roche

    override fun model() = PumpType.ACCU_CHEK_COMBO

    override fun serialNumber(): String {
        val bluetoothAddress = getBluetoothAddress()
        val curPumpManager = pumpManager
        return if ((bluetoothAddress != null) && (curPumpManager != null))
            curPumpManager.getPumpID(bluetoothAddress)
        else
            rh.gs(R.string.combov2_not_paired)
    }

    override val pumpDescription: PumpDescription
        get() = _pumpDescription

    override fun pumpSpecificShortStatus(veryShort: Boolean): String {
        val lines = mutableListOf<String>()

        val alertCodeString = when (val alert = lastComboAlert) {
            is AlertScreenContent.Warning -> "W${alert.code}"
            is AlertScreenContent.Error   -> "E${alert.code}"
            else                          -> null
        }
        if (alertCodeString != null)
            lines += rh.gs(R.string.combov2_short_status_alert, alertCodeString)

        return lines.joinToString("\n")
    }

    override val isFakingTempsByExtendedBoluses = false

    @OptIn(ExperimentalTime::class)
    override suspend fun loadTDDs(): PumpEnactResult {
        val pumpEnactResult = pumpEnactResultProvider()
        val acquiredPump = getAcquiredPump()

        try {
            // Map key = timestamp; value = TDD
            val tddMap = mutableMapOf<Long, Int>()

            executeCommand {
                val tddHistory = acquiredPump.fetchTDDHistory()

                tddHistory
                    .filter { it.totalDailyAmount >= 1 }
                    .forEach { tddHistoryEntry ->
                        val timestamp = tddHistoryEntry.date.toEpochMilliseconds()
                        tddMap[timestamp] = (tddMap[timestamp] ?: 0) + tddHistoryEntry.totalDailyAmount
                    }
            }

            for (tddEntry in tddMap) {
                val timestamp = tddEntry.key
                val totalDailyAmount = tddEntry.value

                pumpSync.createOrUpdateTotalDailyDose(
                    timestamp,
                    bolusAmount = 0.0,
                    basalAmount = 0.0,
                    totalAmount = totalDailyAmount.cctlBasalToIU(),
                    pumpId = null,
                    pumpType = PumpType.ACCU_CHEK_COMBO,
                    pumpSerial = serialNumber()
                )
            }

            pumpEnactResult.apply {
                success = true
                enacted = true
            }
        } catch (e: CancellationException) {
            pumpEnactResult.apply {
                success = true
                enacted = false
                comment = rh.gs(R.string.combov2_load_tdds_cancelled)
            }
            throw e
        } catch (e: Exception) {
            aapsLogger.error("Exception thrown during TDD retrieval: $e")

            pumpEnactResult.apply {
                success = false
                enacted = false
                comment = rh.gs(R.string.combov2_retrieving_tdds_failed)
            }
        }

        return pumpEnactResult
    }

    override fun canHandleDST() = true

    override suspend fun timezoneOrDSTChanged(timeChangeType: TimeChangeType) {
        aapsLogger.info(LTag.PUMP, "Time, Date and/or TimeZone changed. Time change type = $timeChangeType")

        val reason = when (timeChangeType) {
            TimeChangeType.TimezoneChanged -> rh.gs(R.string.combov2_timezone_changed)
            TimeChangeType.TimeChanged     -> rh.gs(R.string.combov2_datetime_changed)
            TimeChangeType.DSTStarted      -> rh.gs(R.string.combov2_dst_started)
            TimeChangeType.DSTEnded        -> rh.gs(R.string.combov2_dst_ended)
        }
        // Updating pump status implicitly also updates the pump's local datetime,
        // which is what we want after the system datetime/timezone/DST changed.
        commandQueue.readStatus(reason)
    }

    fun clearPumpErrorObservedFlag() = synchronized(pumpErrorLock) {
        stopPumpErrorTimeout()
        if (pumpErrorObserved) {
            aapsLogger.info(LTag.PUMP, "Clearing pumpErrorObserved flag")
            pumpErrorObserved = false
        }
        notificationManager.dismiss(NotificationId.COMBO_PUMP_ERROR_LOCKOUT)
    }

    /*** Delivery constraints ***/

    /**
     * The Combo has no absolute temp basal. setTempBasalAbsolute() turns the rate into a percent of
     * the current hour's pump basal and cuts it to maxTempPercent without telling anyone. This tells
     * the constraint chain about that limit, so the loop does not ask for more than the pump runs
     * (#5262). It also lowers the max basal given to the APS algorithms to what the pump can run.
     */
    override fun applyBasalConstraints(absoluteRate: PumpRate): PumpRate =
        PumpRate(capToMaxTempPercent(absoluteRate.cU, baseBasalRate.cU, _pumpDescription.maxTempPercent))

    /*** Loop constraints ***/
    // These restrict the function of the loop in case of an event
    // that makes running a loop too risky, for example because something
    // went wrong while bolusing, or because the incorrect basal profile
    // was found to be active.

    override fun isLoopInvocationAllowed(value: Constraint<Boolean>): Constraint<Boolean> {
        if (!isSuspended() && (lastActiveBasalProfileNumber != null)) {
            val isAllowed = (lastActiveBasalProfileNumber == 1)
            aapsLogger.info(
                LTag.PUMP,
                "Currently active basal profile: $lastActiveBasalProfileNumber -> loop invocation allowed: $isAllowed"
            )

            if (!isAllowed) {
                value.set(false, rh.gs(R.string.combov2_incorrect_active_basal_profile, lastActiveBasalProfileNumber), this)
            }
        } else {
            aapsLogger.info(
                LTag.PUMP,
                "Cannot currently determine which basal profile is active in the pump"
            )
            // We don't disallow the invocation in this case since the only reasons for lastActiveBasalProfileNumber
            // being null are (1) we are in the initial, uninitialized state (in which case looping won't
            // work anyway) and (2) the pump is currently suspended (which already will not allow for looping).
        }

        return value
    }

    /*** Pairing API ***/

    // Fallback emitted while pumpManager is null (driver still in NotInitialized
    // state, e.g. Bluetooth permission not yet granted / Bluetooth disabled). This
    // keeps getPairingProgressFlow() non-throwing so the pair-wizard ViewModel can
    // be constructed and render its DriverNotInitialized screen instead of crashing.
    private val idlePairingProgressFlow =
        MutableStateFlow(ProgressReport(stageNumber = 0, numStages = 0, stage = BasicProgressStage.Idle, overallProgress = 0.0)).asStateFlow()

    fun getPairingProgressFlow(): StateFlow<ProgressReport> =
        pumpManager?.pairingProgressFlow ?: idlePairingProgressFlow

    fun resetPairingProgress() = pumpManager?.resetPairingProgress()

    private val _previousPairingAttemptFailedFlow = MutableStateFlow(false)
    val previousPairingAttemptFailedFlow = _previousPairingAttemptFailedFlow.asStateFlow()

    // Set on the UI thread, cleared by the pairing coroutine.
    @Volatile private var pairingJob: Job? = null
    @Volatile private var pairingPINChannel: Channel<PairingPIN>? = null

    fun startPairing() {
        val discoveryDuration = preferences.get(ComboIntKey.DiscoveryDuration)

        val newPINChannel = Channel<PairingPIN>(capacity = Channel.RENDEZVOUS)
        pairingPINChannel = newPINChannel

        _previousPairingAttemptFailedFlow.value = false

        // Update the log level here in case the user changed it.
        updateComboCtlLogLevel()

        // A cancelled attempt may still be busy in the background: its cleanup unpairs the
        // Bluetooth device and deletes the pump state. Let it finish first, so that it cannot
        // undo this new attempt.
        val previousJob = pairingJob

        pairingJob = pumpCoroutineScope.async {
            try {
                previousJob?.cancelAndJoin()
                // The removal of the old pump ends with AAPS counting nothing. It must not end what the new pump runs.
                removalJob?.join()

                // Do the pairing attempt within runWithPermissionCheck()
                // since pairing requires Bluetooth permissions.
                val pairingResult = runWithPermissionCheck(
                    context, config, aapsLogger,
                    permissionsToCheckFor = listOf("android.permission.BLUETOOTH_CONNECT")
                ) {
                    try {
                        pumpManager?.pairWithNewPump(discoveryDuration) { newPumpAddress, previousAttemptFailed ->
                            aapsLogger.info(
                                LTag.PUMP,
                                "New pairing PIN request from Combo pump with Bluetooth " +
                                    "address $newPumpAddress (previous attempt failed: $previousAttemptFailed)"
                            )
                            _previousPairingAttemptFailedFlow.value = previousAttemptFailed
                            newPINChannel.receive()
                        } ?: throw IllegalStateException("Attempting to access uninitialized pump manager")
                    } catch (e: BluetoothNotEnabledException) {
                        // If Bluetooth is turned off during pairing, show a toaster message.
                        // Notifications on the AAPS overview fragment are not useful here
                        // because the pairing activity obscures that fragment. So, instead,
                        // alert the user by showing the notification via the toaster.
                        rxBus.send(EventShowSnackbar(rh.gs(app.aaps.core.ui.R.string.ble_not_enabled), EventShowSnackbar.Type.Error))
                        ComboCtlPumpManager.PairingResult.ExceptionDuringPairing(e)
                    } catch (e: BluetoothBusyException) {
                        notifyAboutBusyBluetooth()
                        ComboCtlPumpManager.PairingResult.ExceptionDuringPairing(e)
                    }
                }

                if (pairingResult !is ComboCtlPumpManager.PairingResult.Success)
                    return@async

                _pairedStateUIFlow.value = true

                // Notify AAPS that this is a new pump and that
                // the history that is associated with any previously
                // paired pump is to be discarded.
                pumpSync.connectNewPump()

                // Schedule a status update, since pairing can take
                // a while. By the time  we reach this point, the queue
                // connection attempt may have reached the timeout,
                // and reading the status is part of what AAPS
                // was trying to do, so do that now.
                // If we reach this point before the timeout, then the
                // queue will contain a pump_driver_changed readstatus
                // command already. The queue will see that and ignore
                // this readStatus() call automatically.
                commandQueue.readStatus(rh.gs(app.aaps.core.ui.R.string.pump_paired))
            } finally {
                // Clear only what belongs to this attempt. A newer attempt may have replaced it.
                if (pairingJob === coroutineContext.job) pairingJob = null
                newPINChannel.close()
                if (pairingPINChannel === newPINChannel) pairingPINChannel = null
            }
        }
    }

    /**
     * Cancels an ongoing pairing attempt.
     *
     * Returns at once and does not wait until the attempt has ended. That can take seconds (the
     * Bluetooth cleanup), and the caller is the UI thread: waiting there froze the app (ANR). The
     * pairing progress flow reports the cancellation, and [startPairing] waits for the old attempt.
     */
    fun cancelPairing() {
        val job = pairingJob ?: return
        aapsLogger.debug(LTag.PUMP, "Cancelling pairing")
        job.cancel()
        job.invokeOnCompletion { aapsLogger.debug(LTag.PUMP, "Pairing cancelled") }
    }

    suspend fun providePairingPIN(pairingPIN: PairingPIN) {
        try {
            pairingPINChannel?.send(pairingPIN)
        } catch (_: ClosedSendChannelException) {
        }
    }

    /**
     * Forgets the pump (acceptance D9 and D10). The Combo has no command for this and does not notice it, so it works
     * the same with the pump in range or not, and with Bluetooth off.
     *
     * Not while a bolus runs, because AAPS would never read what the pump gave.
     *
     * Returns at once: the end of a connection can take seconds, and the caller is the UI thread. The removal runs in
     * the scope of the driver, so it does not end with the screen that started it.
     *
     * @return False if a bolus runs. Then the pump stays paired.
     */
    internal fun unpair(): Boolean {
        if (bolusJob?.isActive == true) {
            aapsLogger.info(LTag.PUMP, "Not unpairing while a bolus runs")
            return false
        }
        startRemoval()
        return true
    }

    /**
     * ComboCtl calls this for each pump that Android has unpaired. After [unpair] and after a failed pairing no pump is
     * paired here any more. If one still is, the user removed it in the Bluetooth settings of the phone.
     */
    @VisibleForTesting
    internal fun onPumpUnpaired(pumpAddress: ComboCtlBluetoothAddress) {
        if (pumpAddress == getBluetoothAddress()) startRemoval()
    }

    private fun startRemoval() {
        // From here on the queue opens no connection, and a second call does nothing.
        if (!_pairedStateUIFlow.compareAndSet(expect = true, update = false)) return
        val bluetoothAddress = getBluetoothAddress()
        removalJob = pumpCoroutineScope.launch {
            // A driver that stops waits for the end of this, so no pump is left removed only in part.
            withContext(NonCancellable) { removePump(bluetoothAddress) }
        }
    }

    private suspend fun removePump(bluetoothAddress: ComboCtlBluetoothAddress?) {
        aapsLogger.debug(LTag.PUMP, "Removing the pump")
        try {
            disconnectInternal(forceDisconnect = true)
            bluetoothAddress?.let { pumpManager?.acquirePump(it)?.unpair() }
        } catch (e: Exception) {
            // With Bluetooth off, for example. The pump is removed anyway. Android keeps its pairing then, and ComboCtl
            // removes that before the next pairing.
            aapsLogger.warn(LTag.PUMP, "Android may still be paired with the removed pump: $e")
        }
        bluetoothAddress?.let { pumpManager?.releasePump(it) }
        pumpStateStore.deleteAnyPumpState()

        // The pump still gives its basal, and a temp basal that runs. AAPS counts nothing of it from now on.
        pumpSync.connectNewPump()

        // Reset these states since they are associated
        // with the now unpaired pump.
        _lastConnectionTimestamp.value = 0L
        activeBasalProfile = null
        lastActiveBasalProfileNumber = null
        pumpIsSuspended = false
        pumpStatus = null
        lastComboAlert = null

        // Reset the UI flows that are associated with the pump
        // that just got unpaired to prevent the UI from showing
        // information about that now-unpaired pump anymore.
        _currentActivityUIFlow.value = noCurrentActivity()
        _lastConnectionTimestampUIFlow.value = null
        _batteryStateUIFlow.value = null
        _reservoirLevelUIFlow.value = null
        // Not known until the next pump was read. The last values stay for the change records, see _reservoirLevelValue.
        _reportedReservoirLevel.value = null
        _reportedBatteryLevel.value = null
        _lastBolusUIFlow.value = null
        _currentTbrUIFlow.value = null
        _baseBasalRateUIFlow.value = null
        _serialNumberUIFlow.value = ""
        _bluetoothAddressUIFlow.value = ""

        clearPumpErrorObservedFlag()
        comboAlerts.pumpRemoved()
        notificationManager.dismiss(NotificationId.COMBO_BLUETOOTH_BUSY)
        notificationManager.dismiss(NotificationId.PUMP_SUSPENDED)
    }

    /*** User interface flows ***/

    // "UI flows" are hot flows that are meant to be used for showing
    // information about the pump and its current state on the UI.
    // These are kept in the actual plugin class to make sure they
    // are always available, even if no pump is paired (which means
    // that the "pump" variable is set to null and thus its flows
    // are inaccessible).
    //
    // A few UI flows are internally also used for other checks, such
    // as pairedStateUIFlow (which is used internally to verify whether
    // or not the pump is paired).
    //
    // Some UI flows are nullable and have a null initial state to
    // indicate to UIs that they haven't been filled with actual
    // state yet.

    // This is a variant of driverStateFlow that retains the Error
    // and Suspended state even after disconnecting to make sure these
    // states kept being showed to the user post-disconnect.
    // NOTE: Do not rely on this to check prior to a command if the
    // pump is suspended or not, since the driver state UI flow is
    // updated in a separate coroutine, and is _only_ meant for UI
    // updates. Using this for other purposes can cause race conditions
    // to appear, such as when immediately after the Pump.connect() call
    // finishes, the state is checked. Use isSuspended() instead.
    private val _driverStateUIFlow = MutableStateFlow<DriverState>(DriverState.NotInitialized)
    val driverStateUIFlow = _driverStateUIFlow.asStateFlow()

    // Reactive variant of the pairing progress flow for UI that is constructed once and
    // must keep working across a NotInitialized -> Disconnected transition: re-subscribes
    // to the real pairing progress flow once pumpManager becomes available (the driver
    // state flips to Disconnected right after pumpManager is set). Declared after
    // driverStateUIFlow so it is not referenced before initialization.
    @OptIn(ExperimentalCoroutinesApi::class)
    val pairingProgressUiFlow: Flow<ProgressReport> =
        driverStateUIFlow.flatMapLatest { getPairingProgressFlow() }

    // "Activity" is not to be confused with the Android Activity class.
    // An "activity" is something that a command does, for example
    // establishing a BT connection, or delivering a bolus, setting
    // a basal rate factor, reading the current pump datetime etc.
    data class CurrentActivityInfo(val description: String, val overallProgress: Double)

    private fun noCurrentActivity() = CurrentActivityInfo("", 0.0)
    private var _currentActivityUIFlow = MutableStateFlow(noCurrentActivity())
    val currentActivityUIFlow = _currentActivityUIFlow.asStateFlow()

    private var _lastConnectionTimestampUIFlow = MutableStateFlow<Long?>(null)
    val lastConnectionTimestampUIFlow = _lastConnectionTimestampUIFlow.asStateFlow()

    private var _batteryStateUIFlow = MutableStateFlow<BatteryState?>(null)
    val batteryStateUIFlow = _batteryStateUIFlow.asStateFlow()

    data class ReservoirLevel(val state: ReservoirState, val availableUnits: Int)

    private var _reservoirLevelUIFlow = MutableStateFlow<ReservoirLevel?>(null)
    val reservoirLevelUIFlow = _reservoirLevelUIFlow.asStateFlow()

    val lastBolusUIFlow = _lastBolusUIFlow.asStateFlow()

    private var _currentTbrUIFlow = MutableStateFlow<ComboCtlTbr?>(null)
    val currentTbrUIFlow = _currentTbrUIFlow.asStateFlow()

    private var _baseBasalRateUIFlow = MutableStateFlow<Double?>(null)
    val baseBasalRateUIFlow = _baseBasalRateUIFlow.asStateFlow()

    private var _serialNumberUIFlow = MutableStateFlow("")
    val serialNumberUIFlow = _serialNumberUIFlow.asStateFlow()

    private var _bluetoothAddressUIFlow = MutableStateFlow("")
    val bluetoothAddressUIFlow = _bluetoothAddressUIFlow.asStateFlow()

    @VisibleForTesting internal val _pairedStateUIFlow = MutableStateFlow(false)
    val pairedStateUIFlow = _pairedStateUIFlow.asStateFlow()

    // UI flow to show the current RT display frame on the UI. Unlike
    // the other UI flows, this is a SharedFlow, not a StateFlow,
    // since frames aren't "states", and StateFlow filters out duplicates
    // (which isn't useful in this case). The flow is configured such
    // that it never suspends; if its replay cache contains a frame already,
    // that older frame is overwritten. This makes sure the flow always
    // contains the current frame.
    private var _displayFrameUIFlow = MutableSharedFlow<DisplayFrame?>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val displayFrameUIFlow = _displayFrameUIFlow.asSharedFlow()

    /*** Misc private functions ***/

    private fun setupUiFlows(acquiredPump: ComboCtlPump) {
        pumpUIFlowsDeferred = pumpCoroutineScope.async {
            try {
                coroutineScope {
                    acquiredPump.connectProgressFlow
                        .onEach { progressReport ->
                            val description = when (val progStage = progressReport.stage) {
                                is BasicProgressStage.EstablishingBtConnection   ->
                                    rh.gs(
                                        TextRef.AndroidRes(R.string.combov2_establishing_bt_connection),
                                        progStage.currentAttemptNr
                                    )

                                BasicProgressStage.PerformingConnectionHandshake -> rh.gs(R.string.combov2_pairing_performing_handshake)
                                else                                             -> ""
                            }
                            _currentActivityUIFlow.value = CurrentActivityInfo(
                                description,
                                progressReport.overallProgress
                            )
                        }
                        .launchIn(this)

                    acquiredPump.setDateTimeProgressFlow
                        .onEach { progressReport ->
                            val description = when (progressReport.stage) {
                                RTCommandProgressStage.SettingDateTimeHour,
                                RTCommandProgressStage.SettingDateTimeMinute -> rh.gs(R.string.combov2_setting_current_pump_time)

                                RTCommandProgressStage.SettingDateTimeYear,
                                RTCommandProgressStage.SettingDateTimeMonth,
                                RTCommandProgressStage.SettingDateTimeDay    -> rh.gs(R.string.combov2_setting_current_pump_date)

                                else                                         -> ""
                            }
                            _currentActivityUIFlow.value = CurrentActivityInfo(
                                description,
                                progressReport.overallProgress
                            )
                        }
                        .launchIn(this)

                    acquiredPump.getBasalProfileFlow
                        .onEach { progressReport ->
                            val description = when (val stage = progressReport.stage) {
                                is RTCommandProgressStage.GettingBasalProfile ->
                                    rh.gs(R.string.combov2_getting_basal_profile, stage.numSetFactors)

                                else                                          -> ""
                            }
                            _currentActivityUIFlow.value = CurrentActivityInfo(
                                description,
                                progressReport.overallProgress
                            )
                        }
                        .launchIn(this)

                    acquiredPump.setBasalProfileFlow
                        .onEach { progressReport ->
                            val description = when (val stage = progressReport.stage) {
                                is RTCommandProgressStage.SettingBasalProfile ->
                                    rh.gs(R.string.combov2_setting_basal_profile, stage.numSetFactors)

                                else                                          -> ""
                            }
                            _currentActivityUIFlow.value = CurrentActivityInfo(
                                description,
                                progressReport.overallProgress
                            )
                        }
                        .launchIn(this)

                    acquiredPump.bolusDeliveryProgressFlow
                        .onEach { progressReport ->
                            val description = when (val stage = progressReport.stage) {
                                is RTCommandProgressStage.DeliveringBolus ->
                                    rh.gs(
                                        TextRef.AndroidRes(R.string.combov2_delivering_bolus),
                                        stage.deliveredImmediateAmount.cctlBolusToIU(),
                                        stage.totalImmediateAmount.cctlBolusToIU()
                                    )

                                else                                      -> ""
                            }
                            _currentActivityUIFlow.value = CurrentActivityInfo(
                                description,
                                progressReport.overallProgress
                            )
                        }
                        .launchIn(this)

                    acquiredPump.parsedDisplayFrameFlow
                        .onEach { parsedDisplayFrame ->
                            _displayFrameUIFlow.emit(
                                parsedDisplayFrame?.displayFrame ?: NullDisplayFrame
                            )
                        }
                        .launchIn(this)

                    launch {
                        while (true) {
                            // One "now" for the rate and the wait, so an hour that turns
                            // between two reads cannot show the old rate for a whole hour.
                            val now = DateTime()
                            updateBaseBasalRateUI(now)
                            // Wait until the next basal profile factor becomes active.
                            delay(millisUntilNextHour(now))
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMP, "Exception thrown in UI flows coroutine scope: $e")
                throw e
            }
        }
    }

    /** Call it with [pumpErrorLock] held. */
    private fun startPumpErrorTimeout() {
        // A timer that runs already ends this lockout too. isActive: a timer of a cancelled scope stays in the field.
        if (pumpErrorTimeoutJob?.isActive == true)
            return

        pumpErrorTimeoutJob = pumpCoroutineScope.launch {
            delay(pumpErrorTimeoutMillis)
            // The timer gives up its field together with the flag. The status read below waits for the
            // pump and can see the error again: that error must start a timer of its own. While this
            // timer still held the field, it started none, and the pump stayed locked until Refresh (#4479).
            synchronized(pumpErrorLock) {
                // A Refresh ended this lockout already
                if (pumpErrorTimeoutJob !== coroutineContext.job) return@launch
                pumpErrorTimeoutJob = null
                aapsLogger.info(LTag.PUMP, "Clearing pumpErrorObserved flag after timeout was reached")
                pumpErrorObserved = false
                notificationManager.dismiss(NotificationId.COMBO_PUMP_ERROR_LOCKOUT)
            }
            commandQueue.readStatus(rh.gs(R.string.combov2_refresh_pump_status_after_error))
        }
    }

    /** Call it with [pumpErrorLock] held. */
    private fun stopPumpErrorTimeout() {
        pumpErrorTimeoutJob?.cancel()
        pumpErrorTimeoutJob = null
    }

    private fun updateBaseBasalRateUI(now: DateTime = DateTime()) {
        val currentHour = now.hourOfDay().get()
        // This sets value to null if no profile is set,
        // which keeps the base basal rate on the UI blank.
        _baseBasalRateUIFlow.value = activeBasalProfile?.get(currentHour)?.cctlBasalToIU()
    }

    // The card goes away with the next connection.
    private fun notifyAboutBusyBluetooth() =
        notificationManager.post(NotificationId.COMBO_BLUETOOTH_BUSY, TextRef.AndroidRes(R.string.combov2_bluetooth_busy))

    @OptIn(ExperimentalTime::class)
    @VisibleForTesting
    internal fun handlePumpEvent(event: ComboCtlPump.Event) {
        aapsLogger.debug(LTag.PUMP, "Handling pump event $event")

        when (event) {
            is ComboCtlPump.Event.BatteryLow           -> {
                comboAlerts.batteryLow()
            }

            is ComboCtlPump.Event.ReservoirLow         -> {
                comboAlerts.reservoirLow()
            }

            is ComboCtlPump.Event.BluetoothBusy        -> notifyAboutBusyBluetooth()

            is ComboCtlPump.Event.QuickBolusInfused    -> {
                runBlocking {
                    pumpSync.syncBolusWithPumpId(
                        event.timestamp.toEpochMilliseconds(),
                        PumpInsulin(event.bolusAmount.cctlBolusToIU()),
                        BS.Type.NORMAL,
                        event.bolusId,
                        PumpType.ACCU_CHEK_COMBO,
                        serialNumber()
                    )
                }
            }

            is ComboCtlPump.Event.StandardBolusInfused -> {
                val bolusType = when (event.standardBolusReason) {
                    ComboCtlPump.StandardBolusReason.NORMAL               -> BS.Type.NORMAL
                    ComboCtlPump.StandardBolusReason.SUPERBOLUS           -> BS.Type.SMB
                    ComboCtlPump.StandardBolusReason.PRIMING_INFUSION_SET -> BS.Type.PRIMING
                }
                runBlocking {
                    pumpSync.syncBolusWithPumpId(
                        event.timestamp.toEpochMilliseconds(),
                        PumpInsulin(event.bolusAmount.cctlBolusToIU()),
                        bolusType,
                        event.bolusId,
                        PumpType.ACCU_CHEK_COMBO,
                        serialNumber()
                    )
                }
            }

            is ComboCtlPump.Event.ExtendedBolusStarted -> {
                runBlocking {
                    pumpSync.syncExtendedBolusWithPumpId(
                        event.timestamp.toEpochMilliseconds(),
                        PumpRate(event.totalBolusAmount.cctlBolusToIU()),
                        event.totalDurationMinutes.toLong() * 60 * 1000,
                        false,
                        event.bolusId,
                        PumpType.ACCU_CHEK_COMBO,
                        serialNumber()
                    )
                }
            }

            is ComboCtlPump.Event.ExtendedBolusEnded   -> {
                runBlocking {
                    pumpSync.syncStopExtendedBolusWithPumpId(
                        event.timestamp.toEpochMilliseconds(),
                        event.bolusId,
                        PumpType.ACCU_CHEK_COMBO,
                        serialNumber()
                    )
                }
            }

            // A multiwave bolus is a bolus now and an extended bolus with the rest, and is recorded as
            // those two. It used to fall through to "else" below, so a multiwave given on the pump
            // never reached IOB (#5379). The total includes the immediate part.
            is ComboCtlPump.Event.MultiwaveBolusStarted -> {
                val timestamp = event.timestamp.toEpochMilliseconds()
                val extendedAmount = event.totalBolusAmount - event.immediateBolusAmount
                runBlocking {
                    pumpSync.syncBolusWithPumpId(
                        timestamp,
                        PumpInsulin(event.immediateBolusAmount.cctlBolusToIU()),
                        BS.Type.NORMAL,
                        event.bolusId,
                        PumpType.ACCU_CHEK_COMBO,
                        serialNumber()
                    )
                    if (extendedAmount > 0)
                        pumpSync.syncExtendedBolusWithPumpId(
                            timestamp,
                            PumpRate(extendedAmount.cctlBolusToIU()),
                            event.totalDurationMinutes.toLong() * 60 * 1000,
                            false,
                            event.bolusId,
                            PumpType.ACCU_CHEK_COMBO,
                            serialNumber()
                        )
                }
            }

            is ComboCtlPump.Event.MultiwaveBolusEnded  -> {
                runBlocking {
                    pumpSync.syncStopExtendedBolusWithPumpId(
                        event.timestamp.toEpochMilliseconds(),
                        event.bolusId,
                        PumpType.ACCU_CHEK_COMBO,
                        serialNumber()
                    )
                }
            }

            is ComboCtlPump.Event.TbrStarted           -> {
                aapsLogger.debug(LTag.PUMP, "Pump reports TBR started; expected state according to AAPS: ${runBlocking { pumpSync.expectedPumpState() }}")
                val tbrStartTimestampInMs = event.tbr.timestamp.toEpochMilliseconds()
                val tbrType = when (event.tbr.type) {
                    ComboCtlTbr.Type.NORMAL               -> PumpSync.TemporaryBasalType.NORMAL
                    ComboCtlTbr.Type.EMULATED_100_PERCENT -> PumpSync.TemporaryBasalType.NORMAL
                    ComboCtlTbr.Type.SUPERBOLUS           -> PumpSync.TemporaryBasalType.SUPERBOLUS
                    ComboCtlTbr.Type.EMULATED_COMBO_STOP  -> PumpSync.TemporaryBasalType.EMULATED_PUMP_SUSPEND
                    ComboCtlTbr.Type.COMBO_STOPPED        -> PumpSync.TemporaryBasalType.PUMP_SUSPEND
                }
                runBlocking {
                    pumpSync.syncTemporaryBasalWithPumpId(
                        timestamp = tbrStartTimestampInMs,
                        rate = PumpRate(event.tbr.percentage.toDouble()),
                        duration = event.tbr.durationInMinutes.toLong() * 60 * 1000,
                        isAbsolute = false,
                        type = tbrType,
                        pumpId = tbrStartTimestampInMs,
                        pumpType = PumpType.ACCU_CHEK_COMBO,
                        pumpSerial = serialNumber()
                    )
                }
            }

            is ComboCtlPump.Event.TbrEnded             -> {
                aapsLogger.debug(LTag.PUMP, "Pump reports TBR ended; expected state according to AAPS: ${runBlocking { pumpSync.expectedPumpState() }}")
                val tbrEndTimestampInMs = event.timestampWhenTbrEnded.toEpochMilliseconds()
                runBlocking {
                    pumpSync.syncStopTemporaryBasalWithPumpId(
                        timestamp = tbrEndTimestampInMs,
                        endPumpId = tbrEndTimestampInMs,
                        pumpType = PumpType.ACCU_CHEK_COMBO,
                        pumpSerial = serialNumber()
                    )
                }
            }

            is ComboCtlPump.Event.UnknownTbrDetected   -> {
                // Inform about this unknown TBR that was observed (and automatically aborted).
                val remainingDurationString = String.format(
                    Locale.getDefault(),
                    "%02d:%02d",
                    event.remainingTbrDurationInMinutes / 60,
                    event.remainingTbrDurationInMinutes % 60
                )
                comboAlerts.unknownTempBasal(event.tbrPercentage, remainingDurationString)
            }

            else                                       -> Unit
        }
    }

    // Marked as synchronized since this may get called by a finishing
    // connect operation and by the command queue at the same time.
    @Synchronized private fun disconnectInternal(forceDisconnect: Boolean) {
        // Sometimes, the CommandQueue may decide to call disconnect while the
        // driver is still busy with something, for example because some checks
        // are being performed. Ignore disconnect requests in that case, unless
        // the forceDisconnect flag is set.
        if (!forceDisconnect && isBusy()) {
            disconnectRequestPending = true
            aapsLogger.debug(LTag.PUMP, "Ignoring disconnect request since driver is currently busy")
            return
        }

        if (isDisconnected()) {
            aapsLogger.debug(LTag.PUMP, "Already disconnected")
            return
        }

        // It makes no sense to reach this location with pump
        // being null due to the checks above.
        val pumpToDisconnect = pump
        if (pumpToDisconnect == null) {
            aapsLogger.error(LTag.PUMP, "Current pump is already null")
            return
        }

        // Run these operations in a coroutine to be able to wait
        // until the disconnect really completes and the UI flows
        // are all cancelled & their coroutines finished. Otherwise
        // we can end up with race conditions because the coroutines
        // are still ongoing in the background.
        runBlocking {
            // Disconnecting the pump needs to be done in one of two
            // ways, depending on whether we try to disconnect while
            // the pump is in the Connecting state or not:
            //
            // 1. Pump is in the Connecting state. A disconnectInternal()
            // call then means that we are aborting the ongoing connect
            // attempt. Internally, the pump may be waiting for a blocking
            // Bluetooth device connect procedure to complete.
            // 2. Pump is past the Connecting state. The blocking connect
            // procedure is already over.
            //
            // In case #1, the internal IO loops inside the pump are not
            // yet running. Also, connectionSetupJob.join() won't finish
            // because of the blocking connect procedure. In this case,
            // cancel that coroutine/Job, but don't join yet. Cancel,
            // then disconnect the pump, then join. That way, the blocking
            // Bluetooth connect procedure is aborted (closing a Bluetooth
            // socket usually does that), the connectionSetupJob is unblocked,
            // it can be canceled, and join() can finish. Since there is no
            // IO coroutine running, there won't be any IO errors when
            // disconnecting before joining connectionSetupJob.
            //
            // In case #2, the internal IO loops inside the pump *are*
            // running, so disconnecting before joining is risky. Therefore,
            // in this case, do cancel *and* join connectionSetupJob before
            // actually disconnecting the pump. Otherwise, errors occur, since
            // the connection setup code will try to communicate even though
            // the Pump.disconnect() call shuts down the RFCOMM socket,
            // making all send/receive calls fail.

            if (pumpToDisconnect.stateFlow.value == ComboCtlPump.State.Connecting) {
                // Case #1 from above
                aapsLogger.debug(LTag.PUMP, "Cancelling ongoing connect attempt")
                connectionSetupJob?.cancel()
                pumpToDisconnect.disconnect()
                connectionSetupJob?.join()
            } else {
                // Case #2 from above
                aapsLogger.debug(LTag.PUMP, "Disconnecting Combo (if not disconnected already by a cancelling request)")
                connectionSetupJob?.cancelAndJoin()
                pumpToDisconnect.disconnect()
            }

            aapsLogger.debug(LTag.PUMP, "Combo disconnected; cancelling UI flows coroutine")
            pumpUIFlowsDeferred?.cancelAndJoin()
            aapsLogger.debug(LTag.PUMP, "Cancelling state and status flows coroutine")
            stateAndStatusFlowsDeferred?.cancelAndJoin()
            aapsLogger.debug(LTag.PUMP, "Releasing pump instance back to pump manager")

            getBluetoothAddress()?.let { pumpManager?.releasePump(it) }
        }

        connectionSetupJob = null
        pumpUIFlowsDeferred = null
        stateAndStatusFlowsDeferred = null
        pump = null

        disconnectRequestPending = false

        aapsLogger.debug(LTag.PUMP, "Combo disconnect complete")
        setDriverState(DriverState.Disconnected)
    }

    private fun isPaired() = pairedStateUIFlow.value

    private fun updateComboCtlLogLevel() =
        updateComboCtlLogLevel(preferences.get(ComboBooleanKey.VerboseLogging))

    private fun updateComboCtlLogLevel(enableVerbose: Boolean) {
        aapsLogger.debug(LTag.PUMP, "${if (enableVerbose) "Enabling" else "Disabling"} verbose logging")
        ComboCtlLogger.threshold = if (enableVerbose) ComboCtlLogLevel.VERBOSE else ComboCtlLogLevel.DEBUG
    }

    @VisibleForTesting
    internal fun setDriverState(newState: DriverState) {
        val oldState = _driverStateFlow.value

        if (oldState == newState)
            return

        // Update the last connection timestamp after executing a command.
        // Other components like CommandReadStatus expect the lastDataTime()
        // timestamp to be updated right after a command execution.
        // As a special case, if all we did was to check the pump status,
        // and afterwards disconnected, also update. The CheckingPump
        // state masks multiple command executions.
        if ((oldState is DriverState.ExecutingCommand) || ((oldState == DriverState.CheckingPump) && (newState == DriverState.Disconnected)))
            updateLastConnectionTimestamp()

        // If the pump is suspended, or if an error occurred, we want
        // to show the "suspended" and "error" state labels on the UI
        // even after disconnecting. Otherwise, the user may not see
        // that an error occurred or the pump is suspended.
        val updateUIState = when (newState) {
            DriverState.Disconnected -> {
                when (driverStateUIFlow.value) {
                    DriverState.Error,
                    DriverState.Suspended -> false

                    else                  -> true
                }
            }

            else                     -> true
        }
        if (updateUIState) {
            _driverStateUIFlow.value = newState

            // Also show a notification to alert the user to the fact
            // that the Combo is currently suspended, otherwise this
            // only shows up in the Combo fragment.
            if (newState == DriverState.Suspended) {
                notificationManager.post(NotificationId.PUMP_SUSPENDED, TextRef.AndroidRes(R.string.combov2_pump_is_suspended))
            }
            // Ready means that the pump runs, so the card is no longer true.
            if (newState == DriverState.Ready) {
                notificationManager.dismiss(NotificationId.PUMP_SUSPENDED)
            }
        }

        _driverStateFlow.value = newState

        if (newState == DriverState.Disconnected)
            _currentActivityUIFlow.value = noCurrentActivity()

        aapsLogger.info(LTag.PUMP, "Setting Combo driver state:  old: $oldState  new: $newState")

        when (newState) {
            DriverState.Disconnected -> rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED))
            DriverState.Connecting   -> rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.CONNECTING))
            // Filter Ready<->Suspended state changes to avoid sending CONNECTED unnecessarily often.
            DriverState.Ready        -> {
                if (oldState != DriverState.Suspended)
                    rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.CONNECTED))
            }

            DriverState.Suspended    -> {
                if (oldState != DriverState.Ready)
                    rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.CONNECTED))
            }

            else                     -> Unit
        }
    }

    private fun executePendingDisconnect() {
        if (!disconnectRequestPending)
            return

        aapsLogger.debug(LTag.PUMP, "Executing pending disconnect request")
        disconnectInternal(forceDisconnect = true)
    }

    private fun unpairDueToPumpDataError() {
        notificationManager.post(NotificationId.PUMP_ERROR, TextRef.AndroidRes(R.string.combov2_cannot_access_pump_data), date = dateUtil.now(), validTo = 0)
        startRemoval()
    }

    // Utility function to run a ComboCtlPump command (deliverBolus for example)
    // and do common checks afterwards (like handling AlertScreenException).
    // IMPORTANT: This disconnects in case of an error, so if any other
    // nontrivial procedure needs to be done for the command in case of an
    // error, do this inside a try-finally block in the block.
    private suspend fun executeCommand(
        block: suspend CoroutineScope.() -> Unit
    ) {
        try {
            coroutineScope {
                block.invoke(this)
            }

            // The AAPS pump command queue may have asked for a disconnect
            // while the command was being executed. Do this postponed
            // disconnect now that we are done with the command.
            executePendingDisconnect()
        } catch (e: CancellationException) {
            throw e
        } catch (e: AlertScreenException) {
            lastComboAlert = e.alertScreenContent

            notifyAboutComboAlert(e.alertScreenContent)

            // Disconnect since we are now in the Error state.
            disconnectInternal(forceDisconnect = true)

            throw e
        } catch (t: Throwable) {
            // Disconnect since we are now in the Error state.
            disconnectInternal(forceDisconnect = true)
            throw t
        }
    }

    private fun updateLastConnectionTimestamp() {
        _lastConnectionTimestamp.value = System.currentTimeMillis()
        _lastConnectionTimestampUIFlow.value = _lastConnectionTimestamp.value
    }

    @VisibleForTesting
    internal fun notifyAboutComboAlert(alert: AlertScreenContent) {
        comboAlerts.pumpAlert(alert)

        if (alert is AlertScreenContent.Error) synchronized(pumpErrorLock) {
            aapsLogger.info(LTag.PUMP, "Error screen observed - setting pumpErrorObserved flag")
            pumpErrorObserved = true
            startPumpErrorTimeout()
            // Once per error, as a card of its own next to the alert that names the error. It goes away by
            // itself when the flag is cleared (Refresh or timeout).
            notificationManager.post(
                NotificationId.COMBO_PUMP_ERROR_LOCKOUT,
                TextRef.AndroidRes(R.string.combov2_cannot_connect_pump_error_observed),
                validityCheck = { pumpErrorObserved }
            )
        }
    }

    private fun reportFinishedBolus(status: String, id: Long, pumpEnactResult: PumpEnactResult, succeeded: Boolean) {
        bolusProgressData.updateProgress(100)

        pumpEnactResult.apply {
            success = succeeded
            comment = status
        }
    }

    private fun reportFinishedBolus(stringId: Int, id: Long, pumpEnactResult: PumpEnactResult, succeeded: Boolean) =
        reportFinishedBolus(rh.gs(stringId), id, pumpEnactResult, succeeded)

    private fun createFailurePumpEnactResult(comment: Int) =
        pumpEnactResultProvider()
            .success(false)
            .enacted(false)
            .comment(comment)

    private fun getBluetoothAddress(): ComboCtlBluetoothAddress? =
        pumpManager?.getPairedPumpAddresses()?.firstOrNull()

    private fun getAcquiredPump() = pump ?: throw Error("There is no currently acquired pump; this should not happen. Please report this as a bug.")

    private fun isDisconnected() =
        when (driverStateFlow.value) {
            DriverState.NotInitialized,
            DriverState.Disconnected -> true

            else                     -> false
        }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "combov2_settings",
        titleResId = R.string.combov2_title,
        items = listOf(
            ComboIntKey.DiscoveryDuration,
            ComboBooleanKey.AutomaticReservoirEntry,
            ComboBooleanKey.AutomaticBatteryEntry,
            ComboBooleanKey.VerboseLogging
        ),
        icon = pluginDescription.icon
    )

}
