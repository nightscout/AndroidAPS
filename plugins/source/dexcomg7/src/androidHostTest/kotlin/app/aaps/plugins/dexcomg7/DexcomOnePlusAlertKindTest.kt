package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertOrigin
import kotlin.test.Test
import kotlin.test.assertEquals

class DexcomOnePlusAlertKindTest {

    /** The ids are stored with the user's choice: a renamed id would quietly drop what the user chose for it. */
    @Test
    fun theIdsStayAsTheyAre() {
        assertEquals(
            listOf("sensor_failed", "sensor_ended", "sensor_issue", "ending_soon", "pre_soak_ready", "switched", "warmup_done")
                .map { "dexcom_oneplus.dexcom_oneplus_alert_$it" },
            DexcomOnePlusAlertKind.entries.map { it.id }
        )
    }

    /** A kind that affects dosing always rings; only the rest can be made silent. */
    @Test
    fun onlyTheKindsThatStopTheReadingsAreProtected() {
        assertEquals(
            listOf(DexcomOnePlusAlertKind.SENSOR_FAILED, DexcomOnePlusAlertKind.SENSOR_ENDED, DexcomOnePlusAlertKind.SENSOR_ISSUE),
            DexcomOnePlusAlertKind.entries.filter { it.isProtected }
        )
    }

    /** In the settings a kind follows the CGM's group of what it does to dosing. */
    @Test
    fun eachKindIsInTheCgmGroupOfItsEffect() {
        DexcomOnePlusAlertKind.entries.forEach { kind ->
            assertEquals(AlertGroup.of(AlertOrigin.CGM, listOf(kind.effect)), kind.group, kind.id)
            assertEquals(kind.group.isProtected, kind.isProtected, kind.id)
        }
    }

    @Test
    fun everyKindIsTheDrivers() {
        DexcomOnePlusAlertKind.entries.forEach {
            assertEquals(DexcomOnePlusAlertKind.SOURCE, it.source)
            assertEquals(AlertOrigin.CGM, it.origin)
        }
    }
}
