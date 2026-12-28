package app.aaps.pump.diaconn.service

import app.aaps.pump.diaconn.service.DiaconnG8Service.Confirm
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the pump's answer to a confirm means. */
class DiaconnConfirmTest {

    @Test
    fun thePumpTookOrRefusedTheSetting() {
        assertEquals(Confirm.DONE, Confirm.of(answered = true, result = 0))
        assertEquals(Confirm.NOT_DONE, Confirm.of(answered = true, result = 4))
    }

    // "Not done" said that the pump does not run the setting. With no result nobody knows: the pump has to be read.
    @Test
    fun withoutAResultThePumpMayHaveTakenTheSetting() {
        assertEquals(Confirm.NO_ANSWER, Confirm.of(answered = false, result = null))
        assertEquals(Confirm.NO_ANSWER, Confirm.of(answered = true, result = null))
    }

    @Test
    fun aResultOfAnEarlierConfirmDoesNotCount() {
        assertEquals(Confirm.NO_ANSWER, Confirm.of(answered = false, result = 0))
    }
}
