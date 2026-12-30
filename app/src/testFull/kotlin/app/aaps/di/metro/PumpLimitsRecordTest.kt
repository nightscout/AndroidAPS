package app.aaps.di.metro

import app.aaps.core.data.pump.defs.DoseSteps
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.PumpModelId
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TempBasalLimits
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.defs.determineCorrectBasalSize
import app.aaps.core.interfaces.pump.defs.determineCorrectBolusSize
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.database.persistence.converters.toDb
import app.aaps.pump.carelevo.CarelevoPumpModel
import app.aaps.pump.dana.DanaPumpModel
import app.aaps.pump.diaconn.DiaconnG8PumpModel
import app.aaps.pump.eopatch.EopatchPumpModel
import app.aaps.pump.equil.EquilPumpModel
import app.aaps.pump.insight.InsightPumpModel
import app.aaps.pump.medtronic.MedtronicPumpModel
import app.aaps.pump.medtrum.MedtrumPumpModel
import app.aaps.pump.omnipod.dash.OmnipodDashPumpModel
import app.aaps.pump.omnipod.eros.OmnipodErosPumpModel
import app.aaps.pump.omnipod.omnipod5.Omnipod5PumpModel
import app.aaps.shared.tests.TestPatchPump
import app.aaps.shared.tests.TestTubedPump
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import info.nightscout.pump.combov2.ComboPumpModel
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import java.io.File
import java.lang.reflect.Modifier
import java.util.Locale
import java.util.zip.CRC32

/**
 * The limits, steps and stored names of every pump, as `pump-limits.txt` records them.
 *
 * The limits decide what the pump is asked to deliver, and the names connect the saved treatments to their pump. The
 * record keeps both the same while the definitions move into the pump modules.
 *
 * A wrong value fails here. When a value has to change, change its line in the record by hand: the test never writes the
 * record itself, so nobody commits a changed limit without reading it. The values of the build are in the file that the
 * message names. A pump that is new needs no block here: its module tests it.
 */
class PumpLimitsRecordTest {

    private val root = testRoot()

    /** The pumps of all drivers, and the old types that only records still have. */
    private val models: Map<String, PumpModel> = (root.pumpModels.all + PumpType.entries).associateBy { it.id.name }

    private val record: Map<String, String> = blocks(checkNotNull(javaClass.getResource("/pump-limits.txt")).readText())

    @Test
    fun `every recorded pump keeps its values`() {
        val differences = record.mapNotNull { (name, expected) ->
            val actual = models[name]?.let { block(it) } ?: return@mapNotNull "$name is gone, and saved treatments name it"
            if (actual == expected) null else "$name\n" + changedLines(expected, actual)
        }

        if (differences.isNotEmpty()) {
            val now = File("build/pump-limits.txt").apply { parentFile.mkdirs() }
            now.writeText(models.entries.joinToString("\n") { "[${it.key}]\n${block(it.value)}" })
            assertWithMessage("The values of this build are in ${now.absolutePath}").that(differences.joinToString("\n")).isEmpty()
        }
        // An empty record would accept everything.
        assertThat(record.size).isAtLeast(40)
    }

    /** A driver can change its description. Without a pump, it has the values of its type, and the type is the recorded one. */
    @Test
    fun `every driver starts with the values of its pump`() {
        val drivers = (root.contributedPlugins + root.contributedPumpDriverPlugins).values.filterIsInstance<Pump>()
        for (driver in drivers) {
            val name = checkNotNull(driver::class.simpleName)
            assertWithMessage("$name, description").that(describe(driver.pumpDescription)).isEqualTo(describe(PumpDescription().fillFor(driver.model())))
        }
        assertThat(drivers.associate { it::class.simpleName to it.model() }).containsAtLeastEntriesIn(FIRST_MODELS)
    }

    /** Without it, the user can't choose the pump for the virtual pump, and a client of an older master does not know it. */
    @Test
    fun `every driver adds its pump to the list`() {
        for (driver in (root.contributedPlugins + root.contributedPumpDriverPlugins).values.filterIsInstance<Pump>())
            assertWithMessage(driver::class.simpleName).that(root.pumpModels.all).contains(driver.model())
    }

    /** Two pumps with one id, or with one name in the database, would mix up their treatments. */
    @Test
    fun `no two pumps share an id`() {
        assertThat(root.pumpModels.all.map { it.id }).containsNoDuplicates()
        assertThat(root.pumpModels.all.map { it.id.toDb() }).containsNoDuplicates()
    }

    /** An older master sends only the name of its pump. With two pumps of one name, the client would work with the limits of the first. */
    @Test
    fun `a client finds each pump by its name`() {
        for (model in root.pumpModels.all)
            assertWithMessage(model.id.name).that(root.pumpModels.byDescription(model.description)).isEqualTo(model)
    }

    /** A value that the record does not show could change unseen. */
    @Test
    fun `the record shows every value of a pump description`() {
        val unseen = PumpDescription::class.java.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.filter { field ->
            val description = PumpDescription().fillFor(TestPatchPump)
            val before = describe(description)
            field.isAccessible = true
            field.set(
                description,
                when (val value = field.get(description)) {
                    is Boolean   -> !value
                    is Int       -> value + 1
                    is Double    -> if (value == Double.MAX_VALUE) 1.0 else value + 1.0
                    is PumpModel -> TestTubedPump
                    else         -> error("${field.name} has a type that this test does not know")
                }
            )
            describe(description) == before
        }.map { it.name }

        assertThat(unseen).isEmpty()
    }

    /** All that the app takes from a pump. */
    private fun block(model: PumpModel): String = buildString {
        val limits = model.limits
        appendLine("stored: database ${model.id.toDb()}, JSON ${Json.encodeToString(PumpModelId.serializer(), model.id)}")
        appendLine("name: \"${model.description}\", a client reads it as ${(root.pumpModels.byDescription(model.description) ?: PumpType.GENERIC_AAPS).id}")
        appendLine("user log: ${model.source.name}")
        append(describe(PumpDescription().fillFor(model)))
        appendLine("type, highest basal: ${limits.basal.max ?: "none"}")
        appendLine("type, temp basal: ${tempBasal(limits.tempBasal)}")
        val extended = limits.extendedBolus?.run { "step $step, dose $min to ${limit(max ?: Double.MAX_VALUE)}, duration step $durationStep, longest $maxDuration" }
        appendLine("type, extended bolus: ${extended ?: "none"}")
        appendLine("type, bolus steps by amount: ${byAmount(limits.bolus)}")
        appendLine("type, basal steps by amount: ${byAmount(limits.basal.steps)}")
        appendLine("type, shows the battery level: ${limits.reportsBatteryLevel}")
        appendLine("bolus rounding: ${rounding { model.determineCorrectBolusSize(it) }}")
        appendLine("basal rounding: ${rounding { model.determineCorrectBasalSize(it) }}")
    }

    private fun tempBasal(limits: TempBasalLimits?): String = when (limits) {
        is TempBasalLimits.Percent  -> with(limits) { "Percent, step ${step.toDouble()}, highest ${max.toDouble()}, duration step $durationStep, longest $maxDuration" }
        is TempBasalLimits.Absolute -> with(limits) { "Absolute, step $step, highest $max, duration step $durationStep, longest $maxDuration" }
        null                        -> "none"
    }

    private fun byAmount(steps: DoseSteps): String =
        steps.byAmount.joinToString { "%.3f {%.3f-%s}".format(Locale.ROOT, it.step, it.from, it.to?.let { to -> "%.3f".format(Locale.ROOT, to) } ?: "~") }.ifEmpty { "none" }

    /** The description that the drivers and the app work with. */
    private fun describe(description: PumpDescription): String = with(description) {
        val abilities = listOf(
            "bolus" to isBolusCapable, "extended bolus" to isExtendedBolusCapable, "temp basal" to isTempBasalCapable,
            "temp basal of 15 min" to tempDurationStep15mAllowed, "temp basal of 30 min" to tempDurationStep30mAllowed,
            "basal profile" to isSetBasalProfileCapable, "basal rates of 30 min" to is30minBasalRatesCapable, "refill" to isRefillingCapable,
            "new battery" to isBatteryReplaceable, "daily totals" to supportsTDDs,
            "own unreachable alert" to hasCustomUnreachableAlertCheck, "patch pump" to isPatchPump, "hardware link" to useHardwareLink
        )
        val style = when (tempBasalStyle) {
            PumpDescription.PERCENT  -> "percent"
            PumpDescription.ABSOLUTE -> "absolute"
            else                     -> "style $tempBasalStyle"
        }
        buildString {
            appendLine("pump type: ${pumpType.id}")
            appendLine("yes: ${abilities.filter { it.second }.joinToString { it.first }}")
            appendLine("no: ${abilities.filterNot { it.second }.joinToString { it.first }}")
            appendLine("bolus: step $bolusStep")
            appendLine(
                if (!isExtendedBolusCapable) "extended bolus: none"
                else "extended bolus: step $extendedBolusStep, dose $extendedBolusMinAmount to ${limit(extendedBolusMaxAmount)}, " +
                    "duration step $extendedBolusDurationStep, longest $extendedBolusMaxDuration"
            )
            appendLine("temp basal: $style, duration step $tempDurationStep, longest $tempMaxDuration")
            appendLine("temp basal in percent: step $tempPercentStep, highest $maxTempPercent")
            appendLine("temp basal in U/h: step $tempAbsoluteStep, highest $maxTempAbsolute")
            appendLine("basal: step $basalStep, $basalMinimumRate to $basalMaximumRate")
            appendLine("reservoir: shows up to $maxReservoirReading")
        }
    }

    private fun limit(value: Double): String = if (value == Double.MAX_VALUE) "no limit" else value.toString()

    /** The amounts near the borders of the steps, and a checksum over each 0.005 up to 50. */
    private fun rounding(round: (Double) -> Double): String {
        val checksum = CRC32()
        for (i in 0..10_000) checksum.update("${round(i / 200.0)};".toByteArray())
        return AMOUNTS.joinToString(" ") { "$it>${round(it)}" } + ", up to 50 checksum ${checksum.value}"
    }

    private fun blocks(text: String): Map<String, String> =
        text.replace("\r\n", "\n").split(Regex("(?m)^\\[")).drop(1).associate { it.substringBefore("]\n") to it.substringAfter("]\n").trimEnd() + "\n" }

    private fun changedLines(expected: String, actual: String): String {
        val old = expected.lines()
        val new = actual.lines()
        return ((old - new.toSet()).map { "  record: $it" } + (new - old.toSet()).map { "  now:    $it" }).joinToString("\n")
    }

    private companion object {

        val AMOUNTS = listOf(0.0, 0.004, 0.01, 0.024, 0.026, 0.07, 0.12, 0.33, 0.98, 1.0, 1.03, 1.99, 2.0, 2.07, 4.98, 5.0, 5.13, 9.98, 10.0, 10.26, 14.98, 15.0, 15.3, 24.9, 30.07, 36.0, 60.0)

        /** What each driver takes its pump for until it knows better. */
        val FIRST_MODELS: Map<String?, PumpModel> = mapOf(
            "CarelevoPumpPlugin" to CarelevoPumpModel,
            "ComboV2Plugin" to ComboPumpModel,
            "DanaRKoreanPlugin" to DanaPumpModel.DANA_R_KOREAN,
            "DanaRPlugin" to DanaPumpModel.DANA_R,
            "DanaRSPlugin" to DanaPumpModel.DANA_RS,
            "DanaRv2Plugin" to DanaPumpModel.DANA_RV2,
            "DiaconnG8Plugin" to DiaconnG8PumpModel,
            "EopatchPumpPlugin" to EopatchPumpModel,
            "EquilPumpPlugin" to EquilPumpModel,
            "InsightPlugin" to InsightPumpModel,
            "MedtronicPumpPlugin" to MedtronicPumpModel.MEDTRONIC_522_722,
            "MedtrumPlugin" to MedtrumPumpModel.MEDTRUM_UNTESTED,
            "O5PumpPlugin" to Omnipod5PumpModel,
            "OmnipodDashPumpPlugin" to OmnipodDashPumpModel,
            "OmnipodErosPumpPlugin" to OmnipodErosPumpModel,
            "VirtualPumpPlugin" to PumpType.GENERIC_AAPS
        )
    }
}
