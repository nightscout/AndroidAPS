package app.aaps.pump.eopatch.compose

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.AapsSchedulers
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.ui.compose.ScreenAction
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.icons.IcLoopPaused
import app.aaps.core.ui.compose.pump.PumpCommunicationStatus
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.core.ui.compose.pump.PumpOverviewStateBuilder
import app.aaps.core.ui.compose.pump.PumpOverviewUiState
import app.aaps.core.ui.compose.pump.StatusBanner
import app.aaps.core.ui.compose.pump.tickerFlow
import app.aaps.pump.eopatch.R
import app.aaps.pump.eopatch.ble.IPatchManager
import app.aaps.pump.eopatch.ble.PatchManagerExecutor
import app.aaps.pump.eopatch.ble.PreferenceManager
import app.aaps.pump.eopatch.code.PatchStep
import app.aaps.pump.eopatch.core.code.BolusType
import app.aaps.pump.eopatch.core.scan.BleConnectionState
import app.aaps.pump.eopatch.extension.takeOne
import app.aaps.pump.eopatch.vo.NormalBasalManager
import app.aaps.pump.eopatch.vo.PatchConfig
import app.aaps.pump.eopatch.vo.TempBasalManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.reactivex.rxjava3.disposables.CompositeDisposable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import app.aaps.core.interfaces.R as InterfacesR
import app.aaps.core.ui.R as CoreUiR

sealed class EopatchOverviewEvent {
    data class StartPatchWorkflow(
        val startStep: PatchStep,
        val forceDiscard: Boolean = false,
        val isAlarmHandling: Boolean = false
    ) : EopatchOverviewEvent()

    data class ShowToast(val messageResId: Int, val isError: Boolean = false) : EopatchOverviewEvent()
}

@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class EopatchOverviewViewModel(
    private val rh: ResourceHelper,
    val patchManager: IPatchManager,
    private val patchManagerExecutor: PatchManagerExecutor,
    private val patchConfigData: PatchConfig,
    private val tempBasalManager: TempBasalManager,
    private val normalBasalManager: NormalBasalManager,
    val preferenceManager: PreferenceManager,
    private val profileFunction: ProfileFunction,
    private val aapsSchedulers: AapsSchedulers,
    private val dateUtil: DateUtil,
    private val pumpSync: PumpSync,
    private val commandQueue: CommandQueue,
    private val rxBus: RxBus,
    private val ch: ConcentrationHelper,
    private val context: Context
) : ViewModel() {

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val stateBuilder = PumpOverviewStateBuilder(rh)
    private val communicationStatus = PumpCommunicationStatus(rxBus, commandQueue, rh, scope)
    private val disposables = CompositeDisposable()

    private val _events = MutableSharedFlow<EopatchOverviewEvent>(extraBufferCapacity = 5)
    val events: SharedFlow<EopatchOverviewEvent> = _events

    // Internal state flows bridged from RxJava
    private val _patchConfig = MutableStateFlow(patchConfigData)
    private val _bleConnectionState = MutableStateFlow(patchManagerExecutor.patchConnectionState)
    private val _isNormalBasalPaused = MutableStateFlow(preferenceManager.patchState.isNormalBasalPaused)
    private val _remainedInsulin = MutableStateFlow(preferenceManager.patchState.remainedInsulin)
    private val _stateUpdatedTimestamp = MutableStateFlow(preferenceManager.patchState.updatedTimestamp)

    val uiState: StateFlow<PumpOverviewUiState> = combine(
        combine(_patchConfig, _bleConnectionState, _isNormalBasalPaused, _remainedInsulin) { config, conn, paused, insulin -> UiInputs(config, conn, paused, insulin) },
        _stateUpdatedTimestamp,
        tickerFlow(30_000L),
        communicationStatus.refreshTrigger
    ) { inputs, stateTs, _, _ ->
        buildUiState(inputs.config, inputs.connState, inputs.isPaused, inputs.insulin, stateTs)
    }.stateIn(
        scope,
        SharingStarted.WhileSubscribed(5000),
        buildUiState(patchConfigData, patchManagerExecutor.patchConnectionState, preferenceManager.patchState.isNormalBasalPaused, preferenceManager.patchState.remainedInsulin, preferenceManager.patchState.updatedTimestamp)
    )

    private data class UiInputs(val config: PatchConfig, val connState: BleConnectionState, val isPaused: Boolean, val insulin: Float)

    init {
        // Bridge RxJava → StateFlow
        disposables.add(
            preferenceManager.observePatchConfig()
                .observeOn(aapsSchedulers.main)
                .subscribe { _patchConfig.value = it }
        )

        disposables.add(
            preferenceManager.observePatchState()
                .observeOn(aapsSchedulers.main)
                .subscribe {
                    _remainedInsulin.value = it.remainedInsulin
                    _isNormalBasalPaused.value = it.isNormalBasalPaused
                    _stateUpdatedTimestamp.value = it.updatedTimestamp
                }
        )

        disposables.add(
            patchManagerExecutor.observePatchConnectionState()
                .observeOn(aapsSchedulers.main)
                .subscribe { _bleConnectionState.value = it }
        )

        disposables.add(
            preferenceManager.observePatchLifeCycle()
                .observeOn(aapsSchedulers.main)
                .subscribe {
                    // Trigger state refresh via patchConfig re-emit
                    _patchConfig.value = patchConfigData
                }
        )
    }

    override fun onCleared() {
        super.onCleared()
        disposables.clear()
        scope.cancel()
    }

    fun onClickActivation() {
        viewModelScope.launch {
            if (prepareActivation()) _events.tryEmit(EopatchOverviewEvent.StartPatchWorkflow(PatchStep.WAKE_UP))
        }
    }

    /** Gives the new patch the profile's basal. False, with the reason shown, when the profile cannot be used. */
    private suspend fun prepareActivation(): Boolean {
        val profile = profileFunction.getProfile()
        if (profile == null) {
            _events.tryEmit(EopatchOverviewEvent.ShowToast(R.string.no_profile_selected_try_again))
            return false
        }
        val basalValues = profile.getBasalValues()
        for (basalRate in basalValues) {
            if (basalRate.value < 0.049999) {
                _events.tryEmit(EopatchOverviewEvent.ShowToast(R.string.invalid_basal_rate))
                return false
            }
        }
        normalBasalManager.setNormalBasal(profile)
        preferenceManager.flushNormalBasalManager()
        return true
    }

    /**
     * Where a patch change starts: the old patch is discarded first, and the discard goes on to the new patch. With no
     * patch on, the new patch at once. Null, with the reason shown, when a new patch cannot start.
     */
    suspend fun changePatchStep(): PatchStep? = when {
        patchConfigData.isActivated -> PatchStep.SAFE_DEACTIVATION
        prepareActivation()         -> PatchStep.WAKE_UP
        else                        -> null
    }

    fun onClickDeactivation() {
        _events.tryEmit(EopatchOverviewEvent.StartPatchWorkflow(PatchStep.SAFE_DEACTIVATION))
    }

    fun pauseBasal(pauseDurationHour: Float) {
        disposables.add(
            patchManagerExecutor.pauseBasal(pauseDurationHour)
                .subscribeOn(aapsSchedulers.io)
                .observeOn(aapsSchedulers.main)
                .subscribe({ response ->
                               if (response.isSuccess) {
                                   scope.launch {
                                       pumpSync.syncTemporaryBasalWithPumpId(
                                           timestamp = dateUtil.now(),
                                           rate = PumpRate(0.0),
                                           duration = T.mins((pauseDurationHour * 60).toLong()).msecs(),
                                           isAbsolute = true,
                                           type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
                                           pumpId = dateUtil.now(),
                                           pumpType = PumpType.EOFLOW_EOPATCH2,
                                           pumpSerial = patchConfigData.patchSerialNumber
                                       )
                                       _events.tryEmit(EopatchOverviewEvent.ShowToast(R.string.string_suspended_insulin_delivery_message))
                                   }
                               } else {
                                   _events.tryEmit(EopatchOverviewEvent.ShowToast(R.string.string_pause_failed, isError = true))
                               }
                           }, {
                               _events.tryEmit(EopatchOverviewEvent.ShowToast(R.string.string_pause_failed, isError = true))
                           })
        )
    }

    fun resumeBasal() {
        disposables.add(
            patchManagerExecutor.resumeBasal()
                .subscribeOn(aapsSchedulers.io)
                .observeOn(aapsSchedulers.main)
                .subscribe({
                               if (it.isSuccess) {
                                   scope.launch {
                                       pumpSync.syncStopTemporaryBasalWithPumpId(
                                           timestamp = dateUtil.now(),
                                           endPumpId = dateUtil.now(),
                                           pumpType = PumpType.EOFLOW_EOPATCH2,
                                           pumpSerial = patchConfigData.patchSerialNumber
                                       )
                                       _events.tryEmit(EopatchOverviewEvent.ShowToast(R.string.string_resumed_insulin_delivery_message))
                                   }
                               } else {
                                   _events.tryEmit(EopatchOverviewEvent.ShowToast(R.string.string_resume_failed, isError = true))
                               }
                           }, {
                               _events.tryEmit(EopatchOverviewEvent.ShowToast(R.string.string_resume_failed, isError = true))
                           })
        )
    }

    fun getSuspendDialogText(): String {
        val isBolusActive = preferenceManager.patchState.isBolusActive
        val tempBasal = tempBasalManager.startedBasal
        val isTempBasalActive = preferenceManager.patchState.isTempBasalActive && tempBasal != null
        val tempRate = tempBasal?.doseText ?: ""
        val tempRemainTime = tempBasal?.remainTimeText ?: ""
        var remainBolus = preferenceManager.patchState.isNowBolusActive.takeOne(preferenceManager.bolusCurrent.remain(BolusType.NOW), 0f)
        remainBolus += preferenceManager.patchState.isExtBolusActive.takeOne(preferenceManager.bolusCurrent.remain(BolusType.EXT), 0f)

        return when {
            isBolusActive && isTempBasalActive -> rh.gs(R.string.insulin_suspend_msg1, tempRate, tempRemainTime, remainBolus)
            isBolusActive                      -> rh.gs(R.string.insulin_suspend_msg2, remainBolus)
            isTempBasalActive                  -> rh.gs(R.string.insulin_suspend_msg3, tempRate, tempRemainTime)
            else                               -> rh.gs(R.string.insulin_suspend_msg4)
        }
    }

    private fun buildUiState(
        config: PatchConfig,
        connState: BleConnectionState,
        isPaused: Boolean,
        insulin: Float,
        stateUpdatedTimestamp: Long
    ): PumpOverviewUiState {
        // Status banner
        val statusBanner = buildStatusBanner(connState, config.isActivated, isPaused)

        // Info rows
        val commonRows = stateBuilder.buildCommonRows()
        val specificRows = buildList {
            // Connection state — only show when not connected (error states shown in banner)
            if (connState != BleConnectionState.CONNECTED) {
                val connText = when (connState) {
                    BleConnectionState.DISCONNECTED -> rh.gs(CoreUiR.string.disconnected)
                    else                            -> rh.gs(CoreUiR.string.connecting)
                }
                add(PumpInfoRow(label = rh.gs(R.string.eopatch_ble_status), value = connText))
            }

            // Patch status
            if (config.isActivated) {
                val statusText = if (isPaused) {
                    val finishTimeMillis = config.basalPauseFinishTimestamp
                    val remainTimeMillis = max(finishTimeMillis - System.currentTimeMillis(), 0L)
                    val h = remainTimeMillis.milliseconds.inWholeHours
                    val m = (remainTimeMillis - h.hours.inWholeMilliseconds).milliseconds.inWholeMinutes
                    "${rh.gs(InterfacesR.string.pumpsuspended)}\n${rh.gs(R.string.string_temp_basal_remained_hhmm, h.toString(), m.toString())}"
                } else {
                    rh.gs(R.string.string_running)
                }
                add(PumpInfoRow(label = rh.gs(CoreUiR.string.status), value = statusText))

                // Basal rate
                if (preferenceManager.patchState.isNormalBasalRunning) {
                    val basalRate = ch.basalRateString(PumpRate(normalBasalManager.normalBasal.currentDeliveredDoseUnitPerHour), true)
                    add(PumpInfoRow(label = rh.gs(R.string.eopatch_base_basal_rate), value = basalRate))
                }

                // Temp basal
                val tempBasal = tempBasalManager.startedBasal
                if (preferenceManager.patchState.isTempBasalActive && tempBasal != null) {
                    val tempRate = ch.basalTbrString(PumpRate(tempBasal.doseUnitPerHour.toDouble()), tempBasal.startTimestamp, tempBasal.durationMinutes.toInt())
                    add(PumpInfoRow(label = rh.gs(R.string.eopatch_temp_basal_rate), value = tempRate))
                }
            }

            // Remaining insulin
            val insulinText = when {
                insulin > 50f -> rh.gs(CoreUiR.string.overview_reservoir_concentration_value_over, ch.insulinAmountString(PumpInsulin(50.0)))
                insulin < 1f  -> ch.insulinAmountString(PumpInsulin(0.0))
                else          -> ch.insulinAmountString(PumpInsulin(insulin.roundToInt().toDouble()))
            }
            if (config.isActivated) {
                add(PumpInfoRow(label = rh.gs(CoreUiR.string.reservoir_label), value = insulinText))
            }

            // Serial number
            if (config.patchSerialNumber.isNotEmpty()) {
                add(PumpInfoRow(label = rh.gs(R.string.eopatch_serial_number), value = config.patchSerialNumber))
            }

            // Last state update
            if (config.isActivated && stateUpdatedTimestamp > 0L) {
                add(PumpInfoRow(label = rh.gs(CoreUiR.string.last_connection_label), value = dateUtil.minAgo(rh, stateUpdatedTimestamp)))
            }
        }

        // Actions
        val isActivated = config.isActivated
        val primaryActions = buildList {
            if (!isActivated) {
                add(
                    ScreenAction(
                        label = rh.gs(R.string.string_activate_patch),
                        icon = Icons.Filled.SwapHoriz,
                        onClick = { onClickActivation() }
                    )
                )
            }
            if (isActivated) {
                add(
                    ScreenAction(
                        label = if (isPaused) rh.gs(CoreUiR.string.pump_resume) else rh.gs(CoreUiR.string.pump_suspend),
                        icon = if (isPaused) Icons.Filled.PlayArrow else IcLoopPaused,
                        onClick = { } // Click handled in screen composable (needs dialog)
                    )
                )
            }
        }

        val managementActions = buildList {
            if (isActivated) {
                add(
                    ScreenAction(
                        label = rh.gs(R.string.string_discard_patch),
                        icon = Icons.Filled.SwapHoriz,
                        onClick = { onClickDeactivation() }
                    )
                )
            }
        }

        return PumpOverviewUiState(
            statusBanner = communicationStatus.statusBanner() ?: statusBanner,
            infoRows = commonRows + specificRows,
            primaryActions = primaryActions,
            managementActions = managementActions,
            queueStatus = communicationStatus.queueStatus()
        )
    }

    private fun buildStatusBanner(connState: BleConnectionState, isActivated: Boolean, isPaused: Boolean): StatusBanner? = when {
        !isActivated -> StatusBanner(text = rh.gs(R.string.eopatch_not_activated), level = StatusLevel.WARNING)
        isPaused -> StatusBanner(text = rh.gs(InterfacesR.string.pumpsuspended), level = StatusLevel.WARNING)
        connState == BleConnectionState.DISCONNECTED -> StatusBanner(text = rh.gs(CoreUiR.string.disconnected), level = StatusLevel.CRITICAL)
        connState != BleConnectionState.CONNECTED -> StatusBanner(text = rh.gs(CoreUiR.string.connecting), level = StatusLevel.UNSPECIFIED)
        else -> null // Connected, activated, running — no banner needed
    }
}
