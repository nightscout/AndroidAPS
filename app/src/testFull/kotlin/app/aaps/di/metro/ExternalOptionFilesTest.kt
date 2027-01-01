package app.aaps.di.metro

import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.moduleOf
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test

/** The switch files of the app and its drivers. Each driver defines its own, so only the graph has them all. */
class ExternalOptionFilesTest {

    private val options = testRoot().config.externalOptions

    /** Users and testers know the names. A switch that is new needs no change here. */
    @Test
    fun `the files that older versions knew still work`() {
        assertThat(options.map { it.filename }).containsAtLeast(
            "engineering_mode", "unfinished_mode", "show_user_actions_on_watch_only", "ignore_nightscout_v3_errors", "do_not_send_sms_on_profile_change",
            "enable_autotune", "disable_leakcanary", "full_sync_all",
            "emulate_dana_rs_v1", "emulate_dana_rs_v3", "emulate_dana_ble5", "emulate_dana_rs_reject_tbr", "emulate_dana_r", "emulate_dana_r_korean",
            "emulate_dana_r_v2", "emulate_equil", "emulate_diaconn", "emulate_omnipod_dash", "emulate_omnipod_5", "emulate_carelevo",
            "emulate_carelevo_low_battery", "emulate_carelevo_occlusion", "emulate_carelevo_low_battery_alert", "emulate_carelevo_invalid_temperature",
            "emulate_eversense", "emulate_dexcom_g7", "emulate_libre2", "record_libre2"
        )
    }

    /** Two switches with one file would be turned on together. */
    @Test
    fun `every switch has a file of its own`() {
        assertThat(options.map { it.filename }).containsNoDuplicates()
    }

    /** The switch for an emulator belongs to its driver, so that a new driver changes no shared list. */
    @Test
    fun `the shared list has no switch for an emulator`() {
        val emulators = ExternalOptions.entries.filter { it.isPumpEmulator || it.filename.startsWith("emulate_") }

        assertWithMessage("Define it in the module of the driver, as EquilOptions (rule D13 in _docs/PUMP_DRIVER_ACCEPTANCE.md)").that(emulators).isEmpty()
    }

    /** With an emulated pump the queue does not ask for Bluetooth. An emulated sensor must not count: its pump can be a real one. */
    @Test
    fun `only the emulated pumps need no Bluetooth`() {
        val (ofPumps, ofSensors) = options.filter { it.filename.startsWith("emulate_") }.partition { moduleOf(it.javaClass).startsWith("pump/") }

        assertThat(ofPumps).isNotEmpty()
        assertThat(ofSensors).isNotEmpty()
        assertThat(options.filter { it.isPumpEmulator }).containsExactlyElementsIn(ofPumps)
    }
}
