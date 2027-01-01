package info.nightscout.comboctl.main

import info.nightscout.comboctl.base.BluetoothAddress
import info.nightscout.comboctl.base.CurrentTbrState
import info.nightscout.comboctl.base.LogLevel
import info.nightscout.comboctl.base.Logger
import info.nightscout.comboctl.base.PumpStateStore
import info.nightscout.comboctl.base.Tbr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlin.time.Duration.Companion.minutes

private val logger = Logger.get("TbrRecord")

/**
 * What ComboCtl knows of the running TBR: the state in the [pumpStateStore], the events for the
 * caller, and [currentTbrFlow].
 *
 * It does not talk to the pump. [Pump] tells it what it has set and what the main screen shows.
 * These three places always change together here, so a TBR that ended is not reported again later.
 */
@OptIn(ExperimentalTime::class)
internal class TbrRecord(
    private val pumpStateStore: PumpStateStore,
    private val pumpAddress: BluetoothAddress,
    private val now: () -> Instant = { Clock.System.now() },
    private val onEvent: (event: Pump.Event) -> Unit
) {

    private val _currentTbrFlow = MutableStateFlow<Tbr?>(null)
    val currentTbrFlow: StateFlow<Tbr?> = _currentTbrFlow.asStateFlow()

    /** The TBR that runs as far as we know, or null. */
    val storedTbr: Tbr?
        get() = (pumpStateStore.getCurrentTbrState(pumpAddress) as? CurrentTbrState.TbrStarted)?.tbr

    /** The main screen shows the stored TBR (or none, and none is stored). Only the flow needs its value. */
    fun confirmStored() {
        _currentTbrFlow.value = storedTbr
    }

    /** [tbr] runs now. It replaces a TBR that is still stored, so that one is reported as ended first. */
    fun started(tbr: Tbr) {
        ended()

        pumpStateStore.setCurrentTbrState(pumpAddress, CurrentTbrState.TbrStarted(tbr))
        onEvent(Pump.Event.TbrStarted(tbr))
        _currentTbrFlow.value = tbr
    }

    /** No TBR runs now. A stored one is reported as ended. */
    fun ended() {
        storedTbr?.let { tbr ->
            // The TBR may have reached its planned end a while ago. It ended then, and not now.
            val currentTime = now()
            val plannedEnd = tbr.timestamp + tbr.durationInMinutes.minutes
            val endedTbr: Tbr
            val endTimestamp: Instant
            if (currentTime > plannedEnd) {
                endedTbr = tbr
                endTimestamp = plannedEnd
            } else {
                endedTbr = tbr.copy(durationInMinutes = (currentTime - tbr.timestamp).inWholeMinutes.toInt().coerceAtLeast(0))
                endTimestamp = currentTime
            }

            logger(LogLevel.DEBUG) { "Previously started TBR ended; TBR: $endedTbr" }
            // The event first: if the app stops in between, the end is reported twice, which does no
            // harm. The other way round it would be lost, and the caller would count the TBR to its end.
            onEvent(Pump.Event.TbrEnded(endedTbr, endTimestamp))
            pumpStateStore.setCurrentTbrState(pumpAddress, CurrentTbrState.NoTbrOngoing)
        }
        _currentTbrFlow.value = null
    }

    /**
     * The check after setting a TBR found something else on the main screen (#5833). The insulin that
     * the caller counts must follow what the pump runs, so the record is changed to that.
     *
     * @param percentage TBR percentage on the screen, 100 if no TBR runs.
     * @param remainingDurationInMinutes Remaining TBR duration on the screen.
     */
    fun correctTo(percentage: Int, remainingDurationInMinutes: Int) {
        if (percentage == 100)
            ended()
        else
            started(Tbr(timestamp = now(), percentage = percentage, durationInMinutes = remainingDurationInMinutes.coerceAtLeast(1), Tbr.Type.NORMAL))
    }
}
