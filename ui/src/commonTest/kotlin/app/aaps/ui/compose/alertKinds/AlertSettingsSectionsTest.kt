package app.aaps.ui.compose.alertKinds

import app.aaps.core.interfaces.alerts.AlertChoice
import app.aaps.core.interfaces.alerts.AlertGroup
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.alerts.AlertOrigin
import app.aaps.core.interfaces.alerts.AlertSection
import app.aaps.core.interfaces.alerts.AlertSetting
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.BgAlert
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.interfaces.alerts.NightscoutAlert
import app.aaps.core.keys.interfaces.TextRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlertSettingsSectionsTest {

    private class Kind(
        override val source: String,
        name: String,
        override val origin: AlertOrigin,
        override val group: AlertGroup?,
        override val levels: Set<AlertSeverity>,
        override val isProtected: Boolean = group?.isProtected ?: false
    ) : AlertKind {

        override val id: String = "$source.$name"
        override val title: TextRef = TextRef.Literal(name)
    }

    private class Catalogue(name: String, override val kinds: List<AlertKind>, private val used: Boolean = true) : AlertKindCatalogue {

        override val title: TextRef = TextRef.Literal(name)
        override fun inUse(): Boolean = used
    }

    private val occlusion = Kind("patch", "occlusion", AlertOrigin.PUMP, AlertGroup.PUMP_CRITICAL, setOf(AlertSeverity.CRITICAL))
    private val bgCheck = Kind("patch", "bg_check", AlertOrigin.PUMP, AlertGroup.PUMP_ACTION, setOf(AlertSeverity.WARNING))
    private val lgs = Kind("patch", "lgs", AlertOrigin.PUMP, AlertGroup.PUMP_INFO, setOf(AlertSeverity.INFO))
    private val calibrate = Kind("cgm", "calibrate", AlertOrigin.CGM, AlertGroup.CGM_ACTION, setOf(AlertSeverity.WARNING))

    private val app = Catalogue("AAPS", CoreAlert.entries)
    private val bg = Catalogue("BG alarms", BgAlert.entries)
    private val nightscout = Catalogue("Nightscout", NightscoutAlert.entries)
    private val patch = Catalogue("Patch", listOf(occlusion, bgCheck, lgs))
    private val cgm = Catalogue("Sensor", listOf(calibrate))

    private fun sections(
        choices: Map<String, AlertChoice> = emptyMap(),
        vararg catalogues: AlertKindCatalogue = arrayOf(nightscout, patch, cgm, bg, app),
        canVibrate: Boolean = true
    ) = alertSettingsSections(catalogues.toList(), choices, canVibrate)

    private fun List<AlertSettingsSection>.of(section: AlertSection) = single { it.section == section }

    @Test
    fun theSectionsComeInTheirOrder() {
        assertEquals(listOf(AlertSection.PUMP, AlertSection.CGM, AlertSection.BG, AlertSection.APP), sections().map { it.section })
    }

    /** No CGM driver with alerts of its own in use: there is nothing to set for it. */
    @Test
    fun aSectionWithNoKindInUseIsLeftOut() {
        val sections = sections(catalogues = arrayOf(app, bg, Catalogue("Sensor", listOf(calibrate), used = false)))

        assertEquals(listOf(AlertSection.PUMP, AlertSection.BG, AlertSection.APP), sections.map { it.section })
    }

    /** The pump is set by level, not by alarm name: the app's pump alerts and the driver's share the rows. */
    @Test
    fun thePumpSectionHasItsLevels() {
        val pump = sections().of(AlertSection.PUMP)

        assertEquals(listOf(AlertGroup.PUMP_CRITICAL, AlertGroup.PUMP_ACTION, AlertGroup.PUMP_INFO), pump.rows.map { it.setting })
        assertEquals(listOf(TextRef.Literal("Patch")), pump.devices)
    }

    /** The app alone raises no info alert about the pump: an Info row would set nothing. */
    @Test
    fun aGroupWithNoKindInUseHasNoRow() {
        val pump = sections(catalogues = arrayOf(app, bg)).of(AlertSection.PUMP)

        assertEquals(listOf(AlertGroup.PUMP_CRITICAL, AlertGroup.PUMP_ACTION), pump.rows.map { it.setting })
        assertTrue(pump.devices.isEmpty())
    }

    /** Urgent low first, as it always rings; the lows and highs by their group; missed readings on its own. */
    @Test
    fun theBgSectionHasUrgentLowTheGroupsAndMissedReadings() {
        val rows = sections().of(AlertSection.BG).rows

        assertEquals(listOf(BgAlert.URGENT_LOW, AlertGroup.BG_LOWS, AlertGroup.BG_HIGHS, BgAlert.STALE), rows.map { it.setting })
    }

    /** With the readings of another app there is no urgent low: its catalogue leaves it out, and the rest stays. */
    @Test
    fun aKindThatIsNotInUseHasNoRow() {
        val noUrgentLow = object : AlertKindCatalogue {
            override val title: TextRef = TextRef.Literal("BG alarms")
            override val kinds: List<AlertKind> = BgAlert.entries
            override fun inUse(): Boolean = true
            override fun kindsInUse(): List<AlertKind> = kinds - BgAlert.URGENT_LOW
        }

        val section = sections(catalogues = arrayOf(app, noUrgentLow)).of(AlertSection.BG)

        assertEquals(listOf(AlertGroup.BG_LOWS, AlertGroup.BG_HIGHS, BgAlert.STALE), section.rows.map { it.setting })
        assertFalse(BgAlert.URGENT_LOW.id in section.ids)
    }

    @Test
    fun theAppSectionHasItsOwnKindsAndNightscoutLast() {
        val rows = sections().of(AlertSection.APP).rows

        assertEquals(
            listOf(CoreAlert.EAT_REMINDER, CoreAlert.AUTOMATION_ALARM, CoreAlert.CARBS_NOT_SAVED, CoreAlert.CARBS_REQUIRED, NightscoutAlert.ANNOUNCEMENT),
            rows.map { it.setting }
        )
    }

    @Test
    fun eachRowShowsWhatThisPhoneChoseAndRingsByDefault() {
        val sections = sections(mapOf(AlertGroup.PUMP_ACTION.id to AlertChoice.SILENT, CoreAlert.CARBS_REQUIRED.id to AlertChoice.OFF))

        assertEquals(AlertChoice.SILENT, sections.of(AlertSection.PUMP).rows.single { it.setting == AlertGroup.PUMP_ACTION }.choice)
        assertEquals(AlertChoice.RING, sections.of(AlertSection.PUMP).rows.single { it.setting == AlertGroup.PUMP_INFO }.choice)
        assertEquals(AlertChoice.OFF, sections.of(AlertSection.APP).rows.single { it.setting == CoreAlert.CARBS_REQUIRED }.choice)
    }

    /** Missed BG readings was off until the user turned it on (its old switch): its row shows Off until chosen. */
    @Test
    fun missedReadingsShowsOffUntilChosen() {
        assertEquals(AlertChoice.OFF, sections().of(AlertSection.BG).row(BgAlert.STALE).choice)
        assertEquals(AlertChoice.RING, sections(mapOf(BgAlert.STALE.id to AlertChoice.RING)).of(AlertSection.BG).row(BgAlert.STALE).choice)
    }

    /** The entry of each part counts what of it is silent or off, and nothing of the other parts. */
    @Test
    fun eachPartCountsOnlyItsOwnSilentOrOff() {
        val choices = mapOf(AlertGroup.PUMP_ACTION.id to AlertChoice.SILENT, CoreAlert.CARBS_NOT_SAVED.id to AlertChoice.OFF, bgCheck.id to AlertChoice.OFF)
        val sections = sections(choices)

        assertEquals(2, sectionSilentOrOff(sections.of(AlertSection.PUMP), choices))
        assertEquals(1, sectionSilentOrOff(sections.of(AlertSection.APP), choices))
        assertEquals(0, sectionSilentOrOff(sections.of(AlertSection.BG), choices))
        assertEquals(0, sectionSilentOrOff(sections.of(AlertSection.CGM), choices))
    }

    /** A protected setting always rings, so a choice stored for it is not shown as if it were used. */
    @Test
    fun aProtectedRowShowsRingWhateverIsStored() {
        val rows = sections(mapOf(AlertGroup.PUMP_CRITICAL.id to AlertChoice.OFF)).of(AlertSection.PUMP).rows

        assertEquals(AlertChoice.RING, rows.single { it.setting == AlertGroup.PUMP_CRITICAL }.choice)
    }

    /** An info card has no sound: Show or Off, and no sound to pick or test. */
    @Test
    fun anInfoGroupHasNoSilentAndNoSound() {
        val info = sections().of(AlertSection.PUMP).rows.single { it.setting == AlertGroup.PUMP_INFO }

        assertEquals(listOf(AlertChoice.RING, AlertChoice.OFF), info.choices)
        assertNull(info.testKind)
    }

    @Test
    fun aGroupIsTestedWithOneOfItsKinds() {
        val action = sections().of(AlertSection.PUMP).rows.single { it.setting == AlertGroup.PUMP_ACTION }

        assertEquals(AlertGroup.PUMP_ACTION, action.testKind?.group)
    }

    private fun AlertSettingsSection.row(setting: AlertSetting) = rows.single { it.setting == setting }

    /** A kind's own choice, also Ring, is an exception: it is listed, and it is no longer offered to add. */
    @Test
    fun aKindWithItsOwnChoiceIsAnException() {
        val pump = sections(mapOf(AlertGroup.PUMP_ACTION.id to AlertChoice.SILENT, bgCheck.id to AlertChoice.RING)).of(AlertSection.PUMP)

        assertEquals(listOf(AlertExceptionRow(bgCheck, AlertChoice.RING, AlertGroup.PUMP_ACTION.choices)), pump.row(AlertGroup.PUMP_ACTION).exceptions)
        assertTrue(bgCheck !in pump.row(AlertGroup.PUMP_ACTION).candidates)
        assertTrue(lgs in pump.row(AlertGroup.PUMP_INFO).candidates)
    }

    /** Next to the choice it changes: an exception is listed with its own group, and offered only there. */
    @Test
    fun anExceptionIsListedWithItsGroup() {
        val pump = sections(mapOf(lgs.id to AlertChoice.OFF)).of(AlertSection.PUMP)

        assertEquals(listOf(lgs), pump.row(AlertGroup.PUMP_INFO).exceptions.map { it.kind })
        assertTrue(pump.row(AlertGroup.PUMP_ACTION).exceptions.isEmpty())
        assertEquals(listOf(bgCheck), pump.row(AlertGroup.PUMP_ACTION).candidates.filter { it.source == "patch" })
    }

    /** A protected kind cannot be set apart: it would only look silenced. */
    @Test
    fun aProtectedKindIsNeverAnException() {
        val pump = sections(mapOf(occlusion.id to AlertChoice.OFF)).of(AlertSection.PUMP)

        assertTrue(pump.rows.all { it.exceptions.isEmpty() })
        assertTrue(pump.rows.none { occlusion in it.candidates })
        assertTrue(pump.rows.none { CoreAlert.BOLUS_FAILED in it.candidates })
    }

    /** The app's kinds of their own are rows already: there is nothing to set apart in that section. */
    @Test
    fun theAppSectionHasNoExceptions() {
        val app = sections().of(AlertSection.APP)

        assertTrue(app.rows.all { it.candidates.isEmpty() })
    }

    @Test
    fun aNewExceptionStartsOnTheOtherSideOfItsGroup() {
        assertEquals(AlertChoice.SILENT, firstExceptionChoice(AlertGroup.PUMP_ACTION, AlertChoice.RING))
        assertEquals(AlertChoice.OFF, firstExceptionChoice(AlertGroup.PUMP_INFO, AlertChoice.RING))
        assertEquals(AlertChoice.RING, firstExceptionChoice(AlertGroup.PUMP_ACTION, AlertChoice.OFF))
    }

    /** A phone that can vibrate offers Vibrate wherever there is a sound: not for Info, which has none. */
    @Test
    fun vibrateIsOfferedWhereThePhoneCanVibrate() {
        val pump = sections(mapOf(lgs.id to AlertChoice.OFF)).of(AlertSection.PUMP)

        assertEquals(AlertChoice.entries, pump.rows.single { it.setting == AlertGroup.PUMP_ACTION }.choices)
        assertEquals(listOf(AlertChoice.RING, AlertChoice.OFF), pump.rows.single { it.setting == AlertGroup.PUMP_INFO }.choices)
        assertEquals(AlertChoice.entries, sections().of(AlertSection.APP).rows.first().choices)
    }

    /** iOS and the desktop cannot vibrate without a sound: no Vibrate, and one stored on another phone shows as Ring. */
    @Test
    fun vibrateIsNotOfferedWhereThePhoneCannotVibrate() {
        val sections = sections(mapOf(AlertGroup.PUMP_ACTION.id to AlertChoice.VIBRATE, bgCheck.id to AlertChoice.VIBRATE), canVibrate = false)
        val action = sections.of(AlertSection.PUMP).rows.single { it.setting == AlertGroup.PUMP_ACTION }

        assertEquals(listOf(AlertChoice.RING, AlertChoice.SILENT, AlertChoice.OFF), action.choices)
        assertEquals(AlertChoice.RING, action.choice)
        assertEquals(AlertExceptionRow(bgCheck, AlertChoice.RING, listOf(AlertChoice.RING, AlertChoice.SILENT, AlertChoice.OFF)), action.exceptions.single())
        assertTrue(sections.of(AlertSection.APP).rows.all { AlertChoice.VIBRATE !in it.choices })
    }

    /** Each of the app's own rows says what Ring means for it: the eat timer is an alarm, carbs required one sound. */
    @Test
    fun aRowOfItsOwnSaysWhatRingMeans() {
        val app = sections().of(AlertSection.APP)

        assertEquals(setOf(AlertSeverity.CRITICAL), app.row(CoreAlert.EAT_REMINDER).levels)
        assertEquals(setOf(AlertSeverity.WARNING), app.row(CoreAlert.CARBS_REQUIRED).levels)
        assertEquals(setOf(AlertSeverity.WARNING), app.row(NightscoutAlert.ANNOUNCEMENT).levels)
        assertTrue(app.rows.all { it.members.isEmpty() })
    }

    /**
     * A group has the levels of its kinds, and lists them: "Needs action" holds the app's failed commands, which are
     * alarms, next to the patch's reminder, which is one sound (2026-11-27: the user could not tell which ring).
     */
    @Test
    fun aGroupHasTheLevelsOfItsKindsAndListsThem() {
        val pump = sections().of(AlertSection.PUMP)
        val action = pump.row(AlertGroup.PUMP_ACTION)

        assertEquals(setOf(AlertSeverity.CRITICAL, AlertSeverity.WARNING), action.levels)
        assertTrue(CoreAlert.COMMAND_FAILED in action.members)
        assertTrue(CoreAlert.BOLUS_CANCELLED in action.members)
        assertTrue(bgCheck in action.members)
        assertEquals(setOf(AlertSeverity.CRITICAL), pump.row(AlertGroup.PUMP_CRITICAL).levels)
        assertEquals(setOf(AlertSeverity.INFO), pump.row(AlertGroup.PUMP_INFO).levels)
    }

    /**
     * Each BG rule shows its own level, so the lows and highs have none of their own. Urgent low and missed readings
     * are alarms.
     */
    @Test
    fun theBgRulesShowTheirLevelThemselves() {
        val bg = sections().of(AlertSection.BG)

        assertTrue(bg.row(AlertGroup.BG_LOWS).levels.isEmpty())
        assertTrue(bg.row(AlertGroup.BG_LOWS).members.isEmpty())
        assertEquals(setOf(AlertSeverity.CRITICAL), bg.row(BgAlert.URGENT_LOW).levels)
        assertEquals(setOf(AlertSeverity.CRITICAL), bg.row(BgAlert.STALE).levels)
    }

    /** The line that keeps a choice from being forgotten: an exception set to Ring silences nothing, nor does Vibrate. */
    @Test
    fun silentOrOffCountsWhatIsNotRing() {
        val choices = mapOf(
            AlertGroup.PUMP_INFO.id to AlertChoice.OFF, bgCheck.id to AlertChoice.RING, CoreAlert.CARBS_NOT_SAVED.id to AlertChoice.SILENT,
            AlertGroup.BG_LOWS.id to AlertChoice.VIBRATE
        )

        assertEquals(2, silentOrOff(choices))
    }

    /**
     * A pause is its own line, not in the count: the 7 paused BG kinds read as 7 changed settings (2026-11-27). The line
     * says until when; with more than one pause, the last end.
     */
    @Test
    fun aPauseIsNotCountedButSaysUntilWhen() {
        assertNull(pausedUntil(emptyMap()))
        assertEquals(7_000L, pausedUntil(mapOf(BgAlert.LOW.id to 5_000L, BgAlert.HIGH.id to 7_000L)))
    }
}
