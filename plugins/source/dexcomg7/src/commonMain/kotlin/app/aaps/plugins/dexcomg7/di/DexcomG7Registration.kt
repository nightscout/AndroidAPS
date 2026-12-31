package app.aaps.plugins.dexcomg7.di

import androidx.lifecycle.ViewModel
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.configuration.ExternalOptionCatalogue
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.plugins.dexcomg7.DexcomG7AlertCatalogue
import app.aaps.plugins.dexcomg7.DexcomG7Options
import app.aaps.plugins.dexcomg7.DexcomG7Plugin
import app.aaps.plugins.dexcomg7.compose.DexcomG7StartViewModel
import app.aaps.plugins.dexcomg7.compose.DexcomG7StatusViewModel
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import dev.zacsweers.metro.IntKey as MetroIntKey

/**
 * What makes the Dexcom G7 / ONE+ appear in the app: the BG source plugin, its alert kinds and the view models of its
 * screens.
 *
 * It is not contributed by itself. A platform with Bluetooth for the sensor includes it (Android:
 * `DexcomG7AndroidRegistration`, iOS: `DexcomG7IosRegistration`) and has a [app.aaps.plugins.dexcomg7.DexcomG7Host]. The
 * desktop has no sensor, so it has no G7 at all rather than one that cannot work.
 */
@BindingContainer
object DexcomG7Registration {

    @Provides
    @IntoSet
    fun options(): ExternalOptionCatalogue = ExternalOptionCatalogue { DexcomG7Options.entries }

    @Provides
    @IntoMap
    @MetroIntKey(446)
    fun plugin(plugin: DexcomG7Plugin): PluginBase = plugin

    /** Its kinds of alert, for the alert settings. */
    @Provides
    @IntoSet
    fun alertKinds(catalogue: DexcomG7AlertCatalogue): AlertKindCatalogue = catalogue

    @Provides
    @IntoMap
    @ViewModelKey(DexcomG7StartViewModel::class)
    fun startViewModel(viewModel: DexcomG7StartViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(DexcomG7StatusViewModel::class)
    fun statusViewModel(viewModel: DexcomG7StatusViewModel): ViewModel = viewModel
}
