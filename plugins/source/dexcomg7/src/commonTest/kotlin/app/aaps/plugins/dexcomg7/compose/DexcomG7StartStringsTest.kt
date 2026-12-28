package app.aaps.plugins.dexcomg7.compose

import app.aaps.core.interfaces.resources.formatTemplate
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.dexcomg7.DexcomG7Strings
import app.aaps.plugins.dexcomg7.DexcomG7StringsValues
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Every line of the sensor start wizard that takes arguments.
 *
 * A wrong **id** cannot happen - `DexcomG7Strings` is generated from `strings.xml`, so it would not
 * compile. A wrong argument **count or order** compiles perfectly and is only seen by the person
 * reading the screen, because the resolvers catch the format error and answer with a fallback. So
 * each template is filled here with the same number of arguments the screen passes - of the same
 * types - and the result has to carry every one of them with no placeholder left over.
 *
 * `allArgumentsLand` is the assertion, and the last test in this file is the test of it: a call
 * with one argument too few must fail it.
 */
class DexcomG7StartStringsTest {

    private fun template(ref: TextRef): String {
        val named = ref as TextRef.Named
        return assertNotNull(DexcomG7StringsValues.textOf(named.name, null), "no English text for ${named.name}")
    }

    /** Fills [ref] with [args] and checks every one of them is in the result and nothing is left. */
    private fun allArgumentsLand(ref: TextRef, vararg args: Any): String {
        val name = (ref as TextRef.Named).name
        val text = formatTemplate(template(ref), args.toList())
        assertTrue(!text.contains('%'), "$name left a placeholder unfilled: $text")
        var at = -1
        for (arg in args) {
            val found = text.indexOf(arg.toString(), startIndex = at + 1)
            assertTrue(found > at, "$name does not carry $arg in the expected order: $text")
            at = found
        }
        return text
    }

    @Test
    fun `every line with a value carries it`() {
        listOf(
            DexcomG7Strings.dexcom_g7_start_replaces,
            DexcomG7Strings.dexcom_g7_start_replaces_main,
            DexcomG7Strings.dexcom_g7_start_replaces_presoak,
            DexcomG7Strings.dexcom_g7_start_old_code,
            DexcomG7Strings.dexcom_g7_start_code_for,
        ).forEach { allArgumentsLand(it, "DX02AB") }
        allArgumentsLand(DexcomG7Strings.dexcom_g7_start_serial, "123456789012")
        allArgumentsLand(DexcomG7Strings.dexcom_g7_emulated_new_sensor, "DX021001")
        allArgumentsLand(DexcomG7Strings.dexcom_g7_emulated_running_sensor, "DX022001")
        allArgumentsLand(DexcomG7Strings.dexcom_g7_scan_signal, -67)
        allArgumentsLand(DexcomG7Strings.dexcom_g7_state_no_signal, 7)
    }

    /** If a plain line ever gains a placeholder this fails here and not on a phone. */
    @Test
    fun `the plain lines of the wizard take no arguments`() {
        listOf(
            DexcomG7Strings.dexcom_g7_start_title,
            DexcomG7Strings.dexcom_g7_start_leave,
            DexcomG7Strings.dexcom_g7_start_which,
            DexcomG7Strings.dexcom_g7_start_main_text,
            DexcomG7Strings.dexcom_g7_start_presoak_text,
            DexcomG7Strings.dexcom_g7_start_presoak_needs_main,
            DexcomG7Strings.dexcom_g7_start_before,
            DexcomG7Strings.dexcom_g7_start_permission,
            DexcomG7Strings.dexcom_g7_start_bluetooth,
            DexcomG7Strings.dexcom_g7_start_turn_on,
            DexcomG7Strings.dexcom_g7_start_code,
            DexcomG7Strings.dexcom_g7_start_find,
            DexcomG7Strings.dexcom_g7_start_find_scanned,
            DexcomG7Strings.dexcom_g7_start_find_pick,
            DexcomG7Strings.dexcom_g7_start_is_main,
            DexcomG7Strings.dexcom_g7_start_check,
            DexcomG7Strings.dexcom_g7_start_connect_main,
            DexcomG7Strings.dexcom_g7_start_connect_presoak,
            DexcomG7Strings.dexcom_g7_start_change_code,
            DexcomG7Strings.dexcom_g7_start_in_background,
            DexcomG7Strings.dexcom_g7_start_background_note,
            DexcomG7Strings.dexcom_g7_bluetooth_off,
            DexcomG7Strings.dexcom_g7_certs_missing_message,
            DexcomG7Strings.dexcom_g7_certs_scan,
            DexcomG7Strings.dexcom_g7_certs_scan_hint,
            DexcomG7Strings.dexcom_g7_competing_apps_message,
            DexcomG7Strings.dexcom_g7_competing_apps_title,
            DexcomG7Strings.dexcom_g7_help_certs,
            DexcomG7Strings.dexcom_g7_pairing_code_hint,
            DexcomG7Strings.dexcom_g7_pairing_code_hint_or_type,
            DexcomG7Strings.dexcom_g7_pairing_code_invalid,
            DexcomG7Strings.dexcom_g7_pairing_code_label,
            DexcomG7Strings.dexcom_g7_permissions_needed,
            DexcomG7Strings.dexcom_g7_plugin_stopped,
            DexcomG7Strings.dexcom_g7_request_permissions,
            DexcomG7Strings.dexcom_g7_scan_barcode_mismatch,
            DexcomG7Strings.dexcom_g7_scan_empty,
            DexcomG7Strings.dexcom_g7_scan_last_used,
            DexcomG7Strings.dexcom_g7_scan_scanning,
            DexcomG7Strings.dexcom_g7_scan_slot_held,
            DexcomG7Strings.dexcom_g7_scan_unnamed,
            DexcomG7Strings.dexcom_g7_slot_conflict_dismiss,
            DexcomG7Strings.dexcom_g7_slot_conflict_message,
            DexcomG7Strings.dexcom_g7_slot_conflict_promote,
            DexcomG7Strings.dexcom_g7_slot_conflict_restart,
            DexcomG7Strings.dexcom_g7_slot_conflict_title,
            DexcomG7Strings.dexcom_g7_slot_production_short,
            DexcomG7Strings.dexcom_g7_slot_staging_short,
            DexcomG7Strings.dexcom_g7_staging_is_production,
        ).forEach { ref ->
            assertTrue(!template(ref).contains('%'), "${(ref as TextRef.Named).name} has a placeholder but is used without arguments")
        }
    }

    @Test
    fun `a template filled with one argument too few keeps its placeholder`() {
        // The test of the test. Without this a passing suite would prove nothing about the check.
        val text = formatTemplate(template(DexcomG7Strings.dexcom_g7_calibration_last_sent), listOf("9.5 mmol/L"))
        assertTrue(text.contains('%'), "the unfilled check has no teeth: $text")
    }
}
