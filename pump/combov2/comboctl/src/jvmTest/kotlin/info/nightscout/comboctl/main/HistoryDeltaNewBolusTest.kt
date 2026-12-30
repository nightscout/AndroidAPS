package info.nightscout.comboctl.main

import info.nightscout.comboctl.base.ApplicationLayer.CMDHistoryEvent
import info.nightscout.comboctl.base.ApplicationLayer.CMDHistoryEventDetail
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

// containsNewBolus() decides whether a bolus is given or refused (#5359).
class HistoryDeltaNewBolusTest {

    private fun event(detail: CMDHistoryEventDetail, counter: Long = 1) =
        CMDHistoryEvent(LocalDateTime(2026, 10, 22, 18, 1, 38), counter, detail)

    @Test
    fun emptyDeltaHasNoNewBolus() {
        assertFalse(emptyList<CMDHistoryEvent>().containsNewBolus())
    }

    @Test
    fun infusedStandardBolusIsNew() {
        val delta = listOf(
            event(CMDHistoryEventDetail.StandardBolusRequested(bolusAmount = 90, manual = false), 1),
            event(CMDHistoryEventDetail.StandardBolusInfused(bolusAmount = 90, manual = false), 2)
        )
        assertTrue(delta.containsNewBolus())
    }

    // An earlier read can take the "requested" entry while the bolus runs, so a delta can have
    // the "infused" entry alone. The read before a bolus is there for this case (#5377).
    @Test
    fun infusedStandardBolusAloneIsNew() {
        assertTrue(listOf(event(CMDHistoryEventDetail.StandardBolusInfused(bolusAmount = 90, manual = false))).containsNewBolus())
    }

    @Test
    fun requestedBolusWithoutInfusedIsStillRunningAndCounts() {
        assertTrue(listOf(event(CMDHistoryEventDetail.StandardBolusRequested(bolusAmount = 150, manual = false))).containsNewBolus())
        assertTrue(listOf(event(CMDHistoryEventDetail.QuickBolusRequested(bolusAmount = 20))).containsNewBolus())
    }

    @Test
    fun quickBolusFromThePumpButtonsIsNew() {
        assertTrue(listOf(event(CMDHistoryEventDetail.QuickBolusInfused(bolusAmount = 20))).containsNewBolus())
    }

    @Test
    fun startOfExtendedOrMultiwaveBolusIsNew() {
        assertTrue(listOf(event(CMDHistoryEventDetail.ExtendedBolusStarted(totalBolusAmount = 20, totalDurationMinutes = 30, manual = true))).containsNewBolus())
        assertTrue(
            listOf(
                event(CMDHistoryEventDetail.MultiwaveBolusStarted(totalBolusAmount = 30, immediateBolusAmount = 10, totalDurationMinutes = 30, manual = true))
            ).containsNewBolus()
        )
    }

    @Test
    fun endOfExtendedOrMultiwaveBolusIsNotNew() {
        val delta = listOf(
            event(CMDHistoryEventDetail.ExtendedBolusEnded(totalBolusAmount = 20, totalDurationMinutes = 30, manual = true), 1),
            event(CMDHistoryEventDetail.MultiwaveBolusEnded(totalBolusAmount = 30, immediateBolusAmount = 10, totalDurationMinutes = 30, manual = true), 2)
        )
        assertFalse(delta.containsNewBolus())
    }

    @Test
    fun dateTimeChangeIsNotABolus() {
        assertFalse(listOf(event(CMDHistoryEventDetail.NewDateTimeSet(LocalDateTime(2026, 10, 22, 18, 0, 0)))).containsNewBolus())
    }

    private val seenAt = Instant.parse("2026-12-29T22:30:00Z")

    /** It waited in the queue while the history was read, or the connection was made again (#5359, #5377). */
    @Test
    fun aBolusAskedForBeforeTheUnknownOneWasFoundIsRefused() {
        assertTrue(canBeDecidedWithoutNewBolus(newBolusSeenAt = seenAt, requestedAt = seenAt - 20.seconds))
        assertTrue(canBeDecidedWithoutNewBolus(newBolusSeenAt = seenAt, requestedAt = seenAt - 1.hours))
    }

    /** The bolus calculator was open all the time, and it shows the IOB from before. */
    @Test
    fun aBolusAskedForShortlyAfterIsRefused() {
        assertTrue(canBeDecidedWithoutNewBolus(newBolusSeenAt = seenAt, requestedAt = seenAt))
        assertTrue(canBeDecidedWithoutNewBolus(newBolusSeenAt = seenAt, requestedAt = seenAt + 5.minutes - 1.seconds))
    }

    /** The report: the unknown bolus was recorded at 10:15, and the next bolus was refused at 10:26 (#5632). */
    @Test
    fun aBolusAskedForWellAfterIsGiven() {
        assertFalse(canBeDecidedWithoutNewBolus(newBolusSeenAt = seenAt, requestedAt = seenAt + 5.minutes))
        assertFalse(canBeDecidedWithoutNewBolus(newBolusSeenAt = seenAt, requestedAt = seenAt + 11.minutes))
    }

    @Test
    fun noUnknownBolusRefusesNothing() {
        assertFalse(canBeDecidedWithoutNewBolus(newBolusSeenAt = null, requestedAt = seenAt))
    }
}
