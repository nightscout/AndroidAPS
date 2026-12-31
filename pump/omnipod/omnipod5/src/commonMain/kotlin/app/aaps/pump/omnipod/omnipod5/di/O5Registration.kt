package app.aaps.pump.omnipod.omnipod5.di

import androidx.lifecycle.ViewModel
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.interfaces.configuration.ExternalOptionCatalogue
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.pump.defs.PumpModelCatalogue
import app.aaps.pump.omnipod.omnipod5.O5PumpPlugin
import app.aaps.pump.omnipod.omnipod5.Omnipod5Options
import app.aaps.pump.omnipod.omnipod5.Omnipod5PumpModel
import app.aaps.pump.omnipod.omnipod5.ui.O5CredentialImportViewModel
import app.aaps.pump.omnipod.omnipod5.ui.compose.O5OverviewViewModel
import app.aaps.pump.omnipod.omnipod5.ui.compose.O5PodHistoryViewModel
import app.aaps.pump.omnipod.omnipod5.ui.wizard.compose.O5OmnipodWizardViewModel
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelKey

/**
 * What makes Omnipod 5 appear in the app: the pump plugin and its pump model, the ViewModels of its screens, its alert
 * kinds and the Bluetooth bindings.
 *
 * It is not contributed by itself. A platform includes it once it has the ports the driver needs (Android:
 * `O5AndroidRegistration`). A platform without them has no Omnipod 5 at all, so it never offers a pump that cannot
 * work.
 */
@BindingContainer(includes = [O5RadioBindings::class, O5AlertBindings::class])
object O5Registration {

    @Provides
    @IntoSet
    fun options(): ExternalOptionCatalogue = ExternalOptionCatalogue { Omnipod5Options.entries }

    // Pump plugin registration - @IntKey range 1000-1200, see AppRootGraph for the overview
    @Provides
    @IntoMap
    @PumpDriver
    @IntKey(1085)
    fun omnipod5Plugin(plugin: O5PumpPlugin): PluginBase = plugin

    @Provides
    @IntoSet
    fun pumpModels(): PumpModelCatalogue = object : PumpModelCatalogue {
        override val models: List<PumpModel> = listOf(Omnipod5PumpModel)
    }

    @Provides
    @IntoMap
    @ViewModelKey(O5OverviewViewModel::class)
    fun overviewViewModel(viewModel: O5OverviewViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(O5PodHistoryViewModel::class)
    fun podHistoryViewModel(viewModel: O5PodHistoryViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(O5CredentialImportViewModel::class)
    fun credentialImportViewModel(viewModel: O5CredentialImportViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(O5OmnipodWizardViewModel::class)
    fun wizardViewModel(viewModel: O5OmnipodWizardViewModel): ViewModel = viewModel
}
