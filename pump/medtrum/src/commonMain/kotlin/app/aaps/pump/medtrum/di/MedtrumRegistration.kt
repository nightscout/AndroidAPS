package app.aaps.pump.medtrum.di

import androidx.lifecycle.ViewModel
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.pump.medtrum.MedtrumPlugin
import app.aaps.pump.medtrum.compose.MedtrumOverviewViewModel
import app.aaps.pump.medtrum.compose.MedtrumPatchViewModel
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelKey

/**
 * What makes the Medtrum appear in the app: the pump plugin, the ViewModels of its screens, its alert kinds, its packets
 * and its Bluetooth central.
 *
 * It is not contributed by itself. A platform includes it once it has the ports the driver needs (Android:
 * `MedtrumAndroidRegistration`). A platform without them has no Medtrum at all, so it never offers a pump that cannot work.
 */
@BindingContainer(includes = [MedtrumTransportBindings::class, MedtrumMemberInjectors::class, MedtrumAlertBindings::class])
object MedtrumRegistration {

    // Pump plugin registration - @IntKey range 1000-1200, see AppRootGraph for the overview
    @Provides
    @IntoMap
    @PumpDriver
    @IntKey(1120)
    fun medtrumPlugin(plugin: MedtrumPlugin): PluginBase = plugin

    @Provides
    @IntoMap
    @ViewModelKey(MedtrumOverviewViewModel::class)
    fun overviewViewModel(viewModel: MedtrumOverviewViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(MedtrumPatchViewModel::class)
    fun patchViewModel(viewModel: MedtrumPatchViewModel): ViewModel = viewModel
}
