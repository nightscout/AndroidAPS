package app.aaps.plugins.dexcomg7.keys

import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.plugins.dexcomg7.DexcomG7Strings

/** The switches of the Dexcom G7 / ONE+ source. The keys are stored settings, so they keep the name from before the driver was renamed to G7. */
enum class DexcomG7BooleanKey(
    override val key: String,
    override val defaultValue: Boolean,
    override val title: TextRef,
    override val summary: TextRef? = null,
    override val defaultedBySM: Boolean = false,
    override val calculatedDefaultValue: Boolean = false,
    override val engineeringModeOnly: Boolean = false,
    override val showInApsMode: Boolean = true,
    override val showInNsClientMode: Boolean = true,
    override val showInPumpControlMode: Boolean = true,
    override val dependency: BooleanPreferenceKey? = null,
    override val negativeDependency: BooleanPreferenceKey? = null,
    override val hideParentScreenIfHidden: Boolean = true,
    override val exportable: Boolean = false,
) : BooleanPreferenceKey {

    /**
     * Switches the pre-soak sensor to production by itself, [DexcomG7IntKey.AutoPromoteHours]
     * after the sensor was applied, when its readings are recent and real. The promote button still works.
     *
     * Off by default: the switch stops the sensor in use, and the rest of its life is lost.
     */
    AutoPromote(
        key = "dexcom_oneplus_staging_auto_promote",
        defaultValue = false,
        title = DexcomG7Strings.staging_auto_promote_title,
        summary = DexcomG7Strings.staging_auto_promote_summary,
    ),

    /**
     * Direct-to-watch: a Wear OS watch also reads the sensor that feeds the loop, in the sensor's
     * watch slot, so the watch faces keep a value when the phone is away. The watch's readings stay
     * on the watch and never reach the loop.
     *
     * Off by default. Offered only where the phone has a watch link (Wear OS).
     */
    WatchDirect(
        key = "dexcom_oneplus_watch_direct",
        defaultValue = false,
        title = DexcomG7Strings.dexcom_g7_watch_direct,
        summary = DexcomG7Strings.dexcom_g7_watch_direct_summary,
    ),

    /**
     * Direct-to-watch: the watch sends its own readings to the phone, and the loop uses the ones the
     * phone did not get itself. For a phone whose Bluetooth misses the sensor while the watch still
     * hears it. The phone checks each reading (same sensor, value in range, not in the future) and
     * drops the ones it already has.
     *
     * Off by default: with it off, the watch's readings stay on the watch.
     */
    WatchReadingsToLoop(
        key = "dexcom_oneplus_watch_readings_to_loop",
        defaultValue = false,
        title = DexcomG7Strings.dexcom_g7_watch_readings_to_loop,
        summary = DexcomG7Strings.dexcom_g7_watch_readings_to_loop_summary,
        dependency = WatchDirect,
    ),
}
