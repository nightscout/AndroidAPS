package app.aaps.pump.tandem.di

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptionCatalogue
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.pump.tandem.TandemOptions
import app.aaps.pump.tandem.common.comm.link.EmulatorTandemLinkFactory
import app.aaps.pump.tandem.common.comm.link.PumpX2TandemLinkFactory
import app.aaps.pump.tandem.common.comm.link.TandemLinkFactory
import app.aaps.pump.tandem.emulator.TandemEmulatorTransport
import app.aaps.pump.tandem.emulator.TandemPumpEmulator
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/**
 * Picks the link to the Tandem pump: the in-tree emulator when the `emulate_tandem` option is on, otherwise the real
 * Bluetooth one through pumpX2.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object TandemLinkBindings {

    @Provides
    @IntoSet
    fun options(): ExternalOptionCatalogue = ExternalOptionCatalogue { TandemOptions.entries }

    @Provides
    @SingleIn(AppScope::class)
    fun provideLinkFactory(
        config: Config,
        pumpX2TandemLinkFactory: PumpX2TandemLinkFactory,
        aapsLogger: AAPSLogger,
        pumpEmulators: PumpEmulators
    ): TandemLinkFactory =
        if (config.isEnabled(TandemOptions.EMULATE_TANDEM)) {
            aapsLogger.debug(LTag.PUMPEMULATOR, "Tandem emulator active - real Bluetooth is not used")
            // The same pump after a test restarts the app: it runs on, as a real one would. The link is new.
            val emulator = pumpEmulators.getOrCreate(TandemPumpEmulator.KEY) { TandemPumpEmulator(aapsLogger = aapsLogger) }
            EmulatorTandemLinkFactory(TandemEmulatorTransport(emulator, aapsLogger))
        } else pumpX2TandemLinkFactory
}
