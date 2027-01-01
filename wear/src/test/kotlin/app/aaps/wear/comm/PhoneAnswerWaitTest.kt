package app.aaps.wear.comm

import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.rx.weardata.EventData.ActionTempTargetPreCheck.TempTargetCommand
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The watch must tell the wearer when the phone is slow or does not answer, and it must know a late answer.
 * These tests use virtual time, so a count of the calls shows a step that comes too early, too late or two times.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class PhoneAnswerWaitTest {

    private var slow = 0
    private var timeouts = 0

    private fun sut(scope: CoroutineScope) = PhoneAnswerWait(scope, SLOW, TIMEOUT, WORK_LIMIT, onSlow = { slow++ }, onTimeout = { timeouts++ })

    @Test
    fun `a fast answer shows nothing and is the answer the watch waited for`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        advanceTimeBy(SLOW - 1.milliseconds)
        assertThat(sut.answered()).isTrue()
        advanceTimeBy(TIMEOUT * 10)

        assertThat(slow).isEqualTo(0)
        assertThat(timeouts).isEqualTo(0)
    }

    @Test
    fun `a slow answer shows the spinner one time and is still the answer`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        advanceTimeBy(SLOW + 1.milliseconds)
        assertThat(slow).isEqualTo(1)

        advanceTimeBy(TIMEOUT - SLOW - 2.milliseconds)
        assertThat(timeouts).isEqualTo(0)
        assertThat(sut.answered()).isTrue()

        advanceTimeBy(TIMEOUT * 10)
        assertThat(slow).isEqualTo(1)
        assertThat(timeouts).isEqualTo(0)
    }

    @Test
    fun `no answer in the time limit runs the timeout one time`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        advanceTimeBy(TIMEOUT - 1.milliseconds)
        assertThat(timeouts).isEqualTo(0)

        advanceTimeBy(2.milliseconds)
        assertThat(timeouts).isEqualTo(1)

        advanceTimeBy(TIMEOUT * 10)
        assertThat(slow).isEqualTo(1)
        assertThat(timeouts).isEqualTo(1)
    }

    @Test
    fun `an answer after the time limit is late`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        advanceTimeBy(TIMEOUT + 1.milliseconds)

        assertThat(sut.answered()).isFalse()
    }

    @Test
    fun `only the first answer to a request counts`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        assertThat(sut.answered()).isTrue()
        assertThat(sut.answered()).isFalse()
    }

    @Test
    fun `an answer that nobody asked for is not expected`() = runTest {
        assertThat(sut(backgroundScope).answered()).isFalse()
    }

    @Test
    fun `a new request after a timeout waits for one answer again`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        advanceTimeBy(TIMEOUT + 1.milliseconds)
        sut.start()

        // The answers to the two requests come together: the watch takes one and drops the other
        assertThat(sut.answered()).isTrue()
        assertThat(sut.answered()).isFalse()
        assertThat(timeouts).isEqualTo(1)
    }

    @Test
    fun `a new request starts the time limit again`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        advanceTimeBy(TIMEOUT - 1.milliseconds)
        sut.start()
        advanceTimeBy(TIMEOUT - 1.milliseconds)
        assertThat(timeouts).isEqualTo(0)

        advanceTimeBy(2.milliseconds)
        assertThat(timeouts).isEqualTo(1)
    }

    @Test
    fun `a phone that works on the request gets its own longer limit and no error of the watch`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        assertThat(sut.phoneWorks()).isTrue()
        advanceTimeBy(WORK_LIMIT - 1.milliseconds)

        assertThat(slow).isEqualTo(0)
        assertThat(timeouts).isEqualTo(0)
        assertThat(sut.answered()).isTrue()
    }

    @Test
    fun `an answer after the limit of a phone that works is late`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        sut.phoneWorks()
        advanceTimeBy(WORK_LIMIT + 1.milliseconds)

        assertThat(timeouts).isEqualTo(0)
        assertThat(sut.answered()).isFalse()
    }

    @Test
    fun `a late message that the phone works does nothing`() = runTest {
        val sut = sut(backgroundScope)

        // No request waits: the message is late, or it is for a tap on the check mark
        assertThat(sut.phoneWorks()).isFalse()
        advanceTimeBy(WORK_LIMIT * 10)
        assertThat(sut.answered()).isFalse()

        // After a timeout too
        sut.start()
        advanceTimeBy(TIMEOUT + 1.milliseconds)
        assertThat(sut.phoneWorks()).isFalse()
        assertThat(sut.answered()).isFalse()
    }

    @Test
    fun `each request that the phone answers with a confirmation needs an answer`() {
        val requests = listOf(
            EventData.ActionBolusPreCheck(insulin = 1.0, carbs = 10),
            EventData.ActionECarbsPreCheck(carbs = 20, carbsTimeShift = 0, duration = 2),
            EventData.ActionFillPreCheck(insulin = 0.3),
            EventData.ActionFillPresetPreCheck(button = 1),
            EventData.ActionProfileSwitchSendInitialData(timeStamp = 1L),
            EventData.ActionProfileSwitchSendInitialData(timeStamp = 1L, use = EventData.ActionProfileSwitchSendInitialData.Use.OPEN_FROM_MENU),
            EventData.ActionProfileSwitchPreCheck(timeShift = 0, percentage = 100, duration = 0),
            EventData.ActionWizardPreCheck(carbs = 30, percentage = 100),
            EventData.ActionQuickWizardPreCheck(guid = "guid"),
            EventData.ActionUserActionPreCheck(id = "id", title = "title"),
            EventData.ActionScenePreCheck(id = "id", title = "title"),
            EventData.ActionSceneStopPreCheck(),
            EventData.ActionSceneChangePreCheck(profilePercentage = 90),
            EventData.ActionTempTargetPreCheck(TempTargetCommand.CANCEL),
            EventData.RunningModeSelected(timeStamp = 1L, index = 0)
        )

        requests.forEach { assertThat(it.needsAnswerOfPhone()).isTrue() }
    }

    @Test
    fun `a confirmed action and a data request need no answer`() {
        val others = listOf(
            // The watch has its own spinner for a confirmed action
            EventData.ActionBolusConfirmed(bolusId = 1L),
            EventData.ActionECarbsConfirmed(bolusId = 1L),
            EventData.ActionResendData(from = "test"),
            EventData.ActionPong(timeStamp = 1L, apiLevel = 34),
            EventData.TempTargetPresetRequest(timeStamp = 1L),
            // The profile picker that is open asks by itself: no spinner and no error for the wearer
            EventData.ActionProfileSwitchSendInitialData(timeStamp = 1L, use = EventData.ActionProfileSwitchSendInitialData.Use.REFRESH),
            EventData.SceneStateRequest(timeStamp = 1L),
            EventData.CancelBolus(timeStamp = 1L)
        )

        others.forEach { assertThat(it.needsAnswerOfPhone()).isFalse() }
    }

    @Test
    fun `a confirmation in time is shown and a second one for the same request is dropped`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        assertThat(sut.mayShow(CONFIRM)).isTrue()
        // Two screens with a check mark for one request could give two doses
        assertThat(sut.mayShow(CONFIRM)).isFalse()
    }

    @Test
    fun `a confirmation after the time limit is dropped`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        advanceTimeBy(TIMEOUT + 1.milliseconds)

        assertThat(timeouts).isEqualTo(1)
        assertThat(sut.mayShow(CONFIRM)).isFalse()
    }

    @Test
    fun `a confirmation that nobody asked for is dropped`() = runTest {
        assertThat(sut(backgroundScope).mayShow(CONFIRM)).isFalse()
    }

    @Test
    fun `an error is shown also when it is late and it ends the wait`() = runTest {
        val sut = sut(backgroundScope)

        // Late: no request waits
        assertThat(sut.mayShow(ERROR)).isTrue()

        // In time: the error is the answer, so a confirmation after it is late
        sut.start()
        assertThat(sut.mayShow(ERROR)).isTrue()
        assertThat(sut.mayShow(CONFIRM)).isFalse()
        advanceTimeBy(TIMEOUT * 10)
        assertThat(timeouts).isEqualTo(0)
    }

    @Test
    fun `a page that only shows data is shown and does not end the wait`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        assertThat(sut.mayShow(INFO)).isTrue()
        // The confirmation of the request still counts
        assertThat(sut.mayShow(CONFIRM)).isTrue()

        // And without a wait the page is shown too
        assertThat(sut.mayShow(INFO)).isTrue()
    }

    @Test
    fun `with two requests the confirmation of the older one is dropped and the newer one is shown`() = runTest {
        val sut = sut(backgroundScope)

        // The wearer sent the request again while the first one still waited: slow connection
        sut.start()
        sut.start()

        // The phone answers in the order of the requests
        assertThat(sut.mayShow(CONFIRM)).isFalse()
        assertThat(sut.mayShow(CONFIRM)).isTrue()
        assertThat(sut.mayShow(CONFIRM)).isFalse()
    }

    @Test
    fun `with three requests only the last confirmation is shown`() = runTest {
        val sut = sut(backgroundScope)

        repeat(3) { sut.start() }

        assertThat(sut.mayShow(CONFIRM)).isFalse()
        assertThat(sut.mayShow(CONFIRM)).isFalse()
        assertThat(sut.mayShow(CONFIRM)).isTrue()
    }

    @Test
    fun `an error for the older request is shown and the newer request still waits`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        sut.start()

        assertThat(sut.mayShow(ERROR)).isTrue()
        assertThat(sut.mayShow(CONFIRM)).isTrue()
    }

    @Test
    fun `the time limit counts from the newest request and ends the wait of all requests`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        advanceTimeBy(TIMEOUT / 2)
        sut.start()
        advanceTimeBy(TIMEOUT - 1.milliseconds)
        assertThat(timeouts).isEqualTo(0)

        advanceTimeBy(2.milliseconds)
        assertThat(timeouts).isEqualTo(1)
        assertThat(sut.mayShow(CONFIRM)).isFalse()
        assertThat(sut.mayShow(CONFIRM)).isFalse()
    }

    @Test
    fun `a request that did not leave the watch is taken out and the other request still counts`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        sut.start()
        // The send of one of them failed, so the phone answers only one
        assertThat(sut.answered()).isTrue()

        assertThat(sut.mayShow(CONFIRM)).isTrue()
        assertThat(sut.answered()).isFalse()
    }

    @Test
    fun `when the answer to the older request never comes the newer confirmation is dropped and the time limit tells the wearer`() = runTest {
        val sut = sut(backgroundScope)

        sut.start()
        sut.start()
        // The only answer that comes is for the newer request, but the watch cannot know that
        assertThat(sut.mayShow(CONFIRM)).isFalse()

        advanceTimeBy(TIMEOUT + 1.milliseconds)
        assertThat(timeouts).isEqualTo(1)
    }

    @Test
    fun `each tap on the check mark of a confirm screen is a confirm of the wearer`() {
        val confirms = listOf(
            EventData.ActionBolusConfirmed(bolusId = 1L),
            EventData.ActionECarbsConfirmed(bolusId = 1L),
            EventData.ActionFillConfirmed(insulin = 0.3),
            EventData.ActionProfileSwitchConfirmed(bolusId = 1L),
            EventData.ActionTempTargetConfirmed(bolusId = 1L),
            EventData.ActionWizardConfirmed(timeStamp = 1L),
            EventData.ActionUserActionConfirmed(id = "id", title = "title"),
            EventData.ActionSceneConfirmed(id = "id", title = "title"),
            EventData.ActionSceneStopConfirmed(),
            EventData.ActionSceneChangeConfirmed(id = 1L),
            EventData.RunningModeConfirmed(bolusId = 1L),
            EventData.OpenLoopRequestConfirmed(timeStamp = 1L)
        )

        confirms.forEach {
            assertThat(it.isConfirmOfWearer()).isTrue()
            // A confirm is not a request: the two kinds get different errors when the send fails
            assertThat(it.needsAnswerOfPhone()).isFalse()
        }
    }

    @Test
    fun `a request and a data message are no confirm of the wearer`() {
        val others = listOf(
            EventData.ActionBolusPreCheck(insulin = 1.0, carbs = 10),
            EventData.ActionResendData(from = "test"),
            EventData.ActionPong(timeStamp = 1L, apiLevel = 34),
            EventData.CancelBolus(timeStamp = 1L)
        )

        others.forEach { assertThat(it.isConfirmOfWearer()).isFalse() }
    }

    @Test
    fun `only a screen with a confirm step asks to confirm`() {
        assertThat(CONFIRM.asksToConfirm()).isTrue()
        assertThat(ERROR.asksToConfirm()).isFalse()
        assertThat(INFO.asksToConfirm()).isFalse()
    }

    private companion object {

        val SLOW = 1500.milliseconds
        val TIMEOUT = 20.seconds
        val WORK_LIMIT = 20.seconds

        val CONFIRM = EventData.ConfirmAction("Treatment", "", returnCommand = EventData.ActionBolusConfirmed(1L))
        val ERROR = EventData.ConfirmAction("Error", "No pump", returnCommand = EventData.Error(1L))
        val INFO = EventData.ConfirmAction("TDD", "today 30 U", returnCommand = null)
    }
}
