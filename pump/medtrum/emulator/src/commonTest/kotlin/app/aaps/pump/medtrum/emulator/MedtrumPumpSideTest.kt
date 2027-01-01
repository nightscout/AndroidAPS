package app.aaps.pump.medtrum.emulator

import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatedTempBasal
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.encryption.Crypt
import app.aaps.pump.medtrum.extension.toByteArray
import app.aaps.pump.medtrum.extension.toInt
import app.aaps.pump.medtrum.extension.toLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The emulated patch against a real one: an MD0201 base with firmware 1.74.52, recorded on 2026-12-30. The expected bytes
 * are the recorded ones. The serial number, the times and the checksum are different here, so they are left out.
 */
class MedtrumPumpSideTest {

    private val phone = TestPhone()
    private val pump get() = phone.pump
    private val patch get() = pump.patch

    /** All of an answer but its checksum. */
    private fun ByteArray.body() = copyOfRange(0, size - 1)

    private fun ByteArray.part(from: Int, to: Int) = copyOfRange(from, to)

    @Test
    fun theLoginGivesTheModelAndTheFirmware() {
        phone.connect()

        assertContentEquals(byteArrayOf(14, 5, 0, 0, 0, 0, 2, 80, 1, 74, 52, 0, 0), phone.logIn()?.body())
    }

    @Test
    fun aWrongKeyIsRefused() {
        phone.connect()

        assertContentEquals(byteArrayOf(7, 5, 0, 0, 7, 0, 123), phone.send(5, 2, 1, 2, 3, 4, 0, 0, 0, 0))
        // No login: no other command works.
        assertNotEquals(0, phone.send(6)?.get(4))
    }

    @Test
    fun aNewlyAttachedBaseCountsItsSecondsFromZero() {
        phone.connect()
        phone.logIn()

        val answer = assertNotNull(phone.send(11))

        assertContentEquals(byteArrayOf(13, 11, 1, 0, 0, 0), answer.part(0, 6))
        assertTrue(answer.part(6, 10).toLong() < 60)
    }

    @Test
    fun theStatusOfAFilledPatchHasFourFields() {
        phone.connect()
        phone.logIn()

        val answer = assertNotNull(phone.send(3))

        // State 2 (filled), then reservoir, battery, storage and age.
        assertContentEquals(byteArrayOf(23, 3, 1, 1, 0, 0, 2, -96, 5), answer.part(0, 9))
        assertEquals(patch.reservoir, answer.part(9, 11).toInt())
        assertContentEquals(patch.patchId.toByteArray(2), answer.part(16, 18))
    }

    @Test
    fun thePrimeEndsWithThePatchEjected() {
        phone.openSession()

        assertContentEquals(byteArrayOf(7, 16, 4, 0, 0, 0), phone.send(16)?.body())
        phone.waitUntil { patch.pumpState == MedtrumPumpState.EJECTED }
        pump.awaitPendingPackets()

        assertTrue(phone.notifications.any { it.contentEquals(byteArrayOf(3, 16, 16, 16, 0, 0, 0, 0, 0)) })
        assertTrue(phone.notifications.any { it.contentEquals(byteArrayOf(3, 16, 16, -125, 0, 0, 0, 0, 0)) })
        val ejected = phone.notifications.last()
        assertContentEquals(byteArrayOf(6, 48, 16, 0), ejected.part(0, 4))
        assertContentEquals(ByteArray(5), ejected.part(6, 11))
    }

    @Test
    fun anActivePatchReportsItselfBeforeItAnswersTheActivation() {
        phone.openSession()
        phone.send(16)
        phone.waitUntil { patch.pumpState == MedtrumPumpState.EJECTED }
        pump.awaitPendingPackets()
        phone.forgetNotifications()
        val answer = assertNotNull(phone.send(18, 0, 12, 0, 7, 0, 0, 30, 8, 2, 64, 6, -48, 1, 1, 1, 0, 0, 1))

        val start = patch.startTimeSeconds.toByteArray(4)
        assertContentEquals(byteArrayOf(32, 64, 16) + start + ByteArray(5), phone.notifications.single())
        assertContentEquals(
            byteArrayOf(26, 18, 5, 1, 0, 0) + patch.patchId.toByteArray(4) + start + byteArrayOf(1, 16, 0, 1, 0) + patch.patchId.toByteArray(2) + start,
            answer.body()
        )
        assertEquals(26.0, patch.hourlyMax / 20.0)
        assertEquals(80.0, patch.dailyMax / 20.0)
    }

    @Test
    fun theStatusOfAnActivePatchHasTheRecordedFields() {
        phone.activate()

        val answer = assertNotNull(phone.send(3))

        // State 32, the 9 fields, no bolus and no extended bolus yet, and the basal of the profile.
        assertContentEquals(byteArrayOf(47, 3, 6, 1, 0, 0, 32, -18, 13, -128, 0, 0, -128, 0, 0, 1, 1, 0), answer.part(0, 18))
        assertEquals(48, answer.size + 1)
    }

    @Test
    fun aTempBasalAndItsCancel() {
        phone.activate()
        phone.forgetNotifications()
        val activatedAt = patch.startTimeSeconds.toByteArray(4)

        val started = assertNotNull(phone.send(24, 6, 30, 0, 30, 0))
        val startedAt = checkNotNull(patch.basal).startSeconds.toByteArray(4)
        assertContentEquals(byteArrayOf(18, 24, 6, 0, 0, 0, 6, 30, 0, 2, 0) + patch.patchId.toByteArray(2) + startedAt, started.body())
        assertContentEquals(byteArrayOf(32, 0, 17, 2, 0) + patch.patchId.toByteArray(2) + ByteArray(5), phone.notifications.last())
        assertEquals(EmulatedTempBasal(absolute = 1.5, percent = null), pump.state().tempBasal)
        assertFalse(pump.state().suspended)

        // The profile basal that ended has the number that the temp basal has too.
        val record = assertNotNull(phone.send(99, 2, 0, *patch.patchId.toByteArray(2)))
        assertContentEquals(byteArrayOf(35, 99, 7, 1, 0, 0, -86, 28, 2, -1), record.part(0, 10))
        assertContentEquals(patch.patchId.toByteArray(2) + byteArrayOf(2, 0) + activatedAt + startedAt + byteArrayOf(1, 0, 16, 0, 0, 0, 30, 0), record.part(14, 34))

        val cancelled = assertNotNull(phone.send(25))
        assertContentEquals(byteArrayOf(18, 25, 8, 0, 0, 0, 1, 16, 0, 3, 0), cancelled.part(0, 11))
        val ended = assertNotNull(phone.send(99, 3, 0, *patch.patchId.toByteArray(2)))
        assertContentEquals(byteArrayOf(6, 0, 30, 0, 0, 0, 30, 0), ended.part(26, 34))
        assertNull(pump.state().tempBasal)
    }

    /** The driver takes the second of the start as the id of a temp basal. With one id for two, AAPS had only the first (2026-12-31). */
    @Test
    fun twoTempBasalsNeverStartInOneSecond() {
        phone.activate()

        val starts = List(4) {
            assertNotNull(phone.send(24, 6, 30, 0, 30, 0))
            assertNotNull(patch.basal).startSeconds.also { assertNotNull(phone.send(25)) }
        }

        assertEquals(starts.distinct(), starts)
    }

    @Test
    fun aTempBasalEndsAtItsEnd() {
        phone.activate()

        phone.send(24, 6, 30, 0, 0, 0)

        assertNull(pump.state().tempBasal)
        assertEquals(3, patch.sequence)
    }

    @Test
    fun aBolusIsReportedInStepsAndGetsARecord() {
        phone.activate()
        phone.forgetNotifications()

        val started = assertNotNull(phone.send(19, 1, 10, 0, 0))
        assertContentEquals(byteArrayOf(15, 19, 6, 0, 0, 0, 2, 0) + patch.patchId.toByteArray(2), started.part(0, 10))
        val startedAt = started.part(10, 14)
        phone.waitUntil { !pump.state().bolusRunning }
        pump.awaitPendingPackets()

        val first = phone.notifications.first()
        assertContentEquals(byteArrayOf(32, 34, 16, 0, 1, 0), first.part(0, 6))
        val end = phone.notifications.last()
        assertContentEquals(byteArrayOf(32, 34, 17, -128, 10, 0), end.part(0, 6))
        assertContentEquals(byteArrayOf(2, 0) + patch.patchId.toByteArray(2) + ByteArray(5), end.part(8, 17))
        val record = assertNotNull(phone.send(99, 2, 0, *patch.patchId.toByteArray(2)))
        assertContentEquals(byteArrayOf(47, 99, 7, 1, 0, 0, -86, 40, 1, -1), record.part(0, 10))
        assertContentEquals(byteArrayOf(2, 0, 1, 0, 0, 0) + startedAt + byteArrayOf(10, 0, 10, 0) + ByteArray(16), record.part(16, 46))
        assertEquals(listOf(0.5), pump.state().boluses)
    }

    @Test
    fun aStoppedBolusHasTheAmountItGave() {
        phone.activate()
        phone.send(19, 1, 60, 0, 0)
        phone.waitUntil { (patch.bolus?.given ?: 0) >= 5 }

        assertContentEquals(byteArrayOf(7, 20, 7, 0, 0, 0), phone.send(20, 1)?.body())
        pump.awaitPendingPackets()

        val given = patch.lastBolusGiven
        assertTrue(given in 5..59)
        assertContentEquals(byteArrayOf(32, 2, 17, -96) + given.toByteArray(2) + byteArrayOf(2, 0), phone.notifications.last().part(0, 8))
        val record = assertNotNull(phone.send(99, 2, 0, *patch.patchId.toByteArray(2)))
        assertContentEquals(byteArrayOf(1, 32, 0, 0), record.part(18, 22))
        assertContentEquals(byteArrayOf(60, 0) + given.toByteArray(2), record.part(26, 30))
    }

    /** The report of the step once came after the report of the stop, which said less than the phone knew already. */
    @Test
    fun aStopDuringTheReportOfAStepIsReportedAfterIt() {
        phone.activate()
        val queue = assertNotNull(pump.emulator.notificationSink)
        val stopped = CompletableDeferred<Unit>()
        val stepReported = CompletableDeferred<Unit>()
        var asked = false
        pump.emulator.notificationSink = { report ->
            if (!asked) {
                asked = true
                CoroutineScope(aapsIoDispatcher).launch {
                    phone.send(20, 1)
                    stopped.complete(Unit)
                }
                // Time enough for the whole stop, if nothing holds it back
                runBlocking { delay(200) }
            }
            queue(report)
            stepReported.complete(Unit)
        }

        phone.send(19, 1, 60, 0, 0)
        phone.waitUntil { stopped.isCompleted && stepReported.isCompleted }
        pump.awaitPendingPackets()

        val end = byteArrayOf(32, 2, 17, -96) + patch.lastBolusGiven.toByteArray(2) + byteArrayOf(2, 0)
        assertContentEquals(end, phone.notifications.last().part(0, 8))
    }

    @Test
    fun aRecordThatDoesNotExistIsRefused() {
        phone.activate()

        assertContentEquals(byteArrayOf(7, 99, 6, 0, 18, 0), phone.send(99, 9, 0, *patch.patchId.toByteArray(2))?.body())
    }

    @Test
    fun aProfileIsRefusedBeforeTheActivationAndGivenAfterIt() {
        phone.openSession()
        assertContentEquals(byteArrayOf(7, 21, 4, 0, 8, 0), phone.send(21, 1, 1, 0, 0, 2)?.body())

        phone.activate()
        phone.send(21, 1, 1, 0, 64, 1)

        assertEquals(List(24) { 1.0 }, pump.state().basal)
        assertEquals(20, patch.basal?.rate)
    }

    @Test
    fun aLostCommandDoesNothingAndALostAnswerDoes() {
        phone.activate()
        pump.loseCommand(EmulatedCommand.TEMP_BASAL_START)
        pump.loseAnswer(EmulatedCommand.TEMP_BASAL_START)

        assertNull(phone.send(24, 6, 30, 0, 30, 0))
        assertNull(pump.state().tempBasal)
        assertNull(phone.send(24, 6, 30, 0, 30, 0))
        assertEquals(1.5, pump.state().tempBasal?.absolute)
        assertNotNull(phone.send(25))
        assertFalse(pump.loseCommand(EmulatedCommand.EXTENDED_BOLUS_START))
    }

    @Test
    fun aFaultStopsThePatchForGood() {
        phone.activate()
        phone.forgetNotifications()

        pump.emulator.faultPatch()
        pump.awaitPendingPackets()

        val notification = phone.notifications.single()
        assertEquals(99, notification[0])
        assertTrue(pump.state().suspended)
        val status = assertNotNull(phone.send(3))
        assertContentEquals(byteArrayOf(33, 3, 6, 1, 0, 0, 99, -32, 15), status.part(0, 9))
        assertContentEquals(byteArrayOf(0, 2, 0, 0), status.part(22, 26))
    }

    /** Recorded on 2026-12-31: one message holds the end of the bolus and the fault. */
    @Test
    fun aFaultDuringABolusGivesBothInOneMessage() {
        phone.activate()
        // A bolus of 8.5 U
        phone.send(19, 1, -86, 0, 0)
        phone.waitUntil { (patch.bolus?.given ?: 0) >= 4 }
        phone.forgetNotifications()

        pump.emulator.faultPatch()
        pump.awaitPendingPackets()

        val notification = phone.notifications.last()
        assertContentEquals(byteArrayOf(99, 34, 3, -118), notification.part(0, 4))
        assertContentEquals(byteArrayOf(0, 2, 0, 0), notification.part(12, 16))
        assertEquals(16, notification.size)
        val bolus = patch.records.single { it.type == 1 }
        assertContentEquals(byteArrayOf(1, 10, 0, 0), bolus.data.part(0, 4))
    }

    /** Recorded on 2026-12-31: AAPS had removed the patch, and its new token was refused. */
    @Test
    fun aFaultedPatchTakesOnlyTheTokenItKnows() {
        phone.activate()
        pump.emulator.faultPatch()
        pump.awaitPendingPackets()
        val known = patch.sessionToken
        val key = Crypt().keyGen(patch.serial).toByteArray(4)
        fun logIn(token: Long) = phone.send(5, 2, *(token.toByteArray(4) + key))
        phone.connect()
        phone.forgetNotifications()

        assertContentEquals(byteArrayOf(7, 5, 0, 0, 7, 0, 123), logIn(known + 1))
        assertContentEquals(byteArrayOf(99, 0, 82, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 16), phone.notifications.single())

        phone.connect()
        assertEquals(0, logIn(known)?.get(4))
    }

    @Test
    fun aMaximumStopsThePatchUntilItIsResumed() {
        phone.activate()

        pump.emulator.reachMaximum(daily = false)
        assertTrue(pump.state().suspended)
        assertEquals(MedtrumPumpState.HOURLY_MAX_SUSPENDED, patch.pumpState)

        phone.send(115, 4, 0)
        phone.send(29)
        assertFalse(pump.state().suspended)
        assertEquals(MedtrumPumpState.ACTIVE, patch.pumpState)
    }

    @Test
    fun aWarningIsAFlagAndThePatchGoesOn() {
        phone.activate()
        phone.forgetNotifications()

        assertTrue(pump.raise(EmulatedAlarm.LOW_RESERVOIR))
        pump.awaitPendingPackets()

        assertContentEquals(byteArrayOf(32, 0, 18, 4, 0, 0, 0, 0, 0, 0, 0, 0), phone.notifications.single())
        assertFalse(pump.state().suspended)
        assertFalse(pump.raise(EmulatedAlarm.STOPPED_TOO_LONG))
    }

    /** As recorded: the end of the bolus has the warning with it. Then each bolus is refused, and a temp basal is not. */
    @Test
    fun aLowBatteryEndsTheBolusAndRefusesTheNext() {
        phone.activate()
        assertTrue(pump.stopNextBolusAt(0.45))
        phone.send(19, 1, 11, 0, 0)
        phone.waitUntil { patch.bolus == null }
        pump.awaitPendingPackets()

        val end = phone.notifications.last { it.part(1, 3).contentEquals(byteArrayOf(34, 3)) }
        assertContentEquals(byteArrayOf(-112, 9, 0), end.part(3, 6))
        assertContentEquals(byteArrayOf(2, 0) + patch.patchId.toByteArray(2) + byteArrayOf(2, 0, 0, 0), end.part(8, 16))
        val record = assertNotNull(phone.send(99, 2, 0, *patch.patchId.toByteArray(2)))
        assertContentEquals(byteArrayOf(1, 16, 0, 0), record.part(18, 22))
        assertContentEquals(byteArrayOf(11, 0, 9, 0), record.part(26, 30))

        assertEquals(8, phone.send(19, 1, 10, 0, 0)?.part(4, 6)?.toInt())
        assertEquals(0, phone.send(24, 6, 20, 0, 30, 0)?.part(4, 6)?.toInt())
        assertFalse(pump.state().suspended)
    }

    @Test
    fun anotherPatchOnTheSameBase() {
        phone.activate()
        val serial = patch.serial
        val patchId = patch.patchId

        assertTrue(pump.replaceWithNewPump())

        assertFalse(pump.linkIsUp)
        assertEquals(serial, patch.serial)
        assertNotEquals(patchId, patch.patchId)
        assertEquals(MedtrumPumpState.FILLED, patch.pumpState)
        assertEquals(0, patch.sequence)
    }

    @Test
    fun aSavedPatchGoesOnWithItsBolus() {
        phone.activate()
        phone.send(19, 1, 40, 0, 0)
        phone.waitUntil { (patch.bolus?.given ?: 0) >= 3 }

        val restored = MedtrumPumpEmulator.restore(pump.saveState())
        restored.speed = EmulatorSpeed.FAST

        phone.waitUntil { !restored.snapshot(linkUp = false).bolusRunning }
        assertEquals(listOf(2.0), restored.snapshot(linkUp = false).boluses)
        assertEquals(patch.serial, restored.state.serial)
    }

    @Test
    fun atMidnightTheRunningTempBasalGetsANewRecord() {
        phone.activate()
        phone.send(24, 6, 30, 0, 120, 0)
        val running = checkNotNull(patch.basal)

        // The base counted up to one minute before midnight, and now it is one minute after it.
        val now = MedtrumPumpEmulator.nowMs()
        val minuteOfDay = ((now + patch.clockOffsetMs) / 60_000).mod(1440L).toInt()
        patch.zoneMinutes = (1 - minuteOfDay).let { if (it < -720) it + 1440 else it }
        patch.settledAtMs = now - 120_000

        val after = checkNotNull(pump.state().tempBasal)
        assertEquals(1.5, after.absolute)
        assertEquals(running.sequence + 1, patch.basal?.sequence)
        assertEquals(running.endsAtMs, patch.basal?.endsAtMs)
        assertEquals(0, (checkNotNull(patch.basal).startSeconds + patch.zoneMinutes * 60).mod(86_400L).toInt())
    }

    @Test
    fun nothingComesOutOfRange() {
        pump.setOutOfRange(true)

        assertNull(pump.linkUp(send = { _, _ -> true }, drop = {}))
        assertFalse(pump.linkIsUp)
    }
}
