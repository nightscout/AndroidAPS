package app.aaps.pump.carelevo.data.mapper

import app.aaps.pump.carelevo.data.model.entities.CarelevoUserSettingInfoEntity
import app.aaps.pump.carelevo.domain.model.userSetting.CarelevoUserSettingInfoDomainModel
import app.aaps.pump.carelevo.ext.parseIsoInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class CarelevoUserSettingInfoMapperTest {

    // Canonical ISO-8601 strings (Joda Instant.toString() form) so the entity round-trip is exact.
    private val createdAtStr = "2024-03-10T12:00:00.000+02:00"
    private val updatedAtStr = "2024-03-11T18:45:15.250+02:00"

    private fun fullEntity() = CarelevoUserSettingInfoEntity(
        createdAt = createdAtStr,
        updatedAt = updatedAtStr,
        lowInsulinNoticeAmount = 30,
        maxBasalSpeed = 2.5,
        maxBolusDose = 15.0,
        needLowInsulinNoticeAmountSyncPatch = true,
        needMaxBasalSpeedSyncPatch = false,
        needMaxBolusDoseSyncPatch = true
    )

    private fun fullDomain() = CarelevoUserSettingInfoDomainModel(
        createdAt = parseIsoInstant(createdAtStr),
        updatedAt = parseIsoInstant(updatedAtStr),
        lowInsulinNoticeAmount = 30,
        maxBasalSpeed = 2.5,
        maxBolusDose = 15.0,
        needLowInsulinNoticeAmountSyncPatch = true,
        needMaxBasalSpeedSyncPatch = false,
        needMaxBolusDoseSyncPatch = true
    )

    // ---------- Entity -> Domain ----------

    @Test
    fun `entity to domain maps every scalar field`() {
        val d = fullEntity().transformToCarelevoUserSettingInfoDomainModel()
        assertEquals(30, d.lowInsulinNoticeAmount)
        assertEquals(2.5, d.maxBasalSpeed)
        assertEquals(15.0, d.maxBolusDose)
        assertTrue(d.needLowInsulinNoticeAmountSyncPatch)
        assertFalse(d.needMaxBasalSpeedSyncPatch)
        assertTrue(d.needMaxBolusDoseSyncPatch)
    }

    @Test
    fun `entity to domain parses createdAt and updatedAt strings`() {
        val d = fullEntity().transformToCarelevoUserSettingInfoDomainModel()
        assertEquals(parseIsoInstant(createdAtStr), d.createdAt)
        assertEquals(parseIsoInstant(updatedAtStr), d.updatedAt)
        assertEquals(parseIsoInstant(updatedAtStr), d.updatedAt)
    }

    @Test
    fun `entity to domain preserves null optionals and default false flags`() {
        val minimal = CarelevoUserSettingInfoEntity(createdAt = createdAtStr, updatedAt = updatedAtStr)
        val d = minimal.transformToCarelevoUserSettingInfoDomainModel()
        assertNull(d.lowInsulinNoticeAmount)
        assertNull(d.maxBasalSpeed)
        assertNull(d.maxBolusDose)
        assertFalse(d.needLowInsulinNoticeAmountSyncPatch)
        assertFalse(d.needMaxBasalSpeedSyncPatch)
        assertFalse(d.needMaxBolusDoseSyncPatch)
    }

    @Test
    fun `entity to domain throws on unparseable createdAt`() {
        val bad = CarelevoUserSettingInfoEntity(createdAt = "nope", updatedAt = updatedAtStr)
        assertFailsWith<IllegalArgumentException> { bad.transformToCarelevoUserSettingInfoDomainModel() }
    }

    @Test
    fun `entity to domain throws on unparseable updatedAt`() {
        val bad = CarelevoUserSettingInfoEntity(createdAt = createdAtStr, updatedAt = "")
        assertFailsWith<IllegalArgumentException> { bad.transformToCarelevoUserSettingInfoDomainModel() }
    }

    // ---------- Domain -> Entity ----------

    @Test
    fun `domain to entity maps every scalar field`() {
        val e = fullDomain().transformToCarelevoUserSettingInfoEntity()
        assertEquals(30, e.lowInsulinNoticeAmount)
        assertEquals(2.5, e.maxBasalSpeed)
        assertEquals(15.0, e.maxBolusDose)
        assertTrue(e.needLowInsulinNoticeAmountSyncPatch)
        assertFalse(e.needMaxBasalSpeedSyncPatch)
        assertTrue(e.needMaxBolusDoseSyncPatch)
    }

    @Test
    fun `domain to entity serializes dates via toString`() {
        val domain = fullDomain()
        val e = domain.transformToCarelevoUserSettingInfoEntity()
        assertEquals(domain.createdAt.toString(), e.createdAt)
        assertEquals(domain.updatedAt.toString(), e.updatedAt)
        // Instant writes UTC, so a value stored with a local offset comes back normalised - the text
        // changes, the instant does not. Compare the instant, which is what the round trip must keep.
        assertEquals(parseIsoInstant(createdAtStr), parseIsoInstant(e.createdAt))
        assertEquals(parseIsoInstant(updatedAtStr), parseIsoInstant(e.updatedAt))
    }

    @Test
    fun `domain to entity preserves null optionals and default false flags`() {
        val minimal = CarelevoUserSettingInfoDomainModel(
            createdAt = parseIsoInstant(createdAtStr),
            updatedAt = parseIsoInstant(updatedAtStr)
        )
        val e = minimal.transformToCarelevoUserSettingInfoEntity()
        assertNull(e.lowInsulinNoticeAmount)
        assertNull(e.maxBasalSpeed)
        assertNull(e.maxBolusDose)
        assertFalse(e.needLowInsulinNoticeAmountSyncPatch)
        assertFalse(e.needMaxBasalSpeedSyncPatch)
        assertFalse(e.needMaxBolusDoseSyncPatch)
    }

    // ---------- Round trips ----------

    @Test
    fun `round trip domain to entity to domain preserves values`() {
        val original = fullDomain()
        val result = original.transformToCarelevoUserSettingInfoEntity().transformToCarelevoUserSettingInfoDomainModel()
        assertEquals(original.createdAt, result.createdAt)
        assertEquals(original.updatedAt, result.updatedAt)
        assertEquals(original, result.copy(createdAt = original.createdAt, updatedAt = original.updatedAt))
    }

    @Test
    fun `round trip entity to domain to entity preserves instants and values`() {
        val original = fullEntity()
        val result = original.transformToCarelevoUserSettingInfoDomainModel().transformToCarelevoUserSettingInfoEntity()
        // Every non-date field survives the cycle byte for byte.
        assertEquals(original, result.copy(createdAt = original.createdAt, updatedAt = original.updatedAt))
        // The dates survive as instants. The text is rewritten to UTC because that is what
        // Instant.toString does, so an entity stored with a local offset does not come back verbatim.
        assertEquals(parseIsoInstant(original.createdAt), parseIsoInstant(result.createdAt))
        assertEquals(parseIsoInstant(original.updatedAt), parseIsoInstant(result.updatedAt))
    }

    @Test
    fun `sync flags map with inverted pattern`() {
        val e = fullEntity().copy(
            needLowInsulinNoticeAmountSyncPatch = false,
            needMaxBasalSpeedSyncPatch = true,
            needMaxBolusDoseSyncPatch = false
        )
        val d = e.transformToCarelevoUserSettingInfoDomainModel()
        assertFalse(d.needLowInsulinNoticeAmountSyncPatch)
        assertTrue(d.needMaxBasalSpeedSyncPatch)
        assertFalse(d.needMaxBolusDoseSyncPatch)
    }

    @Test
    fun `zero and negative numeric values pass through unchanged`() {
        val e = fullEntity().copy(lowInsulinNoticeAmount = 0, maxBasalSpeed = 0.0, maxBolusDose = -1.5)
        val d = e.transformToCarelevoUserSettingInfoDomainModel()
        assertEquals(0, d.lowInsulinNoticeAmount)
        assertEquals(0.0, d.maxBasalSpeed)
        assertEquals(-1.5, d.maxBolusDose)
    }
}
