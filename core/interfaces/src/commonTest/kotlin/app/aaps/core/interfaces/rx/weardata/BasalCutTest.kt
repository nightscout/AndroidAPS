package app.aaps.core.interfaces.rx.weardata

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The basal of the watch graph cut at a time: the phone cuts at now, the watch at its own now when the
 * data is old. Names without a comma: the iOS test runner cannot take one.
 */
class BasalCutTest {

    private val hour = 60 * 60 * 1000L

    private fun basal(start: Long, end: Long, rate: Double) = EventData.TreatmentData.Basal(start, end, rate)

    private fun temp(start: Long, before: Double, end: Long, after: Double, rate: Double) =
        EventData.TreatmentData.TempBasal(start, before, end, after, rate)

    @Test
    fun aBasalPieceOverTheEndStopsThere() {
        val basals = listOf(basal(0, hour, 1.0), basal(hour, 3 * hour, 0.5))

        assertEquals(listOf(basal(0, hour, 1.0), basal(hour, 2 * hour, 0.5)), basals.basalsBefore(2 * hour))
    }

    @Test
    fun aBasalPieceThatStartsAtOrAfterTheEndIsLeftOut() {
        // A piece after the end would be drawn from its start back to the end
        val basals = listOf(basal(0, hour, 1.0), basal(hour, 2 * hour, 0.5), basal(2 * hour, 3 * hour, 0.8))

        assertEquals(listOf(basal(0, hour, 1.0)), basals.basalsBefore(hour))
    }

    @Test
    fun aTempPieceOverTheEndStopsThereWithoutARiser() {
        val temps = listOf(temp(hour, 1.0, 3 * hour, 1.0, 2.5))

        // The rate after the piece is its own rate: the temp still runs at the end
        assertEquals(listOf(temp(hour, 1.0, 2 * hour, 2.5, 2.5)), temps.tempsBefore(2 * hour))
    }

    @Test
    fun aTempPieceBeforeTheEndStaysAsItIs() {
        val temps = listOf(temp(0, 1.0, hour, 1.0, 0.0))

        assertEquals(temps, temps.tempsBefore(2 * hour))
    }

    @Test
    fun aTempPieceThatStartsAtOrAfterTheEndIsLeftOut() {
        val temps = listOf(temp(0, 1.0, hour, 1.0, 0.0), temp(2 * hour, 1.0, 3 * hour, 1.0, 2.0))

        assertEquals(listOf(temp(0, 1.0, hour, 1.0, 0.0)), temps.tempsBefore(2 * hour))
    }

    @Test
    fun aBasalPieceOverTheStartBeginsThereAndAPieceBeforeItIsLeftOut() {
        val basals = listOf(basal(0, hour, 1.0), basal(hour, 3 * hour, 0.5), basal(3 * hour, 4 * hour, 0.8))

        assertEquals(listOf(basal(2 * hour, 3 * hour, 0.5), basal(3 * hour, 4 * hour, 0.8)), basals.basalsAfter(2 * hour))
    }

    @Test
    fun aTempPieceOverTheStartBeginsThereWithoutARiser() {
        val temps = listOf(temp(0, 1.0, hour, 1.0, 0.0), temp(hour, 1.0, 3 * hour, 1.0, 2.5))

        // The rate before the piece is its own rate: the temp ran already at the start
        assertEquals(listOf(temp(2 * hour, 2.5, 3 * hour, 1.0, 2.5)), temps.tempsAfter(2 * hour))
    }

    @Test
    fun theTwoPartsOfACutJoinToTheWholeTime() {
        val basals = listOf(basal(0, 3 * hour, 1.0))

        assertEquals(listOf(basal(0, hour, 1.0), basal(hour, 3 * hour, 1.0)), basals.basalsBefore(hour) + basals.basalsAfter(hour))
    }
}
