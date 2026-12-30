package app.aaps.pump.carelevo.presentation.model

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class CarelevoOverviewUiModelTest {

    private fun model(
        serialNumber: String = "SN-123",
        bootDateTimeUi: String = "2026-07-16 10:00",
        expirationTime: String = "72h",
        infusionStatus: Int? = 1,
        insulinRemainText: String = "120 U",
        totalBasal: Double = 12.5,
        totalBolus: Double = 3.0,
        isPumpStopped: Boolean = false,
        runningRemainMinutes: Int = 4320
    ) = CarelevoOverviewUiModel(
        serialNumber = serialNumber,
        bootDateTimeUi = bootDateTimeUi,
        expirationTime = expirationTime,
        infusionStatus = infusionStatus,
        insulinRemainText = insulinRemainText,
        totalBasal = totalBasal,
        totalBolus = totalBolus,
        isPumpStopped = isPumpStopped,
        runningRemainMinutes = runningRemainMinutes
    )

    @Test
    fun `constructor stores every field verbatim`() {
        val m = model()
        assertEquals("SN-123", m.serialNumber)
        assertEquals("2026-07-16 10:00", m.bootDateTimeUi)
        assertEquals("72h", m.expirationTime)
        assertEquals(1, m.infusionStatus)
        assertEquals("120 U", m.insulinRemainText)
        assertEquals(12.5, m.totalBasal)
        assertEquals(3.0, m.totalBolus)
        assertFalse(m.isPumpStopped)
        assertEquals(4320, m.runningRemainMinutes)
    }

    @Test
    fun `infusionStatus may be null`() {
        assertNull(model(infusionStatus = null).infusionStatus)
    }

    @Test
    fun `isPumpStopped true is preserved`() {
        assertTrue(model(isPumpStopped = true).isPumpStopped)
    }

    @Test
    fun `copy changes only the requested field`() {
        val original = model()
        val copy = original.copy(insulinRemainText = "10 U")
        assertEquals("10 U", copy.insulinRemainText)
        assertEquals(original.serialNumber, copy.serialNumber)
        assertEquals(original.runningRemainMinutes, copy.runningRemainMinutes)
        assertNotEquals(original, copy)
    }

    @Test
    fun `equals and hashCode agree for identical models`() {
        val a = model()
        val b = model()
        assertEquals(b, a)
        assertEquals(b.hashCode(), a.hashCode())
    }

    @Test
    fun `models differing by one field are not equal`() {
        assertNotEquals(model(totalBolus = 99.0), model())
        assertNotEquals(model(infusionStatus = null), model())
        assertNotEquals(model(isPumpStopped = true), model())
    }

    @Test
    fun `destructuring returns components in declaration order`() {
        val (sn, boot, exp, status, remain, basal, bolus, stopped, mins) = model()
        assertEquals("SN-123", sn)
        assertEquals("2026-07-16 10:00", boot)
        assertEquals("72h", exp)
        assertEquals(1, status)
        assertEquals("120 U", remain)
        assertEquals(12.5, basal)
        assertEquals(3.0, bolus)
        assertFalse(stopped)
        assertEquals(4320, mins)
    }

    @Test
    fun `toString exposes the field values`() {
        val text = model().toString()
        assertContains(text, "SN-123")
        assertContains(text, "CarelevoOverviewUiModel")
    }
}
