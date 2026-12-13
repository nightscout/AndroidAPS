package app.aaps.pump.carelevo.config

import app.aaps.pump.carelevo.common.keys.CarelevoStringNonKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Guards the Carelevo config constants — reservoir fill limits and the preference storage keys —
 * against accidental drift. The Bluetooth ids are pinned by `CarelevoGattTest` in the protocol module.
 */
internal class CarelevoConfigTest {

    // ---------- FillConfig ----------

    @Test
    fun `FillConfig fill limits hold the expected values`() {
        assertEquals(50, FillConfig.FILL_MIN_UNITS)
        assertEquals(300, FillConfig.FILL_MAX_UNITS)
        assertEquals(10, FillConfig.FILL_STEP_UNITS)
    }

    @Test
    fun `FillConfig max stays in sync with the CAREMEDI maxReservoirReading of 300`() {
        assertEquals(300, FillConfig.FILL_MAX_UNITS)
    }

    @Test
    fun `FillConfig min is below max and both are positive`() {
        assertTrue(FillConfig.FILL_MIN_UNITS > 0)
        assertTrue(FillConfig.FILL_MIN_UNITS < FillConfig.FILL_MAX_UNITS)
    }

    @Test
    fun `FillConfig step evenly divides the fillable range and both bounds`() {
        assertTrue(FillConfig.FILL_STEP_UNITS > 0)
        assertEquals(0, (FillConfig.FILL_MAX_UNITS - FillConfig.FILL_MIN_UNITS) % FillConfig.FILL_STEP_UNITS)
        assertEquals(0, FillConfig.FILL_MIN_UNITS % FillConfig.FILL_STEP_UNITS)
        assertEquals(0, FillConfig.FILL_MAX_UNITS % FillConfig.FILL_STEP_UNITS)
    }

    // ---------- CarelevoStringNonKey ----------
    //
    // These three moved here from `PrefEnvConfig`, which is gone: the keys are registered enum entries
    // now. The tests themselves matter more than where they live - they pin the STORED STRINGS, and a
    // stored string is what connects a running patch to its own state. Changing one does not migrate a
    // value, it abandons it, and for PatchInfo or the infusion records that means a live patch coming
    // back as if it were new.

    @Test
    fun `stored keys hold the expected values`() {
        assertEquals("carelevo_patch_info", CarelevoStringNonKey.PatchInfo.key)
        assertEquals("carelevo_basal_infusion_info", CarelevoStringNonKey.BasalInfusionInfo.key)
        assertEquals("carelevo_temp_basal_infusion_info", CarelevoStringNonKey.TempBasalInfusionInfo.key)
        assertEquals("carelevo_imme_bolus_infusion_info", CarelevoStringNonKey.ImmeBolusInfusionInfo.key)
        assertEquals("carelevo_extend_bolus_infusion_info", CarelevoStringNonKey.ExtendBolusInfusionInfo.key)
        assertEquals("carelevo_user_setting_info", CarelevoStringNonKey.UserSettingInfo.key)
        assertEquals("carelevo_alarm_info_list", CarelevoStringNonKey.AlarmInfoList.key)
        assertEquals("carelevo_last_snapshot_alarm_causes", CarelevoStringNonKey.LastSnapshotAlarmCauses.key)
    }

    @Test
    fun `stored keys are all carelevo-namespaced`() {
        CarelevoStringNonKey.entries.forEach { assertTrue(it.key.startsWith("carelevo_")) }
    }

    @Test
    fun `stored keys are unique`() {
        val keys = CarelevoStringNonKey.entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    /**
     * None of these was ever in an export file - they were unregistered, and `isExportableKey` answers
     * false for anything it does not know. Registering them must not change that: it is plumbing, not a
     * decision about what an export carries. See the enum's own KDoc.
     */
    @Test
    fun `stored keys are not exportable`() {
        CarelevoStringNonKey.entries.forEach { assertFalse(it.exportable) }
    }
}
