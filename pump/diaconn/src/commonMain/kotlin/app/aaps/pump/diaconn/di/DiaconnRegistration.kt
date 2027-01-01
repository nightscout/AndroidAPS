package app.aaps.pump.diaconn.di

import androidx.lifecycle.ViewModel
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.pump.defs.PumpModelCatalogue
import app.aaps.pump.diaconn.DiaconnG8Plugin
import app.aaps.pump.diaconn.DiaconnG8PumpModel
import app.aaps.pump.diaconn.compose.DiaconnHistoryViewModel
import app.aaps.pump.diaconn.compose.DiaconnOverviewViewModel
import app.aaps.pump.diaconn.compose.DiaconnPairWizardViewModel
import app.aaps.pump.diaconn.compose.DiaconnUserOptionsViewModel
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelKey

/**
 * What makes the Diaconn G8 appear in the app: the pump plugin and its pump model, the ViewModels of its screens, the
 * member injectors of its packets, its alert kinds, the Bluetooth bindings and the cloud client.
 *
 * It is not contributed by itself. A platform includes it once it has the ports the driver needs (Android:
 * `DiaconnAndroidRegistration`, iOS: `DiaconnIosRegistration`). A platform without them has no Diaconn G8 at all, so it
 * never offers a pump that cannot work.
 */
@BindingContainer(
    includes = [DiaconnTransportBindings::class, DiaconnMemberInjectors::class, DiaconnAlertBindings::class, DiaconnCloudBindings::class]
)
object DiaconnRegistration {

    // Pump plugin registration - @IntKey range 1000-1200, see AppRootGraph for the overview
    @Provides
    @IntoMap
    @PumpDriver
    @IntKey(1100)
    fun diaconnG8Plugin(plugin: DiaconnG8Plugin): PluginBase = plugin

    @Provides
    @IntoSet
    fun pumpModels(): PumpModelCatalogue = object : PumpModelCatalogue {
        override val models: List<PumpModel> = listOf(DiaconnG8PumpModel)
    }

    @Provides
    @IntoMap
    @ViewModelKey(DiaconnOverviewViewModel::class)
    fun overviewViewModel(viewModel: DiaconnOverviewViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(DiaconnPairWizardViewModel::class)
    fun pairWizardViewModel(viewModel: DiaconnPairWizardViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(DiaconnHistoryViewModel::class)
    fun historyViewModel(viewModel: DiaconnHistoryViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(DiaconnUserOptionsViewModel::class)
    fun userOptionsViewModel(viewModel: DiaconnUserOptionsViewModel): ViewModel = viewModel
}
