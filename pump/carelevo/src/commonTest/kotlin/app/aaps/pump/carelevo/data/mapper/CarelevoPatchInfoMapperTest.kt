package app.aaps.pump.carelevo.data.mapper

import app.aaps.pump.carelevo.data.model.entities.CarelevoPatchInfoEntity
import app.aaps.pump.carelevo.domain.model.patch.CarelevoPatchInfoDomainModel
import app.aaps.pump.carelevo.ext.parseIsoInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class CarelevoPatchInfoMapperTest {

    // Canonical ISO-8601 strings (Joda Instant.toString() form: yyyy-MM-ddTHH:mm:ss.SSSZZ).
    // Using canonical form makes the entity round-trip (parse -> toString) exact.
    private val createdAtStr = "2024-01-15T10:30:00.000+02:00"
    private val updatedAtStr = "2024-02-20T08:15:30.500+02:00"

    private fun fullEntity() = CarelevoPatchInfoEntity(
        address = "AA:BB:CC:DD:EE:FF",
        createdAt = createdAtStr,
        updatedAt = updatedAtStr,
        manufactureNumber = "MFG-123",
        firmwareVersion = "1.2.3",
        bootDateTime = "2024-01-15T09:00:00",
        bootDateTimeUtcMillis = 1705309200000L,
        modelName = "CareLevo-X",
        insulinAmount = 300,
        insulinRemain = 145.5,
        thresholdInsulinRemain = 20,
        thresholdExpiry = 116,
        thresholdMaxBasalSpeed = 2.5,
        thresholdMaxBolusDose = 15.0,
        checkSafety = true,
        checkNeedle = false,
        needleFailedCount = 3,
        isConnected = true,
        needDiscard = false,
        isDiscard = true,
        isExtended = false,
        isValid = true,
        isStopped = false,
        stopMinutes = 42,
        stopMode = 2,
        isForceStopped = true,
        runningMinutes = 1234,
        infusedTotalBasalAmount = 12.34,
        infusedTotalBolusAmount = 56.78,
        pumpState = 5,
        mode = 1,
        bolusActionSeq = 7
    )

    private fun fullDomain() = CarelevoPatchInfoDomainModel(
        address = "AA:BB:CC:DD:EE:FF",
        createdAt = parseIsoInstant(createdAtStr),
        updatedAt = parseIsoInstant(updatedAtStr),
        manufactureNumber = "MFG-123",
        firmwareVersion = "1.2.3",
        bootDateTime = "2024-01-15T09:00:00",
        bootDateTimeUtcMillis = 1705309200000L,
        modelName = "CareLevo-X",
        insulinAmount = 300,
        insulinRemain = 145.5,
        thresholdInsulinRemain = 20,
        thresholdExpiry = 116,
        thresholdMaxBasalSpeed = 2.5,
        thresholdMaxBolusDose = 15.0,
        checkSafety = true,
        checkNeedle = false,
        needleFailedCount = 3,
        isConnected = true,
        needDiscard = false,
        isDiscard = true,
        isExtended = false,
        isValid = true,
        isStopped = false,
        stopMinutes = 42,
        stopMode = 2,
        isForceStopped = true,
        runningMinutes = 1234,
        infusedTotalBasalAmount = 12.34,
        infusedTotalBolusAmount = 56.78,
        pumpState = 5,
        mode = 1,
        bolusActionSeq = 7
    )

    // ---------- Entity -> Domain ----------

    @Test
    fun `entity to domain maps every scalar field`() {
        val d = fullEntity().transformToCarelevoPatchInfoDomainModel()
        assertEquals("AA:BB:CC:DD:EE:FF", d.address)
        assertEquals("MFG-123", d.manufactureNumber)
        assertEquals("1.2.3", d.firmwareVersion)
        assertEquals("2024-01-15T09:00:00", d.bootDateTime)
        assertEquals(1705309200000L, d.bootDateTimeUtcMillis)
        assertEquals("CareLevo-X", d.modelName)
        assertEquals(300, d.insulinAmount)
        assertEquals(145.5, d.insulinRemain)
        assertEquals(20, d.thresholdInsulinRemain)
        assertEquals(116, d.thresholdExpiry)
        assertEquals(2.5, d.thresholdMaxBasalSpeed)
        assertEquals(15.0, d.thresholdMaxBolusDose)
        assertEquals(true, d.checkSafety)
        assertEquals(false, d.checkNeedle)
        assertEquals(3, d.needleFailedCount)
        assertEquals(true, d.isConnected)
        assertEquals(false, d.needDiscard)
        assertEquals(true, d.isDiscard)
        assertEquals(false, d.isExtended)
        assertEquals(true, d.isValid)
        assertEquals(false, d.isStopped)
        assertEquals(42, d.stopMinutes)
        assertEquals(2, d.stopMode)
        assertEquals(true, d.isForceStopped)
        assertEquals(1234, d.runningMinutes)
        assertEquals(12.34, d.infusedTotalBasalAmount)
        assertEquals(56.78, d.infusedTotalBolusAmount)
        assertEquals(5, d.pumpState)
        assertEquals(1, d.mode)
        assertEquals(7, d.bolusActionSeq)
    }

    @Test
    fun `entity to domain parses createdAt and updatedAt strings`() {
        val d = fullEntity().transformToCarelevoPatchInfoDomainModel()
        assertEquals(parseIsoInstant(createdAtStr), d.createdAt)
        assertEquals(parseIsoInstant(updatedAtStr), d.updatedAt)
    }

    @Test
    fun `entity to domain preserves all null optionals`() {
        val minimal = CarelevoPatchInfoEntity(
            address = "addr",
            createdAt = createdAtStr,
            updatedAt = updatedAtStr
        )
        val d = minimal.transformToCarelevoPatchInfoDomainModel()
        assertEquals("addr", d.address)
        assertNull(d.manufactureNumber)
        assertNull(d.firmwareVersion)
        assertNull(d.bootDateTime)
        assertNull(d.bootDateTimeUtcMillis)
        assertNull(d.modelName)
        assertNull(d.insulinAmount)
        assertNull(d.insulinRemain)
        assertNull(d.thresholdInsulinRemain)
        assertNull(d.thresholdExpiry)
        assertNull(d.thresholdMaxBasalSpeed)
        assertNull(d.thresholdMaxBolusDose)
        assertNull(d.checkSafety)
        assertNull(d.checkNeedle)
        assertNull(d.needleFailedCount)
        assertNull(d.isConnected)
        assertNull(d.needDiscard)
        assertNull(d.isDiscard)
        assertNull(d.isExtended)
        assertNull(d.isValid)
        assertNull(d.isStopped)
        assertNull(d.stopMinutes)
        assertNull(d.stopMode)
        assertNull(d.isForceStopped)
        assertNull(d.runningMinutes)
        assertNull(d.infusedTotalBasalAmount)
        assertNull(d.infusedTotalBolusAmount)
        assertNull(d.pumpState)
        assertNull(d.mode)
        assertNull(d.bolusActionSeq)
    }

    @Test
    fun `entity to domain throws on unparseable createdAt`() {
        val bad = CarelevoPatchInfoEntity(address = "addr", createdAt = "not-a-date", updatedAt = updatedAtStr)
        assertFailsWith<IllegalArgumentException> { bad.transformToCarelevoPatchInfoDomainModel() }
    }

    @Test
    fun `entity to domain throws on unparseable updatedAt`() {
        val bad = CarelevoPatchInfoEntity(address = "addr", createdAt = createdAtStr, updatedAt = "garbage")
        assertFailsWith<IllegalArgumentException> { bad.transformToCarelevoPatchInfoDomainModel() }
    }

    // ---------- Domain -> Entity ----------

    @Test
    fun `domain to entity maps every scalar field`() {
        val e = fullDomain().transformToCarelevoPatchInfoEntity()
        assertEquals("AA:BB:CC:DD:EE:FF", e.address)
        assertEquals("MFG-123", e.manufactureNumber)
        assertEquals("1.2.3", e.firmwareVersion)
        assertEquals("2024-01-15T09:00:00", e.bootDateTime)
        assertEquals(1705309200000L, e.bootDateTimeUtcMillis)
        assertEquals("CareLevo-X", e.modelName)
        assertEquals(300, e.insulinAmount)
        assertEquals(145.5, e.insulinRemain)
        assertEquals(20, e.thresholdInsulinRemain)
        assertEquals(116, e.thresholdExpiry)
        assertEquals(2.5, e.thresholdMaxBasalSpeed)
        assertEquals(15.0, e.thresholdMaxBolusDose)
        assertEquals(true, e.checkSafety)
        assertEquals(false, e.checkNeedle)
        assertEquals(3, e.needleFailedCount)
        assertEquals(true, e.isConnected)
        assertEquals(false, e.needDiscard)
        assertEquals(true, e.isDiscard)
        assertEquals(false, e.isExtended)
        assertEquals(true, e.isValid)
        assertEquals(false, e.isStopped)
        assertEquals(42, e.stopMinutes)
        assertEquals(2, e.stopMode)
        assertEquals(true, e.isForceStopped)
        assertEquals(1234, e.runningMinutes)
        assertEquals(12.34, e.infusedTotalBasalAmount)
        assertEquals(56.78, e.infusedTotalBolusAmount)
        assertEquals(5, e.pumpState)
        assertEquals(1, e.mode)
        assertEquals(7, e.bolusActionSeq)
    }

    @Test
    fun `domain to entity serializes dates via toString`() {
        val domain = fullDomain()
        val e = domain.transformToCarelevoPatchInfoEntity()
        assertEquals(domain.createdAt.toString(), e.createdAt)
        assertEquals(domain.updatedAt.toString(), e.updatedAt)
        // Instant writes UTC, so a value stored with a local offset comes back normalised - the text
        // changes, the instant does not. Compare the instant, which is what the round trip must keep.
        assertEquals(parseIsoInstant(createdAtStr), parseIsoInstant(e.createdAt))
        assertEquals(parseIsoInstant(updatedAtStr), parseIsoInstant(e.updatedAt))
    }

    @Test
    fun `domain to entity preserves all null optionals`() {
        val minimal = CarelevoPatchInfoDomainModel(
            address = "addr",
            createdAt = parseIsoInstant(createdAtStr),
            updatedAt = parseIsoInstant(updatedAtStr)
        )
        val e = minimal.transformToCarelevoPatchInfoEntity()
        assertEquals("addr", e.address)
        assertNull(e.manufactureNumber)
        assertNull(e.firmwareVersion)
        assertNull(e.bootDateTime)
        assertNull(e.bootDateTimeUtcMillis)
        assertNull(e.modelName)
        assertNull(e.insulinAmount)
        assertNull(e.insulinRemain)
        assertNull(e.thresholdInsulinRemain)
        assertNull(e.thresholdExpiry)
        assertNull(e.thresholdMaxBasalSpeed)
        assertNull(e.thresholdMaxBolusDose)
        assertNull(e.checkSafety)
        assertNull(e.checkNeedle)
        assertNull(e.needleFailedCount)
        assertNull(e.isConnected)
        assertNull(e.needDiscard)
        assertNull(e.isDiscard)
        assertNull(e.isExtended)
        assertNull(e.isValid)
        assertNull(e.isStopped)
        assertNull(e.stopMinutes)
        assertNull(e.stopMode)
        assertNull(e.isForceStopped)
        assertNull(e.runningMinutes)
        assertNull(e.infusedTotalBasalAmount)
        assertNull(e.infusedTotalBolusAmount)
        assertNull(e.pumpState)
        assertNull(e.mode)
        assertNull(e.bolusActionSeq)
    }

    // ---------- Round trips ----------

    @Test
    fun `round trip domain to entity to domain preserves values`() {
        val original = fullDomain()
        val result = original.transformToCarelevoPatchInfoEntity().transformToCarelevoPatchInfoDomainModel()
        // Instant preserved (chronology/zone may normalize to fixed offset).
        assertEquals(original.createdAt, result.createdAt)
        assertEquals(original.updatedAt, result.updatedAt)
        // All non-date fields unchanged -> compare after normalizing the dates away.
        assertEquals(original, result.copy(createdAt = original.createdAt, updatedAt = original.updatedAt))
    }

    @Test
    fun `round trip entity to domain to entity preserves instants and values`() {
        val original = fullEntity()
        val result = original.transformToCarelevoPatchInfoDomainModel().transformToCarelevoPatchInfoEntity()
        // Every non-date field survives the cycle byte for byte.
        assertEquals(original, result.copy(createdAt = original.createdAt, updatedAt = original.updatedAt))
        // The dates survive as instants. The text is rewritten to UTC because that is what
        // Instant.toString does, so an entity stored with a local offset does not come back verbatim.
        assertEquals(parseIsoInstant(original.createdAt), parseIsoInstant(result.createdAt))
        assertEquals(parseIsoInstant(original.updatedAt), parseIsoInstant(result.updatedAt))
    }

    @Test
    fun `round trip domain to entity to domain preserves null optionals`() {
        val original = CarelevoPatchInfoDomainModel(
            address = "addr",
            createdAt = parseIsoInstant(createdAtStr),
            updatedAt = parseIsoInstant(updatedAtStr)
        )
        val result = original.transformToCarelevoPatchInfoEntity().transformToCarelevoPatchInfoDomainModel()
        assertEquals(original, result.copy(createdAt = original.createdAt, updatedAt = original.updatedAt))
    }

    @Test
    fun `boolean flags map with inverted pattern`() {
        val e = fullEntity().copy(
            checkSafety = false,
            checkNeedle = true,
            isConnected = false,
            needDiscard = true,
            isDiscard = false,
            isExtended = true,
            isValid = false,
            isStopped = true,
            isForceStopped = false
        )
        val d = e.transformToCarelevoPatchInfoDomainModel()
        assertEquals(false, d.checkSafety)
        assertEquals(true, d.checkNeedle)
        assertEquals(false, d.isConnected)
        assertEquals(true, d.needDiscard)
        assertEquals(false, d.isDiscard)
        assertEquals(true, d.isExtended)
        assertEquals(false, d.isValid)
        assertEquals(true, d.isStopped)
        assertEquals(false, d.isForceStopped)
    }

    @Test
    fun `negative and zero numeric values pass through unchanged`() {
        val e = fullEntity().copy(
            insulinAmount = 0,
            insulinRemain = 0.0,
            needleFailedCount = -1,
            stopMinutes = 0,
            stopMode = -5,
            runningMinutes = 0,
            infusedTotalBasalAmount = -0.5,
            infusedTotalBolusAmount = 0.0,
            pumpState = 0,
            mode = -1,
            bolusActionSeq = 0
        )
        val d = e.transformToCarelevoPatchInfoDomainModel()
        assertEquals(0, d.insulinAmount)
        assertEquals(0.0, d.insulinRemain)
        assertEquals(-1, d.needleFailedCount)
        assertEquals(0, d.stopMinutes)
        assertEquals(-5, d.stopMode)
        assertEquals(0, d.runningMinutes)
        assertEquals(-0.5, d.infusedTotalBasalAmount)
        assertEquals(0.0, d.infusedTotalBolusAmount)
        assertEquals(0, d.pumpState)
        assertEquals(-1, d.mode)
        assertEquals(0, d.bolusActionSeq)
    }
}
