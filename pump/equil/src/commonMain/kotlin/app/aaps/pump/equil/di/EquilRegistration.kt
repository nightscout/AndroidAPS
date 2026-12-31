package app.aaps.pump.equil.di

import androidx.lifecycle.ViewModel
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.interfaces.configuration.ExternalOptionCatalogue
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.pump.defs.PumpModelCatalogue
import app.aaps.pump.equil.EquilOptions
import app.aaps.pump.equil.EquilPumpModel
import app.aaps.pump.equil.EquilPumpPlugin
import app.aaps.pump.equil.compose.EquilHistoryViewModel
import app.aaps.pump.equil.compose.EquilOverviewViewModel
import app.aaps.pump.equil.compose.EquilWizardViewModel
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelKey

/**
 * What makes the Equil appear in the app: the pump plugin and its pump model, the ViewModels of its screens, its alert kinds and its
 * Bluetooth central.
 *
 * It is not contributed by itself. A platform includes it once it has the ports the driver needs (Android:
 * `EquilAndroidRegistration`). A platform without them has no Equil at all, so it never offers a pump that cannot work.
 */
@BindingContainer(includes = [EquilTransportBindings::class, EquilAlertBindings::class])
object EquilRegistration {

    @Provides
    @IntoSet
    fun options(): ExternalOptionCatalogue = ExternalOptionCatalogue { EquilOptions.entries }

    // Pump plugin registration - @IntKey range 1000-1200, see AppRootGraph for the overview
    @Provides
    @IntoMap
    @PumpDriver
    @IntKey(1130)
    fun equilPlugin(plugin: EquilPumpPlugin): PluginBase = plugin

    @Provides
    @IntoSet
    fun pumpModels(): PumpModelCatalogue = object : PumpModelCatalogue {
        override val models: List<PumpModel> = listOf(EquilPumpModel)
    }

    @Provides
    @IntoMap
    @ViewModelKey(EquilOverviewViewModel::class)
    fun overviewViewModel(viewModel: EquilOverviewViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(EquilWizardViewModel::class)
    fun wizardViewModel(viewModel: EquilWizardViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(EquilHistoryViewModel::class)
    fun historyViewModel(viewModel: EquilHistoryViewModel): ViewModel = viewModel
}
