package app.aaps.pump.carelevo.command

import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.pump.carelevo.domain.type.AlarmCause
import app.aaps.pump.carelevo.domain.type.AlarmType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Unit tests for the Carelevo activation [CustomCommand] marker classes in
 * [app.aaps.pump.carelevo.command] (CarelevoActivationCommands.kt) and [CmdSafetyCheck].
 *
 * These are pure, dependency-free marker commands routed through the AAPS CommandQueue: no
 * executor delegation happens inside them, so the tests assert their public contract —
 * [CustomCommand.statusDescription], stored constructor arguments and the [CustomCommand] type
 * contract. The commands are queued in memory only, so there is nothing to serialize.
 */
internal class CarelevoActivationCommandsTest {

    // region statusDescription — no-arg markers

    @Test
    fun `CmdNeedleCheck exposes NEEDLE CHECK status`() {
        assertEquals("NEEDLE CHECK", CmdNeedleCheck().statusDescription)
    }

    @Test
    fun `CmdSetBasal exposes SET BASAL status`() {
        assertEquals("SET BASAL", CmdSetBasal().statusDescription)
    }

    @Test
    fun `CmdAdditionalPriming exposes ADDITIONAL PRIMING status`() {
        assertEquals("ADDITIONAL PRIMING", CmdAdditionalPriming().statusDescription)
    }

    @Test
    fun `CmdDiscard exposes DISCARD PATCH status`() {
        assertEquals("DISCARD PATCH", CmdDiscard().statusDescription)
    }

    @Test
    fun `CmdPumpResume exposes PUMP RESUME status`() {
        assertEquals("PUMP RESUME", CmdPumpResume().statusDescription)
    }

    @Test
    fun `CmdSafetyCheck exposes SAFETY CHECK status`() {
        assertEquals("SAFETY CHECK", CmdSafetyCheck().statusDescription)
    }

    // endregion

    // region statusDescription + stored args — parameterized markers

    @Test
    fun `CmdPumpStop exposes PUMP STOP status and stores durationMin`() {
        val cmd = CmdPumpStop(durationMin = 30)
        assertEquals("PUMP STOP", cmd.statusDescription)
        assertEquals(30, cmd.durationMin)
    }

    @Test
    fun `CmdPumpStop stores zero and negative durations verbatim`() {
        assertEquals(0, CmdPumpStop(0).durationMin)
        assertEquals(-1, CmdPumpStop(-1).durationMin)
    }

    @Test
    fun `CmdTimeZoneUpdate exposes TIMEZONE UPDATE status and stores insulinAmount`() {
        val cmd = CmdTimeZoneUpdate(insulinAmount = 42)
        assertEquals("TIMEZONE UPDATE", cmd.statusDescription)
        assertEquals(42, cmd.insulinAmount)
    }

    @Test
    fun `CmdUpdateMaxBolus exposes UPDATE MAX BOLUS status and stores maxBolusDose`() {
        val cmd = CmdUpdateMaxBolus(maxBolusDose = 12.5)
        assertEquals("UPDATE MAX BOLUS", cmd.statusDescription)
        assertEquals(12.5, cmd.maxBolusDose)
    }

    @Test
    fun `CmdUpdateLowInsulinNotice exposes UPDATE LOW INSULIN NOTICE status and stores the amount`() {
        val cmd = CmdUpdateLowInsulinNotice(amountUnits = 6)
        assertEquals("UPDATE LOW INSULIN NOTICE", cmd.statusDescription)
        assertEquals(6, cmd.amountUnits)
    }

    @Test
    fun `CmdUpdateExpiredThreshold exposes UPDATE EXPIRY THRESHOLD status and stores hours`() {
        val cmd = CmdUpdateExpiredThreshold(hours = 4)
        assertEquals("UPDATE EXPIRY THRESHOLD", cmd.statusDescription)
        assertEquals(4, cmd.hours)
    }

    @Test
    fun `CmdUpdateBuzzer exposes UPDATE BUZZER status and stores on true`() {
        val cmd = CmdUpdateBuzzer(on = true)
        assertEquals("UPDATE BUZZER", cmd.statusDescription)
        assertTrue(cmd.on)
    }

    @Test
    fun `CmdUpdateBuzzer stores on false`() {
        assertFalse(CmdUpdateBuzzer(on = false).on)
    }

    @Test
    fun `CmdAlarmClear exposes ALARM CLEAR status and stores alarm fields`() {
        val cmd = CmdAlarmClear(
            alarmId = "alarm-1",
            alarmType = AlarmType.ALERT,
            alarmCause = AlarmCause.ALARM_ALERT_OUT_OF_INSULIN
        )
        assertEquals("ALARM CLEAR", cmd.statusDescription)
        assertEquals("alarm-1", cmd.alarmId)
        assertEquals(AlarmType.ALERT, cmd.alarmType)
        assertEquals(AlarmCause.ALARM_ALERT_OUT_OF_INSULIN, cmd.alarmCause)
    }

    @Test
    fun `CmdAlarmClearPatchDiscard exposes ALARM CLEAR PATCH DISCARD status and stores alarm fields`() {
        val cmd = CmdAlarmClearPatchDiscard(
            alarmId = "alarm-9",
            alarmType = AlarmType.WARNING,
            alarmCause = AlarmCause.ALARM_WARNING_PUMP_CLOGGED
        )
        assertEquals("ALARM CLEAR PATCH DISCARD", cmd.statusDescription)
        assertEquals("alarm-9", cmd.alarmId)
        assertEquals(AlarmType.WARNING, cmd.alarmType)
        assertEquals(AlarmCause.ALARM_WARNING_PUMP_CLOGGED, cmd.alarmCause)
    }

    // endregion

    // region CustomCommand / Serializable type contract

    @Test
    fun `every activation command is a CustomCommand`() {
        val commands: List<CustomCommand> = listOf(
            CmdNeedleCheck(),
            CmdSetBasal(),
            CmdAdditionalPriming(),
            CmdDiscard(),
            CmdPumpStop(30),
            CmdPumpResume(),
            CmdTimeZoneUpdate(1),
            CmdUpdateMaxBolus(1.0),
            CmdUpdateLowInsulinNotice(1),
            CmdUpdateExpiredThreshold(1),
            CmdUpdateBuzzer(true),
            CmdAlarmClear("a", AlarmType.ALERT, AlarmCause.ALARM_ALERT_OUT_OF_INSULIN),
            CmdAlarmClearPatchDiscard("a", AlarmType.WARNING, AlarmCause.ALARM_WARNING_PUMP_CLOGGED),
            CmdSafetyCheck()
        )
        commands.forEach { assertIs<CustomCommand>(it) }
    }

}
