package app.aaps.plugins.dexcomg7.driver

import app.aaps.plugins.dexcomg7.driver.session.G7BondRepairState

/**
 * Callback surface for `G7CgmDriver`.
 */
interface G7GlucoseWatcher {
    fun onWarmup(state: G7WarmupState)
    fun onGlucose(sample: G7GlucoseSample)
    fun onSession(up: Boolean, reason: String?)
    fun onError(message: String, fatal: Boolean)

    /** The state of a stale bond and of its repair changed, see `G7BondRepair`. */
    fun onBondRepair(state: G7BondRepairState) {}
}
