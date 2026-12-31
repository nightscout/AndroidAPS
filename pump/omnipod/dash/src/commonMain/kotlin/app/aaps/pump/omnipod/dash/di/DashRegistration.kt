package app.aaps.pump.omnipod.dash.di

import androidx.lifecycle.ViewModel
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.interfaces.configuration.ExternalOptionCatalogue
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.pump.defs.PumpModelCatalogue
import app.aaps.pump.omnipod.dash.OmnipodDashOptions
import app.aaps.pump.omnipod.dash.OmnipodDashPumpModel
import app.aaps.pump.omnipod.dash.OmnipodDashPumpPlugin
import app.aaps.pump.omnipod.dash.ui.compose.DashOverviewViewModel
import app.aaps.pump.omnipod.dash.ui.compose.DashPodHistoryViewModel
import app.aaps.pump.omnipod.dash.ui.wizard.compose.DashOmnipodWizardViewModel
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelKey

/**
 * What makes Omnipod Dash appear in the app: the pump plugin and its pump model, the ViewModels of its screens, its
 * alert kinds and the Bluetooth bindings.
 *
 * It is not contributed by itself. A platform includes it once it has the ports the driver needs (Android:
 * `DashAndroidRegistration`). A platform without them has no Omnipod Dash at all, so it never offers a pump that
 * cannot work.
 */
@BindingContainer(includes = [OmnipodDashBindings::class, OmnipodDashAlertBindings::class])
object DashRegistration {

    @Provides
    @IntoSet
    fun options(): ExternalOptionCatalogue = ExternalOptionCatalogue { OmnipodDashOptions.entries }

    // Pump plugin registration - @IntKey range 1000-1200, see AppRootGraph for the overview
    @Provides
    @IntoMap
    @PumpDriver
    @IntKey(1080)
    fun omnipodDashPlugin(plugin: OmnipodDashPumpPlugin): PluginBase = plugin

    @Provides
    @IntoSet
    fun pumpModels(): PumpModelCatalogue = object : PumpModelCatalogue {
        override val models: List<PumpModel> = listOf(OmnipodDashPumpModel)
    }

    @Provides
    @IntoMap
    @ViewModelKey(DashOverviewViewModel::class)
    fun overviewViewModel(viewModel: DashOverviewViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(DashPodHistoryViewModel::class)
    fun podHistoryViewModel(viewModel: DashPodHistoryViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(DashOmnipodWizardViewModel::class)
    fun wizardViewModel(viewModel: DashOmnipodWizardViewModel): ViewModel = viewModel
}
