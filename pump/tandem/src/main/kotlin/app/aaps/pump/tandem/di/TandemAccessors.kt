package app.aaps.pump.tandem.di

import app.aaps.pump.tandem.mobi.ui.TandemUiController
import app.aaps.pump.tandem.common.comm.link.TandemLinkFactory
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.pump.tandem.mobi.TandemMobiPumpPlugin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo

/**
 * What an instrumented test needs from the Tandem driver. Read from the app's own graph rather than built by the test,
 * as `CarelevoAccessors` is, and declared here so that removing `:pump:tandem` from `settings.gradle` takes it with it.
 *
 * [tandemLinkFactory] is where a test sees whether it got the emulator (`EmulatorTandemLinkFactory`), and reaches its
 * test hooks through its transport. [tandemUiController] runs what the Actions screen sends straight to the pump. [tandemPumpUtil] and [tandemPumpStatus] hold the state a finished pairing sets.
 */
@ContributesTo(AppScope::class)
interface TandemAccessors {

    val tandemMobiPumpPlugin: TandemMobiPumpPlugin
    val tandemLinkFactory: TandemLinkFactory
    val tandemPumpUtil: TandemPumpUtil
    val tandemPumpStatus: TandemPumpStatus
    val tandemUiController: TandemUiController
}
