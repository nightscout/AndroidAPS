package app.aaps.pump.medtrum.alerts

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.medtrum.comm.enums.AlarmState
import app.aaps.pump.medtrum.keys.MedtrumStringNonKey
import app.aaps.shared.tests.TestBase
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MedtrumAlertsTest : TestBase() {

    @Mock lateinit var preferences: Preferences
    @Mock lateinit var dateUtil: DateUtil

    private var alerts = RecordingAlerts()
    private var stored = ""
    private var now = START
    private var resets = 0

    private lateinit var sut: MedtrumAlerts

    @BeforeEach
    fun setup() {
        whenever(preferences.get(MedtrumStringNonKey.AlertsRaisedAt)).thenAnswer { stored }
        doAnswer { stored = it.getArgument(1); null }.whenever(preferences).put(eq(MedtrumStringNonKey.AlertsRaisedAt), any<String>())
        whenever(dateUtil.now()).thenAnswer { now }
        sut = MedtrumAlerts(alerts, preferences, dateUtil, aapsLogger)
    }

    /** The app restarts: the core has no alert left, the store is still there. */
    private fun restart() {
        alerts = RecordingAlerts()
        sut = MedtrumAlerts(alerts, preferences, dateUtil, aapsLogger)
    }

    private fun update(vararg alarms: AlarmState, expiryReminderDue: Boolean = false, serial: Long = SERIAL) =
        sut.update(serial, alarms.toSet(), expiryReminderDue) { resets++; true }

    private val active: List<Alert> get() = alerts.active.value

    @Test
    fun `a patch with nothing to report has no alert`() {
        update()
        assertEquals(emptyList(), alerts.raised)
        assertEquals("", stored)
    }

    @Test
    fun `an occlusion rings until the patch no longer reports it`() {
        update(AlarmState.OCCLUSION)

        val alert = active.single()
        assertEquals(MedtrumAlertKind.OCCLUSION, alert.kind)
        assertEquals(AlertSeverity.CRITICAL, alert.severity)
        assertEquals(AlertLifetime.CONDITION, alert.lifetime)
        assertEquals(START, alert.raisedAt)
        assertNull(alert.action)

        update()
        assertEquals(emptyList(), active)
        assertEquals("", stored)
    }

    /** Each status says it again. That is the same occurrence: the core does not ring again. */
    @Test
    fun `the same alarm in the next status keeps its time`() {
        update(AlarmState.PATCH_FAULT)
        now += 5 * MINUTE
        update(AlarmState.PATCH_FAULT)
        assertEquals(setOf(START), alerts.raised.map { it.raisedAt }.toSet())
    }

    @Test
    fun `an alarm that comes back is a new occurrence`() {
        update(AlarmState.HOURLY_MAX_SUSPENDED)
        update()
        now += 5 * MINUTE
        update(AlarmState.HOURLY_MAX_SUSPENDED)
        assertEquals(START + 5 * MINUTE, active.single().raisedAt)
    }

    @Test
    fun `an app restart raises the same occurrence again`() {
        update(AlarmState.PUMP_LOW_RESERVOIR, AlarmState.PUMP_LOW_BATTERY)
        restart()
        now += 60 * MINUTE
        update(AlarmState.PUMP_LOW_RESERVOIR, AlarmState.PUMP_LOW_BATTERY)
        assertEquals(listOf(START, START), active.map { it.raisedAt })
        assertEquals(setOf(MedtrumAlertKind.RESERVOIR, MedtrumAlertKind.BATTERY), active.map { it.kind }.toSet())
    }

    @Test
    fun `the times of another base are not used`() {
        update(AlarmState.PUMP_LOW_BATTERY)
        restart()
        now += 60 * MINUTE
        update(AlarmState.PUMP_LOW_BATTERY, serial = SERIAL + 1)
        assertEquals(now, active.single().raisedAt)
    }

    /** "Low" is answered and quiet. "Empty" is another occurrence of the same kind and has to ring. */
    @Test
    fun `an empty reservoir rings after a low one`() {
        update(AlarmState.PUMP_LOW_RESERVOIR)
        assertEquals(AlertSeverity.WARNING, active.single().severity)
        now += 5 * MINUTE
        update(AlarmState.RESERVOIR_EMPTY)
        val alert = active.single()
        assertEquals(MedtrumAlertKind.RESERVOIR, alert.kind)
        assertEquals(AlertSeverity.CRITICAL, alert.severity)
        assertEquals(now, alert.raisedAt)
    }

    @Test
    fun `a stop that the user can end has the reset as its action`() = runTest {
        update(AlarmState.DAILY_MAX_SUSPENDED)
        assertTrue(assertNotNull(active.single().action).run())
        assertEquals(1, resets)
    }

    @Test
    fun `the expiry reminder ends when the patch gives its own warning`() {
        update(expiryReminderDue = true)
        assertEquals(MedtrumAlertKind.EXPIRATION, active.single().kind)
        assertEquals(AlertSeverity.WARNING, active.single().severity)

        now += 60 * MINUTE
        update(AlarmState.PUMP_EXPIRES_SOON, expiryReminderDue = true)
        assertEquals(now, active.single().raisedAt)

        update(AlarmState.EXPIRED, expiryReminderDue = true)
        assertEquals(AlertSeverity.CRITICAL, active.single().severity)
    }

    @Test
    fun `a refused record rings once and the answer ends it`() {
        sut.recordSkipped(patchId = 7, sequence = 3)
        sut.recordSkipped(patchId = 7, sequence = 3)
        val alert = alerts.raised.single()
        assertEquals(AlertLifetime.EVENT, alert.lifetime)
        assertEquals(AlertSeverity.CRITICAL, alert.severity)

        // An event is not ended by a status with nothing to report
        update()
        assertEquals(1, active.size)

        now += MINUTE
        sut.recordSkipped(patchId = 7, sequence = 4)
        assertEquals(2, alerts.raised.size)
    }

    @Test
    fun `a time zone that was not set rings until it is set`() {
        sut.timeNotSet(SERIAL, active = true)
        update()
        assertEquals(MedtrumAlertKind.TIME_NOT_SET, active.single().kind)
        sut.timeNotSet(SERIAL, active = false)
        assertEquals(emptyList(), active)
    }

    @Test
    fun `a patch that started again rings until another one is on the base`() {
        sut.patchRestarted(SERIAL, active = true)
        assertEquals(MedtrumAlertKind.PATCH_RESTARTED, active.single().kind)
        sut.patchRestarted(SERIAL, active = false)
        assertEquals(emptyList(), active)
    }

    @Test
    fun `a removed patch leaves nothing`() {
        update(AlarmState.OCCLUSION, AlarmState.PUMP_LOW_BATTERY)
        sut.timeNotSet(SERIAL, active = true)
        sut.patchRemoved()
        assertEquals(emptyList(), active)
        assertEquals("", stored)
    }

    /** The driver stops and starts again with the same patch: the same occurrence, not a new one. */
    @Test
    fun `a stop of the driver keeps the times`() {
        update(AlarmState.OCCLUSION)
        sut.resolveAll()
        assertEquals(emptyList(), active)
        now += 5 * MINUTE
        update(AlarmState.OCCLUSION)
        assertEquals(START, active.single().raisedAt)
    }

    private companion object {

        const val START = 1_798_000_000_000L
        const val MINUTE = 60_000L
        const val SERIAL = 0xA1B2C3D4L
    }
}
