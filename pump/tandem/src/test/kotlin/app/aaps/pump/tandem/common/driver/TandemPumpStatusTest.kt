package app.aaps.pump.tandem.common.driver

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.common.defs.BasalProfileStatus
import app.aaps.pump.common.defs.PumpRunningState
import app.aaps.pump.common.defs.TempBasalPair
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import java.util.Calendar
import java.util.GregorianCalendar

class TandemPumpStatusTest {

    private lateinit var status: TandemPumpStatus

    @BeforeEach
    fun setUp() {
        status = TandemPumpStatus(mock<RxBus>(), mock<Preferences>(), mock<AAPSLogger>())
    }

    /** Moves the start of the UI latch back in time. The setter is private, so the test sets the field. */
    private fun latchStartedAgo(ms: Long) {
        val field = TandemPumpStatus::class.java.getDeclaredField("preventQueueExecutionSinceMs")
        field.isAccessible = true
        field.setLong(status, System.currentTimeMillis() - ms)
    }

    @Test
    fun `the queue is not prevented with no latch`() {
        assertThat(status.isQueueExecutionPrevented()).isFalse()
    }

    @Test
    fun `a new latch prevents the queue`() {
        status.preventQueueExecution = true

        assertThat(status.isQueueExecutionPrevented()).isTrue()
        assertThat(status.preventQueueExecutionSinceMs).isGreaterThan(0L)
    }

    @Test
    fun `a latch older than 30 minutes is released`() {
        status.preventQueueExecution = true
        latchStartedAgo(31 * 60_000L)

        assertThat(status.isQueueExecutionPrevented()).isFalse()
        assertThat(status.preventQueueExecution).isFalse()
        assertThat(status.preventQueueExecutionSinceMs).isEqualTo(0L)
    }

    @Test
    fun `a latch younger than 30 minutes stays`() {
        status.preventQueueExecution = true
        latchStartedAgo(29 * 60_000L)

        assertThat(status.isQueueExecutionPrevented()).isTrue()
    }

    @Test
    fun `the basal of this hour comes from the hourly basals`() {
        assertThat(status.basalProfileForHour).isEqualTo(0.0)

        val hour = GregorianCalendar()[Calendar.HOUR_OF_DAY]
        status.basalsByHour = DoubleArray(24) { it / 10.0 }

        assertThat(status.basalProfileStatus).isEqualTo(BasalProfileStatus.ProfileOK)
        assertThat(status.basalProfileForHour).isEqualTo(hour / 10.0)
    }

    @Test
    fun `each semaphore flag is kept in the semaphore info`() {
        status.semaphoreNotifications = true
        status.semaphoreEvents = true
        status.semaphoreHistory = true
        assertThat(status.semaphoreInfo.semaphoreNotifications).isTrue()
        assertThat(status.semaphoreInfo.semaphoreEvents).isTrue()
        assertThat(status.semaphoreInfo.semaphoreHistory).isTrue()

        status.clearSemaphore()
        assertThat(status.semaphoreInfo.semaphoreNotifications).isFalse()
        assertThat(status.semaphoreInfo.semaphoreEvents).isFalse()
        assertThat(status.semaphoreInfo.semaphoreHistory).isFalse()
    }

    @Test
    fun `the reservoir size depends on the pump type`() {
        assertThat(status.reservoirFullUnits).isEqualTo(200)

        status.pumpType = PumpType.TANDEM_T_SLIM_X2_BT
        status.initSettings()

        assertThat(status.reservoirFullUnits).isEqualTo(300)
    }

    @Test
    fun `a reset forgets the old pump`() {
        status.serialNumber = 123L
        status.tandemPumpFirmware = TandemPumpApiVersion.VERSION_3_8_MOBI
        status.basalsByHour = DoubleArray(24) { 1.0 }
        status.currentTempBasalInternal = TempBasalPair(150.0, true, 30)
        status.preventQueueExecution = true
        status.pumpRunningState = PumpRunningState.Running
        status.semaphoreNotifications = true

        status.resetPumpSettings()

        assertThat(status.serialNumber).isEqualTo(0L)
        assertThat(status.tandemPumpFirmware).isEqualTo(TandemPumpApiVersion.Unknown)
        assertThat(status.basalsByHour).isNull()
        assertThat(status.basalProfile).isNull()
        assertThat(status.currentTempBasalInternal).isNull()
        assertThat(status.preventQueueExecution).isFalse()
        assertThat(status.pumpRunningState).isEqualTo(PumpRunningState.Unknown)
        assertThat(status.semaphoreInfo.semaphoreNotifications).isFalse()
        assertThat(status.errorInfo).isEqualTo("-")
    }
}
