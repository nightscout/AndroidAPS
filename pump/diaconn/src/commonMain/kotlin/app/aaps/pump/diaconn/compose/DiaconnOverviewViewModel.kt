package app.aaps.pump.diaconn.compose

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.EB
import app.aaps.core.data.model.TB
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventInitializationChanged
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.ScreenAction
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpCommunicationStatus
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.core.ui.compose.pump.PumpOverviewUiState
import app.aaps.core.ui.compose.pump.tickerFlow
import app.aaps.pump.diaconn.DiaconnG8LogSource
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.pump.diaconn.DiaconnStrings
import app.aaps.pump.diaconn.di.DiaconnCentral
import app.aaps.pump.diaconn.events.EventDiaconnG8DeviceChange
import app.aaps.pump.diaconn.events.EventDiaconnG8NewStatus
import app.aaps.pump.diaconn.keys.DiaconnStringNonKey
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Clock

sealed class DiaconnOverviewEvent {
    data object StartPairWizard : DiaconnOverviewEvent()
    data object StartHistory : DiaconnOverviewEvent()
    data object StartUserSettings : DiaconnOverviewEvent()
    data object ConfirmUnpair : DiaconnOverviewEvent()

    /** After an unpair on a platform with no app bonding (iOS): the system keeps the bond until the user forgets it. */
    data object ForgetInBluetoothSettings : DiaconnOverviewEvent()
}

// Registered in DiaconnRegistration, and unscoped so each screen gets its own.
@Stable
@Inject
class DiaconnOverviewViewModel(
    private val aapsLogger: AAPSLogger,
    private val rh: TextResolver,
    private val rxBus: RxBus,
    private val commandQueue: CommandQueue,
    private val dateUtil: DateUtil,
    private val diaconnG8Pump: DiaconnG8Pump,
    private val activePlugin: ActivePlugin,
    private val persistenceLayer: PersistenceLayer,
    private val uel: UserEntryLogger,
    private val preferences: Preferences,
    private val ch: ConcentrationHelper,
    /** The driver's central: the phone's, or the emulated one of the in-tree emulator. */
    @param:DiaconnCentral private val central: BleCentral
) : ViewModel() {


    private val _events = MutableSharedFlow<DiaconnOverviewEvent>(extraBufferCapacity = 5)
    val events: SharedFlow<DiaconnOverviewEvent> = _events

    private val communicationStatus = PumpCommunicationStatus(rxBus, commandQueue, rh, viewModelScope)

    private val rxTrigger = MutableStateFlow(0L)

    init {
        // viewModelScope dies with the view model like the CompositeDisposable did. The bodies only
        // write a timestamp, so the dispatcher does not matter. UNDISPATCHED because RxBus has no
        // replay, so a scheduled collector could miss an event sent before it starts.
        rxBus.toFlow(EventDiaconnG8NewStatus::class)
            .collectResilient(viewModelScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { rxTrigger.value = Clock.System.now().toEpochMilliseconds() }
        rxBus.toFlow(EventInitializationChanged::class)
            .collectResilient(viewModelScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { rxTrigger.value = Clock.System.now().toEpochMilliseconds() }

        persistenceLayer.observeChanges(EB::class)
            .onEach { rxTrigger.value = Clock.System.now().toEpochMilliseconds() }
            .launchIn(viewModelScope)
        persistenceLayer.observeChanges(TB::class)
            .onEach { rxTrigger.value = Clock.System.now().toEpochMilliseconds() }
            .launchIn(viewModelScope)
    }

    private data class PumpSnapshot(
        val lastConnectionTime: Long,
        val reservoir: Double?,
        val battery: Int?,
        val lastBolusTime: Long?,
        val lastBolusAmount: Double?
    )

    private val pumpDataFlow = combine(
        diaconnG8Pump.lastConnectionFlow,
        diaconnG8Pump.systemRemainInsulinFlow,
        diaconnG8Pump.systemRemainBatteryFlow,
        diaconnG8Pump.lastBolusTimeFlow,
        diaconnG8Pump.lastBolusAmountFlow
    ) { lastConnection, reservoir, battery, lastBolusTime, lastBolusAmount ->
        PumpSnapshot(lastConnection, reservoir, battery, lastBolusTime, lastBolusAmount)
    }

    private val refreshFlow = combine(
        rxTrigger,
        communicationStatus.refreshTrigger,
        tickerFlow(60_000L)
    ) { _, _, _ -> }

    val uiState: StateFlow<PumpOverviewUiState> = combine(
        pumpDataFlow,
        refreshFlow
    ) { snapshot, _ ->
        buildUiState(snapshot.lastConnectionTime, snapshot.reservoir, snapshot.battery, snapshot.lastBolusTime, snapshot.lastBolusAmount)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), buildInitialState())

    fun onRefreshClick() {
        aapsLogger.debug(LTag.PUMP, "Clicked connect to pump")
        diaconnG8Pump.lastConnection = 0
        viewModelScope.launch { commandQueue.readStatus(rh.gs(CoreUiStrings.clicked_connect_to_pump)) }
    }

    fun onHistoryClick() = _events.tryEmit(DiaconnOverviewEvent.StartHistory)
    fun onUserSettingsClick() = _events.tryEmit(DiaconnOverviewEvent.StartUserSettings)
    fun onPairClick() = _events.tryEmit(DiaconnOverviewEvent.StartPairWizard)
    fun onUnpairClick() = _events.tryEmit(DiaconnOverviewEvent.ConfirmUnpair)

    /**
     * Forgets the pump, and the phone's bond with it where the platform can (acceptance D10): a pump that has lost its
     * side of the bond does not answer the old one. iOS has no app bonding, so the user is told to forget the pump in the
     * Bluetooth settings. The queue closes the link it has open to the pump.
     */
    fun performUnpair() {
        uel.log(Action.CLEAR_PAIRING_KEYS, DiaconnG8LogSource)
        val address = preferences.get(DiaconnStringNonKey.Address)
        preferences.remove(DiaconnStringNonKey.Address)
        preferences.remove(DiaconnStringNonKey.Name)
        rxBus.send(EventDiaconnG8DeviceChange())
        val bonding = central.bonding
        if (bonding == null) _events.tryEmit(DiaconnOverviewEvent.ForgetInBluetoothSettings)
        else if (address.isNotBlank()) viewModelScope.launch {
            val removed = bonding.removeBond(DeviceId(address))
            if (removed is BleResult.Failed) aapsLogger.warn(LTag.PUMP, "Unpair: the bond of the pump was not removed: ${removed.failure}")
        }
        rxTrigger.value = Clock.System.now().toEpochMilliseconds()
    }

    private fun buildInitialState(): PumpOverviewUiState = buildUiState(
        lastConnectionTime = diaconnG8Pump.lastConnection,
        reservoir = diaconnG8Pump.systemRemainInsulin,
        battery = diaconnG8Pump.systemRemainBattery,
        lastBolusTime = diaconnG8Pump.lastBolusTime,
        lastBolusAmount = diaconnG8Pump.lastBolusAmount
    )

    private fun temporaryBasalToString(): String {
        val pump = diaconnG8Pump
        if (!pump.isTempBasalInProgress) return ""

        return ch.basalTbrString(
            rate = PumpRate(pump.tempBasalAbsoluteRate),
            startTime = pump.tempBasalStart,
            durationInMin = T.msecs(pump.tempBasalDuration).mins().toInt()
        )
    }

    private fun extendedBolusToString(): String {
        val pump = diaconnG8Pump
        if (!pump.isExtendedInProgress) return ""

        return ch.basalTbrString(
            rate = PumpRate(pump.extendedBolusAbsoluteRate),
            startTime = pump.extendedBolusStart,
            durationInMin = pump.extendedBolusDurationInMinutes,
            isExtended = true
        )
    }

    private fun buildUiState(
        lastConnectionTime: Long,
        reservoir: Double?,
        battery: Int?,
        lastBolusTime: Long?,
        lastBolusAmount: Double?
    ): PumpOverviewUiState {
        val pump = diaconnG8Pump
        val activePump = activePlugin.activePump

        val statusBanner = communicationStatus.statusBanner()
        val queueStatus = communicationStatus.queueStatus()

        // Last connection
        val lastConnection = if (lastConnectionTime != 0L) {
            val agoMinutes = ((Clock.System.now().toEpochMilliseconds() - lastConnectionTime) / 60_000).toInt()
            rh.gs(InterfacesStrings.value_with_detail, dateUtil.timeString(lastConnectionTime), rh.gs(InterfacesStrings.minago, agoMinutes))
        } else ""

        // Last bolus
        val lastBolus = if (lastBolusTime != null && lastBolusAmount != null) {
            ch.insulinAmountAgoString(PumpInsulin(lastBolusAmount), lastBolusTime)
        } else null

        // Daily units
        val todayInsulinAmount = ch.fromPump(PumpInsulin(pump.todayBaseAmount + pump.todaySnackAmount + pump.todayMealAmount))
        val todayInsulinLimitAmount = ch.fromPump(PumpInsulin((pump.maxBasal * 24) + pump.maxBolusePerDay)).toInt()

        // Base basal rate
        val baseBasalRate = ch.basalRateString(activePump.baseBasalRate, true)

        // Temp basal / Extended bolus
        val tempBasalText = temporaryBasalToString()
        val extendedBolusText = extendedBolusToString()

        // Battery
        val batteryText = battery?.let { rh.gs(CoreUiStrings.units_format_percent, it) }

        // Reservoir
        val reservoirText = reservoir?.let { ch.insulinAmountString(PumpInsulin(it)) } // "/ 307 U" removed

        // Warn levels
        val lastConnectionLevel = if (lastConnectionTime != 0L) {
            val agoMinutes = ((Clock.System.now().toEpochMilliseconds() - lastConnectionTime) / 60_000).toInt()
            when {
                agoMinutes >= 31 -> StatusLevel.CRITICAL
                agoMinutes >= 16 -> StatusLevel.WARNING
                else             -> StatusLevel.NORMAL
            }
        } else StatusLevel.UNSPECIFIED

        val batteryLevel = when {
            battery == null -> StatusLevel.UNSPECIFIED
            battery <= 26   -> StatusLevel.CRITICAL
            battery <= 51   -> StatusLevel.WARNING
            else            -> StatusLevel.NORMAL
        }

        val reservoirLevel = when {
            reservoir == null                           -> StatusLevel.UNSPECIFIED
            ch.fromPump(PumpInsulin(reservoir)) <= 20.0 -> StatusLevel.CRITICAL
            ch.fromPump(PumpInsulin(reservoir)) <= 50.0 -> StatusLevel.WARNING
            else                                        -> StatusLevel.NORMAL
        }

        val isConfigured = activePump.isConfigured()
        val isInitialized = activePump.isInitialized()

        // Info rows
        val infoRows = if (!isConfigured) emptyList() else buildList {
            add(PumpInfoRow(label = rh.gs(CoreUiStrings.serial_number), value = pump.serialNo.toString()))

            batteryText?.let {
                add(PumpInfoRow(label = rh.gs(CoreUiStrings.battery_label), value = it, level = batteryLevel))
            }

            if (lastConnection.isNotEmpty()) {
                add(PumpInfoRow(label = rh.gs(CoreUiStrings.last_connection_label), value = lastConnection, level = lastConnectionLevel))
            }

            lastBolus?.let {
                add(PumpInfoRow(label = rh.gs(CoreUiStrings.last_bolus_label), value = it))
            }

            add(
                PumpInfoRow(
                    label = rh.gs(CoreUiStrings.daily_units),
                    value = ch.insulinAmountString(PumpInsulin(todayInsulinAmount)), // "/ $todayInsulinLimitAmount U" removed
                    level = when {
                        todayInsulinAmount > todayInsulinLimitAmount * 0.9 -> StatusLevel.CRITICAL
                        todayInsulinAmount > todayInsulinLimitAmount * 0.75 -> StatusLevel.WARNING
                        else -> StatusLevel.NORMAL
                    }
                )
            )
            add(
                PumpInfoRow(
                    label = rh.gs(CoreUiStrings.max_daily_units),
                    value = ch.insulinAmountString(PumpInsulin(todayInsulinLimitAmount.toDouble()))
                )
            )

            add(PumpInfoRow(label = rh.gs(CoreUiStrings.base_basal_rate_label), value = baseBasalRate))
            add(PumpInfoRow(label = rh.gs(CoreUiStrings.tempbasal_label), value = tempBasalText, visible = tempBasalText.isNotEmpty()))
            add(PumpInfoRow(label = rh.gs(CoreUiStrings.extended_bolus_label), value = extendedBolusText, visible = extendedBolusText.isNotEmpty()))
            reservoirText?.let { add(PumpInfoRow(label = rh.gs(CoreUiStrings.reservoir_label), value = it, level = reservoirLevel)) }
            add(
                PumpInfoRow(
                    label = rh.gs(InterfacesStrings.values_with_slash, rh.gs(DiaconnStrings.basal_step), rh.gs(DiaconnStrings.bolus_step)),
                    value = rh.gs(InterfacesStrings.values_with_slash, ch.fromPump(PumpInsulin(pump.basalStep)).toString(), ch.fromPump(PumpInsulin(pump.bolusStep)).toString())
                )
            )

            // Firmware. The field names are technical and were never translated.
            val firmware = listOf(
                rh.gs(DiaconnStrings.diaconn_g8_pump),
                rh.gs(InterfacesStrings.confirmation_line, "Version", "${pump.majorVersion}.${pump.minorVersion}"),
                rh.gs(InterfacesStrings.confirmation_line, "Country", pump.country.toString()),
                rh.gs(InterfacesStrings.confirmation_line, "ProductType", pump.productType.toString()),
                rh.gs(InterfacesStrings.confirmation_line, "Manufacture", "${pump.makeYear}.${pump.makeMonth}.${pump.makeDay}")
            ).joinToString("\n")
            add(PumpInfoRow(label = rh.gs(CoreUiStrings.firmware), value = firmware))
        }

        // Actions
        val primaryActions = listOf(
            // As soon as a pump is paired: after a first status read that failed (a real G8 whose clock showed 00:70), it
            // is the way to try again.
            ScreenAction(
                label = rh.gs(CoreUiStrings.refresh),
                icon = Icons.Filled.Refresh,
                visible = isConfigured,
                onClick = { onRefreshClick() }
            ),
            ScreenAction(
                label = rh.gs(CoreUiStrings.pump_history),
                icon = Icons.AutoMirrored.Filled.List,
                visible = isInitialized,
                onClick = { onHistoryClick() }
            )
        )

        val managementActions = buildList {
            add(
                ScreenAction(
                    label = rh.gs(DiaconnStrings.diaconng8_pump_settings),
                    icon = Icons.Filled.Settings,
                    visible = isInitialized,
                    onClick = { onUserSettingsClick() }
                )
            )

            if (isConfigured) {
                add(
                    ScreenAction(
                        label = rh.gs(CoreUiStrings.pump_unpair),
                        icon = Icons.Filled.Bluetooth,
                        onClick = { onUnpairClick() }
                    )
                )
            } else {
                add(
                    ScreenAction(
                        label = rh.gs(CoreUiStrings.pump_pair),
                        icon = Icons.Filled.Bluetooth,
                        onClick = { onPairClick() }
                    )
                )
            }
        }

        return PumpOverviewUiState(
            statusBanner = statusBanner,
            queueStatus = queueStatus,
            infoRows = infoRows,
            primaryActions = primaryActions,
            managementActions = managementActions
        )
    }
}
