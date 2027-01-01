package info.nightscout.pump.combov2.compose

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Refresh
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventShowSnackbar
import app.aaps.core.ui.compose.ScreenAction
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpCommunicationStatus
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.core.ui.compose.pump.PumpOverviewUiState
import app.aaps.core.ui.compose.pump.StatusBanner
import app.aaps.core.ui.compose.pump.tickerFlow
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import info.nightscout.comboctl.base.DisplayFrame
import info.nightscout.comboctl.base.NullDisplayFrame
import info.nightscout.comboctl.parser.BatteryState
import info.nightscout.comboctl.parser.ReservoirState
import info.nightscout.pump.combov2.ComboV2Plugin
import info.nightscout.pump.combov2.R
import info.nightscout.pump.combov2.cctlBolusToIU
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.time.ExperimentalTime
import app.aaps.core.ui.R as CoreUiR
import info.nightscout.comboctl.base.Tbr as ComboCtlTbr
import info.nightscout.comboctl.main.Pump as ComboCtlPump

sealed class ComboV2OverviewEvent {
    data object StartPairWizard : ComboV2OverviewEvent()
    data object ConfirmUnpair : ComboV2OverviewEvent()
}

data class ComboV2OverviewUiState(
    val overview: PumpOverviewUiState = PumpOverviewUiState(),
    val isPaired: Boolean = false,
    val currentActivityText: String = "",
    val currentActivityProgress: Float = 0f
)

// Registers itself: @ViewModelKey infers the key from the class. No graph entry, and deliberately
// unscoped so each screen gets its own.
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Inject
class ComboV2OverviewViewModel(
    private val aapsLogger: AAPSLogger,
    private val rh: ResourceHelper,
    private val rxBus: RxBus,
    private val commandQueue: CommandQueue,
    private val combov2Plugin: ComboV2Plugin,
    private val ch: ConcentrationHelper,
    context: Context
) : ViewModel() {

    private val communicationStatus = PumpCommunicationStatus(rxBus, commandQueue, rh, viewModelScope)

    private data class PumpSnapshot(
        val isPaired: Boolean,
        val driverState: ComboV2Plugin.DriverState,
        val lastConnectionTimestamp: Long?,
        val currentActivity: ComboV2Plugin.CurrentActivityInfo,
        val batteryState: BatteryState?,
        val reservoirLevel: ComboV2Plugin.ReservoirLevel?,
        val lastBolus: ComboCtlPump.LastBolus?,
        val currentTbr: ComboCtlTbr?,
        val baseBasalRate: Double?,
        val serialNumber: String,
        val bluetoothAddress: String
    )

    private val snapshotFlow: Flow<PumpSnapshot> = combine(
        combine(
            combov2Plugin.pairedStateUIFlow,
            combov2Plugin.driverStateUIFlow,
            combov2Plugin.lastConnectionTimestampUIFlow,
            combov2Plugin.currentActivityUIFlow,
            combov2Plugin.batteryStateUIFlow
        ) { paired, driver, lastConn, activity, battery ->
            PartA(paired, driver, lastConn, activity, battery)
        },
        combine(
            combov2Plugin.reservoirLevelUIFlow,
            combov2Plugin.lastBolusUIFlow,
            combov2Plugin.currentTbrUIFlow,
            combov2Plugin.baseBasalRateUIFlow,
            combov2Plugin.serialNumberUIFlow
        ) { reservoir, lastBolus, tbr, baseBasal, serial ->
            PartB(reservoir, lastBolus, tbr, baseBasal, serial)
        },
        combov2Plugin.bluetoothAddressUIFlow
    ) { a, b, btAddress ->
        PumpSnapshot(
            isPaired = a.isPaired,
            driverState = a.driverState,
            lastConnectionTimestamp = a.lastConnectionTimestamp,
            currentActivity = a.currentActivity,
            batteryState = a.batteryState,
            reservoirLevel = b.reservoirLevel,
            lastBolus = b.lastBolus,
            currentTbr = b.currentTbr,
            baseBasalRate = b.baseBasalRate,
            serialNumber = b.serialNumber,
            bluetoothAddress = btAddress
        )
    }

    val uiState: StateFlow<ComboV2OverviewUiState> = combine(
        snapshotFlow,
        communicationStatus.refreshTrigger,
        tickerFlow(30_000L)
    ) { snapshot, _, _ -> buildState(snapshot) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ComboV2OverviewUiState())

    val displayFrame: StateFlow<DisplayFrame> = combov2Plugin.displayFrameUIFlow
        .map { it ?: NullDisplayFrame }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NullDisplayFrame)

    private val _events = MutableSharedFlow<ComboV2OverviewEvent>(extraBufferCapacity = 5)
    val events: SharedFlow<ComboV2OverviewEvent> = _events

    fun onRefreshClick() {
        aapsLogger.debug(LTag.PUMP, "Refresh button clicked")
        combov2Plugin.clearPumpErrorObservedFlag()
        viewModelScope.launch { commandQueue.readStatus(rh.gs(CoreUiR.string.user_request)) }
    }

    fun onPairClick() {
        _events.tryEmit(ComboV2OverviewEvent.StartPairWizard)
    }

    fun onUnpairClick() {
        _events.tryEmit(ComboV2OverviewEvent.ConfirmUnpair)
    }

    fun performUnpair() {
        aapsLogger.debug(LTag.PUMP, "Performing unpair")
        if (!combov2Plugin.unpair())
            rxBus.send(EventShowSnackbar(rh.gs(R.string.combov2_unpair_not_during_bolus), EventShowSnackbar.Type.Error))
    }

    private fun managementActions(isPaired: Boolean): List<ScreenAction> = listOf(
        if (isPaired) {
            ScreenAction(
                label = rh.gs(CoreUiR.string.pump_unpair),
                icon = Icons.Filled.BluetoothDisabled,
                onClick = { onUnpairClick() }
            )
        } else {
            ScreenAction(
                label = rh.gs(CoreUiR.string.pairing),
                icon = Icons.Filled.Bluetooth,
                onClick = { onPairClick() }
            )
        }
    )

    private fun buildState(snapshot: PumpSnapshot): ComboV2OverviewUiState {
        if (!snapshot.isPaired) {
            return ComboV2OverviewUiState(
                overview = PumpOverviewUiState(
                    statusBanner = StatusBanner(
                        text = rh.gs(R.string.combov2_not_paired),
                        level = StatusLevel.UNSPECIFIED
                    ),
                    queueStatus = communicationStatus.queueStatus(),
                    managementActions = managementActions(isPaired = false)
                ),
                isPaired = false
            )
        }

        val driverState = snapshot.driverState
        val driverStateText = driverStateText(driverState)
        val driverStateLevel = when (driverState) {
            ComboV2Plugin.DriverState.Error     -> StatusLevel.CRITICAL
            ComboV2Plugin.DriverState.Suspended -> StatusLevel.WARNING
            else                                -> StatusLevel.NORMAL
        }

        val infoRows = buildList {
            add(
                PumpInfoRow(
                    label = rh.gs(R.string.combov2_driver_state_label),
                    value = driverStateText,
                    level = driverStateLevel
                )
            )
            lastConnectionRow(snapshot.lastConnectionTimestamp)?.let { add(it) }
            batteryRow(snapshot.batteryState)?.let { add(it) }
            reservoirRow(snapshot.reservoirLevel)?.let { add(it) }
            lastBolusRow(snapshot.lastBolus)?.let { add(it) }
            currentTbrRow(snapshot.currentTbr)?.let { add(it) }
            snapshot.baseBasalRate?.let {
                val basalRateString = ch.basalRateString(PumpRate(it), true)
                add(
                    PumpInfoRow(
                        label = rh.gs(CoreUiR.string.base_basal_rate_label),
                        value = basalRateString
                    )
                )
            }
            if (snapshot.serialNumber.isNotEmpty()) {
                add(
                    PumpInfoRow(
                        label = rh.gs(CoreUiR.string.serial_number),
                        value = snapshot.serialNumber
                    )
                )
            }
            if (snapshot.bluetoothAddress.isNotEmpty()) {
                add(
                    PumpInfoRow(
                        label = rh.gs(R.string.bluetooth_address),
                        value = snapshot.bluetoothAddress.uppercase(Locale.ROOT)
                    )
                )
            }
        }

        val refreshEnabled = when (driverState) {
            ComboV2Plugin.DriverState.Disconnected,
            ComboV2Plugin.DriverState.Suspended,
            ComboV2Plugin.DriverState.Error -> true

            else                            -> false
        }

        val primaryActions = listOf(
            ScreenAction(
                label = rh.gs(CoreUiR.string.refresh),
                icon = Icons.Filled.Refresh,
                enabled = refreshEnabled,
                onClick = { onRefreshClick() }
            )
        )

        return ComboV2OverviewUiState(
            overview = PumpOverviewUiState(
                statusBanner = communicationStatus.statusBanner(),
                queueStatus = communicationStatus.queueStatus(),
                infoRows = infoRows,
                primaryActions = primaryActions,
                managementActions = managementActions(isPaired = true)
            ),
            isPaired = true,
            currentActivityText = snapshot.currentActivity.description,
            currentActivityProgress = snapshot.currentActivity.overallProgress.toFloat().coerceIn(0f, 1f)
        )
    }

    private fun driverStateText(state: ComboV2Plugin.DriverState): String = when (state) {
        ComboV2Plugin.DriverState.NotInitialized      -> rh.gs(R.string.combov2_not_initialized)
        ComboV2Plugin.DriverState.Disconnected        -> rh.gs(CoreUiR.string.disconnected)
        ComboV2Plugin.DriverState.Connecting          -> rh.gs(CoreUiR.string.connecting)
        ComboV2Plugin.DriverState.CheckingPump        -> rh.gs(R.string.combov2_checking_pump)
        ComboV2Plugin.DriverState.Ready               -> rh.gs(R.string.combov2_ready)
        ComboV2Plugin.DriverState.Suspended           -> rh.gs(R.string.combov2_suspended)
        ComboV2Plugin.DriverState.Error               -> rh.gs(CoreUiR.string.error)
        is ComboV2Plugin.DriverState.ExecutingCommand ->
            when (val desc = state.description) {
                is ComboCtlPump.GettingBasalProfileCommandDesc  ->
                    rh.gs(R.string.combov2_getting_basal_profile_cmddesc)

                is ComboCtlPump.SettingBasalProfileCommandDesc  ->
                    rh.gs(R.string.combov2_setting_basal_profile_cmddesc)

                is ComboCtlPump.SettingTbrCommandDesc           ->
                    if (desc.percentage != 100)
                        rh.gs(R.string.combov2_setting_tbr_cmddesc, desc.percentage, desc.durationInMinutes)
                    else
                        rh.gs(R.string.combov2_cancelling_tbr)

                is ComboCtlPump.DeliveringBolusCommandDesc      ->
                    ch.bolusProgressString(PumpInsulin(desc.immediateBolusAmount.cctlBolusToIU()))

                is ComboCtlPump.FetchingTDDHistoryCommandDesc   ->
                    rh.gs(R.string.combov2_fetching_tdd_history_cmddesc)

                is ComboCtlPump.UpdatingPumpDateTimeCommandDesc ->
                    rh.gs(R.string.combov2_updating_pump_datetime_cmddesc)

                is ComboCtlPump.UpdatingPumpStatusCommandDesc   ->
                    rh.gs(R.string.combov2_updating_pump_status_cmddesc)

                else                                            -> rh.gs(R.string.combov2_executing_command)
            }
    }

    private fun lastConnectionRow(lastConnectionTimestamp: Long?): PumpInfoRow? {
        if (lastConnectionTimestamp == null) return null
        val secondsPassed = (System.currentTimeMillis() - lastConnectionTimestamp) / 1000
        val (text, level) = when (secondsPassed) {
            in 0..60         -> rh.gs(R.string.combov2_less_than_one_minute_ago) to StatusLevel.NORMAL
            in 60..(30 * 60) -> rh.gs(app.aaps.core.interfaces.R.string.minago, secondsPassed / 60) to StatusLevel.NORMAL
            else             -> rh.gs(R.string.combov2_no_connection_for_n_mins, secondsPassed / 60) to StatusLevel.CRITICAL
        }
        return PumpInfoRow(
            label = rh.gs(CoreUiR.string.last_connection_label),
            value = text,
            level = level
        )
    }

    private fun batteryRow(batteryState: BatteryState?): PumpInfoRow? {
        if (batteryState == null) return null
        val (text, level) = when (batteryState) {
            BatteryState.NO_BATTERY   -> rh.gs(R.string.combov2_battery_empty) to StatusLevel.CRITICAL
            BatteryState.LOW_BATTERY  -> rh.gs(R.string.combov2_battery_low) to StatusLevel.WARNING
            BatteryState.FULL_BATTERY -> rh.gs(R.string.combov2_battery_full) to StatusLevel.NORMAL
        }
        return PumpInfoRow(
            label = rh.gs(CoreUiR.string.battery_label),
            value = text,
            level = level
        )
    }

    private fun reservoirRow(reservoirLevel: ComboV2Plugin.ReservoirLevel?): PumpInfoRow? {
        if (reservoirLevel == null) return null
        val level = when (reservoirLevel.state) {
            ReservoirState.EMPTY -> StatusLevel.CRITICAL
            ReservoirState.LOW   -> StatusLevel.WARNING
            ReservoirState.FULL  -> StatusLevel.NORMAL
        }
        return PumpInfoRow(
            label = rh.gs(CoreUiR.string.reservoir_label),
            value = ch.insulinAmountString(PumpInsulin(reservoirLevel.availableUnits.toDouble())),
            level = level
        )
    }

    @OptIn(ExperimentalTime::class)
    private fun lastBolusRow(lastBolus: ComboCtlPump.LastBolus?): PumpInfoRow? {
        if (lastBolus == null) return null
        val text = ch.insulinAmountAgoString(
            PumpInsulin(lastBolus.bolusAmount.cctlBolusToIU()),
            lastBolus.timestamp.toEpochMilliseconds()
        )
        return text?.let {
            PumpInfoRow(
                label = rh.gs(CoreUiR.string.last_bolus_label),
                value = it
            )
        }
    }

    @OptIn(ExperimentalTime::class)
    private fun currentTbrRow(currentTbr: ComboCtlTbr?): PumpInfoRow? {
        if (currentTbr == null) return null
        val remainingSeconds = currentTbr.durationInMinutes * 60L - (System.currentTimeMillis() - currentTbr.timestamp.toEpochMilliseconds()) / 1000
        // The flow keeps a TBR that ended by itself until the next connection. It does not run any more (#5798).
        if (remainingSeconds <= 0) return null
        val text = if (remainingSeconds >= 60)
            rh.gs(R.string.combov2_current_tbr, currentTbr.percentage, remainingSeconds / 60)
        else
            rh.gs(R.string.combov2_current_tbr_less_than_1min, currentTbr.percentage)
        return PumpInfoRow(
            label = rh.gs(CoreUiR.string.tempbasal_label),
            value = text
        )
    }

    private data class PartA(
        val isPaired: Boolean,
        val driverState: ComboV2Plugin.DriverState,
        val lastConnectionTimestamp: Long?,
        val currentActivity: ComboV2Plugin.CurrentActivityInfo,
        val batteryState: BatteryState?
    )

    private data class PartB(
        val reservoirLevel: ComboV2Plugin.ReservoirLevel?,
        val lastBolus: ComboCtlPump.LastBolus?,
        val currentTbr: ComboCtlTbr?,
        val baseBasalRate: Double?,
        val serialNumber: String
    )
}
