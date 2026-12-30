package app.aaps.pump.carelevo.domain.usecase.alarm.model

import app.aaps.pump.carelevo.domain.type.AlarmCause
import app.aaps.pump.carelevo.domain.type.AlarmType
import app.aaps.pump.carelevo.domain.usecase.CarelevoUseCaseRequest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** Value semantics of the [AlarmClearUseCaseRequest] carrier: defaults, copy and equality. */
internal class AlarmClearUseCaseRequestTest {

    private fun request(): AlarmClearUseCaseRequest =
        AlarmClearUseCaseRequest(
            alarmId = "alarm-1",
            alarmType = AlarmType.ALERT,
            alarmCause = AlarmCause.ALARM_ALERT_OUT_OF_INSULIN
        )

    @Test
    fun optional_resume_and_address_fields_default_to_null() {
        with(request()) {
            assertNull(address)
            assertNull(resumeType)
            assertNull(resumeMode)
        }
    }

    @Test
    fun required_fields_are_carried_verbatim() {
        with(request()) {
            assertEquals("alarm-1", alarmId)
            assertEquals(AlarmType.ALERT, alarmType)
            assertEquals(AlarmCause.ALARM_ALERT_OUT_OF_INSULIN, alarmCause)
        }
    }

    @Test
    fun resume_fields_are_carried_when_supplied() {
        val sut = AlarmClearUseCaseRequest(
            alarmId = "alarm-2",
            alarmType = AlarmType.NOTICE,
            alarmCause = AlarmCause.ALARM_NOTICE_LGS_START,
            address = "AA:BB:CC:DD:EE:FF",
            resumeType = 1,
            resumeMode = 2
        )

        with(sut) {
            assertEquals("AA:BB:CC:DD:EE:FF", address)
            assertEquals(1, resumeType)
            assertEquals(2, resumeMode)
        }
    }

    @Test
    fun is_a_use_case_request() {
        assertIs<CarelevoUseCaseRequest>(request())
    }

    @Test
    fun equal_payloads_are_equal_and_share_a_hash_code() {
        assertEquals(request(), request())
        assertEquals(request().hashCode(), request().hashCode())
    }

    @Test
    fun requests_differing_in_alarm_id_are_not_equal() {
        assertNotEquals(request(), request().copy(alarmId = "alarm-9"))
    }

    @Test
    fun requests_differing_in_resume_mode_are_not_equal() {
        assertNotEquals(request(), request().copy(resumeMode = 4))
    }

    @Test
    fun copy_overrides_only_the_named_field() {
        val copy = request().copy(address = "11:22:33:44:55:66")

        with(copy) {
            assertEquals("11:22:33:44:55:66", address)
            assertEquals("alarm-1", alarmId)
            assertEquals(AlarmType.ALERT, alarmType)
            assertEquals(AlarmCause.ALARM_ALERT_OUT_OF_INSULIN, alarmCause)
            assertNull(resumeType)
            assertNull(resumeMode)
        }
    }

    @Test
    fun toString_exposes_the_alarm_identity() {
        assertContains(request().toString(), "alarm-1")
        assertContains(request().toString(), "ALARM_ALERT_OUT_OF_INSULIN")
    }
}
