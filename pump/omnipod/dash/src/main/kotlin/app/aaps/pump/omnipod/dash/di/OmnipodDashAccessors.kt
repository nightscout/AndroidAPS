package app.aaps.pump.omnipod.dash.di

import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.dash.OmnipodDashPumpPlugin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo

/**
 * What an instrumented test needs from the Omnipod Dash driver. Read from the app's own graph rather than built by the
 * test, for the reasons `DanaAccessors` in `:pump:dana:common` gives, and declared here so that removing
 * `:pump:omnipod:dash` from `settings.gradle` takes it with it.
 *
 * [dashBleCentral] is where a test sees whether it got the emulator: it is an `EmulatedBleCentral` then, and its one
 * device is the emulated pod with the test hooks.
 */
@ContributesTo(AppScope::class)
interface OmnipodDashAccessors {

    val omnipodDashPumpPlugin: OmnipodDashPumpPlugin
    val dashPodStateManager: OmnipodDashPodStateManager

    @OmnipodDashCentral
    val dashBleCentral: BleCentral
}
