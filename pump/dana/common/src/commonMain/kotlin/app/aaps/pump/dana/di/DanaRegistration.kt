package app.aaps.pump.dana.di

import androidx.lifecycle.ViewModel
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.pump.defs.PumpModelCatalogue
import app.aaps.pump.dana.DanaPumpModel
import app.aaps.pump.dana.alerts.DanaAlertCatalogue
import app.aaps.pump.dana.compose.DanaHistoryViewModel
import app.aaps.pump.dana.compose.DanaOverviewViewModel
import app.aaps.pump.dana.compose.DanaUserOptionsViewModel
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelKey

/**
 * What every Dana driver shares in the app: the ViewModels of the overview, the history and the user options, the
 * Dana pumps and the Dana kinds of alert. Once for every Dana driver.
 *
 * It is not contributed by itself. A platform that runs Dana pumps includes it (Android: `DanaAndroidRegistration`,
 * iOS: `DanaIosRegistration`). A platform without the Dana ports (the history database first) has none of it, rather
 * than screens of a pump it cannot reach.
 */
@BindingContainer
object DanaRegistration {

    /** For the alert settings (`_docs/ALARMS.md`, section 6). */
    @Provides
    @IntoSet
    fun alertKinds(catalogue: DanaAlertCatalogue): AlertKindCatalogue = catalogue

    @Provides
    @IntoSet
    fun pumpModels(): PumpModelCatalogue = object : PumpModelCatalogue {
        override val models: List<PumpModel> = DanaPumpModel.entries
    }

    @Provides
    @IntoMap
    @ViewModelKey(DanaOverviewViewModel::class)
    fun overviewViewModel(viewModel: DanaOverviewViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(DanaHistoryViewModel::class)
    fun historyViewModel(viewModel: DanaHistoryViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(DanaUserOptionsViewModel::class)
    fun userOptionsViewModel(viewModel: DanaUserOptionsViewModel): ViewModel = viewModel
}
