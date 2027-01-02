package app.aaps.pump.omnipod.common.keys

import app.aaps.core.keys.interfaces.StringNonPreferenceKey

enum class DashStringNonPreferenceKey(
    override val key: String,
    override val defaultValue: String,
    override val exportable: Boolean = true
) : StringNonPreferenceKey {

    PodState("AAPS.OmnipodDash.pod_state", ""),

    /** The emulated pod, only with the `emulate_omnipod_dash` option. Not exported: it belongs to this phone. */
    EmulatedPod("AAPS.OmnipodDash.emulated_pod", "", exportable = false),

    /**
     * When the alerts of the pod started, see `OmnipodAlerts`: the same occurrence is raised again after an app
     * restart, so a silence the user gave holds. Used by Dash and Omnipod 5. Not exported: it belongs to this phone and
     * this pod.
     */
    AlertsRaisedAt("AAPS.Omnipod.alerts_raised_at", "", exportable = false),
}
