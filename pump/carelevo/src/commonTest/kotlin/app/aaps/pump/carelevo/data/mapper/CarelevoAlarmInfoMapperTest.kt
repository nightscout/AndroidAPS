package app.aaps.pump.carelevo.data.mapper

import app.aaps.pump.carelevo.data.model.entities.CarelevoAlarmInfoEntity
import app.aaps.pump.carelevo.domain.model.alarm.CarelevoAlarmInfo
import app.aaps.pump.carelevo.domain.type.AlarmCause
import app.aaps.pump.carelevo.domain.type.AlarmType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure-logic unit tests for the entity <-> domain mappers in `CarelevoAlarmInfoMapper.kt`.
 *
 * Covers both directions, the `Int` <-> [AlarmType] code translation for every tier (including the
 * unknown-code fallback), the nullable `value` branch, and the deliberate `occurrenceCount` loss on
 * the domain -> entity path (the mapper never forwards it, so the entity default of 1 is used).
 */
internal class CarelevoAlarmInfoMapperTest {

    private val created = "2026-07-16T12:00:00.000Z"
    private val updated = "2026-07-16T12:05:00.000Z"

    // region entity -> domain

    @Test
    fun `entity to domain maps every scalar field`() {
        val entity = CarelevoAlarmInfoEntity(
            alarmId = "a-1", alarmType = 0, cause = AlarmCause.ALARM_WARNING_LOW_INSULIN,
            value = 12, createdAt = created, updatedAt = updated, acknowledged = true, occurrenceCount = 4
        )
        val domain = entity.transformToDomainModel()
        assertEquals("a-1", domain.alarmId)
        assertEquals(AlarmType.WARNING, domain.alarmType)
        assertEquals(AlarmCause.ALARM_WARNING_LOW_INSULIN, domain.cause)
        assertEquals(12, domain.value)
        assertEquals(created, domain.createdAt)
        assertEquals(updated, domain.updatedAt)
        assertTrue(domain.isAcknowledged)
        assertEquals(4, domain.occurrenceCount)
    }

    @Test
    fun `entity to domain maps null value`() {
        val entity = CarelevoAlarmInfoEntity(
            "a-2", 2, AlarmCause.ALARM_NOTICE_LOW_INSULIN, value = null, createdAt = created,
            updatedAt = updated, acknowledged = false
        )
        val domain = entity.transformToDomainModel()
        assertNull(domain.value)
        assertFalse(domain.isAcknowledged)
    }

    @Test
    fun `entity to domain applies default occurrenceCount of one`() {
        val entity = CarelevoAlarmInfoEntity(
            "a-3", 1, AlarmCause.ALARM_ALERT_OUT_OF_INSULIN, value = 0, createdAt = created,
            updatedAt = updated, acknowledged = false
        )
        assertEquals(1, entity.transformToDomainModel().occurrenceCount)
    }

    @Test
    fun `entity to domain maps alarmType code 0 to WARNING`() {
        assertEquals(AlarmType.WARNING, alarmEntityWithType(0).transformToDomainModel().alarmType)
    }

    @Test
    fun `entity to domain maps alarmType code 1 to ALERT`() {
        assertEquals(AlarmType.ALERT, alarmEntityWithType(1).transformToDomainModel().alarmType)
    }

    @Test
    fun `entity to domain maps alarmType code 2 to NOTICE`() {
        assertEquals(AlarmType.NOTICE, alarmEntityWithType(2).transformToDomainModel().alarmType)
    }

    @Test
    fun `entity to domain maps alarmType code 3 to UNKNOWN_TYPE`() {
        assertEquals(AlarmType.UNKNOWN_TYPE, alarmEntityWithType(3).transformToDomainModel().alarmType)
    }

    @Test
    fun `entity to domain maps unrecognized alarmType code to UNKNOWN_TYPE`() {
        assertEquals(AlarmType.UNKNOWN_TYPE, alarmEntityWithType(42).transformToDomainModel().alarmType)
    }

    @Test
    fun `entity to domain maps negative alarmType code to UNKNOWN_TYPE`() {
        assertEquals(AlarmType.UNKNOWN_TYPE, alarmEntityWithType(-1).transformToDomainModel().alarmType)
    }

    // endregion

    // region domain -> entity

    @Test
    fun `domain to entity maps every forwarded field`() {
        val domain = CarelevoAlarmInfo(
            alarmId = "d-1", alarmType = AlarmType.ALERT, cause = AlarmCause.ALARM_ALERT_OUT_OF_INSULIN,
            value = 7, createdAt = created, updatedAt = updated, isAcknowledged = true, occurrenceCount = 9
        )
        val entity = domain.transformToEntity()
        assertEquals("d-1", entity.alarmId)
        assertEquals(1, entity.alarmType)
        assertEquals(AlarmCause.ALARM_ALERT_OUT_OF_INSULIN, entity.cause)
        assertEquals(7, entity.value)
        assertEquals(created, entity.createdAt)
        assertEquals(updated, entity.updatedAt)
        assertTrue(entity.acknowledged)
    }

    @Test
    fun `domain to entity maps null value`() {
        val domain = CarelevoAlarmInfo(
            "d-2", AlarmType.WARNING, AlarmCause.ALARM_WARNING_LOW_INSULIN, value = null,
            createdAt = created, updatedAt = updated, isAcknowledged = false
        )
        val entity = domain.transformToEntity()
        assertNull(entity.value)
        assertFalse(entity.acknowledged)
    }

    @Test
    fun `domain to entity does not forward occurrenceCount so entity default of one is used`() {
        val domain = CarelevoAlarmInfo(
            "d-3", AlarmType.NOTICE, AlarmCause.ALARM_NOTICE_LOW_INSULIN, value = null,
            createdAt = created, updatedAt = updated, isAcknowledged = false, occurrenceCount = 5
        )
        assertEquals(1, domain.transformToEntity().occurrenceCount)
    }

    @Test
    fun `domain to entity maps WARNING to code 0`() {
        assertEquals(0, alarmDomainWithType(AlarmType.WARNING).transformToEntity().alarmType)
    }

    @Test
    fun `domain to entity maps ALERT to code 1`() {
        assertEquals(1, alarmDomainWithType(AlarmType.ALERT).transformToEntity().alarmType)
    }

    @Test
    fun `domain to entity maps NOTICE to code 2`() {
        assertEquals(2, alarmDomainWithType(AlarmType.NOTICE).transformToEntity().alarmType)
    }

    @Test
    fun `domain to entity maps UNKNOWN_TYPE to code 3`() {
        assertEquals(3, alarmDomainWithType(AlarmType.UNKNOWN_TYPE).transformToEntity().alarmType)
    }

    // endregion

    // region round trips

    @Test
    fun `entity round trips through domain when occurrenceCount is one`() {
        val entity = CarelevoAlarmInfoEntity(
            "r-1", 1, AlarmCause.ALARM_ALERT_LOW_BATTERY, value = 3, createdAt = created,
            updatedAt = updated, acknowledged = true, occurrenceCount = 1
        )
        assertEquals(entity, entity.transformToDomainModel().transformToEntity())
    }

    @Test
    fun `entity round trip collapses occurrenceCount above one to the default`() {
        val entity = CarelevoAlarmInfoEntity(
            "r-2", 0, AlarmCause.ALARM_WARNING_PUMP_CLOGGED, value = null, createdAt = created,
            updatedAt = updated, acknowledged = false, occurrenceCount = 3
        )
        val back = entity.transformToDomainModel().transformToEntity()
        assertEquals(1, back.occurrenceCount)
        assertEquals(entity.copy(occurrenceCount = 1), back)
    }

    @Test
    fun `domain round trips through entity when tier is known and occurrenceCount is one`() {
        val domain = CarelevoAlarmInfo(
            "r-3", AlarmType.NOTICE, AlarmCause.ALARM_NOTICE_BG_CHECK, value = 5, createdAt = created,
            updatedAt = updated, isAcknowledged = true, occurrenceCount = 1
        )
        assertEquals(domain, domain.transformToEntity().transformToDomainModel())
    }

    // endregion

    private fun alarmEntityWithType(type: Int) = CarelevoAlarmInfoEntity(
        alarmId = "x", alarmType = type, cause = AlarmCause.ALARM_UNKNOWN, value = null,
        createdAt = created, updatedAt = updated, acknowledged = false
    )

    private fun alarmDomainWithType(type: AlarmType) = CarelevoAlarmInfo(
        alarmId = "x", alarmType = type, cause = AlarmCause.ALARM_UNKNOWN, value = null,
        createdAt = created, updatedAt = updated, isAcknowledged = false
    )
}
