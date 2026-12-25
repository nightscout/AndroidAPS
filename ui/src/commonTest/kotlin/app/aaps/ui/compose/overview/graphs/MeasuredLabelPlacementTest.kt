package app.aaps.ui.compose.overview.graphs

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Where the value of a measured glucose marker (calibration, BG check) is written on the BG graph.
 *
 * The case these pin: two BG checks 15 minutes apart. Each value was written over the icon of the
 * other one, so the two could not be read, and each stood nearer to the wrong icon.
 */
class MeasuredLabelPlacementTest {

    private val iconSize = 40f
    private val air = 10f
    private val textSize = Size(50f, 30f)
    private val graph = Rect(0f, 0f, 1000f, 600f)

    private fun label(x: Float, y: Float) = MeasuredLabel(Offset(x, y), textSize)

    private fun boxes(vararg labels: MeasuredLabel, bounds: Rect = graph, taken: List<Rect> = emptyList()) =
        measuredLabelBoxes(labels.toList(), iconSize, air, bounds, taken)

    @Test
    fun aLoneValueIsWrittenRightOfItsIcon() {
        assertEquals(listOf<Rect?>(Rect(130f, 85f, 180f, 115f)), boxes(label(100f, 100f)))
    }

    @Test
    fun twoValuesFarApartBothKeepTheRightSide() {
        val result = boxes(label(100f, 100f), label(400f, 100f))

        assertEquals(listOf<Rect?>(Rect(130f, 85f, 180f, 115f), Rect(430f, 85f, 480f, 115f)), result)
    }

    @Test
    fun twoCloseValuesAreWrittenOnTheirOuterSides() {
        // 15 minutes apart at the usual zoom is about one icon and a bit: 48 px. On its right the
        // first value would cover the second icon, so it goes left and the second one stays right
        val result = boxes(label(480f, 100f), label(528f, 108f))

        assertEquals(listOf<Rect?>(Rect(400f, 85f, 450f, 115f), Rect(558f, 93f, 608f, 123f)), result)
    }

    @Test
    fun theMiddleOfThreeCloseValuesIsWrittenAboveItsIcon() {
        val result = boxes(label(100f, 100f), label(148f, 100f), label(196f, 100f))

        assertEquals(
            listOf<Rect?>(Rect(20f, 85f, 70f, 115f), Rect(123f, 40f, 173f, 70f), Rect(226f, 85f, 276f, 115f)),
            result
        )
    }

    @Test
    fun theMiddleValueGoesBelowWhenThereIsNoRoomAbove() {
        val result = boxes(label(100f, 50f), label(148f, 50f), label(196f, 50f))

        assertEquals(Rect(123f, 80f, 173f, 110f), result[1])
    }

    @Test
    fun aValueAtTheRightEdgeIsWrittenOnTheLeft() {
        assertEquals(listOf<Rect?>(Rect(900f, 85f, 950f, 115f)), boxes(label(980f, 100f)))
    }

    @Test
    fun aTakenPlaceOnTheRightSendsTheValueToTheLeft() {
        // What lies over the graph there, the edit button in its corner
        val result = boxes(label(100f, 100f), taken = listOf(Rect(120f, 0f, 300f, 200f)))

        assertEquals(listOf<Rect?>(Rect(20f, 85f, 70f, 115f)), result)
    }

    @Test
    fun aValueWithNoFreePlaceIsLeftOut() {
        val result = boxes(label(100f, 100f), bounds = Rect(60f, 60f, 140f, 140f))

        assertNull(result.single())
    }

    // The amount of a bolus or of carbs. The triangle is 40 px wide and 20 px high.

    private fun amount(marker: Rect, above: Boolean = true, taken: List<Rect> = emptyList(), others: List<Rect> = emptyList()) =
        treatmentLabelPlace(marker, textSize, above, air, graph, taken, others)

    @Test
    fun theAmountOfABolusIsWrittenAboveItsMarker() {
        val place = amount(Rect(80f, 80f, 120f, 100f))

        assertEquals(LabelSide.ABOVE, place?.side)
        assertEquals(Rect(75f, 40f, 125f, 70f), place?.box)
    }

    @Test
    fun theAmountOfABolusAtTheTopOfTheGraphIsWrittenOnItsRight() {
        // The case this pins: a bolus at the top of the automatic scale. There is no room above its
        // marker, and the amount was not drawn at all
        val place = amount(Rect(80f, 10f, 120f, 30f))

        assertEquals(LabelSide.RIGHT, place?.side)
        assertEquals(Rect(130f, 5f, 180f, 35f), place?.box)
    }

    @Test
    fun anotherMarkerOnTheRightSendsTheAmountToTheLeft() {
        val place = amount(Rect(80f, 10f, 120f, 30f), others = listOf(Rect(140f, 0f, 180f, 40f)))

        assertEquals(LabelSide.LEFT, place?.side)
        assertEquals(Rect(20f, 5f, 70f, 35f), place?.box)
    }

    @Test
    fun anAmountWithAMarkerOnBothSidesIsLeftOut() {
        // Beside its own marker it would stand on a neighbour and be read as the amount of that one
        val others = listOf(Rect(140f, 0f, 180f, 40f), Rect(20f, 0f, 60f, 40f))

        assertNull(amount(Rect(80f, 10f, 120f, 30f), others = others))
    }

    @Test
    fun anAmountAlreadyDrawnOnTheRightSendsTheAmountToTheLeft() {
        val place = amount(Rect(80f, 10f, 120f, 30f), taken = listOf(Rect(150f, 0f, 200f, 30f)))

        assertEquals(LabelSide.LEFT, place?.side)
    }

    @Test
    fun anAmountHigherThanItsMarkerAtTheTopIsMovedDownNotLeftOut() {
        // The text is 30 px high, the triangle 10 px: centred on the triangle it would stand 8 px
        // out of the top of the graph
        val place = amount(Rect(80f, 2f, 120f, 12f))

        assertEquals(LabelSide.RIGHT, place?.side)
        assertEquals(Rect(130f, 0f, 180f, 30f), place?.box)
    }

    @Test
    fun aBolusAtTheTopRightUnderTheEditButtonIsWrittenOnItsLeft() {
        // No room above, no room on the right, the edit button over the corner
        val editButton = Rect(960f, 0f, 1000f, 40f)
        val place = amount(Rect(950f, 10f, 970f, 30f), taken = listOf(editButton))

        assertEquals(LabelSide.LEFT, place?.side)
        assertEquals(Rect(890f, 5f, 940f, 35f), place?.box)
    }

    @Test
    fun theAmountOfCarbsAtTheBottomOfTheGraphIsWrittenOnItsRight() {
        val place = amount(Rect(80f, 560f, 120f, 580f), above = false)

        assertEquals(LabelSide.RIGHT, place?.side)
        assertEquals(Rect(130f, 555f, 180f, 585f), place?.box)
    }
}
