package info.nightscout.comboctl.main

import info.nightscout.comboctl.base.BluetoothAddress
import info.nightscout.comboctl.base.Cipher
import info.nightscout.comboctl.base.CurrentTbrState
import info.nightscout.comboctl.base.InvariantPumpData
import info.nightscout.comboctl.base.Tbr
import info.nightscout.comboctl.base.byteArrayListOfInts
import info.nightscout.comboctl.base.testUtils.TestPumpStateStore
import info.nightscout.comboctl.parser.BatteryState
import info.nightscout.comboctl.parser.ReservoirState
import kotlinx.datetime.UtcOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The store, the events and the flow must always tell the same about the running TBR (#5833, #5813). */
@OptIn(ExperimentalTime::class)
class TbrRecordTest {

    private val start = Instant.fromEpochSeconds(1_764_590_400)
    private var now = start
    private val address = BluetoothAddress(byteArrayListOfInts(1, 2, 3, 4, 5, 6))
    private val events = mutableListOf<Pump.Event>()
    private val store = TestPumpStateStore().apply {
        val cipher = Cipher(ByteArray(16))
        createPumpState(
            address,
            InvariantPumpData(keyResponseAddress = 0x10, clientPumpCipher = cipher, pumpClientCipher = cipher, pumpID = "testPump"),
            UtcOffset.ZERO,
            CurrentTbrState.NoTbrOngoing
        )
    }
    private val record = TbrRecord(store, address, { now }) { events += it }

    private fun tbr(percentage: Int, minutes: Int, type: Tbr.Type = Tbr.Type.NORMAL) = Tbr(now, percentage, minutes, type)

    @Test
    fun aStartedTbrIsInAllThreePlaces() {
        val tbr = tbr(150, 30)

        record.started(tbr)

        assertEquals(listOf<Pump.Event>(Pump.Event.TbrStarted(tbr)), events)
        assertEquals(CurrentTbrState.TbrStarted(tbr), store.getCurrentTbrState(address))
        assertEquals(tbr, record.currentTbrFlow.value)
    }

    /** The end was not stored, so the next TBR, or the next connection, reported the end of the old one again. */
    @Test
    fun anEndIsReportedOnce() {
        val tbr = tbr(150, 30)
        record.started(tbr)
        now = start + 10.minutes
        events.clear()

        record.ended()
        record.ended()

        assertEquals(listOf<Pump.Event>(Pump.Event.TbrEnded(tbr.copy(durationInMinutes = 10), now)), events)
        assertEquals(CurrentTbrState.NoTbrOngoing, store.getCurrentTbrState(address))
        assertNull(record.currentTbrFlow.value)
    }

    @Test
    fun aTbrThatRanOutEndedAtItsPlannedEnd() {
        val tbr = tbr(150, 30)
        record.started(tbr)
        now = start + 45.minutes
        events.clear()

        record.ended()

        assertEquals(listOf<Pump.Event>(Pump.Event.TbrEnded(tbr, start + 30.minutes)), events)
    }

    @Test
    fun aNewTbrEndsTheOldOneFirst() {
        record.started(tbr(150, 30))
        now = start + 5.minutes
        events.clear()
        val second = tbr(0, 60)

        record.started(second)

        assertEquals(2, events.size)
        assertEquals(now, (events[0] as Pump.Event.TbrEnded).timestampWhenTbrEnded)
        assertEquals(Pump.Event.TbrStarted(second), events[1])
    }

    /** #5833: 200 % was reported as started, and the main screen then shows that no TBR runs. */
    @Test
    fun aTbrThatThePumpDidNotTakeEndsAtOnce() {
        record.started(tbr(200, 30))
        events.clear()

        record.correctTo(percentage = 100, remainingDurationInMinutes = 0)

        assertEquals(now, (events.single() as Pump.Event.TbrEnded).timestampWhenTbrEnded)
        assertNull(record.storedTbr)
    }

    /** #5833: the cancel was reported, and the main screen still shows the old TBR. */
    @Test
    fun aTbrThatStillRunsAfterACancelIsRecordedAgain() {
        record.started(tbr(200, 30))
        now = start + 10.minutes
        record.ended()
        events.clear()

        record.correctTo(percentage = 200, remainingDurationInMinutes = 20)

        val running = tbr(200, 20)
        assertEquals(listOf<Pump.Event>(Pump.Event.TbrStarted(running)), events)
        assertEquals(running, record.storedTbr)
        assertEquals(running, record.currentTbrFlow.value)
    }

    /** #5813: the next setTbr() in the same connection decides by these fields. */
    @Test
    fun theStatusTakesOverTheTbrOnTheScreen() {
        val status = Pump.Status(
            availableUnitsInReservoir = 100, activeBasalProfileNumber = 1, currentBasalRateFactor = 800, tbrOngoing = false,
            remainingTbrDurationInMinutes = 0, tbrPercentage = 100, reservoirState = ReservoirState.FULL, batteryState = BatteryState.FULL_BATTERY
        )

        val withTbr = status.withTbr(percentage = 150, remainingDurationInMinutes = 30)

        assertEquals(status.copy(tbrOngoing = true, remainingTbrDurationInMinutes = 30, tbrPercentage = 150), withTbr)
        assertEquals(status, withTbr.withTbr(percentage = 100, remainingDurationInMinutes = 0))
    }
}
