package app.aaps.pump.tandem.common.comm

import app.aaps.pump.tandem.common.data.defs.TandemNotificationType
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.quality.Strictness

@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TandemNotificationsProcessorTest {

    @Mock lateinit var tandemPumpUtil: TandemPumpUtil

    private lateinit var processor: TandemNotificationsProcessor

    @BeforeEach
    fun setUp() {
        processor = TandemNotificationsProcessor(tandemPumpUtil)
    }

    private fun process(vararg alarms: AlarmResponseType) = processor.processAlarms(alarms.toMutableSet())

    @Test
    fun `no alarms give no notification`() {
        process()
        verify(tandemPumpUtil, never()).sendNotification(any<TandemNotificationType>())
    }

    @Test
    fun `an ignored alarm gives no notification`() {
        process(AlarmResponseType.AUTO_OFF_ALARM)
        verify(tandemPumpUtil, never()).sendNotification(any<TandemNotificationType>())
    }

    @Test
    fun `both occlusion alarms give one occlusion notification`() {
        process(AlarmResponseType.OCCLUSION_ALARM, AlarmResponseType.OCCLUSION_ALARM2)
        verify(tandemPumpUtil, times(1)).sendNotification(TandemNotificationType.TandemPumpAlarmOcclusion)
    }

    @Test
    fun `a removed cartridge gives the no cartridge notification`() {
        process(AlarmResponseType.CARTRIDGE_REMOVED_ALARM)
        verify(tandemPumpUtil).sendNotification(TandemNotificationType.TandemPumpAlarmNoCartridge)
    }

    @Test
    fun `no cartridge detected gives the no cartridge notification`() {
        process(AlarmResponseType.NO_CARTRIDGE_DETECTED_ALARM)
        verify(tandemPumpUtil).sendNotification(TandemNotificationType.TandemPumpAlarmNoCartridge)
    }

    @Test
    fun `a resume alarm gives the delivery off notification`() {
        process(AlarmResponseType.RESUME_PUMP_ALARM2)
        verify(tandemPumpUtil).sendNotification(TandemNotificationType.TandemPumpAlarmInsulinDeliveryOff)
    }

    @Test
    fun `an empty cartridge hides the delivery off notification`() {
        process(AlarmResponseType.EMPTY_CARTRIDGE_ALARM, AlarmResponseType.RESUME_PUMP_ALARM)
        verify(tandemPumpUtil).sendNotification(TandemNotificationType.TandemPumpAlarmEmptyCartridge)
        verify(tandemPumpUtil, never()).sendNotification(TandemNotificationType.TandemPumpAlarmInsulinDeliveryOff)
    }

    @Test
    fun `power alarms give the low power notification`() {
        process(AlarmResponseType.BATTERY_SHUTDOWN_ALARM, AlarmResponseType.LIPO_INSUFF_POWER_ALARM)
        verify(tandemPumpUtil, times(1)).sendNotification(TandemNotificationType.TandemPumpAlarmLowPower)
    }

    @Test
    fun `temperature and pressure alarms give the environment notification`() {
        process(
            AlarmResponseType.TEMPERATURE_ALARM, AlarmResponseType.TEMPERATURE_ALARM2, AlarmResponseType.TEMPERATURE_ALARM3,
            AlarmResponseType.ALTITUDE_ALARM, AlarmResponseType.ATMOSPHERIC_PRESSURE_OUT_OF_RANGE_ALARM
        )
        verify(tandemPumpUtil, times(1)).sendNotification(TandemNotificationType.TandemPumpAlarmEnvironmentIssue)
    }

    @Test
    fun `cartridge hardware alarms give the cartridge issue notification`() {
        process(AlarmResponseType.CARTRIDGE_ALARM_MOTOR_STALL, AlarmResponseType.CARTRIDGE_ALARM_VENT_NOT_WORKING)
        verify(tandemPumpUtil, times(1)).sendNotification(TandemNotificationType.TandemPumpAlarmCartridgeIssue)
    }

    @Test
    fun `different alarms give one notification each`() {
        process(AlarmResponseType.OCCLUSION_ALARM, AlarmResponseType.BATTERY_SHUTDOWN_ALARM, AlarmResponseType.RESUME_PUMP_ALARM)
        verify(tandemPumpUtil).sendNotification(TandemNotificationType.TandemPumpAlarmOcclusion)
        verify(tandemPumpUtil).sendNotification(TandemNotificationType.TandemPumpAlarmLowPower)
        verify(tandemPumpUtil).sendNotification(TandemNotificationType.TandemPumpAlarmInsulinDeliveryOff)
    }
}
