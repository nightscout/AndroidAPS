package app.aaps.pump.equil.alerts

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.pump.equil.R
import app.aaps.pump.equil.keys.EquilStringKey
import app.aaps.shared.tests.TestBase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever

class EquilAlertsTest : TestBase() {

    @Mock lateinit var preferences: Preferences
    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var dateUtil: DateUtil

    private var alerts = RecordingAlerts()
    private var stored = ""
    private var now = START

    private lateinit var sut: EquilAlerts

    @BeforeEach
    fun setup() {
        whenever(preferences.get(EquilStringKey.AlertsRaisedAt)).thenAnswer { stored }
        doAnswer { stored = it.getArgument(1); null }.whenever(preferences).put(eq(EquilStringKey.AlertsRaisedAt), any<String>())
        whenever(dateUtil.now()).thenAnswer { now }
        sut = EquilAlerts(alerts, preferences, rh, dateUtil, aapsLogger)
    }

    /** The app restarts: the core has no alert left, the store is still there. */
    private fun restart() {
        alerts = RecordingAlerts()
        sut = EquilAlerts(alerts, preferences, rh, dateUtil, aapsLogger)
    }

    private fun active(key: String): Alert? = alerts.active.value.singleOrNull { it.key == key }

    // ---- pump log alarms ----------------------------------------------------------------------------------------

    @Test
    fun `a blockage just logged is a critical event at the pump's time, with no action`() {
        val logged = now - 2 * MINUTE
        sut.pumpLog(EquilAlertKind.alarmOf(4, 2, 2)!!, logged)

        val alert = alerts.raised.single()
        assertEquals(EquilAlertKind.BLOCKAGE, alert.kind)
        assertEquals("blockage", alert.key)
        assertEquals(AlertSeverity.CRITICAL, alert.severity)
        assertEquals(AlertLifetime.EVENT, alert.lifetime)
        assertEquals(logged, alert.raisedAt)
        assertEquals(EquilAlertKind.BLOCKAGE.title, alert.title)
        assertNull(alert.text)
        assertNull(alert.action)
    }

    @Test
    fun `an alarm read late is information only`() {
        sut.pumpLog(EquilAlertKind.alarmOf(4, 2, 2)!!, now - 120 * MINUTE)
        sut.pumpLog(EquilAlertKind.alarmOf(4, 6, 2)!!, now - EquilAlerts.ALARM_SOUND_MAX_AGE_MINUTES * MINUTE)

        assertEquals(listOf(AlertSeverity.INFO, AlertSeverity.INFO), alerts.raised.map { it.severity })
        assertTrue(sut.isLate(now - EquilAlerts.ALARM_SOUND_MAX_AGE_MINUTES * MINUTE))
        assertEquals(false, sut.isLate(now - EquilAlerts.ALARM_SOUND_MAX_AGE_MINUTES * MINUTE + 1))
    }

    @Test
    fun `an auto off soon is a warning with its own text`() {
        sut.pumpLog(EquilAlertKind.alarmOf(4, 6, 1)!!, now)

        val alert = alerts.raised.single()
        assertEquals(EquilAlertKind.AUTO_OFF, alert.kind)
        assertEquals(AlertSeverity.WARNING, alert.severity)
        assertEquals(TextRef.AndroidRes(R.string.equil_shutdown_be), alert.text)
    }

    /** The core rings a new occurrence (another time) and not the same one again. */
    @Test
    fun `another record of the same kind is a new occurrence, the same record is not`() {
        val alarm = EquilAlertKind.alarmOf(4, 2, 2)!!
        sut.pumpLog(alarm, now - 5 * MINUTE)
        sut.pumpLog(alarm, now - 5 * MINUTE)
        sut.pumpLog(alarm, now - MINUTE)

        assertEquals(listOf(now - 5 * MINUTE, now - 5 * MINUTE, now - MINUTE), alerts.raised.map { it.raisedAt })
        assertEquals(now - MINUTE, active("blockage")?.raisedAt)
    }

    @Test
    fun `a bolus corrected from the pump log is information that the answer ends`() {
        val text = TextRef.AndroidRes(R.string.equil_bolus_not_given).withArgs("0.50 U")
        sut.bolusCorrected(text)

        val alert = alerts.raised.single()
        assertEquals(EquilAlertKind.BOLUS_CORRECTED, alert.kind)
        assertEquals(AlertSeverity.INFO, alert.severity)
        assertEquals(AlertLifetime.EVENT, alert.lifetime)
        assertEquals(text, alert.text)
        assertEquals(now, alert.raisedAt)
    }

    // ---- reservoir ----------------------------------------------------------------------------------------------

    @Test
    fun `each reservoir step is raised once, a lower one as a new occurrence`() {
        sut.reservoir(11, running = true, serial = SERIAL)
        assertEquals(emptyList<Alert>(), alerts.raised)

        sut.reservoir(10, running = true, serial = SERIAL)
        val first = active("reservoir_10")!!
        assertEquals(AlertSeverity.WARNING, first.severity)
        assertEquals(AlertLifetime.CONDITION, first.lifetime)
        assertEquals(START, first.raisedAt)
        assertEquals(R.string.equil_low_insulin_level, (first.text as TextRef.AndroidRes).id)

        now += 10 * MINUTE
        sut.reservoir(9, running = true, serial = SERIAL)
        assertEquals(START, active("reservoir_10")?.raisedAt)

        sut.reservoir(5, running = true, serial = SERIAL)
        assertEquals(listOf("reservoir_10"), alerts.resolved)
        assertEquals(now, active("reservoir_5")?.raisedAt)

        now += 10 * MINUTE
        sut.reservoir(2, running = true, serial = SERIAL)
        now += 10 * MINUTE
        sut.reservoir(0, running = true, serial = SERIAL)
        val empty = active("reservoir_0")!!
        assertEquals(AlertSeverity.CRITICAL, empty.severity)
        assertEquals(TextRef.AndroidRes(R.string.equil_reservoir_empty), empty.text)
        assertEquals(now, empty.raisedAt)
        assertEquals(listOf("reservoir_10", "reservoir_5", "reservoir_2"), alerts.resolved)
        assertEquals(1, alerts.active.value.size)
    }

    /** The reservoir does not fill up by itself: a higher reading is noise, and the step reached stays. */
    @Test
    fun `a higher reading keeps the step reached`() {
        sut.reservoir(4, running = true, serial = SERIAL)
        now += MINUTE
        sut.reservoir(7, running = true, serial = SERIAL)
        sut.reservoir(12, running = true, serial = SERIAL)

        assertEquals(START, active("reservoir_5")?.raisedAt)
        assertEquals(emptyList<String>(), alerts.resolved)
    }

    @Test
    fun `while the pump does not give insulin only a step reached before is raised`() {
        sut.reservoir(0, running = false, serial = SERIAL)
        assertEquals(emptyList<Alert>(), alerts.raised)

        sut.reservoir(8, running = true, serial = SERIAL)
        now += MINUTE
        sut.reservoir(1, running = false, serial = SERIAL)
        assertEquals(START, active("reservoir_10")?.raisedAt)
        assertEquals(1, alerts.active.value.size)
    }

    // ---- battery ------------------------------------------------------------------------------------------------

    @Test
    fun `the battery at 10 percent and under 5 percent, each once`() {
        sut.battery(11, SERIAL)
        assertEquals(emptyList<Alert>(), alerts.raised)

        sut.battery(10, SERIAL)
        val low = active("battery_10")!!
        assertEquals(AlertSeverity.WARNING, low.severity)
        assertEquals(TextRef.AndroidRes(R.string.equil_low_battery_level).withArgs(10), low.text)

        sut.battery(5, SERIAL)
        assertEquals(START, active("battery_10")?.raisedAt)

        now += MINUTE
        sut.battery(4, SERIAL)
        assertEquals(now, active("battery_4")?.raisedAt)
        assertEquals(AlertSeverity.WARNING, active("battery_4")?.severity)
        assertEquals(listOf("battery_10"), alerts.resolved)
    }

    // ---- restart, reservoir change, removal ----------------------------------------------------------------------

    /** Acceptance A4: the first reading after a restart raises the same occurrence, so a silence still holds. */
    @Test
    fun `after an app restart the same occurrence comes back`() {
        sut.reservoir(4, running = true, serial = SERIAL)
        sut.battery(8, SERIAL)
        restart()
        now += 60 * MINUTE

        sut.reservoir(4, running = true, serial = SERIAL)
        sut.battery(8, SERIAL)

        assertEquals(START, active("reservoir_5")?.raisedAt)
        assertEquals(START, active("battery_10")?.raisedAt)
    }

    @Test
    fun `the stored start of another pump is not used`() {
        sut.reservoir(4, running = true, serial = SERIAL)
        restart()
        now += MINUTE

        sut.reservoir(4, running = true, serial = ANOTHER_SERIAL)

        assertEquals(now, active("reservoir_5")?.raisedAt)
    }

    @Test
    fun `a reservoir change ends the levels and keeps the pump log alarms`() {
        sut.reservoir(1, running = true, serial = SERIAL)
        sut.battery(3, SERIAL)
        sut.pumpLog(EquilAlertKind.alarmOf(4, 1, 2)!!, now)

        sut.reservoirChanged()

        assertEquals(listOf("reservoir"), alerts.active.value.map { it.key })
        assertEquals("", stored)
        // Still low after the change: a new occurrence, which rings
        now += MINUTE
        sut.battery(3, SERIAL)
        assertEquals(now, active("battery_4")?.raisedAt)
    }

    @Test
    fun `a removed pump leaves nothing`() {
        sut.reservoir(1, running = true, serial = SERIAL)
        sut.pumpLog(EquilAlertKind.alarmOf(4, 2, 2)!!, now)

        sut.pumpRemoved()

        assertEquals(emptyList<Alert>(), alerts.active.value)
        assertEquals("", stored)
    }

    @Test
    fun `a driver stop resolves everything and keeps the stored levels`() {
        sut.reservoir(1, running = true, serial = SERIAL)

        sut.resolveAll()

        assertEquals(emptyList<Alert>(), alerts.active.value)
        assertTrue(stored.startsWith("$SERIAL|"))
    }

    companion object {

        const val SERIAL = "A0B1BD"
        const val ANOTHER_SERIAL = "7000F3"
        const val START = 1_765_400_000_000L
        const val MINUTE = 60_000L
    }
}
