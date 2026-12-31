package app.aaps.pump.carelevo.di

import androidx.lifecycle.ViewModel
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.configuration.ExternalOptionCatalogue
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.pump.defs.PumpModelCatalogue
import app.aaps.pump.carelevo.CarelevoOptions
import app.aaps.pump.carelevo.CarelevoPumpModel
import app.aaps.pump.carelevo.CarelevoPumpPlugin
import app.aaps.pump.carelevo.common.CarelevoAlertCatalogue
import app.aaps.pump.carelevo.presentation.viewmodel.CarelevoAlarmViewModel
import app.aaps.pump.carelevo.presentation.viewmodel.CarelevoOverviewViewModel
import app.aaps.pump.carelevo.presentation.viewmodel.CarelevoPatchConnectViewModel
import app.aaps.pump.carelevo.presentation.viewmodel.CarelevoPatchConnectionFlowViewModel
import app.aaps.pump.carelevo.presentation.viewmodel.CarelevoPatchNeedleInsertionViewModel
import app.aaps.pump.carelevo.presentation.viewmodel.CarelevoPatchSafetyCheckViewModel
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import dev.zacsweers.metro.IntKey as MetroIntKey

/**
 * What makes Carelevo appear in the app: the pump plugin and its pump model, and the ViewModels of its screens.
 *
 * It is not contributed by itself. A platform includes it once it has implemented `CarelevoAppForeground` and
 * the shared `BleReadyCheck` and binds `Alerts` (Android: `CarelevoAndroidRegistration`). A platform without them has
 * no Carelevo at all, so it never offers a pump that cannot work.
 */
@BindingContainer
object CarelevoRegistration {

    @Provides
    @IntoSet
    fun options(): ExternalOptionCatalogue = ExternalOptionCatalogue { CarelevoOptions.entries }

    // Pump plugin registration — @MetroIntKey range 1000–1200, see AppRootGraph for the overview
    @Provides
    @IntoMap
    @PumpDriver
    @MetroIntKey(1190)
    fun carelevoPumpPlugin(plugin: CarelevoPumpPlugin): PluginBase = plugin

    /** Its kinds of alert, for the alert settings (`_docs/ALARMS.md`, section 6). */
    @Provides
    @IntoSet
    fun alertKinds(catalogue: CarelevoAlertCatalogue): AlertKindCatalogue = catalogue

    @Provides
    @IntoSet
    fun pumpModels(): PumpModelCatalogue = object : PumpModelCatalogue {
        override val models: List<PumpModel> = listOf(CarelevoPumpModel)
    }

    @Provides
    @IntoMap
    @ViewModelKey(CarelevoOverviewViewModel::class)
    fun overviewViewModel(viewModel: CarelevoOverviewViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(CarelevoAlarmViewModel::class)
    fun alarmViewModel(viewModel: CarelevoAlarmViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(CarelevoPatchConnectionFlowViewModel::class)
    fun patchConnectionFlowViewModel(viewModel: CarelevoPatchConnectionFlowViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(CarelevoPatchConnectViewModel::class)
    fun patchConnectViewModel(viewModel: CarelevoPatchConnectViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(CarelevoPatchSafetyCheckViewModel::class)
    fun patchSafetyCheckViewModel(viewModel: CarelevoPatchSafetyCheckViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(CarelevoPatchNeedleInsertionViewModel::class)
    fun patchNeedleInsertionViewModel(viewModel: CarelevoPatchNeedleInsertionViewModel): ViewModel = viewModel
}
