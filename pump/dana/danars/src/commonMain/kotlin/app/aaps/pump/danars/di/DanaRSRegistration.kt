package app.aaps.pump.danars.di

import androidx.lifecycle.ViewModel
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.pump.danars.DanaRSPlugin
import app.aaps.pump.danars.comm.DanaRSPacket
import app.aaps.pump.danars.comm.DanaRSPacketNotifyAlarm
import app.aaps.pump.danars.comm.DanaRSPacketNotifyDeliveryComplete
import app.aaps.pump.danars.comm.DanaRSPacketNotifyDeliveryRateDisplay
import app.aaps.pump.danars.comm.DanaRSPacketNotifyMissedBolusAlarm
import app.aaps.pump.danars.compose.DanaRSOverviewViewModel
import app.aaps.pump.danars.compose.DanaRSPairWizardViewModel
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import dev.zacsweers.metro.IntKey as MetroIntKey

/**
 * What makes Dana RS and Dana-i appear in the app: the pump plugin, the ViewModels of its screens, the packets the
 * pump sends by itself and the Bluetooth bindings.
 *
 * It is not contributed by itself. A platform includes it once it has the ports the driver needs (Android:
 * `DanaRSAndroidRegistration`, iOS: `DanaRSIosRegistration`). A platform without them has no Dana RS at all, so it
 * never offers a pump that cannot work.
 */
@BindingContainer(includes = [DanaRSTransportBindings::class])
object DanaRSRegistration {

    // Pump plugin registration - @MetroIntKey range 1000-1200, see AppRootGraph for the overview
    @Provides
    @IntoMap
    @PumpDriver
    @MetroIntKey(1040)
    fun danaRSPlugin(plugin: DanaRSPlugin): PluginBase = plugin

    @Provides
    @IntoMap
    @ViewModelKey(DanaRSOverviewViewModel::class)
    fun overviewViewModel(viewModel: DanaRSOverviewViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(DanaRSPairWizardViewModel::class)
    fun pairWizardViewModel(viewModel: DanaRSPairWizardViewModel): ViewModel = viewModel

    /** The packets the pump sends by itself. A packet that answers one AAPS sent does not belong here. */
    @Provides
    fun packetsFromThePump(
        notifyAlarm: DanaRSPacketNotifyAlarm,
        notifyDeliveryComplete: DanaRSPacketNotifyDeliveryComplete,
        notifyDeliveryRateDisplay: DanaRSPacketNotifyDeliveryRateDisplay,
        notifyMissedBolusAlarm: DanaRSPacketNotifyMissedBolusAlarm
    ): Set<DanaRSPacket> =
        setOf(notifyAlarm, notifyDeliveryComplete, notifyDeliveryRateDisplay, notifyMissedBolusAlarm)
}