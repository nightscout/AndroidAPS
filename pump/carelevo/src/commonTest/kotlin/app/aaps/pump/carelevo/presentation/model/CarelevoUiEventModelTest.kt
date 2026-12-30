package app.aaps.pump.carelevo.presentation.model

import app.aaps.pump.carelevo.CarelevoStrings
import app.aaps.pump.carelevo.common.model.Event
import app.aaps.pump.carelevo.domain.model.alarm.CarelevoAlarmInfo
import app.aaps.pump.carelevo.domain.type.AlarmCause
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class CarelevoUiEventModelTest {

    private fun alarmInfo(cause: AlarmCause = AlarmCause.ALARM_ALERT_OUT_OF_INSULIN) =
        CarelevoAlarmInfo(
            alarmId = "alarm-1",
            alarmType = cause.alarmType,
            cause = cause,
            value = null,
            createdAt = "2026-07-16T10:00:00",
            updatedAt = "2026-07-16T10:00:00",
            isAcknowledged = false
        )

    // --- Marker interface ---------------------------------------------------

    @Test
    fun `every event hierarchy implements the Event marker`() {
        assertIs<Event>(CarelevoOverviewEvent.NoAction)
        assertIs<Event>(CarelevoConnectEvent.NoAction)
        assertIs<Event>(CarelevoConnectPrepareEvent.NoAction)
        assertIs<Event>(CarelevoConnectSafetyCheckEvent.NoAction)
        assertIs<Event>(CarelevoConnectNeedleEvent.NoAction)
        assertIs<Event>(AlarmEvent.NoAction)
    }

    // --- CarelevoOverviewEvent ---------------------------------------------

    @Test
    fun `CarelevoOverviewEvent data objects are singletons`() {
        assertSame(CarelevoOverviewEvent.NoAction, CarelevoOverviewEvent.NoAction)
        assertSame(CarelevoOverviewEvent.ClickPumpStopResumeBtn, CarelevoOverviewEvent.ClickPumpStopResumeBtn)
    }

    @Test
    fun `CarelevoOverviewEvent members are distinct subtypes`() {
        val all: List<CarelevoOverviewEvent> = listOf(
            CarelevoOverviewEvent.NoAction,
            CarelevoOverviewEvent.ShowMessageBluetoothNotEnabled,
            CarelevoOverviewEvent.ShowMessageCarelevoIsNotConnected,
            CarelevoOverviewEvent.DiscardFailed,
            CarelevoOverviewEvent.ResumePumpFailed,
            CarelevoOverviewEvent.StopPumpFailed,
            CarelevoOverviewEvent.ClickPumpStopResumeBtn,
            CarelevoOverviewEvent.ShowPumpStopDurationSelectDialog,
            CarelevoOverviewEvent.ShowPumpResumeDialog,
            CarelevoOverviewEvent.StartConnectionFlow,
            CarelevoOverviewEvent.ShowPumpDiscardDialog
        )
        assertEquals(all.size, all.toSet().size)
        assertEquals(all.toList().size, all.toSet().size, "duplicates in all")
    }

    // --- CarelevoConnectEvent ----------------------------------------------

    @Test
    fun `CarelevoConnectEvent members are distinct singletons`() {
        val all: List<CarelevoConnectEvent> = listOf(
            CarelevoConnectEvent.NoAction,
            CarelevoConnectEvent.DiscardComplete,
            CarelevoConnectEvent.DiscardFailed,
            CarelevoConnectEvent.ExitFlow
        )
        assertEquals(all.size, all.toSet().size)
        assertSame(CarelevoConnectEvent.ExitFlow, CarelevoConnectEvent.ExitFlow)
    }

    // --- CarelevoConnectPrepareEvent ---------------------------------------

    @Test
    fun `CarelevoConnectPrepareEvent members are distinct`() {
        val all: List<CarelevoConnectPrepareEvent> = listOf(
            CarelevoConnectPrepareEvent.NoAction,
            CarelevoConnectPrepareEvent.ShowConnectDialog,
            CarelevoConnectPrepareEvent.ShowMessageScanFailed,
            CarelevoConnectPrepareEvent.ShowMessageBluetoothNotEnabled,
            CarelevoConnectPrepareEvent.ShowMessageScanIsWorking,
            CarelevoConnectPrepareEvent.ShowMessageSelectedDeviceIseEmpty,
            CarelevoConnectPrepareEvent.ShowMessageNotSetUserSettingInfo,
            CarelevoConnectPrepareEvent.ConnectComplete,
            CarelevoConnectPrepareEvent.ConnectFailed,
            CarelevoConnectPrepareEvent.DiscardComplete,
            CarelevoConnectPrepareEvent.DiscardFailed
        )
        assertEquals(all.size, all.toSet().size)
        assertEquals(all.toList().size, all.toSet().size, "duplicates in all")
    }

    // --- CarelevoConnectSafetyCheckEvent -----------------------------------

    @Test
    fun `CarelevoConnectSafetyCheckEvent members are distinct`() {
        val all: List<CarelevoConnectSafetyCheckEvent> = listOf(
            CarelevoConnectSafetyCheckEvent.NoAction,
            CarelevoConnectSafetyCheckEvent.ShowMessageBluetoothNotEnabled,
            CarelevoConnectSafetyCheckEvent.ShowMessageCarelevoIsNotConnected,
            CarelevoConnectSafetyCheckEvent.SafetyCheckProgress,
            CarelevoConnectSafetyCheckEvent.SafetyCheckComplete,
            CarelevoConnectSafetyCheckEvent.SafetyCheckFailed,
            CarelevoConnectSafetyCheckEvent.DiscardComplete,
            CarelevoConnectSafetyCheckEvent.DiscardFailed
        )
        assertEquals(all.size, all.toSet().size)
        assertEquals(all.toList().size, all.toSet().size, "duplicates in all")
    }

    // --- CarelevoConnectNeedleEvent (with data classes) --------------------

    @Test
    fun `CarelevoConnectNeedleEvent data objects are distinct singletons`() {
        val all: List<CarelevoConnectNeedleEvent> = listOf(
            CarelevoConnectNeedleEvent.NoAction,
            CarelevoConnectNeedleEvent.ShowMessageBluetoothNotEnabled,
            CarelevoConnectNeedleEvent.ShowMessageCarelevoIsNotConnected,
            CarelevoConnectNeedleEvent.ShowMessageProfileNotSet,
            CarelevoConnectNeedleEvent.CheckNeedleError,
            CarelevoConnectNeedleEvent.DiscardComplete,
            CarelevoConnectNeedleEvent.DiscardFailed,
            CarelevoConnectNeedleEvent.SetBasalComplete,
            CarelevoConnectNeedleEvent.SetBasalFailed
        )
        assertEquals(all.size, all.toSet().size)
    }

    @Test
    fun `CheckNeedleComplete carries its boolean result`() {
        assertTrue(CarelevoConnectNeedleEvent.CheckNeedleComplete(true).result)
        assertFalse(CarelevoConnectNeedleEvent.CheckNeedleComplete(false).result)
    }

    @Test
    fun `CheckNeedleComplete equality and copy behave as a data class`() {
        val a = CarelevoConnectNeedleEvent.CheckNeedleComplete(true)
        val b = CarelevoConnectNeedleEvent.CheckNeedleComplete(true)
        assertEquals(b, a)
        assertEquals(b.hashCode(), a.hashCode())
        assertEquals(CarelevoConnectNeedleEvent.CheckNeedleComplete(false), a.copy(result = false))
        assertNotEquals(CarelevoConnectNeedleEvent.CheckNeedleComplete(false), a)
        assertTrue(a.component1())
    }

    @Test
    fun `CheckNeedleFailed carries its failed count`() {
        val e = CarelevoConnectNeedleEvent.CheckNeedleFailed(3)
        assertEquals(3, e.failedCount)
        assertEquals(CarelevoConnectNeedleEvent.CheckNeedleFailed(3), e)
        assertNotEquals(CarelevoConnectNeedleEvent.CheckNeedleFailed(4), e)
        assertEquals(0, e.copy(failedCount = 0).failedCount)
    }

    @Test
    fun `CheckNeedleComplete and CheckNeedleFailed are different subtypes`() {
        val complete: CarelevoConnectNeedleEvent = CarelevoConnectNeedleEvent.CheckNeedleComplete(true)
        val failed: CarelevoConnectNeedleEvent = CarelevoConnectNeedleEvent.CheckNeedleFailed(1)
        assertNotEquals(failed, complete)
    }

    // --- AlarmEvent (with data classes) ------------------------------------

    @Test
    fun `AlarmEvent data objects are distinct singletons`() {
        val all: List<AlarmEvent> = listOf(
            AlarmEvent.NoAction,
            AlarmEvent.RequestBluetoothEnable
        )
        assertEquals(all.size, all.toSet().size)
        assertSame(AlarmEvent.NoAction, AlarmEvent.NoAction)
    }

    @Test
    fun `ClearAlarm carries its alarm info`() {
        val info = alarmInfo()
        val event = AlarmEvent.ClearAlarm(info)
        assertSame(info, event.info)
        assertEquals(AlarmEvent.ClearAlarm(info), event)
        assertSame(info, event.component1())
    }

    @Test
    fun `ClearAlarm distinguishes different alarm infos`() {
        val a = AlarmEvent.ClearAlarm(alarmInfo(AlarmCause.ALARM_ALERT_OUT_OF_INSULIN))
        val b = AlarmEvent.ClearAlarm(alarmInfo(AlarmCause.ALARM_WARNING_PUMP_CLOGGED))
        assertNotEquals(b, a)
        assertEquals(b, a.copy(info = b.info))
    }

    @Test
    fun `ShowToastMessage carries its message`() {
        val event = AlarmEvent.ShowToastMessage(CarelevoStrings.alarm_feat_msg_check_patch_connect)
        assertEquals(CarelevoStrings.alarm_feat_msg_check_patch_connect, event.message)
        assertEquals(AlarmEvent.ShowToastMessage(CarelevoStrings.alarm_feat_msg_check_patch_connect), event)
        assertNotEquals(AlarmEvent.ShowToastMessage(CarelevoStrings.common_btn_ok), event)
        assertEquals(CarelevoStrings.common_btn_ok, event.copy(message = CarelevoStrings.common_btn_ok).message)
    }
}
