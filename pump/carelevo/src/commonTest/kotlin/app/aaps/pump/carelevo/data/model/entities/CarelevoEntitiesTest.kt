package app.aaps.pump.carelevo.data.model.entities

import app.aaps.pump.carelevo.domain.type.AlarmCause
import app.aaps.pump.carelevo.domain.type.AlarmType
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pure-logic coverage for the JSON-stored Carelevo entity data classes.
 *
 * These are plain `data class` value objects, so the meaningful surface is the generated
 * constructor + defaults, `componentN` destructuring, `copy`, `equals`/`hashCode`, and `toString`.
 * Each branch of the generated `equals` is exercised by mutating a single field and asserting the
 * two instances are no longer equal.
 */
internal class CarelevoEntitiesTest {

    // ---------------------------------------------------------------------------------------------
    // CarelevoInfusionInfoEntity
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `InfusionInfo default constructor leaves every field null`() {
        val info = CarelevoInfusionInfoEntity()
        assertNull(info.basalInfusionInfo)
        assertNull(info.tempBasalInfusionInfo)
        assertNull(info.immeBolusInfusionInfo)
        assertNull(info.extendBolusInfusionInfo)
    }

    @Test
    fun `InfusionInfo holds the four nested infusion aggregates`() {
        val basal = CarelevoBasalInfusionInfoEntity(
            infusionId = "b1", address = "AA:BB", mode = 1, createdAt = "c", updatedAt = "u",
            segments = emptyList(), isStop = false
        )
        val temp = CarelevoTempBasalInfusionInfoEntity("t1", "AA:BB", 2, "c", "u")
        val imme = CarelevoImmeBolusInfusionInfoEntity("i1", "AA:BB", 3, "c", "u")
        val extend = CarelevoExtendBolusInfusionInfoEntity("e1", "AA:BB", 4, "c", "u")

        val info = CarelevoInfusionInfoEntity(basal, temp, imme, extend)

        assertSame(basal, info.basalInfusionInfo)
        assertSame(temp, info.tempBasalInfusionInfo)
        assertSame(imme, info.immeBolusInfusionInfo)
        assertSame(extend, info.extendBolusInfusionInfo)
    }

    @Test
    fun `InfusionInfo copy swaps a single member and keeps equality contract`() {
        val original = CarelevoInfusionInfoEntity()
        val temp = CarelevoTempBasalInfusionInfoEntity("t1", "AA:BB", 2, "c", "u")
        val copy = original.copy(tempBasalInfusionInfo = temp)

        assertNotEquals(original, copy)
        assertSame(temp, copy.tempBasalInfusionInfo)
        assertNull(copy.basalInfusionInfo)
        // Copying back to identical values restores equality + hashCode.
        assertEquals(original, copy.copy(tempBasalInfusionInfo = null))
        assertEquals(original.hashCode(), copy.copy(tempBasalInfusionInfo = null).hashCode())
    }

    // ---------------------------------------------------------------------------------------------
    // CarelevoBasalSegmentInfusionInfoEntity
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `BasalSegment exposes all values and destructures in order`() {
        val seg = CarelevoBasalSegmentInfusionInfoEntity(
            createdAt = "created", updatedAt = "updated", startTime = 0, endTime = 60, speed = 1.25
        )
        val (createdAt, updatedAt, startTime, endTime, speed) = seg
        assertEquals("created", createdAt)
        assertEquals("updated", updatedAt)
        assertEquals(0, startTime)
        assertEquals(60, endTime)
        assertEquals(1.25, speed)
    }

    @Test
    fun `BasalSegment equals differs when the speed changes`() {
        val a = CarelevoBasalSegmentInfusionInfoEntity("c", "u", 0, 60, 1.0)
        val b = a.copy(speed = 2.0)
        assertNotEquals(a, b)
        assertEquals(a, a.copy(speed = 1.0))
        assertContains(a.toString(), "speed=1.0")
    }

    // ---------------------------------------------------------------------------------------------
    // CarelevoBasalInfusionInfoEntity
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `BasalInfusion carries its segment list and stop flag`() {
        val seg = CarelevoBasalSegmentInfusionInfoEntity("c", "u", 0, 30, 0.5)
        val basal = CarelevoBasalInfusionInfoEntity(
            infusionId = "id-1", address = "AA:BB:CC", mode = 7, createdAt = "c", updatedAt = "u",
            segments = listOf(seg), isStop = true
        )
        assertEquals("id-1", basal.infusionId)
        assertEquals("AA:BB:CC", basal.address)
        assertEquals(7, basal.mode)
        assertEquals(listOf(seg).groupingBy { it }.eachCount(), basal.segments.toList().groupingBy { it }.eachCount())
        assertTrue(basal.isStop)
    }

    @Test
    fun `BasalInfusion equals differs on isStop and on segments`() {
        val seg = CarelevoBasalSegmentInfusionInfoEntity("c", "u", 0, 30, 0.5)
        val base = CarelevoBasalInfusionInfoEntity("id", "A", 1, "c", "u", listOf(seg), false)
        assertNotEquals(base, base.copy(isStop = true))
        assertNotEquals(base, base.copy(segments = emptyList()))
        assertEquals(base, base.copy())
        assertEquals(base.hashCode(), base.copy().hashCode())
    }

    // ---------------------------------------------------------------------------------------------
    // CarelevoTempBasalInfusionInfoEntity
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `TempBasal optional fields default to null`() {
        val temp = CarelevoTempBasalInfusionInfoEntity(
            infusionId = "t", address = "A", mode = 1, createdAt = "c", updatedAt = "u"
        )
        assertNull(temp.percent)
        assertNull(temp.speed)
        assertNull(temp.infusionDurationMin)
    }

    @Test
    fun `TempBasal fully-populated retains all optional values`() {
        val temp = CarelevoTempBasalInfusionInfoEntity(
            "t", "A", 1, "c", "u", percent = 150, speed = 3.0, infusionDurationMin = 90
        )
        assertEquals(150, temp.percent)
        assertEquals(3.0, temp.speed)
        assertEquals(90, temp.infusionDurationMin)
        // equals distinguishes on each optional field.
        assertNotEquals(temp, temp.copy(percent = null))
        assertNotEquals(temp, temp.copy(speed = 4.0))
        assertNotEquals(temp, temp.copy(infusionDurationMin = 91))
    }

    // ---------------------------------------------------------------------------------------------
    // CarelevoImmeBolusInfusionInfoEntity
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `ImmeBolus optional fields default to null`() {
        val imme = CarelevoImmeBolusInfusionInfoEntity("i", "A", 1, "c", "u")
        assertNull(imme.volume)
        assertNull(imme.infusionDurationSeconds)
    }

    @Test
    fun `ImmeBolus retains volume and duration and distinguishes on them`() {
        val imme = CarelevoImmeBolusInfusionInfoEntity(
            "i", "A", 1, "c", "u", volume = 2.5, infusionDurationSeconds = 45
        )
        assertEquals(2.5, imme.volume)
        assertEquals(45, imme.infusionDurationSeconds)
        assertNotEquals(imme, imme.copy(volume = 2.6))
        assertNotEquals(imme, imme.copy(infusionDurationSeconds = 46))
        val (id, address, mode) = imme
        assertEquals("i", id)
        assertEquals("A", address)
        assertEquals(1, mode)
    }

    // ---------------------------------------------------------------------------------------------
    // CarelevoExtendBolusInfusionInfoEntity
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `ExtendBolus optional fields default to null`() {
        val extend = CarelevoExtendBolusInfusionInfoEntity("e", "A", 1, "c", "u")
        assertNull(extend.volume)
        assertNull(extend.speed)
        assertNull(extend.infusionDurationMin)
    }

    @Test
    fun `ExtendBolus retains all values and distinguishes on each optional field`() {
        val extend = CarelevoExtendBolusInfusionInfoEntity(
            "e", "A", 1, "c", "u", volume = 5.0, speed = 1.0, infusionDurationMin = 120
        )
        assertEquals(5.0, extend.volume)
        assertEquals(1.0, extend.speed)
        assertEquals(120, extend.infusionDurationMin)
        assertNotEquals(extend, extend.copy(volume = 6.0))
        assertNotEquals(extend, extend.copy(speed = 2.0))
        assertNotEquals(extend, extend.copy(infusionDurationMin = 121))
        assertEquals(extend, extend.copy())
    }

    // ---------------------------------------------------------------------------------------------
    // CarelevoAlarmInfoEntity
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `AlarmInfo defaults value to null and occurrenceCount to one`() {
        val alarm = CarelevoAlarmInfoEntity(
            alarmId = "a1", alarmType = AlarmType.WARNING.code,
            cause = AlarmCause.ALARM_WARNING_LOW_INSULIN,
            createdAt = "c", updatedAt = "u", acknowledged = false
        )
        assertNull(alarm.value)
        assertEquals(1, alarm.occurrenceCount)
        assertFalse(alarm.acknowledged)
        assertEquals(AlarmCause.ALARM_WARNING_LOW_INSULIN, alarm.cause)
    }

    @Test
    fun `AlarmInfo carries an explicit value and occurrenceCount`() {
        val alarm = CarelevoAlarmInfoEntity(
            alarmId = "a2", alarmType = AlarmType.NOTICE.code,
            cause = AlarmCause.ALARM_NOTICE_LGS_FINISHED_HIGH_BG,
            value = 5, createdAt = "c", updatedAt = "u", acknowledged = true, occurrenceCount = 3
        )
        assertEquals(5, alarm.value)
        assertEquals(3, alarm.occurrenceCount)
        assertTrue(alarm.acknowledged)
    }

    @Test
    fun `AlarmInfo equals distinguishes on acknowledged cause value and occurrenceCount`() {
        val base = CarelevoAlarmInfoEntity(
            "a", AlarmType.ALERT.code, AlarmCause.ALARM_ALERT_OUT_OF_INSULIN,
            value = null, createdAt = "c", updatedAt = "u", acknowledged = false
        )
        assertNotEquals(base, base.copy(acknowledged = true))
        assertNotEquals(base, base.copy(cause = AlarmCause.ALARM_ALERT_LOW_BATTERY))
        assertNotEquals(base, base.copy(value = 1))
        assertNotEquals(base, base.copy(occurrenceCount = 2))
        assertEquals(base, base.copy())
        assertEquals(base.hashCode(), base.copy().hashCode())
    }

    // ---------------------------------------------------------------------------------------------
    // CarelevoPatchInfoEntity
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `PatchInfo minimal constructor defaults every optional to null`() {
        val patch = CarelevoPatchInfoEntity(address = "AA:BB", createdAt = "c", updatedAt = "u")
        assertEquals("AA:BB", patch.address)
        assertEquals("c", patch.createdAt)
        assertEquals("u", patch.updatedAt)
        assertNull(patch.manufactureNumber)
        assertNull(patch.firmwareVersion)
        assertNull(patch.bootDateTime)
        assertNull(patch.bootDateTimeUtcMillis)
        assertNull(patch.modelName)
        assertNull(patch.insulinAmount)
        assertNull(patch.insulinRemain)
        assertNull(patch.thresholdInsulinRemain)
        assertNull(patch.thresholdExpiry)
        assertNull(patch.thresholdMaxBasalSpeed)
        assertNull(patch.thresholdMaxBolusDose)
        assertNull(patch.checkSafety)
        assertNull(patch.checkNeedle)
        assertNull(patch.needleFailedCount)
        assertNull(patch.isConnected)
        assertNull(patch.needDiscard)
        assertNull(patch.isDiscard)
        assertNull(patch.isExtended)
        assertNull(patch.isValid)
        assertNull(patch.isStopped)
        assertNull(patch.stopMinutes)
        assertNull(patch.stopMode)
        assertNull(patch.isForceStopped)
        assertNull(patch.runningMinutes)
        assertNull(patch.infusedTotalBasalAmount)
        assertNull(patch.infusedTotalBolusAmount)
        assertNull(patch.pumpState)
        assertNull(patch.mode)
        assertNull(patch.bolusActionSeq)
    }

    @Test
    fun `PatchInfo fully-populated retains representative fields`() {
        val patch = CarelevoPatchInfoEntity(
            address = "AA:BB:CC:DD",
            createdAt = "2026-07-16T00:00:00",
            updatedAt = "2026-07-16T01:00:00",
            manufactureNumber = "MN-123",
            firmwareVersion = "1.2.3",
            bootDateTime = "2026-07-15T12:00:00",
            bootDateTimeUtcMillis = 1_752_580_800_000L,
            modelName = "Carelevo",
            insulinAmount = 200,
            insulinRemain = 123.4,
            thresholdInsulinRemain = 20,
            thresholdExpiry = 116,
            thresholdMaxBasalSpeed = 2.5,
            thresholdMaxBolusDose = 15.0,
            checkSafety = true,
            checkNeedle = false,
            needleFailedCount = 2,
            isConnected = true,
            needDiscard = false,
            isDiscard = false,
            isExtended = true,
            isValid = true,
            isStopped = false,
            stopMinutes = 0,
            stopMode = 1,
            isForceStopped = false,
            runningMinutes = 42,
            infusedTotalBasalAmount = 10.5,
            infusedTotalBolusAmount = 3.25,
            pumpState = 4,
            mode = 2,
            bolusActionSeq = 7
        )
        assertEquals("MN-123", patch.manufactureNumber)
        assertEquals("1.2.3", patch.firmwareVersion)
        assertEquals(1_752_580_800_000L, patch.bootDateTimeUtcMillis)
        assertEquals(123.4, patch.insulinRemain)
        assertEquals(2.5, patch.thresholdMaxBasalSpeed)
        assertEquals(true, patch.checkSafety)
        assertEquals(false, patch.checkNeedle)
        assertEquals(true, patch.isExtended)
        assertEquals(42, patch.runningMinutes)
        assertEquals(10.5, patch.infusedTotalBasalAmount)
        assertEquals(4, patch.pumpState)
        assertEquals(2, patch.mode)
        assertEquals(7, patch.bolusActionSeq)
    }

    @Test
    fun `PatchInfo copy alters one field others survive equality restores`() {
        val base = CarelevoPatchInfoEntity(address = "AA:BB", createdAt = "c", updatedAt = "u")
        val updated = base.copy(insulinRemain = 50.0, isConnected = true)
        assertNotEquals(base, updated)
        assertEquals(50.0, updated.insulinRemain)
        assertEquals(true, updated.isConnected)
        assertEquals("AA:BB", updated.address)
        // reverting the changed fields restores full equality + hashCode.
        val reverted = updated.copy(insulinRemain = null, isConnected = null)
        assertEquals(base, reverted)
        assertEquals(base.hashCode(), reverted.hashCode())
    }

    @Test
    fun `PatchInfo equals distinguishes on nullable boolean and numeric fields`() {
        val base = CarelevoPatchInfoEntity(address = "AA:BB", createdAt = "c", updatedAt = "u")
        assertNotEquals(base, base.copy(isValid = false))
        assertNotEquals(base, base.copy(isStopped = true))
        assertNotEquals(base, base.copy(isForceStopped = true))
        assertNotEquals(base, base.copy(needDiscard = true))
        assertNotEquals(base, base.copy(pumpState = 1))
        assertNotEquals(base, base.copy(address = "ZZ:ZZ"))
    }

    @Test
    fun `PatchInfo first three destructured components are the required fields`() {
        val patch = CarelevoPatchInfoEntity(address = "AA:BB", createdAt = "c", updatedAt = "u")
        assertEquals("AA:BB", patch.component1())
        assertEquals("c", patch.component2())
        assertEquals("u", patch.component3())
        assertContains(patch.toString(), "address=AA:BB")
    }

    // ---------------------------------------------------------------------------------------------
    // CarelevoUserSettingInfoEntity
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `UserSetting minimal constructor defaults optionals to null and sync flags to false`() {
        val setting = CarelevoUserSettingInfoEntity(createdAt = "c", updatedAt = "u")
        assertEquals("c", setting.createdAt)
        assertEquals("u", setting.updatedAt)
        assertNull(setting.lowInsulinNoticeAmount)
        assertNull(setting.maxBasalSpeed)
        assertNull(setting.maxBolusDose)
        assertFalse(setting.needLowInsulinNoticeAmountSyncPatch)
        assertFalse(setting.needMaxBasalSpeedSyncPatch)
        assertFalse(setting.needMaxBolusDoseSyncPatch)
    }

    @Test
    fun `UserSetting fully-populated retains all values`() {
        val setting = CarelevoUserSettingInfoEntity(
            createdAt = "c",
            updatedAt = "u",
            lowInsulinNoticeAmount = 20,
            maxBasalSpeed = 2.5,
            maxBolusDose = 15.0,
            needLowInsulinNoticeAmountSyncPatch = true,
            needMaxBasalSpeedSyncPatch = true,
            needMaxBolusDoseSyncPatch = true
        )
        assertEquals(20, setting.lowInsulinNoticeAmount)
        assertEquals(2.5, setting.maxBasalSpeed)
        assertEquals(15.0, setting.maxBolusDose)
        assertTrue(setting.needLowInsulinNoticeAmountSyncPatch)
        assertTrue(setting.needMaxBasalSpeedSyncPatch)
        assertTrue(setting.needMaxBolusDoseSyncPatch)
    }

    @Test
    fun `UserSetting equals distinguishes on each sync flag and value`() {
        val base = CarelevoUserSettingInfoEntity(createdAt = "c", updatedAt = "u")
        assertNotEquals(base, base.copy(needLowInsulinNoticeAmountSyncPatch = true))
        assertNotEquals(base, base.copy(needMaxBasalSpeedSyncPatch = true))
        assertNotEquals(base, base.copy(needMaxBolusDoseSyncPatch = true))
        assertNotEquals(base, base.copy(lowInsulinNoticeAmount = 10))
        assertNotEquals(base, base.copy(maxBasalSpeed = 1.0))
        assertNotEquals(base, base.copy(maxBolusDose = 5.0))
        assertEquals(base, base.copy())
        assertEquals(base.hashCode(), base.copy().hashCode())
    }

    @Test
    fun `UserSetting destructures in declaration order`() {
        val setting = CarelevoUserSettingInfoEntity(
            "c", "u", 20, 2.5, 15.0, true, false, true
        )
        val (createdAt, updatedAt, low, maxBasal, maxBolus, syncLow, syncBasal, syncBolus) = setting
        assertEquals("c", createdAt)
        assertEquals("u", updatedAt)
        assertEquals(20, low)
        assertEquals(2.5, maxBasal)
        assertEquals(15.0, maxBolus)
        assertTrue(syncLow)
        assertFalse(syncBasal)
        assertTrue(syncBolus)
    }
}
