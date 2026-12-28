package app.aaps.pump.diaconn.service

import app.aaps.pump.diaconn.service.DiaconnG8Service.Confirm
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** What the pump's answer to a confirm means. */
class DiaconnConfirmTest {

    @Test
    fun thePumpTookOrRefusedTheSetting() {
        assertThat(Confirm.of(answered = true, result = 0)).isEqualTo(Confirm.DONE)
        assertThat(Confirm.of(answered = true, result = 4)).isEqualTo(Confirm.NOT_DONE)
    }

    // "Not done" said that the pump does not run the setting. With no result nobody knows: the pump has to be read.
    @Test
    fun withoutAResultThePumpMayHaveTakenTheSetting() {
        assertThat(Confirm.of(answered = false, result = null)).isEqualTo(Confirm.NO_ANSWER)
        assertThat(Confirm.of(answered = true, result = null)).isEqualTo(Confirm.NO_ANSWER)
    }

    @Test
    fun aResultOfAnEarlierConfirmDoesNotCount() {
        assertThat(Confirm.of(answered = false, result = 0)).isEqualTo(Confirm.NO_ANSWER)
    }
}
