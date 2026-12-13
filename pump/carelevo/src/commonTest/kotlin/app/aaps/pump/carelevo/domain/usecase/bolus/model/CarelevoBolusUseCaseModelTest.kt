package app.aaps.pump.carelevo.domain.usecase.bolus.model

import app.aaps.pump.carelevo.domain.usecase.CarelevoUseCaseRequest
import app.aaps.pump.carelevo.domain.usecase.CarelevoUseCaseResponse
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals

/**
 * Value-semantics coverage for the bolus use-case request/response DTOs. These are passed across the
 * coordinator boundary and compared/copied there, so the generated data-class contract (equals /
 * hashCode / copy / destructuring) is what callers actually rely on.
 */
internal class CarelevoBolusUseCaseModelTest {

    // ---------- StartImmeBolusInfusionRequestModel ----------

    @Test
    fun `StartImmeBolusInfusionRequestModel exposes its action seq and volume`() {
        val model = StartImmeBolusInfusionRequestModel(actionSeq = 7, volume = 2.5)

        assertEquals(7, model.actionSeq)
        assertEquals(2.5, model.volume)
        assertIs<CarelevoUseCaseRequest>(model)
    }

    @Test
    fun `StartImmeBolusInfusionRequestModel has value equality and a matching hashCode`() {
        val a = StartImmeBolusInfusionRequestModel(actionSeq = 7, volume = 2.5)
        val b = StartImmeBolusInfusionRequestModel(actionSeq = 7, volume = 2.5)

        assertEquals(b, a)
        assertEquals(b.hashCode(), a.hashCode())
    }

    @Test
    fun `StartImmeBolusInfusionRequestModel differs when any field differs`() {
        val base = StartImmeBolusInfusionRequestModel(actionSeq = 7, volume = 2.5)

        assertNotEquals(base.copy(actionSeq = 8), base)
        assertNotEquals(base.copy(volume = 2.6), base)
    }

    @Test
    fun `StartImmeBolusInfusionRequestModel copy keeps untouched fields and destructures in order`() {
        val bumped = StartImmeBolusInfusionRequestModel(actionSeq = 7, volume = 2.5).copy(actionSeq = 8)

        val (actionSeq, volume) = bumped
        assertEquals(8, actionSeq)
        assertEquals(2.5, volume)
        assertContains(bumped.toString(), "actionSeq=8")
    }

    // ---------- StartExtendBolusInfusionRequestModel ----------

    @Test
    fun `StartExtendBolusInfusionRequestModel exposes its volume and minutes`() {
        val model = StartExtendBolusInfusionRequestModel(volume = 3.0, minutes = 90)

        assertEquals(3.0, model.volume)
        assertEquals(90, model.minutes)
        assertIs<CarelevoUseCaseRequest>(model)
    }

    @Test
    fun `StartExtendBolusInfusionRequestModel has value equality and a matching hashCode`() {
        val a = StartExtendBolusInfusionRequestModel(volume = 3.0, minutes = 90)
        val b = StartExtendBolusInfusionRequestModel(volume = 3.0, minutes = 90)

        assertEquals(b, a)
        assertEquals(b.hashCode(), a.hashCode())
    }

    @Test
    fun `StartExtendBolusInfusionRequestModel differs when any field differs`() {
        val base = StartExtendBolusInfusionRequestModel(volume = 3.0, minutes = 90)

        assertNotEquals(base.copy(volume = 3.5), base)
        assertNotEquals(base.copy(minutes = 120), base)
    }

    @Test
    fun `StartExtendBolusInfusionRequestModel copy keeps untouched fields and destructures in order`() {
        val extended = StartExtendBolusInfusionRequestModel(volume = 3.0, minutes = 90).copy(minutes = 120)

        val (volume, minutes) = extended
        assertEquals(3.0, volume)
        assertEquals(120, minutes)
        assertContains(extended.toString(), "minutes=120")
    }

    @Test
    fun `the two request models are never equal to each other despite both carrying a volume`() {
        val imme = StartImmeBolusInfusionRequestModel(actionSeq = 90, volume = 3.0)
        val extend = StartExtendBolusInfusionRequestModel(volume = 3.0, minutes = 90)

        assertNotEquals<Any?>(extend, imme)
    }

    // ---------- CancelBolusInfusionResponseModel ----------

    @Test
    fun `CancelBolusInfusionResponseModel exposes the pump reported infused amount`() {
        val model = CancelBolusInfusionResponseModel(infusedAmount = 1.35)

        assertEquals(1.35, model.infusedAmount)
        assertIs<CarelevoUseCaseResponse>(model)
    }

    @Test
    fun `CancelBolusInfusionResponseModel has value equality and a matching hashCode`() {
        val a = CancelBolusInfusionResponseModel(infusedAmount = 1.35)
        val b = CancelBolusInfusionResponseModel(infusedAmount = 1.35)

        assertEquals(b, a)
        assertEquals(b.hashCode(), a.hashCode())
        assertNotEquals(b.copy(infusedAmount = 1.4), a)
    }

    @Test
    fun `CancelBolusInfusionResponseModel carries a zero infused amount for a bolus cancelled before delivery`() {
        val model = CancelBolusInfusionResponseModel(infusedAmount = 0.0)

        val (infusedAmount) = model
        assertEquals(0.0, infusedAmount)
        assertContains(model.toString(), "infusedAmount=0.0")
    }

    // ---------- StartImmeBolusInfusionResponseModel ----------

    @Test
    fun `StartImmeBolusInfusionResponseModel exposes the expected completion seconds`() {
        val model = StartImmeBolusInfusionResponseModel(expectSec = 42)

        assertEquals(42, model.expectSec)
        assertIs<CarelevoUseCaseResponse>(model)
    }

    @Test
    fun `StartImmeBolusInfusionResponseModel has value equality and a matching hashCode`() {
        val a = StartImmeBolusInfusionResponseModel(expectSec = 42)
        val b = StartImmeBolusInfusionResponseModel(expectSec = 42)

        assertEquals(b, a)
        assertEquals(b.hashCode(), a.hashCode())
        assertNotEquals(b.copy(expectSec = 43), a)
    }

    @Test
    fun `StartImmeBolusInfusionResponseModel copy and destructuring round trip the expected seconds`() {
        val model = StartImmeBolusInfusionResponseModel(expectSec = 42).copy(expectSec = 0)

        val (expectSec) = model
        assertEquals(0, expectSec)
        assertContains(model.toString(), "expectSec=0")
    }
}
