package app.aaps.pump.omnipod.dash

import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandConfirmed
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.BolusRecord
import app.aaps.pump.omnipod.common.history.data.HistoryRecord
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.queue.command.CommandDeliverBasalCorrection
import app.aaps.pump.omnipod.dash.driver.OmnipodDashManager
import app.aaps.pump.omnipod.dash.history.DashHistory
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Single
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * A Stop that comes while the pod gives a basal correction (from the watch, another phone or the overview) is for the
 * correction. It must not stop the next bolus. Before the fix, the next bolus was not sent and was reported as a
 * success.
 */
class OmnipodDashBasalCorrectionStopTest : TestBaseWithProfile() {

    private val state = mock<OmnipodDashPodStateManager>()
    private val manager = mock<OmnipodDashManager>()
    private val history = mock<DashHistory>()
    private val queue = mock<CommandQueue>()
    private val sync = mock<PumpSync>()
    private lateinit var plugin: OmnipodDashPumpPlugin
    private var active: OmnipodDashPodStateManager.ActiveCommand? = null
    private val records = mutableMapOf<Long, HistoryRecord>()
    private var nextNumber: Short = 0

    private fun podAnswer(): Observable<PodEvent> = Observable.empty()

    @BeforeEach
    fun setup() = runBlocking<Unit> {
        plugin = OmnipodDashPumpPlugin(
            aapsLogger, rh, preferences, queue, manager, state, history, sync, rxBus,
            aapsSchedulers, mock(), notificationManager, pumpEnactResultProvider, mock<BolusProgressData>(), mock(), mock(), mock()
        )
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 1.0)))
        whenever(sync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, profile, "12345"))
        // Shown while the end of a bolus is read
        whenever(rh.gs(R.string.checking_delivery_status)).thenReturn("checking")
        whenever(state.isPodRunning).thenReturn(true)
        whenever(state.isActivationCompleted).thenReturn(true)
        whenever(state.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(state.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(state.pulsesRemaining).thenReturn(null)
        // A mock would give 0 for both numbers, and they would clash before every command.
        whenever(state.sequenceNumberOfLastProgrammingCommand).thenReturn(null)
        whenever(state.messageSequenceNumber).thenAnswer { nextNumber }
        whenever(manager.getStatus(any())).thenAnswer {
            Observable.defer<PodEvent> {
                nextNumber = (nextNumber + 2).toShort()
                Observable.empty()
            }
        }
        whenever(state.activeCommand).thenAnswer { active }
        whenever(state.observeNoActiveCommand()).thenReturn(Completable.defer {
            if (active == null) Completable.complete() else Completable.error(IllegalStateException("Unconfirmed"))
        })
        whenever(state.createActiveCommand(any(), anyOrNull(), anyOrNull(), anyOrNull())).thenAnswer {
            val id = it.getArgument<Long>(0)
            val requestedBolus = it.getArgument<Double?>(3)
            Single.fromCallable {
                OmnipodDashPodStateManager.ActiveCommand(
                    1, 0, historyId = id, sendError = null, basalProgram = null, tempBasal = null, requestedBolus = requestedBolus
                ).also { command -> active = command }
            }
        }
        whenever(state.updateActiveCommand()).thenReturn(Maybe.defer {
            val command = active
            if (command == null) Maybe.empty() else {
                active = null
                Maybe.just(CommandConfirmed(command, true))
            }
        })
        whenever(history.updateFromState(any())).thenReturn(Completable.complete())
        whenever(history.createRecord(any(), any(), any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()))
            .thenAnswer {
                val commandType = it.getArgument<OmnipodCommandType>(0)
                val bolusRecord = it.getArgument<BolusRecord?>(4)
                Single.fromCallable {
                    val id = records.size.toLong() + 1
                    val now = System.currentTimeMillis()
                    records[id] = HistoryRecord(id, now, now, commandType, InitialResult.SENT, bolusRecord, null, null, null)
                    id
                }
            }
        whenever(history.getById(any())).thenAnswer { records.getValue(it.getArgument(0)) }
    }

    @Test
    fun `a stop during a basal correction does not stop the next bolus`() = runBlocking<Unit> {
        whenever(state.needsBasalCorrection()).thenReturn(true)
        var lastBolus: OmnipodDashPodStateManager.LastBolus? = null
        whenever(state.lastBolus).thenAnswer { lastBolus }
        var bolusCommands = 0
        whenever(manager.bolus(any(), any(), any())).thenAnswer {
            val units = it.getArgument<Double>(0)
            podAnswer().doOnSubscribe {
                bolusCommands++
                // The first one is the basal correction
                if (bolusCommands == 1) plugin.stopBolusDelivering()
                // Given in full by the next status read. Its record is the last one made.
                lastBolus = OmnipodDashPodStateManager.LastBolus(0, units, 0.0, true, records.size.toLong(), BolusType.DEFAULT)
            }
        }
        whenever(manager.stopBolus(any())).thenAnswer { podAnswer() }
        plugin.executeCustomCommand(CommandDeliverBasalCorrection())

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.05 })

        assertThat(bolusCommands).isEqualTo(2)
        assertWithMessage(result.comment).that(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        assertThat(result.bolusDelivered).isWithin(0.00001).of(0.05)
    }
}
