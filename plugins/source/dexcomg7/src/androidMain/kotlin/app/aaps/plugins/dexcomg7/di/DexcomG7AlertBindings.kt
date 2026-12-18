package app.aaps.plugins.dexcomg7.di

import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.plugins.dexcomg7.DexcomG7AlertCatalogue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides

/** The Dexcom G7 / ONE+ alert kinds in the alert settings. */
@ContributesTo(AppScope::class)
@BindingContainer
object DexcomG7AlertBindings {

    @Provides
    @IntoSet
    fun alertKinds(catalogue: DexcomG7AlertCatalogue): AlertKindCatalogue = catalogue
}
