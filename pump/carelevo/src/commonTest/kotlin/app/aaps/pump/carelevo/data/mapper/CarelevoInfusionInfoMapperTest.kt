package app.aaps.pump.carelevo.data.mapper

import app.aaps.pump.carelevo.data.model.entities.CarelevoBasalInfusionInfoEntity
import app.aaps.pump.carelevo.data.model.entities.CarelevoBasalSegmentInfusionInfoEntity
import app.aaps.pump.carelevo.data.model.entities.CarelevoExtendBolusInfusionInfoEntity
import app.aaps.pump.carelevo.data.model.entities.CarelevoImmeBolusInfusionInfoEntity
import app.aaps.pump.carelevo.data.model.entities.CarelevoInfusionInfoEntity
import app.aaps.pump.carelevo.data.model.entities.CarelevoTempBasalInfusionInfoEntity
import app.aaps.pump.carelevo.domain.model.infusion.CarelevoBasalInfusionInfoDomainModel
import app.aaps.pump.carelevo.domain.model.infusion.CarelevoBasalSegmentInfusionInfoDomainModel
import app.aaps.pump.carelevo.domain.model.infusion.CarelevoExtendBolusInfusionInfoDomainModel
import app.aaps.pump.carelevo.domain.model.infusion.CarelevoImmeBolusInfusionInfoDomainModel
import app.aaps.pump.carelevo.domain.model.infusion.CarelevoInfusionInfoDomainModel
import app.aaps.pump.carelevo.domain.model.infusion.CarelevoTempBasalInfusionInfoDomainModel
import app.aaps.pump.carelevo.ext.parseIsoInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Pure-logic unit tests for the entity <-> domain mappers in `CarelevoInfusionInfoMapper.kt`.
 *
 * Timestamp handling: entity strings are canonical ISO-8601 in UTC so that a
 * `String -> Instant.parse -> Instant.toString -> String` round trip is stable and the produced
 * Instant is an absolute point in time, so no zone is involved on either side of the mapping.
 */
internal class CarelevoInfusionInfoMapperTest {

    private val createdStr = "2026-07-16T12:30:45.123Z"
    private val updatedStr = "2026-07-16T13:31:46.456Z"
    private val createdDt = Instant.parse(createdStr)
    private val updatedDt = Instant.parse(updatedStr)

    // region BasalSegment

    @Test
    fun `basal segment entity to domain maps every field`() {
        val entity = CarelevoBasalSegmentInfusionInfoEntity(
            createdAt = createdStr, updatedAt = updatedStr, startTime = 60, endTime = 120, speed = 1.25
        )
        val domain = entity.transformToCarelevoBasalSegmentInfusionInfoDomainModel()
        assertEquals(parseIsoInstant(createdStr), domain.createdAt)
        assertEquals(parseIsoInstant(updatedStr), domain.updatedAt)
        assertEquals(60, domain.startTime)
        assertEquals(120, domain.endTime)
        assertEquals(1.25, domain.speed)
    }

    @Test
    fun `basal segment domain to entity maps every field and serializes timestamps`() {
        val domain = CarelevoBasalSegmentInfusionInfoDomainModel(
            createdAt = createdDt, updatedAt = updatedDt, startTime = 0, endTime = 30, speed = 0.5
        )
        val entity = domain.transformToCarelevoBasalSegmentInfusionInfoEntity()
        assertEquals(createdDt.toString(), entity.createdAt)
        assertEquals(updatedDt.toString(), entity.updatedAt)
        assertEquals(0, entity.startTime)
        assertEquals(30, entity.endTime)
        assertEquals(0.5, entity.speed)
    }

    @Test
    fun `basal segment entity round trips through domain`() {
        val entity = CarelevoBasalSegmentInfusionInfoEntity(createdStr, updatedStr, 15, 45, 2.0)
        val back = entity.transformToCarelevoBasalSegmentInfusionInfoDomainModel()
            .transformToCarelevoBasalSegmentInfusionInfoEntity()
        assertEquals(entity, back)
    }

    // endregion

    // region Basal

    @Test
    fun `basal entity to domain maps scalar fields and segment list`() {
        val entity = CarelevoBasalInfusionInfoEntity(
            infusionId = "inf-1", address = "AA:BB", mode = 1,
            createdAt = createdStr, updatedAt = updatedStr,
            segments = listOf(
                CarelevoBasalSegmentInfusionInfoEntity(createdStr, updatedStr, 0, 60, 1.0),
                CarelevoBasalSegmentInfusionInfoEntity(createdStr, updatedStr, 60, 120, 2.0)
            ),
            isStop = false
        )
        val domain = entity.transformToCarelevoBasalInfusionInfoDomainModel()
        assertEquals("inf-1", domain.infusionId)
        assertEquals("AA:BB", domain.address)
        assertEquals(1, domain.mode)
        assertEquals(parseIsoInstant(createdStr), domain.createdAt)
        assertEquals(parseIsoInstant(updatedStr), domain.updatedAt)
        assertFalse(domain.isStop)
        assertEquals(2, domain.segments.size)
        assertEquals(1.0, domain.segments[0].speed)
        assertEquals(2.0, domain.segments[1].speed)
    }

    @Test
    fun `basal entity to domain with empty segment list`() {
        val entity = CarelevoBasalInfusionInfoEntity(
            "inf-2", "CC:DD", 0, createdStr, updatedStr, emptyList(), isStop = true
        )
        val domain = entity.transformToCarelevoBasalInfusionInfoDomainModel()
        assertTrue(domain.segments.isEmpty())
        assertTrue(domain.isStop)
    }

    @Test
    fun `basal domain to entity maps scalar fields and segment list`() {
        val domain = CarelevoBasalInfusionInfoDomainModel(
            infusionId = "inf-3", address = "EE:FF", mode = 1,
            createdAt = createdDt, updatedAt = updatedDt,
            segments = listOf(CarelevoBasalSegmentInfusionInfoDomainModel(createdDt, updatedDt, 0, 90, 3.0)),
            isStop = false
        )
        val entity = domain.transformToCarelevoBasalInfusionInfoEntity()
        assertEquals("inf-3", entity.infusionId)
        assertEquals("EE:FF", entity.address)
        assertEquals(1, entity.mode)
        assertEquals(createdDt.toString(), entity.createdAt)
        assertEquals(updatedDt.toString(), entity.updatedAt)
        assertFalse(entity.isStop)
        assertEquals(1, entity.segments.size)
        assertEquals(3.0, entity.segments[0].speed)
    }

    @Test
    fun `basal entity round trips through domain`() {
        val entity = CarelevoBasalInfusionInfoEntity(
            "inf-4", "11:22", 1, createdStr, updatedStr,
            listOf(CarelevoBasalSegmentInfusionInfoEntity(createdStr, updatedStr, 0, 60, 1.5)),
            isStop = true
        )
        val back = entity.transformToCarelevoBasalInfusionInfoDomainModel()
            .transformToCarelevoBasalInfusionInfoEntity()
        assertEquals(entity, back)
    }

    // endregion

    // region TempBasal

    @Test
    fun `temp basal entity to domain with all optionals present`() {
        val entity = CarelevoTempBasalInfusionInfoEntity(
            infusionId = "t-1", address = "AA", mode = 2,
            createdAt = createdStr, updatedAt = updatedStr,
            percent = 150, speed = 2.5, infusionDurationMin = 30
        )
        val domain = entity.transformToCarelevoTempBasalInfusionInfoDomainModel()
        assertEquals("t-1", domain.infusionId)
        assertEquals("AA", domain.address)
        assertEquals(2, domain.mode)
        assertEquals(150, domain.percent)
        assertEquals(2.5, domain.speed)
        assertEquals(30, domain.infusionDurationMin)
    }

    @Test
    fun `temp basal entity to domain with all optionals null`() {
        val entity = CarelevoTempBasalInfusionInfoEntity(
            "t-2", "BB", 2, createdStr, updatedStr, percent = null, speed = null, infusionDurationMin = null
        )
        val domain = entity.transformToCarelevoTempBasalInfusionInfoDomainModel()
        assertNull(domain.percent)
        assertNull(domain.speed)
        assertNull(domain.infusionDurationMin)
    }

    @Test
    fun `temp basal domain to entity with all optionals present`() {
        val domain = CarelevoTempBasalInfusionInfoDomainModel(
            infusionId = "t-3", address = "CC", mode = 2,
            createdAt = createdDt, updatedAt = updatedDt,
            percent = 80, speed = 1.1, infusionDurationMin = 60
        )
        val entity = domain.transformToCarelevoTempBasalInfusionInfoEntity()
        assertEquals("t-3", entity.infusionId)
        assertEquals(createdDt.toString(), entity.createdAt)
        assertEquals(updatedDt.toString(), entity.updatedAt)
        assertEquals(80, entity.percent)
        assertEquals(1.1, entity.speed)
        assertEquals(60, entity.infusionDurationMin)
    }

    @Test
    fun `temp basal domain to entity with all optionals null`() {
        val domain = CarelevoTempBasalInfusionInfoDomainModel(
            "t-4", "DD", 2, createdDt, updatedDt, percent = null, speed = null, infusionDurationMin = null
        )
        val entity = domain.transformToCarelevoTempBasalInfusionInfoEntity()
        assertNull(entity.percent)
        assertNull(entity.speed)
        assertNull(entity.infusionDurationMin)
    }

    @Test
    fun `temp basal entity round trips through domain`() {
        val entity = CarelevoTempBasalInfusionInfoEntity("t-5", "EE", 2, createdStr, updatedStr, 200, 3.0, 45)
        val back = entity.transformToCarelevoTempBasalInfusionInfoDomainModel()
            .transformToCarelevoTempBasalInfusionInfoEntity()
        assertEquals(entity, back)
    }

    // endregion

    // region ImmeBolus

    @Test
    fun `imme bolus entity to domain with optionals present`() {
        val entity = CarelevoImmeBolusInfusionInfoEntity(
            infusionId = "i-1", address = "AA", mode = 3,
            createdAt = createdStr, updatedAt = updatedStr,
            volume = 4.5, infusionDurationSeconds = 90
        )
        val domain = entity.transformToCarelevoImmeBolusInfusionInfoDomainModel()
        assertEquals("i-1", domain.infusionId)
        assertEquals(3, domain.mode)
        assertEquals(4.5, domain.volume)
        assertEquals(90, domain.infusionDurationSeconds)
    }

    @Test
    fun `imme bolus entity to domain with optionals null`() {
        val entity = CarelevoImmeBolusInfusionInfoEntity("i-2", "BB", 3, createdStr, updatedStr, null, null)
        val domain = entity.transformToCarelevoImmeBolusInfusionInfoDomainModel()
        assertNull(domain.volume)
        assertNull(domain.infusionDurationSeconds)
    }

    @Test
    fun `imme bolus domain to entity with optionals present`() {
        val domain = CarelevoImmeBolusInfusionInfoDomainModel(
            "i-3", "CC", 3, createdDt, updatedDt, volume = 2.0, infusionDurationSeconds = 30
        )
        val entity = domain.transformToCarelevoImmeBolusInfusionInfoEntity()
        assertEquals(createdDt.toString(), entity.createdAt)
        assertEquals(2.0, entity.volume)
        assertEquals(30, entity.infusionDurationSeconds)
    }

    @Test
    fun `imme bolus domain to entity with optionals null`() {
        val domain = CarelevoImmeBolusInfusionInfoDomainModel("i-4", "DD", 3, createdDt, updatedDt, null, null)
        val entity = domain.transformToCarelevoImmeBolusInfusionInfoEntity()
        assertNull(entity.volume)
        assertNull(entity.infusionDurationSeconds)
    }

    @Test
    fun `imme bolus entity round trips through domain`() {
        val entity = CarelevoImmeBolusInfusionInfoEntity("i-5", "EE", 3, createdStr, updatedStr, 5.0, 120)
        val back = entity.transformToCarelevoImmeBolusInfusionInfoDomainModel()
            .transformToCarelevoImmeBolusInfusionInfoEntity()
        assertEquals(entity, back)
    }

    // endregion

    // region ExtendBolus

    @Test
    fun `extend bolus entity to domain with optionals present`() {
        val entity = CarelevoExtendBolusInfusionInfoEntity(
            infusionId = "e-1", address = "AA", mode = 5,
            createdAt = createdStr, updatedAt = updatedStr,
            volume = 6.0, speed = 1.0, infusionDurationMin = 120
        )
        val domain = entity.transformToCarelevoExtendBolusInfusionInfoDomainModel()
        assertEquals(5, domain.mode)
        assertEquals(6.0, domain.volume)
        assertEquals(1.0, domain.speed)
        assertEquals(120, domain.infusionDurationMin)
    }

    @Test
    fun `extend bolus entity to domain with optionals null`() {
        val entity = CarelevoExtendBolusInfusionInfoEntity("e-2", "BB", 5, createdStr, updatedStr, null, null, null)
        val domain = entity.transformToCarelevoExtendBolusInfusionInfoDomainModel()
        assertNull(domain.volume)
        assertNull(domain.speed)
        assertNull(domain.infusionDurationMin)
    }

    @Test
    fun `extend bolus domain to entity with optionals present`() {
        val domain = CarelevoExtendBolusInfusionInfoDomainModel(
            "e-3", "CC", 5, createdDt, updatedDt, volume = 3.5, speed = 0.75, infusionDurationMin = 90
        )
        val entity = domain.transformToCarelevoExtendBolusInfusionInfoEntity()
        assertEquals(updatedDt.toString(), entity.updatedAt)
        assertEquals(3.5, entity.volume)
        assertEquals(0.75, entity.speed)
        assertEquals(90, entity.infusionDurationMin)
    }

    @Test
    fun `extend bolus domain to entity with optionals null`() {
        val domain = CarelevoExtendBolusInfusionInfoDomainModel("e-4", "DD", 5, createdDt, updatedDt, null, null, null)
        val entity = domain.transformToCarelevoExtendBolusInfusionInfoEntity()
        assertNull(entity.volume)
        assertNull(entity.speed)
        assertNull(entity.infusionDurationMin)
    }

    @Test
    fun `extend bolus entity round trips through domain`() {
        val entity = CarelevoExtendBolusInfusionInfoEntity("e-5", "EE", 5, createdStr, updatedStr, 7.0, 1.25, 180)
        val back = entity.transformToCarelevoExtendBolusInfusionInfoDomainModel()
            .transformToCarelevoExtendBolusInfusionInfoEntity()
        assertEquals(entity, back)
    }

    // endregion

    // region Container (CarelevoInfusionInfo)

    @Test
    fun `infusion info entity to domain with all sub-infusions null`() {
        val domain = CarelevoInfusionInfoEntity().transformToCarelevoInfusionInfoDomainModel()
        assertNull(domain.basalInfusionInfo)
        assertNull(domain.tempBasalInfusionInfo)
        assertNull(domain.immeBolusInfusionInfo)
        assertNull(domain.extendBolusInfusionInfo)
    }

    @Test
    fun `infusion info entity to domain with all sub-infusions present`() {
        val entity = CarelevoInfusionInfoEntity(
            basalInfusionInfo = CarelevoBasalInfusionInfoEntity("b", "A", 1, createdStr, updatedStr, emptyList(), false),
            tempBasalInfusionInfo = CarelevoTempBasalInfusionInfoEntity("t", "A", 2, createdStr, updatedStr, 100, 1.0, 30),
            immeBolusInfusionInfo = CarelevoImmeBolusInfusionInfoEntity("i", "A", 3, createdStr, updatedStr, 2.0, 60),
            extendBolusInfusionInfo = CarelevoExtendBolusInfusionInfoEntity("e", "A", 5, createdStr, updatedStr, 3.0, 0.5, 90)
        )
        val domain = entity.transformToCarelevoInfusionInfoDomainModel()
        assertEquals("b", domain.basalInfusionInfo?.infusionId)
        assertEquals("t", domain.tempBasalInfusionInfo?.infusionId)
        assertEquals("i", domain.immeBolusInfusionInfo?.infusionId)
        assertEquals("e", domain.extendBolusInfusionInfo?.infusionId)
    }

    @Test
    fun `infusion info entity to domain with only temp basal present`() {
        val entity = CarelevoInfusionInfoEntity(
            tempBasalInfusionInfo = CarelevoTempBasalInfusionInfoEntity("t", "A", 2, createdStr, updatedStr)
        )
        val domain = entity.transformToCarelevoInfusionInfoDomainModel()
        assertNull(domain.basalInfusionInfo)
        assertNotNull(domain.tempBasalInfusionInfo)
        assertNull(domain.immeBolusInfusionInfo)
        assertNull(domain.extendBolusInfusionInfo)
    }

    @Test
    fun `infusion info domain to entity with all sub-infusions null`() {
        val entity = CarelevoInfusionInfoDomainModel().transformToCarelevoInfusionInfoEntity()
        assertNull(entity.basalInfusionInfo)
        assertNull(entity.tempBasalInfusionInfo)
        assertNull(entity.immeBolusInfusionInfo)
        assertNull(entity.extendBolusInfusionInfo)
    }

    @Test
    fun `infusion info domain to entity with all sub-infusions present`() {
        val domain = CarelevoInfusionInfoDomainModel(
            basalInfusionInfo = CarelevoBasalInfusionInfoDomainModel("b", "A", 1, createdDt, updatedDt, emptyList(), false),
            tempBasalInfusionInfo = CarelevoTempBasalInfusionInfoDomainModel("t", "A", 2, createdDt, updatedDt, 100, 1.0, 30),
            immeBolusInfusionInfo = CarelevoImmeBolusInfusionInfoDomainModel("i", "A", 3, createdDt, updatedDt, 2.0, 60),
            extendBolusInfusionInfo = CarelevoExtendBolusInfusionInfoDomainModel("e", "A", 5, createdDt, updatedDt, 3.0, 0.5, 90)
        )
        val entity = domain.transformToCarelevoInfusionInfoEntity()
        assertEquals("b", entity.basalInfusionInfo?.infusionId)
        assertEquals("t", entity.tempBasalInfusionInfo?.infusionId)
        assertEquals("i", entity.immeBolusInfusionInfo?.infusionId)
        assertEquals("e", entity.extendBolusInfusionInfo?.infusionId)
    }

    @Test
    fun `infusion info domain to entity with only extend bolus present`() {
        val domain = CarelevoInfusionInfoDomainModel(
            extendBolusInfusionInfo = CarelevoExtendBolusInfusionInfoDomainModel("e", "A", 5, createdDt, updatedDt)
        )
        val entity = domain.transformToCarelevoInfusionInfoEntity()
        assertNull(entity.basalInfusionInfo)
        assertNull(entity.tempBasalInfusionInfo)
        assertNull(entity.immeBolusInfusionInfo)
        assertNotNull(entity.extendBolusInfusionInfo)
    }

    @Test
    fun `infusion info entity round trips through domain when fully populated`() {
        val entity = CarelevoInfusionInfoEntity(
            basalInfusionInfo = CarelevoBasalInfusionInfoEntity(
                "b", "A", 1, createdStr, updatedStr,
                listOf(CarelevoBasalSegmentInfusionInfoEntity(createdStr, updatedStr, 0, 60, 1.0)), false
            ),
            tempBasalInfusionInfo = CarelevoTempBasalInfusionInfoEntity("t", "A", 2, createdStr, updatedStr, 100, 1.0, 30),
            immeBolusInfusionInfo = CarelevoImmeBolusInfusionInfoEntity("i", "A", 3, createdStr, updatedStr, 2.0, 60),
            extendBolusInfusionInfo = CarelevoExtendBolusInfusionInfoEntity("e", "A", 5, createdStr, updatedStr, 3.0, 0.5, 90)
        )
        val back = entity.transformToCarelevoInfusionInfoDomainModel().transformToCarelevoInfusionInfoEntity()
        assertEquals(entity, back)
    }

    @Test
    fun `empty infusion info entity round trips to empty`() {
        val entity = CarelevoInfusionInfoEntity()
        val back = entity.transformToCarelevoInfusionInfoDomainModel().transformToCarelevoInfusionInfoEntity()
        assertEquals(entity, back)
    }

    // endregion
}
