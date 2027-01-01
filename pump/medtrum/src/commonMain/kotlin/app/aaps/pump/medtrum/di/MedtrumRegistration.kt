package app.aaps.pump.medtrum.di

import androidx.lifecycle.ViewModel
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.interfaces.configuration.ExternalOptionCatalogue
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.pump.defs.PumpModelCatalogue
import app.aaps.pump.medtrum.MedtrumOptions
import app.aaps.pump.medtrum.MedtrumPlugin
import app.aaps.pump.medtrum.MedtrumPumpModel
import app.aaps.pump.medtrum.compose.MedtrumOverviewViewModel
import app.aaps.pump.medtrum.compose.MedtrumPatchViewModel
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelKey

/**
 * What makes the Medtrum appear in the app: the pump plugin and its pump models, the ViewModels of its screens, its alert
 * kinds, its packets, its emulator switch and its Bluetooth central.
 *
 * It is not contributed by itself. A platform includes it once it has the ports the driver needs (Android:
 * `MedtrumAndroidRegistration`). A platform without them has no Medtrum at all, so it never offers a pump that cannot work.
 */
@BindingContainer(includes = [MedtrumTransportBindings::class, MedtrumMemberInjectors::class, MedtrumAlertBindings::class])
object MedtrumRegistration {

    @Provides
    @IntoSet
    fun options(): ExternalOptionCatalogue = ExternalOptionCatalogue { MedtrumOptions.entries }

    // Pump plugin registration - @IntKey range 1000-1200, see AppRootGraph for the overview
    @Provides
    @IntoMap
    @PumpDriver
    @IntKey(1120)
    fun medtrumPlugin(plugin: MedtrumPlugin): PluginBase = plugin

    @Provides
    @IntoSet
    fun pumpModels(): PumpModelCatalogue = object : PumpModelCatalogue {
        override val models: List<PumpModel> = MedtrumPumpModel.entries
    }

    @Provides
    @IntoMap
    @ViewModelKey(MedtrumOverviewViewModel::class)
    fun overviewViewModel(viewModel: MedtrumOverviewViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(MedtrumPatchViewModel::class)
    fun patchViewModel(viewModel: MedtrumPatchViewModel): ViewModel = viewModel
}
