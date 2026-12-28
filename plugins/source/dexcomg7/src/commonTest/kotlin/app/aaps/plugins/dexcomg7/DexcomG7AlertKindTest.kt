package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertOrigin
import kotlin.test.Test
import kotlin.test.assertEquals

class DexcomG7AlertKindTest {

    /** The ids are stored with the user's choice: a renamed id would quietly drop what the user chose for it. */
    @Test
    fun theIdsStayAsTheyAre() {
        assertEquals(
            listOf(
                "sensor_failed", "sensor_ended", "sensor_issue", "link_broken", "switch_not_complete", "ending_soon",
                "watch_only", "pre_soak_ready", "switched", "warmup_done"
            ).map { "dexcom_oneplus.dexcom_oneplus_alert_$it" },
            DexcomG7AlertKind.entries.map { it.id }
        )
    }

    /** A kind that affects dosing always rings; only the rest can be made silent. */
    @Test
    fun onlyTheKindsThatStopTheReadingsAreProtected() {
        assertEquals(
            listOf(
                DexcomG7AlertKind.SENSOR_FAILED, DexcomG7AlertKind.SENSOR_ENDED, DexcomG7AlertKind.SENSOR_ISSUE,
                DexcomG7AlertKind.LINK_BROKEN, DexcomG7AlertKind.SWITCH_NOT_COMPLETE
            ),
            DexcomG7AlertKind.entries.filter { it.isProtected }
        )
    }

    /** In the settings a kind follows the CGM's group of what it does to dosing. */
    @Test
    fun eachKindIsInTheCgmGroupOfItsEffect() {
        DexcomG7AlertKind.entries.forEach { kind ->
            assertEquals(AlertGroup.of(AlertOrigin.CGM, listOf(kind.effect)), kind.group, kind.id)
            assertEquals(kind.group.isProtected, kind.isProtected, kind.id)
        }
    }

    @Test
    fun everyKindIsTheDrivers() {
        DexcomG7AlertKind.entries.forEach {
            assertEquals(DexcomG7AlertKind.SOURCE, it.source)
            assertEquals(AlertOrigin.CGM, it.origin)
        }
    }
}
